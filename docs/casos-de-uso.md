# gtog — Casos de uso y métodos del API

Casos de uso principales y secuencia de llamadas del API. Es el puente entre
`definicion-funcional.md` (qué hace la aplicación) y los modelos (el contrato técnico de cada agregado). El
contrato HTTP versionado está en [OpenAPI](openapi.json). Los modelos detallan las reglas de negocio.

Revisión contra controladores, SecurityConfig, dominio y tests del repositorio. La matriz final recoge el
contrato observado para cada método y ruta. Los ejemplos son extractos con valores ficticios, no respuestas completas.

| # | Caso de uso | Actor | Sesión |
|---|---|---|---|
| UC-1 | Alta del anfitrión | Persona sin cuenta | No |
| UC-2 | Creación y convocatoria de un evento | Anfitrión verificado | Sí |
| UC-3 | Respuesta del invitado | Invitado con su enlace | No |
| UC-4 | Consulta del estado del evento | Anfitrión | Sí |
| UC-5 | Alta de invitado por enlace público | Persona con el enlace del evento | Según la cuenta |
| UC-6 | Muro de texto | Anfitrión o invitado | Según el acceso |
| UC-7 | Participo | Invitado vinculado a una cuenta activa | Sí |
| UC-8 | Eliminación definitiva del evento | Anfitrión propietario | Sí |

---

## Convenciones comunes

- **JSON** bajo `/api`, salvo las descargas de calendario, que devuelven `text/calendar`. Los errores usan
  `application/problem+json`. Las fechas del evento son hora local sin zona más `timeZone`; el servidor
  devuelve también los instantes UTC donde importa.
- **CSRF.** Toda escritura con sesión, incluidas las de Participo y las de invitación, y toda escritura de `/api/auth` lleva la cookie `XSRF-TOKEN`
  y su valor en la cabecera `X-XSRF-TOKEN`. La cookie se obtiene, por ejemplo, con `GET /api/auth/me`
  anónimo (401 con la cookie) o `GET /actuator/health`. Los GET de `/api/invitations/**` no la emiten:
  esas rutas no usan CSRF ni sesión; su credencial es el token de la ruta.
- **Sesión.** Cookie `JSESSIONID`, `HttpOnly`. Cambia de identificador al iniciar sesión.
- **Errores.** `application/problem+json` con `status`, `title`, `detail` e `instance`. En invitaciones,
  seguridad y advice MVC, detalle fijo e instancia constante, sin token ni ruta pedida; el saneamiento
  central de invitaciones cubre cualquier handler MVC que devuelva ProblemDetail. Solo los errores de
  dominio del anfitrión admiten detalle variable e instancia derivada de su ruta.
- **Caché.** Invitaciones públicas, lote y panel 200 fijan `no-store` exacto. El alta individual y el listado de invitados conservan la cabecera de Spring Security. El contrato OpenAPI identifica los demás casos de valor exacto.

| Código | Significado |
|---|---|
| 400 | JSON ilegible, o token de verificación o restablecimiento inválido, caducado o ya usado |
| 401 | Sin sesión, o credenciales incorrectas en el login |
| 403 | Falta o no coincide el token CSRF; o `code=EMAIL_NOT_VERIFIED` |
| 404 | Recurso inexistente o ajeno. También un token de invitación desconocido o de un evento en borrador |
| 405, 406, 415 | Método, `Accept` o `Content-Type` no admitidos |
| 409 | Conflicto de estado: no se puede hacer eso en el estado actual, o duplicado |
| 422 | Una regla de negocio rechaza el contenido |

---

## UC-1 · Alta del anfitrión

**Actor:** persona sin cuenta. **Resultado:** cuenta activada y sesión iniciada.

| Paso | Llamada | Resultado |
|---|---|---|
| 1 | `GET /api/auth/me` anónimo (primera carga) | 401 y cookie `XSRF-TOKEN` |
| 2 | `POST /api/auth/register` con `{name,email}` | 202 sin cuerpo ni sesión. El correo se tramita en segundo plano |
| 3 | Abrir `<base>/verify-email#token=…` | Formulario para establecer la contraseña |
| 4 | `POST /api/auth/verify-email/preview` con `{token}` | 200 con `{name,email}`. El token sigue disponible. El correo se muestra sin edición. |
| 5 | `POST /api/auth/verify-email` con `{token,name,newPassword,timeZone}` | 200 sin cuerpo. Cuenta activada, sin sesión. |
| 5 | `POST /api/auth/login` con `{email,password}` | 200 con el usuario y cookie de sesión |
| 6 | `GET /api/auth/me` | 200 con `emailVerified=true` |

Las operaciones POST requieren CSRF. Una cuenta pendiente recibe 401 en login igual que las
credenciales incorrectas. El registro repetido y el reenvío responden uniformemente.
Para reenviar, usa `POST /api/auth/resend-verification` con `{email}`, sin sesión, y espera 204
sin cuerpo. Se aplica una cuota de una emisión cada cinco minutos, con cinco por ventana de 24 horas.

La verificación responde 400 para un token inválido, caducado o usado. Un nombre, contraseña o zona
inválida responde 422 y permite corregir los datos con el mismo token. La contraseña debe tener
al menos 8 unidades de longitud (UTF-16) y ocupar como máximo 72 bytes UTF-8.

### Recuperar la contraseña

| Paso | Llamada | Resultado |
|---|---|---|
| 1 | `POST /api/auth/forgot-password` con `{email}` | 202 uniforme. Solo las cuentas verificadas dentro de cuota reciben correo |
| 2 | Abrir `<base>/reset-password#token=…` | Formulario de nueva contraseña |
| 3 | `POST /api/auth/reset-password` con `{token,newPassword}` | 200 sin cuerpo. Contraseña fuera de límites → 422 conservando el token. Token inválido → 400 |

Las sesiones anteriores quedan revocadas al cambiar la contraseña, aunque falle la limpieza de
tokens. Para continuar, el anfitrión inicia sesión con la contraseña nueva.

### Ejemplo UC-1

```http
POST /api/auth/register
Content-Type: application/json

{"name":"Ana Díaz","email":"ana.host@example.com"}
```

```http
HTTP/1.1 202 Accepted
Cache-Control: no-store
```

Con el token leído del enlace y el par de cookie y cabecera CSRF:

```http
POST /api/auth/verify-email
Content-Type: application/json

{"token":"<token del fragmento>","name":"Nombre definitivo","newPassword":"contraseña de ejemplo","timeZone":"Europe/Madrid"}
```

---

## UC-2 · Creación y convocatoria de un evento

**Actor:** anfitrión con sesión y correo verificado. **Resultado:** evento publicado e invitaciones enviadas.

### Flujo principal

| Paso | Llamada | Resultado |
|---|---|---|
| 1 | `POST /api/events` | 201, `Location: /api/events/{id}`, evento en `DRAFT` |
| 2 | Opcional, en `DRAFT`: `PUT /api/events/{id}`, `…/response-options`, `…/venue`, `…/online-access`, `…/response-deadline` | 200 con el evento actualizado |
| 3 | Alta individual: `POST /api/events/{id}/guests` con `{name, email, phone}`; o una sola alta en lote: `POST /api/events/{id}/guests/batch` con `{guests:[{name,email,phone},…]}` | 201 con el invitado (individual) o la lista en el mismo orden (lote), reutilizando el mismo DTO e invitationPath. Location del invitado o de la colección, respectivamente |
| 4 | `POST /api/events/{id}/publish` | 200, evento en `PUBLISHED`; genera el enlace público si se pidió y programa el correo de invitados elegibles |
| 5 | Convocar: ver abajo | |

**Cuerpo de la creación con fecha definida:** título, descripción, `startDate` y `timeZone`. `startTime`, `endDate` y `endTime` son opcionales; `modality` (`IN_PERSON` u
`ONLINE`); `venue` si es presencial u `onlineAccess` si es en línea; y, opcionales, `responseOptions`,
`allowResponseChange`, `responseDeadline` y `publicInvitationEnabled` (false por defecto).
Este último expresa intención en DRAFT: el enlace nace al publicar. PUT del evento no lo modifica;
GET/PUT `/api/events/{id}/public-invitation` consultan/cambian el interruptor (ver UC-5).
`venue` admite solo `placeName` y `address`. Las coordenadas son opcionales y van juntas.
Para compatibilidad, `startsAt`/`endsAt` siguen aceptándose sin combinarse con los campos separados.
`HOURS_BEFORE` exige `startTime` o un `startsAt` completo para fecha fija.

