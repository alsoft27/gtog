#!/usr/bin/env bash
set -euo pipefail

output=execution-logs/ci
prefix="gtog-${GITHUB_RUN_ID:?}-${GITHUB_RUN_ATTEMPT:?}"
label="org.gtog.ci-run=$prefix"
image="$BACKEND_IMAGE:sha-${GITHUB_SHA:?}"

summary() { printf '%s\n' "$*" >> "$GITHUB_STEP_SUMMARY"; }

clean_scan_private() {
  local message
  if rm -rf -- "$output/scan-private"; then
    message='Trivy: limpieza de temporales correcta.'
  else
    message='Trivy: error de limpieza de temporales. Publicación bloqueada.'
    printf '%s\n' "$message" >&2
    summary "$message"
    return 1
  fi
  printf '%s\n' "$message"
  summary "$message"
}

cleanup() {
  local ids result=0
  ids=$(docker ps -aq --filter "label=$label") || result=1
  if [[ -n "$ids" ]]; then
    # Los volúmenes anónimos de MongoDB se eliminan junto al contenedor.
    while IFS= read -r id; do docker rm -fv "$id" >/dev/null || result=1; done <<< "$ids"
  fi
  ids=$(docker network ls -q --filter "label=$label") || result=1
  if [[ -n "$ids" ]]; then
    while IFS= read -r id; do docker network rm "$id" >/dev/null || result=1; done <<< "$ids"
  fi
  rm -rf -- "$output/runtime" || result=1
  if [[ -d "$output/scan-private" ]]; then clean_scan_private || result=1; fi
  return "$result"
}

wait_for() {
  local seconds=$1
  shift
  local end=$((SECONDS + seconds))
  until "$@" >/dev/null 2>&1; do
    if (( SECONDS >= end )); then echo "Tiempo agotado durante $1" >&2; return 1; fi
    sleep 1
  done
}

mongo_eval() {
  local container=$1 expression=$2
  timeout 6s docker exec "$container" mongosh --norc --quiet --host 127.0.0.1 --eval "$expression"
}

start_mongo() {
  local container=$1 replica=$2
  shift 2
  docker run -d --label "$label" --name "$container" --hostname "$container" "$@" "$MONGO_IMAGE" \
    mongod --replSet "$replica" --bind_ip_all >/dev/null
  wait_for 60 mongo_eval "$container" 'quit(db.adminCommand({ping: 1}).ok === 1 ? 0 : 1)'
  mongo_eval "$container" "quit(rs.initiate({_id: '$replica', members: [{_id: 0, host: '$container:27017'}]}).ok === 1 ? 0 : 1)"
  wait_for 60 mongo_eval "$container" "const h = db.hello(); quit(h.isWritablePrimary && h.setName === '$replica' ? 0 : 1)"
}

maven() {
  local container="$prefix-maven" replica="$prefix-test" port
  # El trap de salida se ejecuta cuando las variables locales ya no existen.
  trap 'docker rm -fv "$prefix-maven" >/dev/null 2>&1 || true' EXIT
  start_mongo "$container" "$replica" --publish 127.0.0.1::27017
  port=$(docker port "$container" 27017/tcp)
  [[ "$port" =~ ^127\.0\.0\.1:([0-9]+)$ ]] || { echo 'MongoDB no está publicado exclusivamente en loopback' >&2; exit 1; }
  export MONGODB_URI="mongodb://$port/gtog_test?replicaSet=$replica&directConnection=true"
  export GTOG_CI_MONGO_SET="$replica"
  # Evitar fuentes alternativas que puedan sustituir la URI o los perfiles de las pruebas.
  local variable
  while IFS= read -r variable; do
    case "$variable" in
      SPRING_*|GTOG_REQUIRE_EXTERNAL_CONFIG|MAILJET_API_KEY|MAILJET_SECRET_KEY|MAIL_FROM|JAVA_TOOL_OPTIONS|JDK_JAVA_OPTIONS|_JAVA_OPTIONS|MAVEN_OPTS|MAVEN_ARGS)
        echo "Variable incompatible con el aislamiento del runner: $variable" >&2
        exit 1 ;;
    esac
  done < <(compgen -e)
  summary "MongoDB efímero para Maven: $MONGO_IMAGE, Replica Set PRIMARY en loopback."
  ./mvnw -B -ntp -Dtest=GtogApplicationTests test
  summary 'Precomprobación JVM superada: gtog_test en el Replica Set de esta ejecución.'
  ./mvnw -B -ntp clean verify
}

