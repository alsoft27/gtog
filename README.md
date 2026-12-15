# gtog

Backend de **gtog**, una aplicación de organización de eventos. El anfitrión crea un evento, invita por correo,
WhatsApp, y cada invitado responde desde un enlace único, sin crear cuenta. También se pueden
publicar consultas para votar fechas candidatas.

Este repositorio es solo el backend. La especificación funcional completa vive en
[`docs/definicion-funcional.md`](docs/definicion-funcional.md).

---

## Stack

| | |
|---|---|
| Java | 25 |
| Spring Boot | 4.1.x (Spring Framework 7) |
| Arquitectura | Hexagonal (puertos y adaptadores) |
| Base de datos | MongoDB Atlas |
| Documentación de API | springdoc-openapi / Swagger UI |
| Tests | JUnit Jupiter 6 (transitivo de Spring Boot 4) |

---

## Requisitos

- JDK 25.
- Una base de datos en **MongoDB Atlas** (no hace falta Mongo local ni Docker).
- Maven con su configuración por defecto.

---

## Puesta en marcha

1. Exporta la cadena de conexión de Atlas como variable de entorno. **Nunca la guardes en un archivo
   versionado.**

   ```bash
   export MONGODB_URI="mongodb+srv://usuario:contraseña@cluster.mongodb.net/?retryWrites=true&w=majority"
   ```

   La URI puede omitir la base o incluir la del perfil. `dev` usa `gtog_dev`, `test` usa `gtog_test`
   y `prod` usa `gtog_prod`. La aplicación comprueba la selección antes de inicializar MongoDB.

2. Arranca la aplicación con el perfil predeterminado `dev`:

   ```bash
   mvn spring-boot:run
   ```

3. Compila y pasa toda la suite:

   ```bash
   mvn clean verify
   ```

El registro pide nombre y correo. Para iniciar sesión, el titular establece su contraseña desde
el enlace de activación. Los recorridos `rest-api.http`, `rest-api-join.http`, `rest-api-mail.http`
y `rest-api-whatsapp.http` usan anfitriones ya activados en `gtog_dev`. Define `hostEmail` y
`hostPassword` en el entorno privado de IntelliJ. El primer recorrido también requiere
`otherHostEmail` y `otherHostPassword`.

`rest-api-verify.http` comprueba la activación con un buzón controlado. Requiere SMTP configurado
y solo se ejecuta manualmente cuando el envío real está autorizado. El aviso de consulta tiene
su propio recorrido en `rest-api-poll-notice.http`.

El [inventario de correos transaccionales](docs/correos-transaccionales.md) incluye cómo generar las vistas
previas sin SMTP y validar manualmente verificación, recuperación, invitaciones y avisos.

Para probar fechas fijas desde Angular, envía `startDate` y los componentes opcionales que el anfitrión
haya indicado. Un lugar presencial requiere solo `placeName` y `address`. El contrato anterior
`startsAt`/`endsAt` sigue aceptado. Las respuestas públicas solo incluyen instantes UTC con hora real.

Para responder a un evento `FIXED_DATE`, envía `responseOptionIds` con una o varias opciones. Cada PUT
sustituye la selección entera. La invitación devuelve la lista en `myResponse` y el panel distingue
invitados respondidos de selecciones. Los contratos de `DATE_POLL` se conservan.

