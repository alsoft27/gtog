# Backend en contenedor · 8.3.3.1

## Perfiles

| Perfil | Base de aplicación | Activación y alcance |
|---|---|---|
| `dev` | `gtog_dev` | Predeterminado al ejecutar el JAR fuera del contenedor sin perfil explícito. En la imagen se declara explícitamente y requiere fichero externo. SMTP es opcional. |
| `local` | `gtog_dev` por sí solo | Habilita Swagger UI y OpenAPI generado. Fuera del contenedor funciona solo o con `dev` o `test`. |
| `test` | `gtog_test` | Los tests de integración lo activan desde el código. Su configuración y el transporte simulado solo están en el classpath de pruebas. |
| `prod` | `gtog_prod` | Requiere fichero externo también fuera del contenedor. Actuator conserva la salud sin detalles y springdoc permanece deshabilitado. |

La imagen activa la guarda `GTOG_REQUIRE_EXTERNAL_CONFIG=true`. Para arrancar, infraestructura
selecciona `dev` o `prod` como único perfil mediante `SPRING_PROFILES_ACTIVE`. La guarda rechaza
la ausencia de perfil explícito, `local`, `test` y las combinaciones de perfiles. Fuera de la
imagen, `dev,test`, `prod,dev`, `prod,test` y `prod,local` siguen siendo incompatibles.
Para desarrollo local, `mvn spring-boot:run` usa `dev`. Swagger se activa con
`mvn spring-boot:run -Dspring-boot.run.profiles=local` o con el perfil `local` en IntelliJ.
`mvn clean verify` utiliza exclusivamente `gtog_test` en las integraciones reales.

## Configuración empaquetada y externa

El JAR conserva las propiedades comunes, los límites y cuotas de aplicación, las plantillas,
la configuración de los ejecutores y los valores seguros por defecto de Actuator, SMTP
y apagado. Conserva `application-dev.properties` para desarrollo local. La configuración
de pruebas está en los recursos de test y queda fuera del JAR ejecutable. El perfil `prod`
aplica sus invariantes en el backend. El fichero de producción es externo.

`gtog_infra` seleccionará el perfil, montará un fichero en solo lectura en
`/etc/gtog/config/application.properties` e indicará la ubicación con
`SPRING_CONFIG_ADDITIONAL_LOCATION=file:/etc/gtog/config/application.properties`. Spring Boot
carga un único fichero absoluto `.properties` obligatorio. El validador comprueba que ese
fichero fue cargado y que declara `spring.mongodb.database`, `spring.mongodb.uri`,
`app.public-base-url` y `app.cors.allowed-origin`. Las variables pueden aportar o
sobrescribir los valores efectivos. El fichero sigue siendo obligatorio y debe declarar
las cuatro propiedades. Esta comprobación impide que un despliegue herede silenciosamente
la configuración de desarrollo local.

El fichero externo tiene precedencia sobre la configuración empaquetada. Spring Boot
aplica por encima las variables de entorno, las propiedades JVM, `SPRING_APPLICATION_JSON`
y los argumentos de línea de comandos, en ese orden. El backend comprueba los valores
efectivos después de aplicar esta precedencia y antes de inicializar clientes. Una
sobrescritura compatible se admite. Una ubicación ausente, opcional o no cargada, una
propiedad obligatoria que falte o un valor incompatible provocan un fallo de arranque.
El diagnóstico identifica la propiedad sin mostrar su valor.

Spring Boot usa `spring.mongodb.database` para seleccionar la base y la URI para conectarse.
Se validan ambos valores. La URI puede omitir la base o indicar la del perfil.
`authSource` identifica la base de autenticación y puede ser distinta. El usuario y el
clúster dependen de la URI. En Atlas se deberán asignar credenciales con permisos limitados
a la base del entorno y verificar el soporte de transacciones y la creación de índices.

### Variables de entorno

