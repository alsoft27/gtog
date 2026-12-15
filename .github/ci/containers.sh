#!/usr/bin/env bash
set -euo pipefail

output=execution-logs/ci
prefix="gtog-${GITHUB_RUN_ID:?}-${GITHUB_RUN_ATTEMPT:?}"
label="org.gtog.ci-run=$prefix"
image="$BACKEND_IMAGE:sha-${GITHUB_SHA:?}"

summary() { printf '%s\n' "$*" >> "$GITHUB_STEP_SUMMARY"; }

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
  rm -rf -- "$output/runtime" "$output/scan-private"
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
  docker create --label "$label" --network none --name "$container" "$@" "$image" >/dev/null
  docker start "$container" >/dev/null
  code=$(timeout 25s docker wait "$container")
  log=$(docker logs "$container" 2>&1)
  [[ "$code" == 1 && "$log" == *"$expected"* && "$log" != *"MongoClient with metadata"* && "$log" != *"Tomcat initialized"* ]]
  docker rm -v "$container" >/dev/null
}

health_probe() {
  timeout 5s docker exec "$1" bash -ec '
    exec 3<>/dev/tcp/127.0.0.1/8080
    printf "GET /actuator/health HTTP/1.1\r\nHost: localhost\r\nConnection: close\r\n\r\n" >&3
    IFS=" " read -r protocol status _ <&3
    [[ "$protocol" =~ ^HTTP/1\.[01]$ && "$status" == 200 ]]
    while IFS= read -r line <&3 && [[ "$line" != $'"'"'\r'"'"' ]]; do :; done
    body=$(cat <&3)
    [[ "$body" == *'"'"'{"status":"UP"}'"'"'* ]]
  '
}

smoke_profile() {
  local profile=$1 network=$2 mongo=$3 replica=$4
  local container="$prefix-$profile" database="gtog_$profile" file="$output/runtime/$profile.properties" log code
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
  docker inspect "$container" | jq -e --arg network "$network" '
    .[0] | .NetworkSettings.Networks | keys == [$network]' >/dev/null
  docker inspect "$container" | jq -e '
    .[0].Mounts | any(.Destination == "/etc/gtog/config/application.properties" and .RW == false)' >/dev/null
  docker exec "$container" bash -ec '
    [[ "$(id -u):$(id -g)" == 10001:10001 ]]
    test -r /etc/gtog/config/application.properties
    test ! -w /etc/gtog/config/application.properties
    awk "NR > 1 && \$2 == \"00000000\" { exit 1 }" /proc/net/route
  '
  wait_for 90 health_probe "$container"
  wait_for 30 mongo_eval "$mongo" "quit(db.getSiblingDB('$database').getCollection('events').getIndexes().some(i => i.name === 'event_participant_user') ? 0 : 1)"
  docker kill --signal TERM "$container" >/dev/null
  code=$(timeout 90s docker wait "$container")
  log=$(docker logs "$container" 2>&1)
  [[ "$code" == 0 || "$code" == 143 ]]
  [[ "$log" == *'Commencing graceful shutdown'* && "$log" == *'Graceful shutdown complete'* ]]
  summary "Smoke $profile: $database, montaje de solo lectura, Bash y /dev/tcp devuelven 200 UP, SIGTERM con inicio y fin del cierre ordenado (salida $code)."
  docker rm -v "$container" >/dev/null
}

build_image() {
  local network="$prefix-internal" mongo="$prefix-smoke" replica="$prefix-smoke-rs"
  local version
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
  summary 'Construcción única linux/amd64 completada.'
  python3 .github/ci/policy.py inspect "$image"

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
  summary 'Siete arranques inválidos rechazados con red desactivada.'

  docker network create --internal --ipv6=false --opt com.docker.network.bridge.gateway_mode_ipv4=isolated \
    --label "$label" "$network" >/dev/null
  docker network inspect "$network" | jq -e '.[0] | .Internal and (.EnableIPv6 == false)
    and .Options["com.docker.network.bridge.gateway_mode_ipv4"] == "isolated"' >/dev/null
  start_mongo "$mongo" "$replica" --network "$network"
  smoke_profile dev "$network" "$mongo" "$replica"
  smoke_profile prod "$network" "$mongo" "$replica"
  docker rm -fv "$mongo" >/dev/null
  docker network rm "$network" >/dev/null
  docker save --output "$output/image/backend.tar" "$image"
  python3 .github/ci/policy.py record "$image"
}

scan_image() {
  rm -rf -- "$output/scan-private"
  mkdir -p "$output/scan-private"
  local private="$PWD/$output/scan-private" archive="$PWD/$output/image/backend.tar"
  trap 'rm -rf -- "$output/scan-private"' EXIT
  local before
  before=$(sha256sum "$archive" | cut -d' ' -f1)
  [[ "$before" == "$(jq -er .archive_sha "$output/image/identity.json")" ]]
  local trivy=(docker run --rm --label "$label" --platform linux/amd64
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
  image) build_image ;;
  scan) scan_image ;;
  cleanup) cleanup ;;
  *) exit 2 ;;
esac