rejected_start() {
  local expected=$1
  shift
  local container="$prefix-invalid" log code
  smoke_container=$container
  docker create --label "$label" --network none --name "$container" "$@" "$image" >/dev/null
  docker start "$container" >/dev/null
  code=$(timeout 25s docker wait "$container")
  log=$(docker logs "$container" 2>&1)
  [[ "$code" == 1 && "$log" == *"$expected"* && "$log" != *"MongoClient with metadata"* && "$log" != *"Tomcat initialized"* ]]
  docker rm -v "$container" >/dev/null
  smoke_container=
}

health_probe() {
  local response status http health
  status=0
  response=$(timeout 5s docker exec "$1" bash -c '
    { exec 3<>/dev/tcp/127.0.0.1/8080; } 2>/dev/null || exit 10
    printf "GET /actuator/health HTTP/1.0\r\nHost: localhost\r\nConnection: close\r\n\r\n" >&3 || exit 10
    cr=$(printf "\r")
    IFS= read -r line <&3 || exit 11
    line=${line%"$cr"}
    [[ "$line" =~ ^HTTP/1\.[01][[:blank:]]+([0-9]{3})([[:blank:]]|$) ]] || exit 11
    http=${BASH_REMATCH[1]}
    printf "%s\n" "$http"
    while IFS= read -r line <&3; do
      if [[ -z "${line%"$cr"}" ]]; then
        if [[ "$http" == 200 ]]; then cat <&3 || exit 11; fi
        exit 0
      fi
    done
    exit 11
  ' 2>/dev/null) || status=$?
  http=${response%%$'\n'*}
  if [[ "$http" =~ ^[0-9]{3}$ ]]; then printf 'HTTP %s. ' "$http"; fi
  case "$status" in
    0) ;;
    10) echo 'No se pudo conectar o enviar la petición a 127.0.0.1:8080.'; return 1 ;;
    11) echo 'Respuesta HTTP inválida o incompleta.'; return 1 ;;
    124) echo 'Se agotó el plazo del intento de salud.'; return 1 ;;
    *) echo "Docker exec falló durante la sonda (salida $status)."; return 1 ;;
  esac
  if [[ "$http" != 200 ]]; then
    echo 'La salud no respondió HTTP 200.'
    return 1
  fi
  local body=
  if [[ "$response" == *$'\n'* ]]; then body=${response#*$'\n'}; fi
  health=$(jq -sr '
    if length == 0 then "Cuerpo HTTP vacío."
    elif length != 1 or (.[0] | type) != "object" then "Estructura JSON inesperada. Se esperaba un solo objeto."
    else .[0] |
      ([keys[] | select(. == "status" or . == "groups" or . == "components" or . == "details")]
        | if length == 0 then "ninguno" else join(", ") end) as $fields |
      if .status != "UP" then
        (if has("status") | not then "ausente"
         elif .status == "DOWN" or .status == "OUT_OF_SERVICE" or .status == "UNKNOWN" then .status
         else "no reconocido" end) as $status |
        "Estado raíz distinto de UP: \($status). Campos conocidos: \($fields)."
      elif has("components") or has("details") then
        "Privacidad incumplida con estado UP. Campos conocidos: \($fields)."
      else "UP"
      end
    end' <<< "$body" 2>/dev/null) || health='JSON inválido.'
  echo "$health"
  case "$health" in
    UP) return 0 ;;
    'Privacidad incumplida'*) return 2 ;;
    *) return 1 ;;
  esac
}

image_phase() {
  phase=$1
  printf '[%s] Inicio: %s\n' "$smoke_context" "$phase"
}

image_phase_ok() {
  printf '[%s] Correcto: %s\n' "$smoke_context" "$phase"
}

wait_for_health() {
  local container=$1 state probe_status end=$((SECONDS + 90))
  while true; do
    state=$(timeout 5s docker inspect --format '{{.State.Status}}' "$container" 2>/dev/null) || {
      echo 'No se pudo consultar el estado del contenedor.' >&2
      return 1
    }
    if [[ "$state" != running ]]; then
      echo 'El contenedor dejó de estar en ejecución durante el arranque.' >&2
      return 1
    fi
    probe_status=0
    last_probe=$(health_probe "$container") || probe_status=$?
    if [[ "$last_probe" =~ ^HTTP\ ([0-9]{3})\. ]]; then last_http=${BASH_REMATCH[1]}; fi
    if (( probe_status == 0 )); then
      printf '[%s] %s\n' "$smoke_context" "$last_probe"
      return 0
    fi
    if (( probe_status == 2 )); then
      phase='privacidad de salud HTTP'
      return 1
    fi
    if (( SECONDS >= end )); then return 1; fi
    sleep 1
  done
}