| Variable | Despliegue | Desarrollo local y pruebas |
|---|---|---|
| `GTOG_REQUIRE_EXTERNAL_CONFIG` | `true` en la imagen. Se conserva al desplegar. | Ausente por defecto. Todo arranque con `prod` sigue exigiendo fichero externo. |
| `SPRING_PROFILES_ACTIVE` | Obligatoria en la imagen. `dev` o `prod` como único perfil. | `dev` por defecto. Los tests seleccionan `test`. |
| `SPRING_CONFIG_ADDITIONAL_LOCATION` | Obligatoria en la imagen y con `prod` fuera de ella. `file:/etc/gtog/config/application.properties`. | Opcional en desarrollo local y pruebas. |
| `MONGODB_URI` | Obligatoria con los ejemplos. URI de Atlas, con base omitida o la del perfil. | Obligatoria al conectar. Base omitida o la del perfil. |
| `PUBLIC_BASE_URL` | Obligatoria con los ejemplos. URL del frontend. En `prod` debe usar HTTPS. | En `dev`, `http://localhost:4200` por defecto. Las pruebas usan la URL local del fixture. |
| `APP_CORS_ALLOWED_ORIGIN` | Obligatoria con los ejemplos. Un origen sin ruta ni barra final. En `prod` debe usar HTTPS. | En `dev`, `http://localhost:4200` por defecto. |
| `MAIL_FROM` | Obligatoria en `prod`. Remitente verificado en Mailjet. | Opcional en `dev`. En `test` se usa transporte simulado. |
| `MAILJET_API_KEY` | Obligatoria en `prod`. Usuario SMTP. | Opcional en `dev`. |
| `MAILJET_SECRET_KEY` | Obligatoria en `prod`. Contraseña SMTP. | Opcional en `dev`. |
| `GTOG_TELEGRAM_ENABLED` | Opcional. Usa `true` para activar las alertas del bot privado con el ejemplo de producción. | Desactivado por defecto. El perfil `test` impide usar el transporte real. |
| `GTOG_TELEGRAM_BOT_TOKEN` | Secreto requerido al activar las alertas. | Ausente por defecto. |
| `GTOG_TELEGRAM_CHAT_ID` | Identificador numérico del chat privado, requerido al activar las alertas. | Ausente por defecto. |
| `JAVA_TOOL_OPTIONS` | Opcional. Valor inicial recomendado `-XX:MaxRAMPercentage=65.0` con límite de 3 GiB. | Normalmente sin definir. |
| `TZ` | `UTC` en la imagen. | La ejecución local conserva el entorno del desarrollador. |
| `APP_INVITATIONS_AUTOMATIC_THREADS` | Opcional. Valor inicial `1`. | Valor común. |
| `APP_INVITATIONS_AUTOMATIC_QUEUECAPACITY` | Opcional. Valor inicial `50`. | Valor común. |
| `APP_INVITATIONS_AUTOMATIC_SHUTDOWNSECONDS` | Opcional. Valor inicial `30`. | Valor común. |

Los ejemplos mantienen las credenciales fuera del fichero montado y de los repositorios.
El servidor SMTP común es `in-v3.mailjet.com:587` con STARTTLS obligatorio. Los límites
de conexión, lectura y escritura son 5, 10 y 10 segundos. El nombre del remitente por
defecto es GTog. Puerto, límites, nivel de logs y tiempos de espera pueden ajustarse
desde infraestructura. En producción, el modo de apagado ordenado y los controles
de cookies, forwarded headers, springdoc, errores, Actuator y SMTP siguen protegidos
por el backend.

### Ejemplo de fichero externo para dev

```properties
spring.mongodb.database=gtog_dev
spring.mongodb.uri=${MONGODB_URI:}
app.public-base-url=${PUBLIC_BASE_URL:}
app.cors.allowed-origin=${APP_CORS_ALLOWED_ORIGIN:}
app.mail.from=${MAIL_FROM:}
spring.mail.username=${MAILJET_API_KEY:}
spring.mail.password=${MAILJET_SECRET_KEY:}

server.port=8080
logging.level.root=INFO
spring.lifecycle.timeout-per-shutdown-phase=30s
```

### Ejemplo de fichero externo para prod