```http
POST /api/events
Content-Type: application/json

{"title":"Encuentro","startDate":"2027-05-10","timeZone":"Europe/Madrid",
 "modality":"IN_PERSON","venue":{"placeName":"Centro cultural","address":"Calle Mayor 12"}}
```

Extracto del `201 Created`, con `Location: /api/events/event-demo`:

```json
{"id":"event-demo","eventType":"FIXED_DATE","status":"DRAFT","startDate":"2027-05-10",
 "startsAt":null,"endsAt":null,"timeZone":"Europe/Madrid",
 "venue":{"placeName":"Centro cultural","address":"Calle Mayor 12","latitude":null,"longitude":null,
          "placeId":null,"directions":null}}
```

En la invitación pública se omiten las horas e instantes ausentes. En fecha fija, el alta por enlace
y las respuestas usan el mismo cierre exclusivo. Una hora de fin lo fija al instante exacto.
Sin ella se usa el comienzo del día siguiente al fin o, si no hay fecha de fin, al inicio.
Un plazo anterior puede cerrar antes.

**Por defecto en fecha definida:** opciones "Asisto" (cuenta como asistencia) y "No asisto";
`allowResponseChange=true`.

### Evento con fecha por definir

La secuencia completa anterior corresponde a `FIXED_DATE`, que sigue siendo el tipo por defecto.
También se puede crear un `DATE_POLL` con sesión y CSRF, consultarlo y editar sus datos generales.
Desde el paso 4 se publica con la misma llamada y devuelve 200 sin generar fechas definitivas ni opciones
de asistencia. Si se pidió enlace público, nace al publicar. Los invitados votan por su enlace personal y, tras el plazo inclusivo, ese enlace muestra los votos de la ronda vigente (UC-3).

Fuente: `DatePollDraftIntegrationTest`. Petición abreviada (el bloque venue válido también es obligatorio):

```http
POST /api/events
Content-Type: application/json

{"title":"Cena","eventType":"DATE_POLL","timeZone":"Europe/Madrid","modality":"IN_PERSON",
 "venue":{"placeName":"Sala","address":"Calle Mayor","latitude":40.4,"longitude":-3.7,"placeId":"p"},
 "responseDeadline":"2027-05-09T18:00:00",
 "datePoll":{"candidateDates":[{"date":"2027-05-10","startTime":"20:00:00"},{"date":"2027-05-11"}]}}
```

```http
HTTP/1.1 201 Created
Location: /api/events/event-demo

{"id":"event-demo","eventType":"DATE_POLL","status":"DRAFT","startsAt":null,"endsAt":null,
 "responseOptions":[],"datePoll":{"pollRevision":0,"selectedCandidateDateId":null,"candidateDates":[
 {"id":"candidate-1","date":"2027-05-10","startTime":"20:00:00"},
 {"id":"candidate-2","date":"2027-05-11","startTime":null}]}}
```

Los ids los genera el dominio. Hay entre 2 y `app.events.max-candidate-dates` candidatas (10 por defecto),
sin fechas repetidas y sin hora de fin; el plazo es obligatorio. Las reglas rechazadas dan 422; un formato
ilegible de fecha/hora o tipo desconocido da 400. Las fechas definitivas o las opciones de asistencia en una
consulta también dan 422. No se crea nada al rechazar el alta. Autorización, CSRF y correo verificado se mantienen.

`GET /api/events/{id}` devuelve las candidatas con sus ids; el listado identifica el tipo y lleva
`startsAt=null`. Para editar datos generales, `PUT /api/events/{id}` incluye `eventType=DATE_POLL`,
omite inicio/fin y conserva un plazo. No cambia candidatas ni convierte el tipo; quitar el plazo da 422.
Las opciones de asistencia son propias de `FIXED_DATE`: reemplazarlas en una consulta da 409.

**Reemplazar candidatas (paso 3).** Fuente: `CandidateDatesIntegrationTest`. Con sesión y CSRF,
en DRAFT o PUBLISHED:

```http
PUT /api/events/event-demo/candidate-dates
Content-Type: application/json

{"pollRevision":0,"candidateDates":[
 {"id":"candidate-1","date":"2027-05-14","startTime":"20:00:00"},
 {"id":"candidate-2","date":"2027-05-11","startTime":null}]}
```

```http
HTTP/1.1 200 OK

{"id":"event-demo","eventType":"DATE_POLL","datePoll":{"pollRevision":1,
 "selectedCandidateDateId":null,"candidateDates":[
 {"id":"candidate-1","date":"2027-05-14","startTime":"20:00:00"},
 {"id":"candidate-2","date":"2027-05-11","startTime":null}]}}
```

Se envía la lista completa y la revisión leída, independiente de la versión del documento. Los ids existentes
se conservan; sin id se reutiliza una fecha/hora coincidente o se genera uno. Cambiar fecha/hora, añadir o
quitar avanza una ronda y borra la selección. Repetir no escribe; reordenar conserva ronda y selección.
Una edición obsoleta que cambia la configuración da 409; repetir el mismo cambio ya aplicado sigue
siendo idempotente, incluso con la revisión anterior. Una revisión futura da 409; ausente/negativa, 422.
Una revisión antigua que referencia una candidata eliminada también da 409; con revisión actual un id
desconocido da 422, igual que ids duplicados, fechas ausentes o una lista fuera de límites. Un tipo fijo o estado cerrado
da 409; otro anfitrión, 404. Cuerpo ilegible, 400, antes de propiedad y validación de negocio.

La revisión invalida lógicamente las disponibilidades anteriores. No se borra ningún invitado, token, apertura
o cuota ni se crea historial. Si el plazo venció, cambiar candidatas no lo amplía: el anfitrión fija otro plazo obligatorio,
también en consultas publicadas. Dos editores concurrentes no se pisan: uno recibe 409 y recarga antes de reintentar.

**Difusión de la consulta (paso 4).** Los endpoints de correo y WhatsApp son los mismos que en fecha fija:
exigen PUBLISHED y mantienen elegibilidad, cuotas, límites y confirmación de envío. Los mensajes indican
fecha por definir, cada candidata con hora solo si existe, zona y plazo, sin fin de relleno. Incluyen lugar
presencial o solo plataforma online, nunca la URL de sala. No se notifican cambios automáticamente.
El aviso de disponibilidad al anfitrión incluye «Ver resultados» y abre `/events/{id}/tracking`. Sin
sesión, Angular pide iniciar sesión y abre el listado. Al volver a abrir el enlace se llega al seguimiento.

La invitación individual y la vista previa `/api/invitations/join/{joinToken}` muestran el bloque público
de candidatas y revisión, sin contactos, anfitrión ni datos Mongo. Solo el enlace personal muestra nombres y votos de otros invitados después del plazo. La primera apertura
individual en PUBLISHED fija OPENED de forma atómica; las siguientes no escriben. Ejemplo abreviado:

```http
GET /api/invitations/guest-token-demo

HTTP/1.1 200 OK
Cache-Control: no-store

{"guest":{"name":"Ana"},"eventType":"DATE_POLL","status":"PUBLISHED","timeZone":"Europe/Madrid",
 "datePoll":{"pollRevision":0,"candidateDates":[{"id":"candidate-1","date":"2027-05-10","startTime":"20:00:00"},
 {"id":"candidate-2","date":"2027-05-11","startTime":null}]},"canRespond":true,"canChangeResponse":false}
```

No se incluyen instantes ni inicio/fin definitivos. En consultas se usa el PUT de disponibilidad; el PUT de asistencia
devuelve 409. El calendario devuelve 409 sin fecha definitiva, incluso en FINISHED. DRAFT/desconocido mantienen 404; CANCELLED/FINISHED mantienen GET 200 con su estado,
sin marcar OPENED ni mostrar sala. HOURS_BEFORE queda oculto sin un inicio definitivo; ALWAYS conserva
su regla y ON_CONFIRMATION no se activa por una respuesta de disponibilidad.