smoke_logs() {
  # Solo se muestran marcadores de arranque y clases de excepción, sin sus valores.
  timeout 5s docker logs --tail 100 "$1" 2>&1 | awk '
    /APPLICATION FAILED TO START/ { print "Spring Boot: APPLICATION FAILED TO START" }
    /Tomcat initialized/ { print "Tomcat: inicializado" }
    /Tomcat started/ { print "Tomcat: iniciado" }
    /Started GtogApplication/ { print "GTog: aplicación iniciada" }
    /MongoDB health check failed/ { print "MongoDB: fallo del indicador de salud" }
    /requires SPRING_PROFILES_ACTIVE|Incompatible GTog profiles/ { print "GTog: perfil de arranque rechazado" }
    /spring.config.additional-location|GTog configuration file|Missing GTog configuration property/ {
      print "GTog: problema con la configuración externa"
    }
    /spring.mongodb.database does not match|database in spring.mongodb.uri does not match/ {
      print "GTog: base de datos incompatible con el perfil"
    }
    /Commencing graceful shutdown/ { print "Tomcat: cierre ordenado iniciado" }
    /Graceful shutdown complete/ { print "Tomcat: cierre ordenado completado" }
    match($0, /(Caused by: )?(java\.[[:alnum:]_$.]+|org\.springframework\.[[:alnum:]_$.]+|com\.mongodb\.[[:alnum:]_$.]+)(Exception|Error):/) {
      print substr($0, RSTART, RLENGTH - 1)
    }
  ' | awk '!seen[$0]++'
}

report_image_failure() {
  local status=$1 state
  (( status != 0 )) || return 0
  printf '[%s] Falló: %s (salida %s).\n' "$smoke_context" "$phase" "$status" >&2
  if [[ -n "$last_http" ]]; then printf 'Último código HTTP: %s\n' "$last_http" >&2; fi
  if [[ -n "$last_probe" ]]; then printf 'Última sonda: %s\n' "$last_probe" >&2; fi
  if [[ -n "$smoke_container" ]]; then
    timeout 5s docker inspect --format 'Estado={{.State.Status}} salida={{.State.ExitCode}} OOM={{.State.OOMKilled}}' \
      "$smoke_container" >&2 2>/dev/null || echo 'Estado del contenedor no disponible.' >&2
    echo 'Marcadores de los últimos 100 registros del contenedor:' >&2
    smoke_logs "$smoke_container" >&2 || echo 'No se pudieron leer todos los registros.' >&2
  fi
  case "$phase" in
    'Replica Set de smoke tests'|'salud HTTP'|'índice de la base')
      if [[ -n "$smoke_mongo" ]]; then
        printf 'Replica Set: ' >&2
        mongo_eval "$smoke_mongo" 'const h = db.hello(); printjson({primary: h.isWritablePrimary === true, secondary: h.secondary === true, initialized: !!h.setName})' \
          >&2 2>/dev/null || echo 'estado no disponible' >&2
      fi
      if [[ -n "$smoke_container" ]]; then
        state=$(timeout 5s docker inspect --format '{{.State.Status}}' "$smoke_container" 2>/dev/null)
        if [[ "$state" == running ]]; then
          if timeout 5s docker exec "$smoke_container" getent ahostsv4 "$smoke_mongo" >/dev/null 2>&1; then
            echo 'DNS hacia MongoDB: resuelve.' >&2
          else
            echo 'DNS hacia MongoDB: no se pudo confirmar la resolución.' >&2
          fi
          if timeout 5s docker exec "$smoke_container" bash -c 'exec 3<>"/dev/tcp/$1/27017"' bash "$smoke_mongo" >/dev/null 2>&1; then
            echo 'TCP hacia MongoDB: accesible.' >&2
          else
            echo 'TCP hacia MongoDB: conexión no confirmada.' >&2
          fi
        else
          echo 'DNS y TCP hacia MongoDB: no comprobables desde el contenedor detenido.' >&2
        fi
      fi
      ;;
  esac
}