```properties
spring.mongodb.database=gtog_prod
spring.mongodb.uri=${MONGODB_URI:}
app.public-base-url=${PUBLIC_BASE_URL:}
app.cors.allowed-origin=${APP_CORS_ALLOWED_ORIGIN:}
app.mail.from=${MAIL_FROM:}
spring.mail.username=${MAILJET_API_KEY:}
spring.mail.password=${MAILJET_SECRET_KEY:}
app.operational.telegram.enabled=${GTOG_TELEGRAM_ENABLED:false}
app.operational.telegram.token=${GTOG_TELEGRAM_BOT_TOKEN:}
app.operational.telegram.chat-id=${GTOG_TELEGRAM_CHAT_ID:}

server.port=8080
logging.level.root=INFO
spring.lifecycle.timeout-per-shutdown-phase=30s
```

Los controles de producción se aplican aunque el fichero no los enumere. Una
configuración externa que intente debilitarlos se rechaza al arrancar.

## Imagen y contrato para gtog_infra

El `Dockerfile` usa `eclipse-temurin:25.0.5_8-jdk-noble` para construir con el Maven Wrapper
versionado (Maven 3.9.16). Primero copia el POM y el Wrapper para reutilizar la capa de
dependencias. Después empaqueta un JAR Spring Boot a partir de `src/main`, sin ejecutar
pruebas ni usar credenciales. El [pipeline manual](pipeline-backend.md) ejecuta las pruebas,
comprueba la imagen y la analiza antes de publicarla. El contexto permite solo el POM, el Wrapper, fuentes Java y los recursos de
ejecución enumerados en `.dockerignore`.

La etapa de ejecución copia el JAR a `/app/gtog.jar` sobre
`eclipse-temurin:25.0.5_8-jre-noble`. Usa `10001:10001`, UTC y los certificados de
confianza de la imagen oficial. El proceso principal es Java con un `ENTRYPOINT` en
formato exec. Las etiquetas fijan edición y versión. El pipeline registra los digests
de las bases resueltas cuando Buildx suministra su procedencia. La fijación de las bases
por digest requiere revisión del manifiesto y aprobación expresa. Sus actualizaciones
requieren revisión de parches, reconstrucción y análisis de la imagen.

