# Backend en contenedor · 8.3.3.1

## Perfiles

| Perfil | Base de aplicación | Activación y alcance |
|---|---|---|
| `dev` | `gtog_dev` | Predeterminado al ejecutar el backend fuera del contenedor sin un perfil explícito. SMTP es opcional. |
| `local` | `gtog_dev` por sí solo | Habilita Swagger UI y OpenAPI generado. Funciona por sí solo y con `dev` o `test`. |
| `test` | `gtog_test` | Los tests de integración lo activan desde el código. Su configuración y el transporte de correo simulado solo están en el classpath de pruebas. |
| `prod` | `gtog_prod` | Predeterminado en la imagen. Compose deberá declararlo explícitamente. Solo expone el endpoint de salud de Actuator y deshabilita springdoc. |

Las combinaciones `dev,test`, `prod,dev`, `prod,test` y `prod,local` fallan antes de crear
el contexto. Para desarrollo, `mvn spring-boot:run` usa `dev`. Para Swagger, usa
`mvn spring-boot:run -Dspring-boot.run.profiles=local` o activa `local` en la configuración
de ejecución de IntelliJ. `mvn clean verify` utiliza `gtog_test` en las integraciones reales.

Spring Boot 4.1 determina la base de aplicación mediante `spring.mongodb.database` y usa
la URI para la conexión. La validación comprueba el valor efectivo de ambas propiedades
antes de inicializar clientes. Una URI puede omitir la base o indicar la del perfil.
`authSource` identifica la base de autenticación y puede ser distinta. El perfil no identifica
por sí solo el clúster o el usuario autorizado. En el aprovisionamiento de Atlas se deberán
asignar credenciales de producción con permisos limitados a `gtog_prod` y mantener las de
prueba separadas. Verificar soporte de transacciones y permisos de creación de índices.

## Variables de entorno

| Variable | Producción | Desarrollo y pruebas |
|---|---|---|
| `SPRING_PROFILES_ACTIVE` | `prod` en la imagen y explícito en Compose | `dev` por defecto. Los tests seleccionan `test`. |
| `MONGODB_URI` | Obligatoria. URI de Atlas, con base omitida o `gtog_prod`. | Obligatoria al conectar. Base omitida o la del perfil. |
| `PUBLIC_BASE_URL` | Obligatoria. URL HTTPS del frontend, usada para construir enlaces. | En `dev`, `http://localhost:4200` por defecto. Las pruebas usan la URL local del fixture. |
| `APP_CORS_ALLOWED_ORIGIN` | Obligatoria. Un origen HTTPS, sin ruta ni barra final. | En `dev`, `http://localhost:4200` por defecto. |
| `MAIL_FROM` | Obligatoria. Remitente verificado en Mailjet. | Opcional. En `test` se usa transporte simulado. |
| `MAILJET_API_KEY` | Obligatoria. Usuario SMTP. | Opcional para desarrollo. |
| `MAILJET_SECRET_KEY` | Obligatoria. Contraseña SMTP. | Opcional para desarrollo. |
| `JAVA_TOOL_OPTIONS` | Opcional. Valor inicial en Compose `-XX:MaxRAMPercentage=65.0`. | Normalmente sin definir. |
| `TZ` | `UTC` en la imagen. | La ejecución local conserva el entorno del desarrollador. |
| `APP_INVITATIONS_AUTOMATIC_THREADS` | Opcional. Valor inicial `1`. | Valor común. |
| `APP_INVITATIONS_AUTOMATIC_QUEUECAPACITY` | Opcional. Valor inicial `50`. | Valor común. |
| `APP_INVITATIONS_AUTOMATIC_SHUTDOWNSECONDS` | Opcional. Valor inicial `30`. | Valor común. |

Los ficheros de perfiles enlazan estas variables con las propiedades de Spring Boot.
El servidor SMTP común es `in-v3.mailjet.com:587` con STARTTLS obligatorio. Los límites de
conexión, lectura y escritura son 5, 10 y 10 segundos. El nombre del remitente por defecto es
GTog (`app.mail.from-name`). No se pasa configuración real al construir. Produce un fallo
de arranque cualquier dato obligatorio de producción ausente, y la validación identifica
la propiedad sin mostrar su valor.