El alta por enlace conserva cookie, límites y contactos descartados. Usa el plazo inclusive como ventana,
sin un fin ficticio; tipo, revisión y selección leídos forman parte del filtro atómico. Si cambian antes de
escribir, POST devuelve 409 JOIN_CLOSED sin insertar. Una apertura concurrente sí permite continuar.

### Paso 3: contrato del lote y ejemplo UC-2

No se incluyen invitados dentro de POST /api/events. El lote es todo o nada: si falla una fila, no se
guarda ninguna; un rechazo tampoco cambia version. app.guests.max-batch=100 y app.guests.max-per-event=500,
configurables; el segundo límite también afecta al alta individual. Ambos permiten DRAFT/PUBLISHED y no
exigen emailVerified para gestionar un evento existente: la puerta de R12 solo está en crear el evento.

Orden comprobado: cuerpo ausente/ilegible → 400 del framework, antes del caso de uso; con JSON válido,
propiedad → 404; estado → 409; guests null, ausente, vacío o por encima del máximo → 422; validación completa
por elemento → 422; duplicados contra el evento y capacidad → 409. Un cuerpo ausente no equivale a una
lista null. No se difiere la lectura del JSON.

Los rechazos del lote usan ProblemDetail, detail fijo, instance constante y Cache-Control: no-store exacto.
errors contiene objetos `{index, code}`, con índice de base cero, nunca nombre, correo ni teléfono.
Los códigos son BLANK_NAME, NO_CONTACT, INVALID_EMAIL, INVALID_PHONE y DUPLICATE_IN_BATCH; un contacto
equivalente repetido marca ambos índices. Contra invitados existentes: DUPLICATE_IN_EVENT (409).
El tope devuelve code=CAPACITY_EXCEEDED a nivel de respuesta, sin errors por elemento. Un 422 de validación
precede al 409 por un duplicado contra el evento. Los 400 del framework usan la instancia /api/errors.

Fuente del ejemplo: `GuestBatchControllerIntegrationTest.createsThreeGuestsInOrderWithNormalizedContactsDistinctTokensAndExactHeaders`.
Con sesión y CSRF:

```http
POST /api/events/event-demo/guests/batch
Content-Type: application/json

{"guests":[{"name":"Ana","email":" ANA@EXAMPLE.COM ","phone":null}]}
```

```http
HTTP/1.1 201 Created
Location: /api/events/event-demo/guests
Cache-Control: no-store

[{"id":"guest-ana","name":"Ana","email":"ana@example.com","phoneE164":null,"invitationStatus":"NOT_SENT","deliveryChannel":null,"sentAt":null,"openedAt":null,"invitationPath":"/r/AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA"}]
```

Un correo inválido en la segunda fila produce, como extracto de error:

```json
{"status":422,"detail":"Guest batch rejected","instance":"/api/events/guests/batch","errors":[{"index":1,"code":"INVALID_EMAIL"}]}
```

El alta individual usa el mismo objeto sin la lista envolvente, conserva sus cabeceras anteriores y añade
solo el conflicto de capacidad aprobado. El lote sí fija no-store exacto porque lleva invitationPath.

### Convocar: canal por invitado

| Canal | Llamada | Resultado |
|---|---|---|
| Correo | `POST /api/events/{id}/invitations/send` `{guestIds?}` | 200 con un resultado por invitado (`SENT`, `FAILED` o `SKIPPED`, con su código o motivo) y `dailyLimit {limit, remaining, resetsAt}` |
| WhatsApp, generar | `POST /api/events/{id}/invitations/whatsapp-links` `{guestIds?}` | 200 con, por invitado, `READY` con `url` y `message`, o `SKIPPED` con su motivo. No escribe nada |
| WhatsApp, confirmar | `POST /api/events/{id}/invitations/whatsapp-sent` `{guestIds}` | 200 con `MARKED`, `ALREADY_SENT`, `ALREADY_OPENED`, `NO_PHONE` o `NOT_FOUND` por invitado |
| Cualquier otro medio | copiar el `invitationPath` del invitado | |

En WhatsApp el anfitrión abre la `url`, pulsa enviar él mismo desde su cuenta y solo después confirma.
Omitir `guestIds` aplica a todos solo en correo y generación de enlaces; confirmar WhatsApp exige cuerpo
con una lista explícita no vacía.

### Alternativos y errores

| Situación | Resultado |
|---|---|
| Sin sesión | 401 |
| Correo sin verificar al crear el evento | 403 con `code=EMAIL_NOT_VERIFIED`; no se exige en el alta de invitados |
| Fin anterior o incompatible con el inicio, zona inválida, título vacío | 422 |
| Modalidad incoherente con `venue` u `onlineAccess` en la creación | 422 |
| Plazo posterior al inicio del evento | 422 |
| Menos de 2 o más de 5 opciones, ninguna que cuente como asistencia, etiquetas vacías o repetidas | 422 |
| Editar `CANCELLED` o `FINISHED`, o cambiar la modalidad de un publicado | 409 |
| Reprogramar fecha fija con respuestas sin confirmar el borrado | 409, `RESPONSE_RESET_CONFIRMATION_REQUIRED`, `affectedResponses` |
| `PUT …/venue` en un evento en línea, o `…/online-access` en uno presencial | 409 |
| Publicar un evento ya publicado | 409 |
| Publicar sin ubicación o acceso, o con menos de 2 opciones | 422 |
| Alta individual repetida, o lote con contactos ya existentes en el evento | 409; el lote devuelve errors con DUPLICATE_IN_EVENT por índice |
| Contactos repetidos dentro del lote, incluso con otra grafía | 422 con DUPLICATE_IN_BATCH en ambos índices |
| guests vacío/null/ausente o más de 100 altas (máximo configurable) | 422; sin cuerpo o JSON ilegible, 400 |
| Más de 500 invitados por evento (máximo configurable) | 409 con code=CAPACITY_EXCEEDED; sin errores por elemento |
| Invitado sin correo ni teléfono, teléfono no normalizable | 422 |
| Evento ajeno o inexistente | 404 |
| Enviar o generar enlaces con el evento en `DRAFT`, `CANCELLED` o `FINISHED` | 409 |
| Envío o WhatsApp: lista de ids vacía, repetida o por encima del máximo | 422 |
| Id de invitado que no pertenece al evento | 404 |

### Después de publicar

| Qué | Llamada | Reglas |
|---|---|---|
| Editar evento | `PUT /api/events/{id}` | Título, descripción, ubicación o conexión. En fecha fija, también fecha, hora y zona. El inicio anterior puede haber pasado. Se conservan tipo y modalidad |
| Cambiar ubicación o conexión | `PUT …/venue` o `PUT …/online-access` | 200 con el evento. Conserva respuestas y, en consultas, también la ronda |
| Cambiar el plazo | `PUT …/response-deadline` | Fecha fija: DRAFT, o PUBLISHED antes del inicio, nunca posterior a él. Consulta: DRAFT/PUBLISHED con plazo obligatorio |
| Cambiar opciones | `PUT …/response-options` | Se pueden renombrar y añadir. No eliminar ni cambiar si cuenta como asistencia una opción con respuestas (409) |
| Cancelar | `POST …/cancel` `{reason?}` | Solo desde `PUBLISHED`; irreversible. Desde `DRAFT`, 409 |
| Editar invitados | `PUT …/guests/{guestId}` | 200; estado cerrado o contacto duplicado, 409; ausente, 404 |
| Eliminar invitados | `DELETE …/guests/{guestId}?confirmDeleteResponse=true` si ya respondió; sin parámetro equivale a false | 204 sin cuerpo; sin confirmar una respuesta observada, 409. Invitado ausente, 404. Primero se retira al invitado y después se borra su respuesta |

La forma exacta de la confirmación se comprueba en `GuestController.delete`: parámetro de consulta booleano
confirmDeleteResponse, falso por defecto, no un campo JSON. `ResponseOptionsAndCascadeIntegrationTest`
comprueba el 409 sin confirmar y la retirada antes de la limpieza con el parámetro true. Si una respuesta
llega entre la comprobación y la retirada, se elimina igualmente en cascada aunque no se hubiera confirmado.
Editar la misma ficha desde dos pestañas usa última escritura, manteniendo las condiciones de unicidad y cuotas.