En la etapa runtime, una sola actualización de índices APT sirve para
actualizar los paquetes instalados `libc6`, `libc-bin`, `locales`, `login` y
`passwd`. La construcción registra sus versiones y exige un mínimo mediante
`dpkg --compare-versions`. Para los tres paquetes de glibc, el mínimo es
`2.39-0ubuntu8.13` por CVE-2026-136270. Para `login` y `passwd`, es
`1:4.13+dfsg1-4ubuntu3.4` por CVE-2026-150246. Se admiten revisiones posteriores.
Los índices APT se retiran de la capa. La versión concreta depende de los
repositorios de Ubuntu disponibles durante la construcción. La imagen
publicada se identifica por su digest. [Aviso de seguridad de Ubuntu](https://ubuntu.com/security/notices/USN-9867-1).

En un entorno autorizado, una construcción diagnóstica local puede verificar el Dockerfile:

```sh
docker build --platform linux/amd64 -t gtog:local .
```

Para desplegar, `gtog_infra` consumirá exclusivamente el artefacto validado y
publicado en GHCR como `ghcr.io/alsoft27/gtog-backend@sha256:<digest>`. Se promoverá
esa misma referencia entre entornos una vez que el propietario confirme en GitHub
Packages que el paquete es privado y que el digest coincide con la publicación
verificada. La configuración, los secretos, los permisos de
descarga y los recursos del contenedor se aportarán desde infraestructura.

La primera referencia verificada para ese traspaso es
`ghcr.io/alsoft27/gtog-backend@sha256:07fce92843b1653eb099ec756ad597ce3a3ac03034607383514ece831e8901fb`,
correspondiente a la revisión `b8df7a493dc550cdd267e4a2346df47fd562199c`.
Tras la primera publicación de cada paquete, el propietario debe verificar
expresamente su visibilidad. El paquete del backend quedó inicialmente público
y se cambió a privado en **Package settings** sin volver a publicar. La
comprobación posterior del acceso web sin autenticación devolvió HTTP 404.
La promoción y la descarga en infraestructura se validarán en sus bloques.
[Evidencias del cierre del pipeline](pipeline-backend.md#cierre-del-bloque).

Construir una imagen por versión y arquitectura y promover ese mismo artefacto por su
digest publicado. La etiqueta local de estos dos ejemplos identifica la misma imagen
en un entorno autorizado.
Los ficheros `dev.env` y `prod.env` representan fuentes externas de las variables de
la tabla. Los ficheros `application.properties` corresponden a los ejemplos anteriores.

```sh
docker run --rm --platform linux/amd64 \
  --env SPRING_PROFILES_ACTIVE=dev \
  --env SPRING_CONFIG_ADDITIONAL_LOCATION=file:/etc/gtog/config/application.properties \
  --env-file /ruta/privada/dev.env \
  --mount type=bind,src=/ruta/config/dev/application.properties,dst=/etc/gtog/config/application.properties,readonly \
  gtog:local

docker run --rm --platform linux/amd64 \
  --env SPRING_PROFILES_ACTIVE=prod \
  --env SPRING_CONFIG_ADDITIONAL_LOCATION=file:/etc/gtog/config/application.properties \
  --env-file /ruta/privada/prod.env \
  --mount type=bind,src=/ruta/config/prod/application.properties,dst=/etc/gtog/config/application.properties,readonly \
  gtog:local
```

Una ejecución de la imagen sin perfil ni fichero debe fallar antes de iniciar el servidor.

Para el futuro Compose, conectar el backend a la red privada de Caddy sin publicar su
puerto al host. El puerto interno inicial es **8080**. Declarar el perfil del
despliegue y suministrar su configuración externamente. Para producción, reservar un
límite inicial de **3 GiB** y comenzar con
`JAVA_TOOL_OPTIONS=-XX:MaxRAMPercentage=65.0`. Mantener una sola instancia mientras la
coordinación, la revocación y el registro de sesiones dependan de memoria local.

### HTTPS y cookies

En producción, `JSESSIONID` usa `Secure`, `HttpOnly` y `SameSite=Lax`. `XSRF-TOKEN` usa
`Secure` y `SameSite=Lax`, y Angular conserva acceso desde JavaScript. La cookie pública
`gtog_join_…` conserva su nombre y ámbito `/api/invitations/join`, con `Secure`, `HttpOnly`
y `SameSite=Lax`. Angular inicializa CSRF mediante `GET /api/auth/me`. El recorrido
`GET /actuator/health` conserva su capacidad de emitir la cookie.

Prod usa `server.forward-headers-strategy=none`. Caddy termina TLS y el backend aplica
las políticas de cookies explícitamente. En 8.3.4 se deberá validar la red privada,
el filtrado y la procedencia de cabeceras reenviadas, así como los límites y la ruta de salud.
En 8.3.6 quedan las pruebas reales en navegador de cookies, CORS y CSRF, la política
`Referrer-Policy` y el saneado de registros y trazas con enlaces que contienen tokens.

### Disponibilidad y apagado

`GET /actuator/health` responde `200` con el campo raíz `status: "UP"` cuando responde
el `ping` a la base del perfil. Con Atlas indisponible devuelve `503` con
`status: "DOWN"` una vez falla la comprobación. Actuator puede incluir `groups`.
El cuerpo no detalla componentes ni credenciales. SMTP queda
fuera de la comprobación. Este endpoint informa de **disponibilidad funcional**. El
estado del proceso y su salida son las señales para supervisar el contenedor. Evitar
que el estado `unhealthy` por una caída temporal de Atlas dispare reinicios automáticos.
La creación de índices sigue siendo parte del arranque existente. Si Atlas no está disponible
en ese momento, el arranque puede fallar. En Compose queda pendiente validar una política
de reinicio que tampoco provoque un bucle ante esa condición.

Para 8.3.4, usar estos valores iniciales para la sonda de disponibilidad: periodo inicial
**60 s**, intervalo **30 s**, timeout **5 s**. La petición HTTP puede ejecutarla un
observador externo en la red privada. Los smoke tests de ambos perfiles comprobaron
que Bash y `/dev/tcp` pueden consultar el endpoint desde el contenedor. El runner
validó el cuerpo JSON. Queda por validar la sonda de Compose con Atlas disponible
e indisponible y con los índices de arranque.

Spring Boot admite **30 s por fase** de cierre ordenado. El ejecutor de invitaciones
dispone de **30 s** adicionales para drenar la cola durante la destrucción de beans.
Proponer **90 s** de espera para la parada del contenedor. GitHub Actions verificó el
cierre ordenado de Tomcat mediante `SIGTERM` en ambos perfiles. Queda por medir el
drenaje bajo carga y confirmar el plazo con Compose en el VPS. Una parada forzada puede descartar trabajos de la
cola en memoria. El ejecutor de correo de autenticación conserva su propio ciclo de cierre
y tampoco tiene una cola persistente. La recuperación de invitaciones omitidas sigue siendo
manual y sujeta a cuotas. [Métricas y recuperación](correos-transaccionales.md#programación-automática-de-invitaciones).

### Configuración dinámica de controles operativos

El motor de 8.3.5.2.1 consulta `operational_controls` en la base del perfil.
La primera consulta se programa al arrancar, sin demora inicial.
`app.operational.refresh-interval` controla la espera entre las siguientes
lecturas y su valor inicial es 30 s. Se puede ajustar desde el fichero externo.
En producción, las operaciones protegidas requieren documentos válidos en
Atlas antes de admitir trabajo. La salud y las consultas ordinarias permanecen
fuera de esa admisión. La preparación
de los 20 documentos versionados y el ajuste del rol de lectura corresponden
a 8.3.5.2.4. [Modelo y procedimiento en Atlas](controles-operativos.md#carga-y-cambios-desde-atlas-data-explorer).

### Alertas operativas por Telegram

Para habilitarlas en producción en 8.3.5.2.4, monta las propiedades del
ejemplo de producción e inyecta el token de `@GTogMonitorBot` y el identificador
numérico del chat privado autorizado desde el gestor de secretos. Activa
`GTOG_TELEGRAM_ENABLED=true` y reinicia para cargar la configuración del
transporte. Las políticas por operación conservan su refresco desde Atlas.
Un valor ausente o inválido con el transporte solicitado lo desactiva y
produce `OPERATIONAL_TELEGRAM_CONFIGURATION_INVALID`; el backend sigue
arrancando.

Autoriza DNS y salida HTTPS por TCP 443 hacia `api.telegram.org`. El cliente
HTTP del JDK usa `POST sendMessage` con formulario UTF-8, sin redirecciones,
con 3 s para conectar y 5 s para recibir la respuesta. Cierra el cuerpo
sin leerlo. La URL de la petición contiene el token del bot. Mantén
desactivadas las trazas HTTP del JDK y la captura de URLs y cuerpos en
instrumentación o proxies. La integración usa solo conexiones salientes.
[Telegram Bot API](https://core.telegram.org/bots/api#sendmessage).

Durante la validación autorizada, comprueba la recepción y recuperación de
un control de prueba en el chat privado y restaura la política anterior.
Las métricas y los códigos fijos de diagnóstico permiten detectar fallos sin
abrir endpoints adicionales. [Comportamiento de las alertas](controles-operativos.md#alertas-operativas-por-telegram).

## Validaciones en entorno autorizado

GitHub Actions verificó la construcción y ejecución para `linux/amd64` con ambos
perfiles, inspeccionó la imagen y sus capas, completó el análisis de Trivy y
verificó el digest en GHCR. Quedan pendientes la promoción y descarga por digest
desde infraestructura, los límites de memoria, los certificados y la conectividad
con los servicios reales, y la validación de salud, apagado y HTTPS detrás de
Caddy en el VPS. [Evidencias del cierre del pipeline](pipeline-backend.md#cierre-del-bloque).