## Imagen y contrato para gtog_infra

El `Dockerfile` usa `eclipse-temurin:25.0.5_8-jdk-noble` para construir con el Maven Wrapper
versionado (Maven 3.9.16). Primero copia el POM y el Wrapper para reutilizar la capa de
dependencias. Después empaqueta un JAR Spring Boot a partir de `src/main`, sin ejecutar
pruebas ni usar credenciales. La pipeline futura ejecutará las pruebas antes de publicar
la imagen. El contexto permite solo el POM, el Wrapper, fuentes Java y los recursos de
ejecución enumerados en `.dockerignore`.

La etapa de ejecución copia el JAR a `/app/gtog.jar` sobre
`eclipse-temurin:25.0.5_8-jre-noble`. Usa `10001:10001`, UTC y los certificados de
confianza de la imagen oficial. El proceso principal es Java con un `ENTRYPOINT` en
formato exec. Las etiquetas fijan edición y versión. Antes de publicar en CI/CD, verificar
los manifiestos y fijar los digests aprobados para la arquitectura publicada o para el
índice multiplataforma. Las actualizaciones de base requieren revisión de parches,
reconstrucción y análisis de la imagen.

En un entorno autorizado, la construcción prevista para el VPS es:

```sh
docker build --platform linux/amd64 -t gtog:local .
```

Ejemplo de comprobación del arranque seguro sin credenciales. La ejecución debe fallar
por configuración obligatoria ausente:

```sh
docker run --rm --platform linux/amd64 gtog:local
```

Para el futuro Compose, conectar el backend a la red privada de Caddy sin publicar su
puerto al host. El puerto interno es **8080**. Declarar el perfil `prod`, suministrar los
valores obligatorios externamente, reservar un límite de **3 GiB** y comenzar con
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

`GET /actuator/health` responde `200` con `{"status":"UP"}` cuando responde el `ping`
a la base del perfil. Con Atlas indisponible devuelve `503` y `{"status":"DOWN"}` una
vez falla la comprobación. El cuerpo no detalla componentes ni credenciales. SMTP queda
fuera de la comprobación. Este endpoint informa de **disponibilidad funcional**. El
estado del proceso y su salida son las señales para supervisar el contenedor. Evitar
que el estado `unhealthy` por una caída temporal de Atlas dispare reinicios automáticos.
La creación de índices sigue siendo parte del arranque existente. Si Atlas no está disponible
en ese momento, el arranque puede fallar. En Compose queda pendiente validar una política
de reinicio que tampoco provoque un bucle ante esa condición.

Para 8.3.4, usar estos valores iniciales para la sonda de disponibilidad: periodo inicial
**60 s**, intervalo **30 s**, timeout **5 s**. La petición HTTP puede ejecutarla un
observador externo en la red privada. Para una sonda dentro del contenedor, queda
pendiente comprobar si bastan Bash y `/dev/tcp` en la imagen oficial Ubuntu, leyendo
el código HTTP sin añadir herramientas a la imagen. Validar estos valores con Atlas
disponible e indisponible y con los índices de arranque.

Spring Boot admite **30 s por fase** de cierre ordenado. El ejecutor de invitaciones
dispone de **30 s** adicionales para drenar la cola durante la destrucción de beans.
Proponer **90 s** de espera para la parada del contenedor. Quedan por medir las fases y
la entrega de `SIGTERM` en contenedor. Una parada forzada puede descartar trabajos de la
cola en memoria. El ejecutor de correo de autenticación conserva su propio ciclo de cierre
y tampoco tiene una cola persistente. La recuperación de invitaciones omitidas sigue siendo
manual y sujeta a cuotas. [Métricas y recuperación](correos-transaccionales.md#programación-automática-de-invitaciones).

## Validaciones en entorno autorizado

Quedan pendientes la construcción y ejecución real para `linux/amd64`, la inspección
del contexto, manifiesto y capas, la búsqueda de vulnerabilidades sobre la imagen
construida y las comprobaciones en contenedor de usuario, certificados, arranque,
sonda, memoria y señales. La comprobación HTTPS por Caddy corresponde a los bloques
posteriores. Esta etapa prepara el backend y su contrato de despliegue.