El anfitrión puede editar un evento publicado. Si cambia un horario de fecha fija con respuestas,
el API requiere confirmación para borrarlas. El invitado envía la versión de planificación vista
en su enlace. Los ejemplos y errores están en [casos-de-uso.md](docs/casos-de-uso.md#después-de-publicar).

El muro de texto se consulta desde el detalle del anfitrión o la invitación individual. Publicar
requiere una `Idempotency-Key` y es independiente de responder al evento. Consulta
[el modelo y contrato del muro](docs/modelo-comentario-evento.md) y el recorrido manual `rest-api-wall.http`.

El recorrido [rest-api-participations.http](rest-api-participations.http) comprueba Participo con una
cuenta de desarrollo activa y participaciones ya vinculadas. Define `participantEmail` y
`participantPassword` en el entorno privado de IntelliJ. El recorrido cubre ambos tipos de
respuesta, el calendario y el muro con sesión.

El [contrato OpenAPI versionado](docs/openapi.json) se puede importar en un cliente OpenAPI.
Usa `http://localhost:8080` como URL base en local. Si cambia el API, parte de `/v3/api-docs` y
contrasta la exportación con `SecurityConfig`, los DTOs y los tests. Springdoc omite el logout
y puede agrupar DTOs anidados homónimos. Conserva esos ajustes al actualizar el contrato.

Swagger UI y OpenAPI generado están desactivados por defecto. Para habilitarlos en IntelliJ,
abre **Run → Edit Configurations**, selecciona la configuración Spring Boot del backend y escribe
`local` en **Active profiles**. Si la configuración no ofrece ese campo, usa
`--spring.profiles.active=local` en **Program arguments**. Desde Maven:

```bash
mvn spring-boot:run -Dspring-boot.run.profiles=local
```

- Perfil `local` · OpenAPI en `http://localhost:8080/v3/api-docs` y Swagger UI en `http://localhost:8080/swagger-ui.html`.
- Cualquier perfil · Salud pública en `http://localhost:8080/actuator/health`, sin detalles de
  componentes. El indicador propio comprueba la conexión a la base configurada.

---

## Backend en producción

La misma imagen del backend se usa en los distintos entornos. Infraestructura selecciona
`dev` o `prod` explícitamente, monta el fichero de configuración en solo lectura e inyecta
las variables del entorno. Consulta el [contrato de despliegue del backend](docs/despliegue-backend.md)
para ver los dos ejemplos, la precedencia, las sondas y el apagado ordenado.

El [pipeline manual del backend](docs/pipeline-backend.md) usa un MongoDB efímero aislado,
ejecuta la misma suite Maven, construye una sola imagen `linux/amd64`, comprueba sus arranques
y la examina con Trivy antes de publicarla en GHCR. La primera publicación del
backend está verificada. Después de la primera publicación de cada paquete, el
propietario debe confirmar en GitHub Packages que su visibilidad es privada
antes de autorizar el despliegue por digest.

## Estructura del proyecto

Arquitectura hexagonal, un hexágono por contexto de negocio:

```
com.gtog
├── event/
│   ├── domain/            modelo y reglas de negocio, sin anotaciones de framework
│   │   ├── model/
│   │   └── port/
│   │       ├── in/        casos de uso
│   │       └── out/       puertos de salida (repositorio, ...)
│   ├── application/       implementación de los casos de uso
│   └── infrastructure/
│       ├── in/web/        controladores REST y DTOs
│       ├── in/scheduling/  aviso al anfitrión de una consulta
│       └── out/persistence/  documentos de Mongo y adaptadores
├── user/                  cuentas, autenticación y cuotas de correo
└── shared/                excepciones, configuración transversal (índices, salud, OpenAPI)
```

El dominio no depende de Spring ni de Mongo: los documentos de persistencia y los DTOs web son clases
distintas del modelo de dominio, traducidas por mappers.

---

## Documentación del proyecto

| Documento | Contenido |
|---|---|
| [`docs/definicion-funcional.md`](docs/definicion-funcional.md) | Contexto funcional, alcance y requisitos del MVP y visión posterior |
| [`docs/plan-iteracion-1.md`](docs/plan-iteracion-1.md) | Estado del plan: qué está cerrado, deuda técnica abierta, rebanadas pendientes |
| [`docs/openapi.json`](docs/openapi.json) | Contrato OpenAPI 3.1 versionado del API funcional. Incluye la seguridad y el logout de los filtros |
| [`docs/casos-de-uso.md`](docs/casos-de-uso.md) | Recorridos del API, ejemplos y contraste de métodos, seguridad y respuestas |
| [`docs/modelo-evento.md`](docs/modelo-evento.md) | Modelo de datos del evento: campos, reglas de negocio, excepciones, endpoints |
| [`docs/modelo-invitado.md`](docs/modelo-invitado.md) | Invitados, respuestas, consulta pública y envío de invitaciones |
| [`docs/modelo-comentario-evento.md`](docs/modelo-comentario-evento.md) | Muro, permisos, persistencia y contrato HTTP |
| [`docs/modelo-usuario.md`](docs/modelo-usuario.md) | Cuenta del anfitrión, autenticación y cuota de correo |
| [`AGENTS.md`](AGENTS.md) | Convenciones de arquitectura, código y flujo de trabajo del proyecto |