#### Ejemplos de edición publicada

El anfitrión usa su cookie de sesión y la cabecera CSRF habituales. Para cambiar el lugar de un evento
presencial, puede usar la operación específica. Devuelve 200 con el evento actualizado y conserva
las respuestas.

```http
PUT /api/events/event-demo/venue
Content-Type: application/json
Cookie: JSESSIONID=sesion-ficticia; XSRF-TOKEN=csrf-ficticio
X-XSRF-TOKEN: csrf-ficticio

{"placeName":"Sala Norte","address":"Calle Mayor 10","directions":"Entrada por el patio"}
```

Para reprogramar el evento de fecha fija:

```http
PUT /api/events/event-demo
Content-Type: application/json
Cookie: JSESSIONID=sesion-ficticia; XSRF-TOKEN=csrf-ficticio
X-XSRF-TOKEN: csrf-ficticio

{
  "eventType":"FIXED_DATE","modality":"IN_PERSON","title":"Cena",
  "startDate":"2027-06-05","startTime":"20:00","timeZone":"Europe/Madrid",
  "responseDeadline":"2027-06-04T20:00:00"
}
```

Si hay respuestas, recibe:

```http
HTTP/1.1 409 Conflict
Content-Type: application/problem+json

{
  "type":"about:blank","title":"Conflict","status":409,
  "detail":"Changing the schedule removes existing responses; confirm to proceed",
  "instance":"/api/events/event-demo",
  "code":"RESPONSE_RESET_CONFIRMATION_REQUIRED","affectedResponses":2
}
```

Tras confirmar en la interfaz, el anfitrión reenvía los mismos datos con el booleano
`confirmResponseReset: true`:

```json
{
  "eventType":"FIXED_DATE","modality":"IN_PERSON","title":"Cena",
  "startDate":"2027-06-05","startTime":"20:00","timeZone":"Europe/Madrid",
  "responseDeadline":"2027-06-04T20:00:00","confirmResponseReset":true
}
```

El 200 devuelve `EventResponse` con las fechas nuevas. Si el invitado responde desde una pantalla
anterior, recibe 409 `STALE_SCHEDULE`. Tras ver el horario actualizado puede enviar, por ejemplo,
`{"responseOptionIds":["yes-id"],"scheduleVersion":1}` con la versión recibida en el nuevo GET.

### Reglas

- Un cambio exclusivo de título, descripción, ubicación, conexión u opciones conserva las respuestas.
- La reprogramación real de fecha fija borra todas las respuestas en la misma transacción. Si había
  respuestas, el anfitrión debe confirmar. Se incluyen las recibidas después de la advertencia.
  Los enlaces, invitados, opciones y registros de envío permanecen. La edición no envía avisos.
- Publicar y añadir invitados a un evento publicado programan correo automático después de la escritura confirmada.
  El `200` de publicación y el `201` de alta acreditan la operación, con independencia del resultado del correo.
  Un lote rechazado no registra invitados ni programa envíos. En una serie de peticiones individuales,
  solo las altas confirmadas pueden originarlos.
- El correo se envía desde GTog, con límite por invitado (3 envíos, 1 hora entre envíos) y por anfitrión
  (100 por ventana de 24 horas desde el primer envío). El máximo de 20 pertenece al endpoint manual.
  El trabajo automático comparte las cuotas y el corte por proveedor. El intervalo de 1 hora es
  inclusivo; cambiar realmente el correo reinicia la cuota del invitado. No hay reintentos automáticos.
- Un fallo SMTP compensa las reservas. Tres fallos de proveedor consecutivos cortan el lote; el rechazo
  claro de un destinatario interrumpe esa racha. Si SMTP acepta pero falla registrar SENT, se conservan
  reservas. El endpoint manual devuelve `SENT` con `recorded=false`; el panel puede conservar `NOT_SENT`.
  El panel no permite distinguir un correo automático pendiente, omitido o fallido. El anfitrión
  puede usar el envío manual respetando las cuotas y restricciones existentes.
- WhatsApp no usa reservas ni cuota diaria de gtog, pero tiene máximo configurable de 100 invitados por
  petición (generar o confirmar). La URL completa tiene un tope conservador de 2000 caracteres;
  sobrepasarlo produce `SKIPPED` con `MESSAGE_TOO_LONG` para ese invitado.
- Los mensajes nunca contienen la URL de la sala virtual.
- El correo incluye descripción y plazo cuando existen. Tiene una versión HTML con logo oficial y una
  alternativa de texto plano con el mismo destino. Ver [correos transaccionales](correos-transaccionales.md).

---

## UC-3 · Respuesta del invitado

Las vistas públicas ya admiten ambos tipos de evento. El recorrido de respuesta y calendario que sigue
corresponde a FIXED_DATE. En DATE_POLL, `PUT /api/invitations/{token}/availability` recibe
`{"pollRevision":0,"candidateDateIds":[]}` (lista vacía significa «ninguna») y devuelve 200
con la invitación y el bloque `myAvailability`. Ronda obsoleta, plazo vencido o cambio
no permitido devuelven 409. Candidatas inválidas devuelven 422. El PUT de asistencia y el
calendario devuelven 409 para la consulta. Tras vencer el plazo inclusivo, el GET del
enlace personal añade `pollResults`. Por ejemplo, un voto por una fecha, un voto
explícito por ninguna y un invitado pendiente se representan así:

```json
{"pollResults":{"pollRevision":1,"votes":[
  {"name":"Ana","answered":true,"candidateDateIds":["candidate-1"]},
  {"name":"Bea","answered":true,"candidateDateIds":[]},
  {"name":"Carla","answered":false,"candidateDateIds":[]}
]}}
```

Solo se muestran nombres y votos de invitados actuales en la ronda vigente. La vista
previa del enlace público omite el resultado.

**Actor:** invitado con su enlace. Para escribir, una cuenta activa debe iniciar sesión. Toda escritura con sesión exige CSRF.

### Flujo principal

| Paso | Llamada | Resultado |
|---|---|---|
| 1 | El invitado recibe `<base>/r/{token}` por correo, WhatsApp o copiado | La aplicación extrae el token |
| 2 | `GET /api/invitations/{token}` | 200 con la vista pública del evento. Solo en `PUBLISHED`, la primera visita pasa `NOT_SENT` o `SENT` a `OPENED`; no cambia un `OPENED` ni su fecha |
| 3 | `PUT /api/invitations/{token}/response` `{responseOptionIds, scheduleVersion?, email?}` | 200 con la vista actualizada, ya con `myResponse.responseOptionIds` |
| 4 | `GET /api/invitations/{token}/calendar` | 200, `text/calendar`, descarga `.ics` |
| 5 | Cambiar de opinión: el mismo `PUT` | 200 si el anfitrión lo permite y el plazo sigue abierto |

### Qué devuelve la vista pública

- El propio invitado figura solo por su nombre. En consultas, `pollResults` añade nombres y votos de la
  ronda vigente después del plazo. La vista nunca expone anfitrión, contactos, tokens ni qué opciones cuentan como asistencia.
- Título, estado, modalidad, fechas locales, zona horaria e instantes UTC, y el lugar si es presencial.
- Opciones de respuesta (id y etiqueta), `allowResponseChange` y el plazo.
- `canRespond`, calculado en el servidor, que dice si el formulario debe mostrarse; `canChangeResponse`, que
  dice si ya respondió y puede cambiarla; y `myResponse` si ya respondió.
- En un evento en línea, `onlineAccessInfo` (plataforma y regla de visibilidad) siempre; `onlineAccess` (URL,
  sala, contraseña, instrucciones) **solo** si el evento está publicado y se cumple la regla. Con "al
  confirmar", solo tras elegir una opción que cuenta como asistencia: responder "No asisto" no abre la sala.
- En un evento cancelado, `cancelledAt` y `cancellationReason`.

### Alternativos y errores