smoke_profile() {
  local profile=$1 network=$2 mongo=$3 replica=$4
  local container="$prefix-$profile" database="gtog_$profile" file="$output/runtime/$profile.properties" log code
  smoke_context=$profile
  smoke_container=$container
  last_probe=
  last_http=
  image_phase 'arranque del contenedor'
  cat > "$file" <<PROPERTIES
spring.mongodb.database=$database
spring.mongodb.uri=mongodb://$mongo:27017/$database?replicaSet=$replica&directConnection=true
app.public-base-url=https://frontend.example.invalid
app.cors.allowed-origin=https://frontend.example.invalid
spring.mail.host=127.0.0.1
app.mail.from=fixture@example.invalid
spring.mail.username=fixture-user
spring.mail.password=fixture-password
PROPERTIES
  chmod 0444 "$file"
  docker run -d --name "$container" --label "$label" --network "$network" \
    --env "SPRING_PROFILES_ACTIVE=$profile" \
    --env SPRING_CONFIG_ADDITIONAL_LOCATION=file:/etc/gtog/config/application.properties \
    --mount "type=bind,src=$PWD/$file,dst=/etc/gtog/config/application.properties,readonly" "$image" >/dev/null
  image_phase_ok
  image_phase 'montaje y permisos'
  docker inspect "$container" | jq -e '
    .[0].Mounts | any(.Destination == "/etc/gtog/config/application.properties" and .RW == false)' >/dev/null
  docker exec "$container" bash -ec '
    [[ "$(id -u):$(id -g)" == 10001:10001 ]]
    test -r /etc/gtog/config/application.properties
    test ! -w /etc/gtog/config/application.properties
  '
  image_phase_ok
  image_phase 'aislamiento de red'
  docker inspect "$container" | jq -e --arg network "$network" '
    .[0] | .NetworkSettings.Networks | keys == [$network]' >/dev/null
  docker exec "$container" bash -ec '
    awk "NR > 1 && \$2 == \"00000000\" { exit 1 }" /proc/net/route
  '
  image_phase_ok
  image_phase 'salud HTTP'
  wait_for_health "$container"
  image_phase_ok
  image_phase 'índice de la base'
  wait_for 30 mongo_eval "$mongo" "quit(db.getSiblingDB('$database').getCollection('events').getIndexes().some(i => i.name === 'event_participant_user') ? 0 : 1)"
  image_phase_ok
  image_phase 'apagado ordenado'
  docker kill --signal TERM "$container" >/dev/null
  code=$(timeout 90s docker wait "$container")
  log=$(docker logs "$container" 2>&1)
  [[ "$code" == 0 || "$code" == 143 ]]
  [[ "$log" == *'Commencing graceful shutdown'* && "$log" == *'Graceful shutdown complete'* ]]
  image_phase_ok
  summary "Smoke $profile: $database, montaje de solo lectura, Bash y /dev/tcp devuelven 200 UP, SIGTERM con inicio y fin del cierre ordenado (salida $code)."
  docker rm -v "$container" >/dev/null
  smoke_container=
}

build_image() {
  local network="$prefix-internal" mongo="$prefix-smoke" replica="$prefix-smoke-rs"
  local version
  image_phase 'construcción de la imagen'
  version=$(python3 -c 'import xml.etree.ElementTree as ET; print(ET.parse("pom.xml").findtext("{*}version"))')
  [[ "$version" =~ ^[0-9][A-Za-z0-9.+-]*$ ]]
  mkdir -p "$output/image" "$output/runtime"
  BUILDX_METADATA_PROVENANCE=max docker buildx build --platform linux/amd64 --load \
    --metadata-file "$output/runtime/build.json" \
    --label "org.opencontainers.image.source=$GITHUB_SERVER_URL/$GITHUB_REPOSITORY" \
    --label "org.opencontainers.image.revision=$GITHUB_SHA" \
    --label org.opencontainers.image.title=gtog-backend \
    --label "org.opencontainers.image.version=$version" \
    --label "org.opencontainers.image.created=$(date -u +%FT%TZ)" \
    --tag "$image" .
  image_phase_ok
  summary 'Construcción única linux/amd64 completada.'
  image_phase 'inspección de la imagen'
  python3 .github/ci/policy.py inspect "$image"
  image_phase_ok

  image_phase 'arranques inválidos'
  rejected_start 'requires SPRING_PROFILES_ACTIVE'
  rejected_start 'spring.config.additional-location' --env SPRING_PROFILES_ACTIVE=dev
  rejected_start 'does not exist' --env SPRING_PROFILES_ACTIVE=dev \
    --env SPRING_CONFIG_ADDITIONAL_LOCATION=file:/etc/gtog/config/application.properties
  rejected_start 'Incompatible GTog profiles' --env SPRING_PROFILES_ACTIVE=prod,dev
  cat > "$output/runtime/invalid.properties" <<'PROPERTIES'
spring.mongodb.database=gtog_prod
spring.mongodb.uri=mongodb://127.0.0.1:1/gtog_test?directConnection=true
app.public-base-url=https://frontend.example.invalid
app.cors.allowed-origin=https://frontend.example.invalid
PROPERTIES
  chmod 0444 "$output/runtime/invalid.properties"
  local mount="type=bind,src=$PWD/$output/runtime/invalid.properties,dst=/etc/gtog/config/application.properties,readonly"
  local location=SPRING_CONFIG_ADDITIONAL_LOCATION=file:/etc/gtog/config/application.properties
  rejected_start 'spring.mongodb.database does not match' --env SPRING_PROFILES_ACTIVE=dev --env "$location" --mount "$mount"
  rejected_start 'database in spring.mongodb.uri does not match' --env SPRING_PROFILES_ACTIVE=prod --env "$location" --mount "$mount"
  sed -i 's|/gtog_test?|/gtog_prod?|' "$output/runtime/invalid.properties"
  rejected_start 'Missing GTog configuration property: app.mail.from' --env SPRING_PROFILES_ACTIVE=prod --env "$location" --mount "$mount"
  image_phase_ok
  summary 'Siete arranques inválidos rechazados con red desactivada.'

  image_phase 'red interna de smoke tests'
  docker network create --internal --ipv6=false --opt com.docker.network.bridge.gateway_mode_ipv4=isolated \
    --label "$label" "$network" >/dev/null
  docker network inspect "$network" | jq -e '.[0] | .Internal and (.EnableIPv6 == false)
    and .Options["com.docker.network.bridge.gateway_mode_ipv4"] == "isolated"' >/dev/null
  image_phase_ok
  image_phase 'Replica Set de smoke tests'
  smoke_mongo=$mongo
  start_mongo "$mongo" "$replica" --network "$network"
  image_phase_ok
  smoke_profile dev "$network" "$mongo" "$replica"
  smoke_profile prod "$network" "$mongo" "$replica"
  smoke_context=imagen
  last_probe=
  last_http=
  image_phase 'limpieza de recursos de smoke tests'
  docker rm -fv "$mongo" >/dev/null
  docker network rm "$network" >/dev/null
  image_phase_ok
  image_phase 'exportación del artefacto'
  docker save --output "$output/image/backend.tar" "$image"
  python3 .github/ci/policy.py record "$image"
  image_phase_ok
}

