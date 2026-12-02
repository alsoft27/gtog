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

   La aplicación usa `gtog_dev` como base de datos en desarrollo y `gtog_test` en los tests de integración
   (misma URI, base distinta — ver `application.properties` / `application-test.properties`).

2. Arranca la aplicación:

   ```bash
   mvn spring-boot:run
   ```

3. Compila y pasa toda la suite:

   ```bash
   mvn clean verify
   ```

Desde R12, `POST /api/events` devuelve **403 con `code=EMAIL_NOT_VERIFIED`** si el correo del anfitrión no
está verificado. Los recorridos `rest-api.http`, `rest-api-join.http`, `rest-api-mail.http` y `rest-api-whatsapp.http`
registran anfitriones `@example.com`. Sin el bypass local, fallará su primer `POST /api/events`.

Para ejecutarlos en desarrollo local, añade **`APP_AUTH_AUTOVERIFYEMAIL=true`** a la configuración de
ejecución de la aplicación en el IDE. Equivale a `app.auth.auto-verify-email=true`: verifica la cuenta al
registrarla y no envía correo de verificación. Para la aplicación real y para los tests, deja la variable
sin definir; no la añadas a la configuración ni a la plantilla de JUnit del IDE.
Un error al escribir su nombre **no produce ningún aviso: simplemente no hace nada**, y el primer evento
seguirá rechazado con 403 y `EMAIL_NOT_VERIFIED`.

La aplicación se niega a arrancar con el bypass activo si `app.public-base-url` no apunta a `localhost` o
`127.0.0.1`. Para probar la verificación real, arranca sin esa variable y usa `rest-api-verify.http` con
`{{realRecipient}}` del entorno privado del cliente HTTP. Ese recorrido comprueba tras el login que
`/api/auth/me` sigue mostrando `emailVerified=false` antes de verificar. No se ejecuta automáticamente.
Para comprobar el aviso de una consulta por SMTP real, usa `rest-api-poll-notice.http` con una
cuenta anfitriona ya verificada.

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

El [contrato OpenAPI versionado](docs/openapi.json) se puede importar en un cliente OpenAPI.
Usa `http://localhost:8080` como URL base en local. Si cambia el API, parte de `/v3/api-docs` y
contrasta la exportación con `SecurityConfig`, los DTOs y los tests. Springdoc omite el logout
y puede agrupar DTOs anidados homónimos. Conserva esos ajustes al actualizar el contrato.

Con la aplicación arrancada:

- OpenAPI generado por la aplicación (JSON): `http://localhost:8080/v3/api-docs`
- Swagger UI: `http://localhost:8080/swagger-ui.html`
- Salud de la aplicación: `http://localhost:8080/actuator/health` (incluye un indicador propio que hace
  `ping` contra la base de datos real de la app, no contra el indicador genérico de Mongo)

---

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