| Situación | Llamada | Resultado |
|---|---|---|
| Token inventado o evento en borrador | cualquiera | 404 idéntico en los dos casos |
| Evento cancelado o finalizado | GET | 200 con su estado, sin acceso en línea; `canRespond=false` |
| Evento cancelado o finalizado | PUT | 409 |
| Calendario de un evento cancelado | calendar | 409 |
| Plazo vencido o evento terminado | PUT | 409 |
| Ya respondió y el anfitrión no permite cambiar | PUT | 409 |
| Selección ausente, vacía, repetida o con alguna opción ajena o desaparecida | PUT | 422 |
| Campo antiguo `comment` con contenido | PUT | 422 `RESPONSE_COMMENT_REMOVED` |
| Correo opcional mal formado | PUT | 422 |
| JSON ilegible o ambos campos de selección presentes | PUT | 400 |

### Reglas

- **Plazo:** se acepta en el instante exacto y se rechaza después. El evento deja de aceptar respuestas en su
  fin exacto. Un plazo pasado cierra las respuestas.
- **Una respuesta por invitado.** El PUT sustituye todas las selecciones. Como transición, el campo
  singular `responseOptionId` aún se acepta en la entrada para una opción.
- Copia `scheduleVersion` desde el GET de fecha fija. En caso de 409 `STALE_SCHEDULE`, recarga la
  invitación y enseña el nuevo horario antes de que el invitado vuelva a enviar.
- El correo opcional se usa para la identidad del participante. Nunca se muestra al anfitrión ni se copia al contacto.
- `comment` ausente, nulo o en blanco se descarta. El contenido nuevo se publica explícitamente en
  el muro del evento (UC-6).
- El calendario de fecha fija no incluye contactos ni token y respeta el filtro de sala. `FINISHED` devuelve 200 sin
  enlace de sala; `CANCELLED`, 409. Hoy no hay transición automática ni endpoint que produzca FINISHED.
- `CANCELLED` y `FINISHED` no marcan OPENED, aunque el GET de la vista devuelva 200.
- Un dato corrupto al reconstruir el evento desde Mongo devuelve 500 con detalle fijo; no es un 422 del cliente.
- El token no aparece en cuerpos de error ni en los logs con la configuración normal probada. Activar
  `org.springframework.web` en DEBUG o `spring.mvc.log-resolved-exception` puede registrar la ruta con el
  token; no actives esos logs en entornos con credenciales reales.

### Ejemplo UC-3

Fuente: `GuestResponseControllerIntegrationTest` e `InvitationResponse`. Con evento PUBLISHED, opción
yes-id y drink-id del evento, cambios habilitados y versión inicial; sin sesión ni CSRF:

```http
PUT /api/invitations/AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA/response
Content-Type: application/json

{"responseOptionIds":["yes-id","drink-id"],"scheduleVersion":0,"email":"ana.respuesta@example.com"}
```

```http
HTTP/1.1 200 OK
Content-Type: application/json
Cache-Control: no-store

{
  "guest":{"name":"Ana"},
  "title":"Encuentro de vecinos",
  "description":"Comida en el centro cultural",
  "status":"PUBLISHED",
  "modality":"IN_PERSON",
  "startDate":"2027-06-05",
  "timeZone":"Europe/Madrid",
  "venue":{"placeName":"Centro cultural","address":"Calle Mayor 10","latitude":40.4,"longitude":-3.7,"placeId":"place-demo","directions":"Entrada principal"},
  "responseOptions":[{"id":"yes-id","label":"Asisto"},{"id":"drink-id","label":"Llevaré bebida"}],
  "allowResponseChange":true,
  "scheduleVersion":0,
  "myResponse":{
    "responseOptionIds":["yes-id","drink-id"],
    "answeredAt":"2027-06-01T10:00:00Z",
    "updatedAt":"2027-06-01T10:00:00Z"
  },
  "canChangeResponse":true,
  "canRespond":true,
  "eventType":"FIXED_DATE"
}
```

Para modificar el ejemplo y conservar solo una opción:

```http
PUT /api/invitations/AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA/response
Content-Type: application/json

{"responseOptionIds":["yes-id"],"scheduleVersion":0,"email":"ana.respuesta@example.com"}
```

El 200 conserva la misma vista y devuelve este bloque:

```json
{
  "responseOptionIds":["yes-id"],
  "answeredAt":"2027-06-01T10:00:00Z",
  "updatedAt":"2027-06-01T10:05:00Z"
}
```

Un `GET /api/invitations/AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA` después del PUT devuelve
la misma vista de invitación con el último `myResponse`.

El correo recibido queda privado. FINISHED sigue permitiendo descargar el calendario con
200 text/calendar, sin acceso en línea; CANCELLED da 409. Comprobado en
`InvitationCalendarControllerIntegrationTest.finishedStillDownloadsWithoutAnOnlineMeetingLink` y
`cancelledIs409WithProblemDetailConstantInstanceAndExactNoStore`.

---

## UC-4 · Consulta del estado del evento

**Actor:** anfitrión con sesión. **Resultado:** saber quién ha respondido y qué.

| Qué quiere ver | Llamada | Devuelve |
|---|---|---|
| Todos sus eventos | `GET /api/events` | Lista con `id`, `title`, `startsAt`, los componentes de fecha disponibles, `modality`, `status` y los contadores `totalGuests`, `answered`, `pending` y `attending`. Solo los propios |
| Un evento completo | `GET /api/events/{id}` | Configuración, opciones, ubicación o acceso en línea sin filtrar, y datos de cancelación |
| El panel del evento | `GET /api/events/{id}/dashboard` | Totales, una fila por invitado y desglose por opción en fecha fija o por candidata en consultas |
| Solo los invitados | `GET /api/events/{id}/guests` | Invitados con su contacto, canal, estado y `invitationPath` |

### El panel

- **`totals`:** `guests`, `answered`, `pending` y `attending`. En fecha fija, incluye `totalSelections`.
  Cada invitado cuenta una sola vez como asistente si alguna selección vigente cuenta como asistencia.
- **`byOption`:** por opción, `optionId`, `label`, `countsAsAttendance`, `count` y `percentage`,
  incluidas las que tienen cero. El denominador es `answered`, con resultado cero sin respuestas.
- **`guests`:** por invitado, `id`, `name`, contacto, `deliveryChannel`, `invitationStatus`, `answered`, la
  respuesta con `selectedOptions: [{optionId, label, known}]` y fechas, y `source` (HOST/PUBLIC_LINK).
- **`publicInvitation`:** enabled, joined, limit y open; los invitados por enlace cuentan igual en totals.

### Cómo leer los estados

| `invitationStatus` | Significa |
|---|---|
| `NOT_SENT` | No hay envío ni apertura registrados; un SMTP aceptado con `recorded=false` puede conservar este estado |
| `SENT` | Correo: aceptado por el proveedor, no entregado. WhatsApp: el anfitrión declara haberlo enviado |
| `OPENED` | El invitado abrió su enlace. Puede constar además un canal de envío |

`answered` es independiente: se deriva de que exista la respuesta. Un invitado puede estar `OPENED` sin
responder. Si falta la respuesta, `response` es nulo. Si desaparece una opción elegida, se conserva con
`known=false` y `label=null`, suma en `totalSelections` y queda fuera de las estadísticas por opción vigente.
En fecha fija se retiran `responseOptionId`, `response.label` y el indicador `optionKnown` de la fila.
En `DATE_POLL` se conserva `optionKnown: null`.

### Alternativos y errores

| Situación | Resultado |
|---|---|
| Sin sesión | 401 |
| Evento ajeno o inexistente | 404 |

### Reglas

- El panel nunca expone el correo que el invitado dejó al responder.
- Los contadores parten de los invitados del evento: una respuesta huérfana no cuenta.
- En `DATE_POLL`, el panel muestra `availability.pollRevision`, las personas por
  candidata en `byCandidate`, los pendientes en `pendingGuests` y quienes marcaron
  ninguna en `unavailableGuests`. Una persona puede aparecer en varias candidatas.
  El listado usa respondidos y pendientes de la misma revisión. `attending` vale cero.
- Para reenviar a quien no ha respondido, el anfitrión toma las filas con `answered=false` y las pasa como
  `guestIds` al envío de UC-2.
- `FINISHED` no ocurre nunca. Usa `canRespond` y `canJoin` para saber si la API admite respuestas o altas. Un cierre no convierte el evento en FINISHED.