scan_image() {
  if [[ -d "$output/scan-private" ]]; then clean_scan_private; fi
  local private="$PWD/$output/scan-private" archive="$PWD/$output/image/backend.tar"
  trap 'status=$?; if ! clean_scan_private && (( status == 0 )); then status=1; fi; exit "$status"' EXIT
  install -d -m 0700 "$private" "$private/cache" "$private/home" "$private/tmp"
  local before
  before=$(sha256sum "$archive" | cut -d' ' -f1)
  [[ "$before" == "$(jq -er .archive_sha "$output/image/identity.json")" ]]
  local trivy=(docker run --rm --label "$label" --platform linux/amd64
    --user "$(id -u):$(id -g)" --env HOME=/work/home --env TMPDIR=/work/tmp
    --mount "type=bind,src=$private,dst=/work"
    --mount "type=bind,src=$archive,dst=/image.tar,readonly")
  if ! {
    docker pull --platform linux/amd64 "$TRIVY_IMAGE" &&
    "${trivy[@]}" --network none "$TRIVY_IMAGE" --version | grep -Fx 'Version: 0.77.0' &&
    "${trivy[@]}" "$TRIVY_IMAGE" image --cache-dir /work/cache --timeout 5m --download-db-only &&
    "${trivy[@]}" "$TRIVY_IMAGE" image --cache-dir /work/cache --timeout 5m --download-java-db-only &&
    "${trivy[@]}" --network none "$TRIVY_IMAGE" image --cache-dir /work/cache --timeout 10m \
      --skip-db-update --skip-java-db-update --offline-scan --scanners vuln,secret --image-config-scanners secret \
      --ignorefile '' --pkg-types os,library --list-all-pkgs --exit-code 0 --format json \
      --input /image.tar --output /work/raw.json
  } > "$private/trivy.log" 2>&1; then
    python3 .github/ci/policy.py scan-error
    return 1
  fi
  summary "Trivy 0.77.0: $TRIVY_IMAGE. Bases de vulnerabilidades y de Java descargadas antes del análisis aislado."
  [[ "$(sha256sum "$archive" | cut -d' ' -f1)" == "$before" ]]
  python3 .github/ci/policy.py trivy "$private/raw.json"
}

case "${1:-}" in
  maven) maven ;;
  image)
    phase=preparación smoke_context=imagen smoke_container= smoke_mongo= last_probe= last_http=
    trap 'status=$?; report_image_failure "$status" || true; exit "$status"' EXIT
    build_image
    ;;
  scan) scan_image ;;
  cleanup) cleanup ;;
  *) exit 2 ;;
esac