### Ejemplo UC-4

Fuente: `EventDashboardControllerIntegrationTest.returnsAllTotalsOrderedOptionsAndOrderedGuestRows` y
`EventDashboardResponse`. Con sesión; un GET no requiere cabecera CSRF:

```http
GET /api/events/event-demo/dashboard
Cookie: JSESSIONID=sesion-ficticia
```

```http
HTTP/1.1 200 OK
Content-Type: application/json
Cache-Control: no-store

{
  "totals":{"guests":1,"answered":1,"pending":0,"attending":1,"totalSelections":2},
  "byOption":[
    {"optionId":"yes-id","label":"Asisto","countsAsAttendance":true,"count":1,"percentage":100},
    {"optionId":"drink-id","label":"Llevaré bebida","countsAsAttendance":false,"count":1,"percentage":100}
  ],
  "guests":[{
    "id":"guest-1",
    "name":"Ana",
    "email":"ana.contacto@example.com",
    "phoneE164":null,
    "deliveryChannel":null,
    "invitationStatus":"OPENED",
    "invitationPath":"/r/AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA",
    "source":"HOST",
    "answered":true,
    "response":{
      "selectedOptions":[
        {"optionId":"yes-id","label":"Asisto","known":true},
        {"optionId":"drink-id","label":"Llevaré bebida","known":true}
      ],
      "answeredAt":"2027-06-01T10:00:00Z",
      "updatedAt":"2027-06-01T10:00:00Z"
    }
  }],
  "publicInvitation":{"enabled":false,"joined":0,"limit":25,"open":false}
}
```

El correo de la fila pertenece a la ficha del invitado. El correo que dejó al responder queda privado.
El panel devuelve `Cache-Control: no-store` exacto en el 200.

---

## UC-5 · Alta de invitado por enlace público

**Actor:** persona con `/j/{joinToken}`, sin cuenta ni sesión. **Resultado:** invitado nuevo PUBLIC_LINK y
su enlace individual, sin aprobación del anfitrión. Es otra credencial: nunca se registra.

| Paso | Llamada | Resultado |
|---|---|---|
| 1, anfitrión | POST /api/events con publicInvitationEnabled=true, o PUT /api/events/{id}/public-invitation `{enabled:true}` | En DRAFT expresa intención, `{enabled:true,path:null}`; publicar genera el token |
| 2, anfitrión | GET /api/events/{id}/public-invitation | 200 `{enabled,path}`; path `/j/<token>` solo si existe; no-store exacto |
| 3, invitado | GET /api/invitations/join/{joinToken} | 200 con vista previa, canJoin y alreadyJoined; no escribe |
| 4, invitado | POST /api/invitations/join/{joinToken} con identidad opcional y respuesta | 201 con respuesta, enlace personal nuevo y cookie HttpOnly, o 200 con acuse al actualizar |
| 5, navegador propio | GET join con la cookie de alta | Recupera únicamente el enlace propio. Con una cuenta activa, debe iniciar sesión para editar |

El interruptor del anfitrión exige sesión, propiedad y CSRF en PUT. Revocar el enlace público conserva
las participaciones creadas. En la vista previa, `canJoin` indica si hay plaza y `acceptsResponses` si
la ventana admite respuestas. Un evento lleno puede admitir actualizaciones.

Para FIXED_DATE, se envía la selección completa y la versión de planificación vista en el GET:

```json
{"name":"Elena","response":{"scheduleVersion":0,"responseOptionIds":["yes-id"]}}
```

Para DATE_POLL, se envía la revisión y las candidatas seleccionadas. Una lista vacía significa ninguna:

```json
{"name":"Elena","email":"elena@example.com","response":{"pollRevision":2,"candidateDateIds":[]}}
```

La primera inscripción correcta devuelve 201, `Set-Cookie` y un enlace personal nuevo. Un 200 debido a
la coincidencia de correo de una cuenta pendiente, sin credencial propia, devuelve solo el acuse:

```json
{"response":{"pollRevision":2,"candidateDateIds":[]}}
```

El correo es opcional, solo se solicita una vez y nunca se copia como contacto del anfitrión. Si el
invitado ya tenía una participación sin correo, solo puede vincularla desde su enlace individual.
Con sesión se usa la identidad autenticada y se exige CSRF. Una cuenta activa sin su sesión devuelve
401 con `code=PARTICIPANT_AUTHENTICATION_REQUIRED`; después del login, puede repetirse la petición
con cookie de sesión y cabecera CSRF. El código 403 indica CSRF inválido o ausente. Un conflicto de
estado, de revisión, de identidad o de cupo devuelve 409; un cuerpo o selección inválidos devuelve
400 o 422. Los errores se sanean, y todas las respuestas llevan `Cache-Control: no-store`.

El POST y ambos PUT personales aceptan el correo opcional como identidad. El PUT devuelve la vista
del invitado cuando su credencial acredita la participación elegida. Si actualiza otra participación
pendiente por correo, solo devuelve el acuse. El recorrido local está en `rest-api-join.http`.

### Validación manual de 8.4.2 con gtog_app

1. Abrir dos perfiles de navegador. En fecha fija, inscribirse sin correo y comprobar que la misma
   cookie recupera el enlace propio. En una consulta, enviar varias candidatas y después ninguna.
2. Inscribirse con un buzón controlado. Tras recibir el enlace, consultar nombre y correo, editar el
   nombre, confirmar la contraseña y activar. Comprobar que solo un login posterior abre sesión.
3. Antes de activar, actualizar por correo desde el segundo perfil. Debe verse el acuse sin enlace
   ni acceso a datos privados. Tras activar, comprobar el 401 sin sesión, el 403 con sesión sin CSRF y
   el éxito al repetir la petición con la cuenta y la cabecera correctas.
4. En un evento con el cupo lleno, editar una respuesta existente. Desde el enlace personal de un
   invitado activo, comprobar lectura de respuesta y muro sin sesión, y publicar y borrar con sesión.
5. Tras disociar las cookies entre perfiles, confirmar que aportar correo no toma una participación
   anónima anterior. La vinculación posterior de esa participación requiere su enlace personal.

Las pruebas de integración cubren estos permisos y escrituras con transporte falso. El recorrido
de interfaz y el envío real de correo se reservan para la validación autorizada posterior.

## UC-6 · Muro de texto

El anfitrión entra desde el detalle y el invitado desde su enlace individual. Consultan comentarios
recientes con un cursor, publican texto y borran los propios. El anfitrión también puede moderar
las publicaciones de sus invitados. En borrador solo accede el anfitrión, el muro sigue activo
al finalizar y es de solo lectura al cancelar. No se exige haber respondido ni confirmado.

| Acción | Anfitrión con sesión | Invitado con token individual | Resultado |
|---|---|---|---|
| Consultar | `GET /api/events/{id}/comments` | `GET /api/invitations/{token}/comments` | 200, `items`, `nextCursor`, `canPost` |
| Publicar | `POST /api/events/{id}/comments` | `POST /api/invitations/{token}/comments` | `{text}` e `Idempotency-Key`. 201 al crear, 200 al repetir |
| Borrar | `DELETE /api/events/{id}/comments/{commentId}` | `DELETE /api/invitations/{token}/comments/{commentId}` | 204 |

Publicar y borrar con sesión exige CSRF. Una cuenta activa con enlace individual mantiene la lectura, y sus escrituras requieren su propia sesión. Las respuestas de invitación mantienen `no-store`.
Un visitante de `/j/:joinToken` usa el muro desde la invitación individual tras el alta. El texto se
muestra a los participantes como texto plano. El límite es una publicación por intervalo fijo de
diez segundos por autor y evento, con 429 y `Retry-After` al superarlo. Los ejemplos completos, los
permisos y los errores de las seis operaciones están en el [modelo del muro](modelo-comentario-evento.md#contrato-http).

## UC-7 · Participo con sesión

| Método | Ruta | Resultado |
|---|---|---|
| GET | `/api/participations` | `200` con participaciones y respuestas propias vigentes o `[]`. |
| GET | `/api/participations/{eventId}` | `200` con `{eventId, hostName, invitation, canDownloadCalendar}`. |
| PUT | `/api/participations/{eventId}/response` | `200` con la vista actualizada. |
| GET | `/api/participations/{eventId}/calendar` | `200` con `event.ics` o `409` en cancelados y consultas. |
| GET / POST | `/api/participations/{eventId}/comments` | Página del muro, `201` al publicar o `200` al repetir la misma clave. |
| DELETE | `/api/participations/{eventId}/comments/{commentId}` | `204` para un comentario propio. |

Todas requieren sesión y devuelven `Cache-Control: no-store`. Las escrituras requieren
`X-XSRF-TOKEN` con el valor de la cookie `XSRF-TOKEN`. El mismo `404` indica evento inexistente,
ajeno, borrador o participación eliminada. Los errores usan ProblemDetail. La escritura sin
sesión con CSRF válido da `401`; CSRF ausente o inválido da `403`. Los estados, la ventana o las
revisiones incompatibles dan `409`; una selección inválida da `422`.

Ejemplos de entrada del PUT:

```json
{"scheduleVersion":2,"responseOptionIds":["yes-id","dinner-id"]}
```

```json
{"pollRevision":3,"candidateDateIds":[]}
```

Usar `canRespond` para decidir si ofrecer el formulario y `canChangeResponse` para editar una respuesta
vigente. Con `STALE_SCHEDULE` o `STALE_POLL_REVISION`, volver a consultar el detalle antes de elegir de nuevo.
La lista muestra `PENDING` cuando falta una respuesta vigente. En `DATE_POLL`, una lista explícitamente
vacía en la revisión actual sigue siendo `ANSWERED`. El detalle incluye los votos de la ronda según la
misma visibilidad que el enlace individual. El GET no registra apertura.

### Validación manual de 8.4.3 en 8.4.6

1. Activar e iniciar sesión con una cuenta que participó antes de activarse. Verificar que esas participaciones
   aparecen en Participo, que el invitado puede abrirlas sin enlace y que el panel del anfitrión no registra apertura.
2. Cambiar una respuesta de fecha fija y, en una consulta, enviar varias candidatas y después ninguna. Reprogramar y
   comprobar el estado pendiente y el rechazo de una versión obsoleta. Comparar los votos entre enlace y detalle
   autenticado después del plazo. Comprobar el calendario y las credenciales filtradas en ambos accesos.
3. En dos perfiles de navegador, verificar la autoría histórica, el borrado propio y el límite compartido del muro.
   Dar de baja al invitado y confirmar que las peticiones posteriores reciben 404. Comprobar sesión y CSRF
   con la topología real cuando corresponda al bloque 8.3.

[Recorrido HTTP de Participo](../rest-api-participations.http). La validación integral incluye también los
[recorridos de alta y activación](#validación-manual-de-842-con-gtog_app).


## UC-8 · Eliminación definitiva de un evento

El anfitrión puede eliminar su propio evento en cualquier estado. El cliente enviará la petición
tras la confirmación de interfaz de 8.4.8. No se envía cuerpo.

```http
DELETE /api/events/{id}
Cookie: JSESSIONID=<sesión>; XSRF-TOKEN=<csrf>
X-XSRF-TOKEN: <csrf>
```

Con `204`, retirar el evento de Organizo y refrescar las vistas que dependan de él. El evento deja
de aparecer en Participo. Un `404` cubre evento ajeno, inexistente o previamente eliminado. El filtro
evalúa CSRF antes de la autenticación, por lo que un encabezado ausente o inválido puede producir
`403` antes de `401`. Tras agotarse los reintentos transitorios, `409` permite recargar y volver
a intentar. Ante un fallo técnico que deje el commit indeterminado, recargar antes de confirmar el
resultado en interfaz. Un correo previamente autorizado puede llegar con el enlace ya inválido.

El recorrido HTTP está en [rest-api-delete-event.http](../rest-api-delete-event.http).

## Resumen: método y caso de uso

| Método y ruta | UC |
|---|---|
| `POST /api/auth/register`, `verify-email`, `resend-verification`, `login`, `logout`, `forgot-password`, `reset-password` | 1 |
| `GET /api/auth/me` | 1 |
| `POST /api/events` | 2 |
| `PUT /api/events/{id}` y `…/response-options`, `…/venue`, `…/online-access`, `…/response-deadline` | 2 |
| `PUT /api/events/{id}/candidate-dates` | 2 (consulta de fechas) |
| `POST /api/events/{id}/publish` y `…/cancel` | 2 |
| `POST /api/events/{id}/guests` | 2 |
| `PUT /api/events/{id}/guests/{guestId}`, `DELETE /api/events/{id}/guests/{guestId}` | 2 |
| `GET /api/events/{id}/guests` | 4 |
| `POST /api/events/{id}/guests/batch` | 2 |
| `POST /api/events/{id}/invitations/send`, `whatsapp-links`, `whatsapp-sent` | 2 |
| `GET /api/invitations/{token}`, `PUT …/response`, `PUT …/availability`, `GET …/calendar` | 3 |
| `GET /api/events`, `GET /api/events/{id}`, `GET /api/events/{id}/dashboard` | 4 |
| `GET` y `PUT /api/events/{id}/public-invitation` | 5 (anfitrión) |
| `GET` y `POST /api/invitations/join/{joinToken}` | 5 (público) |
| `GET`, `POST /api/events/{id}/comments` y `DELETE …/comments/{commentId}` | 6 (anfitrión) |
| `GET`, `POST /api/invitations/{token}/comments` y `DELETE …/comments/{commentId}` | 6 (invitado) |
| `GET /api/participations` y `GET /api/participations/{eventId}` | 7 |
| `PUT /api/participations/{eventId}/response` y `GET …/calendar` | 7 |
| `GET`, `POST /api/participations/{eventId}/comments` y `DELETE …/comments/{commentId}` | 7 |
| `DELETE /api/events/{id}` | 8 |

Fuera de estos casos está `/actuator/health`. El perfil `local` habilita también `/v3/api-docs` y `/swagger-ui.html`.

---

## Verificación por método y ruta

Sesión indica si hace falta estar autenticado, no si el navegador puede enviar una cookie. CSRF significa
cookie más cabecera crudas. En las rutas públicas del invitado la credencial es el token, no una sesión.
Se indican los errores funcionales y de entrada. Además pueden aparecer 405/406/415 por método o
negociación no admitidos y 500 por fallos internos. Los errores del contenedor anteriores a Spring tienen
el límite conocido descrito en el plan. El 400 de un cuerpo ilegible se resuelve antes del caso de uso,
no se transforma en 404 porque el evento sea ajeno.

### UC-1: cuenta

Fuentes: AuthController, EmailVerificationController, PasswordRecoveryController, SecurityConfig,
GlobalExceptionHandler y los tests de autenticación, recuperación y sesión con servidor real.

| Método y ruta completos | Sesión | CSRF | Éxito | Errores |
|---|---|---|---|---|
| POST /api/auth/register | No | Sí | 202 sin cuerpo uniforme | 400, 403, 422 |
| POST /api/auth/login | No | Sí | 200 + AuthUserResponse + sesión | 400, 401 credenciales, 403 |
| POST /api/auth/verify-email/preview | No | Sí | 200 con `{name,email}` y token reutilizable | 400 token, 403 |
| POST /api/auth/verify-email | No | Sí | 200 sin cuerpo y sin sesión | 400 token, 403, 422 nombre, contraseña o zona |
| POST /api/auth/resend-verification | No | Sí | 204 sin cuerpo uniforme | 400, 403, 422 formato de correo |
| GET /api/auth/me | Sí | No | 200 + AuthUserResponse vigente | 401; el anónimo recibe XSRF-TOKEN |
| POST /api/auth/forgot-password | No | Sí | 202 sin cuerpo uniforme | 400 cuerpo, 403, 422 formato de correo |
| POST /api/auth/reset-password | No | Sí | 200 sin cuerpo | 400 token, 403, 422 contraseña; 500 si falla hash/escritura tras consumir |
| POST /api/auth/logout | No lo exige LogoutFilter; uso normal con sesión | Sí | 204 sin cuerpo | 403 CSRF |

Logout se procesa en el filtro de Spring Security antes de la autorización. El LogoutFilter 7.1.0 del
classpath invoca los handlers aunque Authentication sea null; SecurityConfig fija el éxito en 204 y no
hay un controlador de logout. La tabla no presupone un 401 para un cierre anónimo con CSRF válido.
Este detalle se verificó por lectura de la clase local y de la configuración, sin añadir ni ejecutar una
nueva prueba de logout anónimo.

### UC-2: evento, invitados y convocatoria

Fuentes: EventController, GuestController, GuestBatchController, InvitationSendingController,
WhatsAppInvitationController, casos de uso, dominio de Event y GlobalExceptionHandler. Los fallos SMTP
se informan como resultados FAILED/SKIPPED dentro del 200, no cambiando el estado HTTP.

| Método y ruta completos | Sesión | CSRF | Éxito | Errores |
|---|---|---|---|---|
| POST /api/events | Sí | Sí | 201 + Location + EventResponse DRAFT | 400, 401, 403 CSRF o EMAIL_NOT_VERIFIED, 422 |
| PUT /api/events/{id} | Sí | Sí | 200 + EventResponse | 400, 401, 403, 404, 409 estado/versión, 422 |
| PUT /api/events/{id}/response-options | Sí | Sí | 200 + EventResponse | 400, 401, 403, 404, 409 estado/opción usada/versión, 422 |
| PUT /api/events/{id}/venue | Sí | Sí | 200 + EventResponse | 400, 401, 403, 404, 409 estado/modalidad/versión, 422 |
| PUT /api/events/{id}/online-access | Sí | Sí | 200 + EventResponse | 400, 401, 403, 404, 409 estado/modalidad/versión, 422 |
| PUT /api/events/{id}/response-deadline | Sí | Sí | 200 + EventResponse | 400, 401, 403, 404, 409 estado/inicio/carrera, 422 plazo posterior al inicio |
| PUT /api/events/{id}/candidate-dates | Sí | Sí | 200 + EventResponse | 400, 401, 403, 404, 409 tipo/estado/revisión/versión, 422 revisión o candidatas inválidas |
| POST /api/events/{id}/publish | Sí | Sí | 200 + EventResponse PUBLISHED | 401, 403, 404, 409 estado/versión, 422 publicación incompleta |
| POST /api/events/{id}/cancel | Sí | Sí | 200 + EventResponse CANCELLED | 400 body opcional ilegible, 401, 403, 404, 409 estado/versión |
| POST /api/events/{id}/guests | Sí | Sí | 201 + Location individual + GuestInvitationResponse | 400, 401, 403 CSRF, 404, 409 duplicado/estado/capacidad, 422 |
| POST /api/events/{id}/guests/batch | Sí | Sí | 201 + Location de colección + lista GuestInvitationResponse, no-store exacto | 400 framework, 401, 403 CSRF, 404, 409 estado/duplicado/capacidad, 422 lista/elementos |
| PUT /api/events/{id}/guests/{guestId} | Sí | Sí | 200 + GuestResponse, sin enlace | 400, 401, 403, 404, 409 estado/duplicado, 422 |
| DELETE /api/events/{id}/guests/{guestId} | Sí | Sí | 204 sin cuerpo | 400 confirmDeleteResponse no booleano, 401, 403, 404, 409 estado/falta confirmación |
| POST /api/events/{id}/invitations/send | Sí | Sí | 200 + results y dailyLimit, no-store exacto | 400 body opcional ilegible, 401, 403, 404, 409 estado, 422 selección |
| POST /api/events/{id}/invitations/whatsapp-links | Sí | Sí | 200 + results READY/SKIPPED, no-store exacto | 400 body opcional ilegible, 401, 403, 404, 409 estado, 422 selección |
| POST /api/events/{id}/invitations/whatsapp-sent | Sí | Sí | 200 + results, no-store exacto | 400 body ausente/ilegible, 401, 403, 404 selección, 409 estado incluso a mitad del lote, 422 selección |

### UC-3: invitación pública

Fuentes: InvitationController, GetInvitationService, RecordGuestResponseService,
DownloadInvitationCalendarService, ResponseAcceptancePolicy y sus tests de integración.

| Método y ruta completos | Sesión | CSRF | Éxito | Errores |
|---|---|---|---|---|
| GET /api/invitations/{token} | No | No | 200 + InvitationResponse, también CANCELLED/FINISHED; pollResults en DATE_POLL tras el plazo, no-store exacto | 404 mismo detalle para DRAFT y token desconocido; 500 datos almacenados inválidos |
| PUT /api/invitations/{token}/response | Si la cuenta está activa | Con sesión | Fecha fija: 200 + InvitationResponse actualizada, no-store exacto | 400 cuerpo, 404, 409 tipo/estado/plazo/fin/cambio bloqueado, 422 opción/correo/campo antiguo comment, 500 datos almacenados inválidos |
| PUT /api/invitations/{token}/availability | Si la cuenta está activa | Con sesión | Consulta: 200 + InvitationResponse con myAvailability, no-store exacto | 400 cuerpo, 404, 409 tipo/estado/plazo/revisión/cambio bloqueado, 422 revisión o candidatas inválidas, 500 almacenamiento |
| GET /api/invitations/{token}/calendar | No | No | Fecha fija: 200 text/calendar, attachment, no-store exacto; también FINISHED | 404 DRAFT/token desconocido, 409 CANCELLED o DATE_POLL, 500 generación o datos almacenados inválidos |

### UC-4: consultas del anfitrión

Fuentes: EventController, EventDashboardController, GuestController y los tests de listado y panel.

| Método y ruta completos | Sesión | CSRF | Éxito | Errores |
|---|---|---|---|---|
| GET /api/events | Sí | No | 200 + lista EventSummaryResponse; puede estar vacía | 401 |
| GET /api/events/{id} | Sí | No | 200 + EventResponse | 401, 404 |
| GET /api/events/{id}/dashboard | Sí | No | 200 + EventDashboardResponse, no-store exacto | 401, 404 |
| GET /api/events/{id}/guests | Sí | No | 200 + lista GuestInvitationResponse | 401, 404 |

### UC-5: interruptor y alta pública

Fuentes: PublicInvitationController, PublicJoinController, PublicInvitationService,
PreviewPublicInvitationService, PublicInvitationRepositoryAdapter y sus tests con servidor real.

| Método y ruta completos | Sesión | CSRF | Éxito | Errores |
|---|---|---|---|---|
| GET /api/events/{id}/public-invitation | Sí | No | 200 `{enabled,path}`, todos los estados, no-store exacto | 401, 404 |
| PUT /api/events/{id}/public-invitation | Sí | Sí | 200 `{enabled,path}`, DRAFT/PUBLISHED, no-store exacto | 400, 401 con CSRF válido sin sesión, 403 CSRF, 404, 409 estado/carrera |
| GET /api/invitations/join/{joinToken} | No | No | 200 vista previa; CANCELLED/FINISHED con canJoin=false; no-store exacto | 404; 405, 406, 500 saneados |
| POST /api/invitations/join/{joinToken} | Si la cuenta está activa | Con sesión | 201 con respuesta, enlace y cookie, o 200 con acuse | 400, 401, 403, 404, 409, 422. Errores saneados. |

### UC-6: muro de texto

Fuentes: `EventWallController`, `EventWallService`, `EventCommentRepositoryAdapter` y
`EventWallIntegrationTest`. Las respuestas del muro llevan `Cache-Control: no-store`.

| Método y ruta completos | Sesión | CSRF | Éxito | Errores |
|---|---|---|---|---|
| GET /api/events/{id}/comments | Sí | No | 200 con página | 400, 401, 404 |
| POST /api/events/{id}/comments | Sí | Sí | 201 con comentario y Location, 200 al repetir | 400, 401, 403, 404, 409, 422, 429 |
| DELETE /api/events/{id}/comments/{commentId} | Sí | Sí | 204 | 401, 403, 404, 409 |
| GET /api/invitations/{token}/comments | No | No | 200 con página | 400, 404 |
| POST /api/invitations/{token}/comments | Si la cuenta está activa | Con sesión | 201 con comentario y Location relativa, 200 al repetir | 400, 404, 409, 422, 429 |
| DELETE /api/invitations/{token}/comments/{commentId} | Si la cuenta está activa | Con sesión | 204 | 404, 409 |
