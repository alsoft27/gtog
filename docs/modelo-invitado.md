# Modelo de datos: Invitado

Estado a 23 de noviembre de 2026. Incluye alta por enlace público, lote todo o nada y edición/borrado sin versión esperada.
R11 incorpora generación asistida de enlaces WhatsApp, sin escrituras,
y confirmación idempotente del envío declarado por el anfitrión. Telegram está fuera de R11. Se mantienen gestión de invitados,
consulta pública, respuestas, panel, calendario, canRespond y envío SMTP de las rebanadas anteriores.

La preparación de R8 (commit 0) añade el plazo editable por el anfitrión mediante
`PUT /api/events/{id}/response-deadline`: DRAFT, o PUBLISHED estrictamente antes del inicio. null lo elimina;
la fecha es local a la zona del evento y puede estar en el pasado, pero no después del inicio. La escritura
parcial incrementa version sin exigir una versión esperada; una primera apertura concurrente no impide el
cambio ni se pierde. La consulta pública sigue reflejando `responseDeadline`. La aplicación del plazo a la
primera respuesta y a sus cambios está implementada desde el commit 1 de R8.

## Agregado y campos

`Guest` pertenece al hexágono `event`, en `com.gtog.event.domain.model`. No tiene vida independiente del evento:
comparte agregado y documento. No existe colección ni hexágono `guest` separado.

| Campo | Tipo | Regla |
|---|---|---|
| `id` | `String` | UUID generado al crear; estable al editar |
| `name` | `String` | Obligatorio, sin espacios exteriores |
| `email` | `String`, nullable | Normalizado a minúsculas con `Locale.ROOT`, sin espacios exteriores |
| `phoneE164` | `String`, nullable | Teléfono normalizado y validado antes de guardar |
| `token` | `String` | Credencial aleatoria del invitado, estable al editar |
| `invitationStatus` | `InvitationStatus` | Inicialmente `NOT_SENT`; enum: `NOT_SENT`, `SENT`, `OPENED` |
| `deliveryChannel` | `DeliveryChannel`, nullable | `EMAIL`, `WHATSAPP`, `TELEGRAM`, `LINK`; inicialmente nulo |
| `sentAt` | `Instant`, nullable | Instante UTC de envío; inicialmente nulo |
| `openedAt` | `Instant`, nullable | Instante UTC de apertura; inicialmente nulo |
| `emailSendCount` | `int` | Reservas de correo consumidas; ausente significa 0 |
| `lastEmailSentAt` | `Instant`, nullable | Instante de la última reserva; ausente significa null |
| `source` | `GuestSource` | HOST o PUBLIC_LINK; ausente = HOST, sin migración. Editar contactos no cambia el origen |
| `joinedAt` | `Instant`, nullable | Clock de alta, solo para PUBLIC_LINK |

**La respuesta no vive aquí. `ANSWERED` no es un valor del enum ni se almacena.** El panel de R9 lo deriva
desde los invitados vivos y sus documentos de respuesta. OPENED está implementado desde R7; R10 incorpora
reservas, escritura de SENT y envío SMTP. R11 genera enlaces WhatsApp sin cambiar ese estado y registra
la confirmación manual mediante escrituras parciales. Telegram queda aplazado.

`Guest.create(...)` valida y normaliza contactos, genera el id y aplica el estado inicial.
`editContact(...)` devuelve un invitado con los contactos sustituidos y conserva identidad, token y todo el
historial de envío, salvo emailSendCount/lastEmailSentAt, que se reinician si cambia el correo normalizado.
`reconstitute(...)` rehidrata sin generar nada ni repetir la validación.

El agregado `Event` expone `addGuest`, `updateGuest`, `removeGuest`, `getGuest` y una lista inmodificable mediante
`getGuests`. Solo permite mutaciones en `DRAFT` y `PUBLISHED`; se puede consultar en cualquier estado.

## Identidad de participación (8.4.1)

`Guest` conserva su id, token, origen y estado de invitación. El campo `email` sigue siendo el contacto
operativo de la invitación. Un vínculo opcional `GuestAccountLink` reúne `userId` y `identityEmail`, el
correo normalizado de la cuenta. Editar o descartar el contacto conserva el vínculo. Las coincidencias
con el contacto o con el correo histórico de `GuestResponse` no acreditan identidad.

`GuestIdentityPolicy` resuelve la identidad para una futura escritura a partir de una sesión validada,
un enlace personal del evento o el enlace público vigente. La sesión aporta la cuenta y su nombre. Sin
sesión, el correo permite encontrar la participación vinculada y prevalece sobre el enlace personal o la
cookie. Una cuenta activa exige su sesión incluso si se omite el correo y se presenta el enlace individual.
Conocer el correo de una cuenta pendiente permite seleccionar su participación desde otro dispositivo.
En un enlace individual duplicado, seleccionar la participación del correo conserva intacto el otro invitado.

Para vincular un invitado que aún carece de cuenta se exige su enlace individual. Una cookie válida
del mismo evento permite retomar la participación anónima cuando se mantiene sin correo. Añadir un correo
desde esa cookie solo puede seleccionar un vínculo preexistente o proponer un alta distinta mediante el
enlace público. Una sesión ajena tampoco puede reclamar un invitado vinculado. Para registrar una
participación propia en ese caso se exige acceso público válido y se aplican las restricciones de alta.

La resolución no escribe. `ParticipantAccountLookupPort` consulta id, correo, nombre y estado de
activación. `WriteParticipationUseCase` aplica la política al alta pública y a los PUT personales.
El correo conocido permite editar una respuesta pendiente si el evento admite cambios. El cliente recibe
solo un acuse cuando carece de credencial sobre la participación seleccionada. No obtiene token, cookie,
datos personales ni acceso al muro o a la reunión de ese invitado.


## Reglas y errores

| Regla | Excepción | HTTP |
|---|---|---|
| Nombre no nulo ni en blanco | `BlankGuestNameException` | 422 |
| Al menos correo o teléfono no vacío para HOST; opcionales para PUBLIC_LINK | `MissingGuestContactException` | 422 |
| Correo con el mismo criterio de formato que `User` | `InvalidGuestEmailException` | 422 |
| Teléfono internacional válido, normalizable y sin extensión | `InvalidGuestPhoneException` | 422 |
| Correo único dentro del evento | `DuplicateGuestEmailException` | 409 |
| Teléfono E.164 único dentro del evento | `DuplicateGuestPhoneException` | 409 |
| Token único dentro del evento y entre eventos | `DuplicateGuestTokenException` | 409 |
| No modificar invitados de un evento `FINISHED` o `CANCELLED` | `EventGuestsNotEditableException` | 409 |
| Invitado perteneciente al evento | `GuestNotFoundException` | 404 |
| Versión del evento aún vigente al escribir | `EventConcurrentModificationException` | 409 |
| Confirmación explícita si en el futuro hay respuesta | `GuestResponseDeletionConfirmationRequiredException` | 409 |

Si se proporcionan ambos contactos, ambos se validan. Los opcionales vacíos se tratan como ausentes. Al editar,
la búsqueda de duplicados excluye al propio invitado. El mismo correo o teléfono se admite en eventos distintos.
Las excepciones heredan de `EventDomainException`; `GlobalExceptionHandler` las traduce a `ProblemDetail`.

## Teléfonos: decisión aprobada

Dependencia: `com.googlecode.libphonenumber:libphonenumber:9.0.43`, encapsulada detrás de `PhoneNormalizerPort`.
`LibPhoneNumberNormalizerAdapter`, en infraestructura, usa el parseo, la validación y el formato E.164 de la
librería. El dominio no importa tipos de esa dependencia ni llama servicios externos.

El cliente envía `phone` con prefijo internacional explícito, construido con su selector de país. Se aceptan
espacios y separadores de presentación: `+34 612 345 678` se guarda como `+34612345678`. No se infiere el país
a partir del anfitrión o de una zona horaria. Los números sin `+` y prefijo internacional, inválidos o con
extensión se rechazan. El dominio comprueba además que el resultado del puerto tenga sintaxis E.164.

Referencia: [proyecto oficial libphonenumber](https://github.com/google/libphonenumber).

## Token y enlace del anfitrión

`GuestTokenGeneratorPort` está implementado por `SecureGuestTokenGeneratorAdapter`: 32 bytes de `SecureRandom`,
codificados con `Base64.getUrlEncoder().withoutPadding()`, producen 43 caracteres. No se usa `Random` ni se
deriva el token de ids, contactos u otros datos personales. El borrado del invitado elimina su credencial del evento;
no se añade en R6 un endpoint de rotación.

**RF-2.16:** el anfitrión necesita recuperar el enlace después de recargar la pantalla. Por eso el alta y el
listado devuelven `GuestInvitationResponse`, con `invitationPath: /r/{token}`. El panel privado
incluye el enlace en su propia fila de invitado. El frontend completa esa ruta
con su origen para copiar el enlace. El frontend usa esa ruta para su página y consulta `GET /api/invitations/{token}`, ya implementado en R7.

No se expone un campo `token` independiente. El `PUT` devuelve `GuestResponse` sin token ni enlace;
`EventResponse` y los listados de eventos tampoco incluyen esos datos. Los errores de colisión no repiten
el token en su mensaje. El DTO web `GuestResponse` es una vista de contactos, no una respuesta de asistencia.

## Persistencia y concurrencia

`GuestDocument` está embebido como `guests[]` en `EventDocument`, sin `@Document` propio. `GuestMapper` traduce
en ambos sentidos; los enums se guardan como cadenas. Los eventos anteriores sin `guests[]` se leen como lista
vacía. `EventMapper` conserva los invitados en las operaciones existentes sobre el evento completo.

`MongoIndexInitializer` crea de forma idempotente `guests.token` ascendente y único. MongoDB lo convierte en
multiclave al indexar el array. El filtro parcial `guests.token: { $type: "string" }` excluye los eventos sin
tokens, para permitir varios eventos vacíos o anteriores a R6. D-3 queda saldada.

**El índice no impide repetir un token dentro del mismo documento.** Dominio comprueba los tokens del lote
y la escritura añade una condición de ausencia de todos ellos. Las altas comprueban también la ausencia de
correos/teléfonos normalizados dentro de la propia condición atómica, sin comparar una versión esperada.

Ejemplo ilustrativo de escritura parcial, trasladado de AGENTS.md. El filtro real añade las condiciones
de identidad, propietario y estado que correspondan a la operación; el instante viene del Clock inyectado
y toda modificación incrementa version. Nunca reescribir el evento entero para actualizar un invitado:

```java
// correcto
mongoTemplate.updateFirst(
    query(where("guests.token").is(token)),
    new Update().set("guests.$.invitationStatus", OPENED)
                .set("guests.$.openedAt", clock.instant())
                .inc("version", 1),
    EventDocument.class);

// incorrecto: reescribe el documento entero y pierde escrituras concurrentes
EventDocument event = repository.findByGuestToken(token);
event.getGuests().stream()...setStatus(OPENED);
repository.save(event);
```

`EventGuestRepositoryPort` tiene tres operaciones, implementadas con `MongoTemplate`:

- `addGuest`: `$push` de un invitado.
- `updateGuest`: `$set` posicional de `name`, `email` y `phoneE164`; conserva token, estado y fechas.
- `removeGuest`: `$pull` por identidad del invitado.

Edición y borrado filtran por evento, propietario, estado permitido e identidad, sin comparar la versión
leída. Incrementan `version` en la misma escritura. Editar usa `guests.$[g]` con arrayFilters sobre `g._id`:
el campo id embebido se guarda como _id y Spring no traduce arrayFilters. El filtro niega la existencia de
OTRO invitado con el correo o teléfono nuevos normalizados. Dos ediciones de fichas distintas no se bloquean;
dos hacia el mismo contacto producen un éxito y un 409. Editar la misma ficha desde dos pestañas es de última
escritura. El reinicio de emailSendCount/lastEmailSentAt compara el correo actual en Mongo con el nuevo,
dentro del filtro `reset`, no con una lectura anterior: si no cambia, preserva las reservas concurrentes.
Se comprueba coincidencia y modificación; un fallo se reclasifica reconsultando, nunca se devuelve un éxito
falso. Invitado ausente da 404, estado cerrado o duplicado da 409.

La cascada sigue retirando primero el invitado y después su respuesta. Si una respuesta llega entre la
comprobación inicial y la retirada, también se borra, aunque el anfitrión no hubiera confirmado; la confirmación
solo puede exigirse para una respuesta ya observada. Si la retirada falla, no se ejecuta la limpieza.

Compatibilidad temporal: updateGuest/removeGuest conservan sus firmas con expectedVersion para mantener
los tests existentes (salvo las dos expectativas autorizadas), pero ese argumento no condiciona la escritura.
addGuest conserva también su firma con expectedVersion: delega en el mismo motor de addGuests con un elemento
y mantiene el conflicto genérico anterior de una carrera tardía. GuestService conserva su constructor de
cinco puertos por los tests existentes, sin añadir constructores alternativos. Son las únicas entradas de
compatibilidad; no duplican normalización ni escritura. No hay reintentos silenciosos ni save(event)
alternativo. Un save antiguo del documento completo sigue fallando con 409 por bloqueo optimista.

### Escritura del vínculo

`GuestDocument` guarda los campos opcionales `userId` e `identityEmail` en `events.guests[]`.
Un documento histórico sin ambos campos se lee como invitado sin vínculo. No se rellenan a partir
de contactos anteriores. El mapper conserva el vínculo en los guardados completos de eventos.

`EventGuestRepositoryPort.bindGuestAccount` recibe un vínculo previamente autorizado. La actualización
posicional requiere `PUBLISHED`, el token del invitado en el evento y ambos campos de vínculo vacíos.
En el mismo filtro comprueba que ningún invitado del array tenga ya ese usuario o ese correo de identidad.
Escribe ambos campos e incrementa `version` en la misma operación. Así, dos escritores que compitan por
el mismo invitado, usuario o correo tendrán como máximo un ganador, y un guardado con una versión anterior
del evento no podrá borrar el vínculo. Un reintento sin coincidencia devuelve `false` y permite releer
el estado sin repetir la escritura. La vinculación deja intactos respuestas, historial de envío y comentarios.

Se conservan los índices únicos existentes. El índice de correo de `users` protege la identidad de cuenta
y el de `responses(eventId, guestToken)` protege la respuesta vigente. La unicidad de la participación
dentro del evento la impone el filtro de la escritura, porque un índice multiclave no impide valores iguales
en varios elementos del mismo documento.

## Alta en lote

GuestBatch es Java sin Spring. Prepara el lote completo con la misma validación de Guest; recopila todos
los errores de nombre/contactos y marca todos los índices con contactos equivalentes. Solo después genera
invitados NOT_SENT con sus identidades y tokens. La preparación no escribe ni modifica el evento.
AddGuestsUseCase pertenece al dominio de event y AddGuestsService comprueba propiedad y estado antes de
validar la lista. No comprueba emailVerified: la puerta de R12 solo está al crear el evento.

app.guests.max-batch=100 limita la petición; app.guests.max-per-event=500 limita el evento y también el alta
individual. Esta última conserva DTO, Location y cabeceras; su única extensión es 409 con
code=CAPACITY_EXCEEDED al alcanzar el tope. No se añade no-store exacto a su respuesta existente.

Mongo ejecuta un único update con id, hostId, DRAFT/PUBLISHED, ausencia de correos, teléfonos y tokens y
$expr: size(ifNull(guests, [])) <= maxPerEvent - tamañoDelLote. Así dos lotes no consumen las mismas plazas.
$push/$each conserva el orden e incrementa version una sola vez. No hay bucle de escrituras ni save del
evento completo. Sin coincidencia se reconsulta para clasificar propietario, estado, duplicados o capacidad.
Un rechazo no altera el BSON ni version. No se añaden invitados dentro de POST /api/events.

### Contrato HTTP

POST /api/events/{id}/guests/batch, autenticado y con CSRF, recibe:

```json
{"guests":[{"name":"Ana","email":"ana@example.com","phone":null}]}
```

Se usa @RequestBody normal. Orden: cuerpo ausente o ilegible → 400 del framework; con JSON válido,
propiedad → 404; estado → 409; lista null, vacía o mayor que max-batch → 422; validación por elemento → 422;
duplicados contra el evento y capacidad → 409. Un cuerpo válido con guests ausente se trata como null y da
422. Un elemento null equivale a nombre y contactos ausentes: BLANK_NAME y NO_CONTACT en su índice.
No exige emailVerified, como el alta individual. Se permite en DRAFT y PUBLISHED; no en CANCELLED/FINISHED.

Se recopilan BLANK_NAME, NO_CONTACT, INVALID_EMAIL, INVALID_PHONE y DUPLICATE_IN_BATCH con index de base
cero. Un contacto normalizado repetido marca todos los índices implicados, no solo los posteriores. Si hay
cualquier error de elemento, no se comparan contactos contra el evento ni se escribe nada. Contra el evento,
se informa DUPLICATE_IN_EVENT por cada índice afectado; la capacidad superada devuelve code=CAPACITY_EXCEEDED
sin errors. Los errores de lote llevan detail fijo, instance constante /api/events/guests/batch y no-store
exacto, sin nombres ni contactos. Los 400 del framework conservan su instance constante /api/errors.

El éxito devuelve 201 con una lista raíz de GuestInvitationResponse, en el orden de la petición, Location
/api/events/{id}/guests y Cache-Control: no-store exacto. El DTO es el mismo del alta individual; cada invitado
tiene id y token propios, y el token solo aparece dentro de invitationPath. No se registra el cuerpo.

Tests con servidor real y cookies crudas verifican orden, normalización, credenciales, errores y privacidad,
prevalencia del 400 del framework, estados/propiedad/CSRF y los bordes 497+3 y 498+3. El alta individual conserva
sus códigos, DTO y cabeceras, salvo el nuevo conflicto de capacidad, y genera el mismo documento que un lote
de uno salvo identidad y token. Las futuras altas desde CSV o agenda usarán este contrato.

Referencias: [índices multiclave únicos](https://www.mongodb.com/docs/manual/core/indexes/index-types/index-multikey/),
[índices parciales](https://www.mongodb.com/docs/manual/core/index-partial/) y
[actualizaciones atómicas](https://www.mongodb.com/docs/manual/core/write-operations-atomicity/).

## WhatsApp asistido (R11)

Guest sigue embebido en events, sin campos nuevos ni estado de generación persistido.
`POST /api/events/{id}/invitations/whatsapp-links` requiere sesión, CSRF y propiedad en aplicación.
Solo PUBLISHED; los demás estados → 409. El enlace público de un DRAFT conserva su 404.
Sin cuerpo, guestIds ausente o null, selecciona todos en orden de alta. La lista explícita conserva su orden.
Antes de procesar se valida: vacío/repetidos/máximo → 422, invitado ajeno → 404. El máximo propio es
app.invitations.max-whatsapp-links-per-request=100; no se usa el límite del correo.

GenerateWhatsAppLinksService lee las respuestas del evento una sola vez y usa sus tokens para excluir
a quienes ya respondieron, sin utilizar el email de la respuesta. NO_PHONE precede a ALREADY_ANSWERED y
después INVALID_PHONE; la comprobación del E.164 almacenado usa el mismo patrón del dominio de Guest,
sin renormalizar ni lanzar excepción por datos antiguos inválidos. Un invitado saltado no aborta el lote.

200 con {results:[{guestId,status,reason?,url?,message?}]}, no-store exacto. READY lleva enlace y texto;
SKIPPED lleva NO_PHONE, ALREADY_ANSWERED, INVALID_PHONE o MESSAGE_TOO_LONG, sin url/message.
Los dígitos de wa.me son phoneE164 sin '+'. El texto se codifica en UTF-8 con %20, %0A y %2B para '+' literal;
la decodificación estándar reproduce exactamente message. El token solo se incorpora al enlace /r/{token}
del mensaje. No se registran estos datos; los resultados de dominio ocultan su contenido en toString.

InvitationMessageFormatter comparte con el correo fechas locales, zona, lugar y neutralización de controles,
sin modificar los tests del correo. El texto WhatsApp incluye saludo, anfitrión, título, inicio/fin y lugar
o plataforma; no incluye URL de la sala, contraseña, instrucciones ni los pies propios del correo.
Nombres del invitado/anfitrión, título y lugar compuesto se limpian y recortan a 100 grafemas totales con '...' mediante BreakIterator de Java 25;
no se parten familia ZWJ, banderas ni modificadores de piel. La URL final codificada admite hasta 2000
caracteres inclusive; por encima se salta. Es una cota conservadora, no un límite real verificado de WhatsApp.

Generar no escribe ningún documento ni modifica version, invitationStatus, canal, fechas o cuotas.
No usa el motor de reservas de correo. Los tests HTTP comparan documentos completos de events/responses/users
antes y después, incluidos datos previos de envío/apertura; un spy verifica una lectura de respuestas.
El frontend deberá abrir de uno en uno tras un gesto del usuario y ofrecer message para copia alternativa.

**Confirmación implementada (commit 2):** POST /api/events/{id}/invitations/whatsapp-sent requiere sesión,
CSRF, propiedad y PUBLISHED, con cuerpo obligatorio {guestIds:[...]}; no exige generar enlaces antes.
La lista es obligatoria, única, no vacía y con el mismo máximo configurable 100. Lista ausente/vacía/repetida
o máximo superado → 422; cuerpo ausente → 400; id ajeno → 404 antes de cualquier escritura.
Devuelve 200 {results:[{guestId,status}]} con no-store exacto.

GuestWhatsAppConfirmationAdapter intenta dos actualizaciones posicionales atómicas con $elemMatch, siempre
filtrando id del evento, hostId, PUBLISHED, id del invitado y phoneE164 con contenido no blanco:
- NOT_SENT: fija SENT, deliveryChannel WHATSAPP y sentAt obtenido del Clock inyectado; incrementa version.
- OPENED con sentAt nulo/ausente: completa WHATSAPP y sentAt, incrementa version y conserva OPENED/openedAt.

Ambas devuelven MARKED. Sin coincidencia, aplicación reconsulta: SENT → ALREADY_SENT, OPENED con fecha previa
→ ALREADY_OPENED, sin teléfono → NO_PHONE, retirado durante el lote → NOT_FOUND y continúa. Los resultados
de idempotencia no escriben, conservan canal/fecha del primer envío (también si fue EMAIL) y no incrementan version.
No se consultan respuestas ni se usan reservas/cuotas de correo al confirmar; no se envía ningún mensaje.
La primera apertura y la confirmación conservan OPENED, canal y fecha en ambos órdenes y en paralelo.
Una versión anterior guardada por el anfitrión falla con 409, sin sobrescribir la confirmación.
Si el evento deja de estar PUBLISHED a mitad del lote, se devuelve 409 aunque ya haya marcas: se acepta
porque confirmar es idempotente; no hay transacción ni rollback del lote.
D-WHATSAPP-TRUST: SENT es declarativo; el envío real pertenece a la cuenta del anfitrión y gtog no puede verificarlo.
rest-api-whatsapp.http es una prueba manual independiente: lee realPhone del entorno privado, genera,
imprime solo la URL en un paso y confirma después de que el usuario envíe desde WhatsApp. No se ejecuta automáticamente.
El frontend abrirá de uno en uno por gesto, confirmará cada envío y ofrecerá copiar message. MESSAGE_TOO_LONG
puede afectar a todo el evento con un título de emojis; debe sugerir acortarlo.
Telegram queda fuera de R11; su formato de enlace y la hipótesis del selector de chat están sin verificar.

## Envío automático de invitaciones (8.4.10)

Las altas del anfitrión usan `findAndModify` para devolver el estado del evento en la misma operación
atómica que añade a los invitados. El trabajo de un alta confirmada en `PUBLISHED` contiene solo sus
nuevos invitados elegibles. Si el alta se confirma en `DRAFT`, el incremento de versión impide
que una publicación con una lectura anterior omita a esos invitados. Si gana la publicación,
el alta observa `PUBLISHED` y programa a sus nuevos invitados. El lote sigue siendo todo o nada.

El trabajo lleva el evento, el anfitrión, los ids de los candidatos y el correo de contacto confirmado.
El trabajador recupera el nombre del anfitrión y revalida el evento, contacto y respuesta vigente.
Mientras dure un envío autorizado puede cancelarse o eliminarse el evento. Al comprobar los siguientes
candidatos se omiten los que ya no pueden recibir correo. El registro y las compensaciones posteriores
son escrituras condicionales sin upsert.

El modo automático exige que la reserva del correo actual sea la primera, con `emailSendCount` ausente
o cero, en el mismo filtro posicional que comprueba las condiciones habituales. La reserva manual sigue
las reglas de cuota e intervalo existentes. Una reserva ya retenida o confirmada por cualquiera de los
dos modos impide otra reserva automática para el contacto actual. Cambiar el correo reinicia los
contadores existentes y no programa un envío. Un trabajo pendiente omite el contacto si ha cambiado
desde que se confirmó la escritura.

## Reservas de correo (R10, commit 1)

Implementadas en el commit 1, con transporte SMTP desde el commit 2 y endpoint de envío desde el commit 3. EmailSendPolicy evalúa estado PUBLISHED, correo,
respuesta existente, máximo por invitado e intervalo. Los datos de respuesta siguen fuera de guests[].
La selección de todo el lote y la revalidación de respuesta están en el caso de uso del commit 3.

GuestEmailSendReservationAdapter reserva mediante actualización posicional con $elemMatch de id y correo,
emailSendCount menor que el máximo (o ausente), y lastEmailSentAt nulo/ausente o menor o igual al umbral.
Incrementa contador y version y fija el instante en la misma escritura. El documento anterior proporciona
el comprobante de compensación; no se lee-modifica-guarda. Un rechazo por límite o intervalo no escribe.
Los comprobantes usan precisión de milisegundos, igual que Mongo. Cambiar el correo normalizado reinicia
ambos campos dentro de la edición atómica. Se compara el correo guardado en Mongo en esa misma\nescritura parcial, que incrementa `version` sin exigir una versión anterior. Cambiar solo nombre o teléfono\nconserva la reserva.

Orden aprobado: elegibilidad → reserva del invitado → reserva del anfitrión → SMTP. Un fallo de cuota del
anfitrión compensa al invitado y detiene el lote con DAILY_LIMIT. Si falla SMTP se compensa primero al
anfitrión y después al invitado. Si falla la compensación del anfitrión, no se libera al invitado. No hay
reintentos automáticos. La compensación del invitado exige la versión resultante de su reserva; cualquier
cambio posterior puede impedirla de forma conservadora, sin deshacer una apertura ni una reserva nueva.

El log ERROR EMAIL_SEND_COMPENSATION_FAILED indica stage, eventId, guestId, clase y correlationId, sin
correo, token, mensaje ni causa. Una reserva retenida sigue imponiendo el intervalo; si agotó el máximo,
requiere intervención manual incluso después de pasar el intervalo. No existe recuperación automática.

recordSent solo pasa NOT_SENT a SENT, con canal EMAIL; conserva la primera sentAt y no rebaja OPENED.
SMTP aceptado con fallo al registrar se trata como SENT/recorded=false, sin compensar ni
reenviar, con log ERROR de clase y correlación. El panel puede seguir en NOT_SENT y un reenvío posterior
puede duplicar el correo, acotado por máximo e intervalo.

Para el lote aprobado, un destinatario rechazado rompe la racha de errores de proveedor; un salto de
elegibilidad no es un envío. Tres errores de proveedor consecutivos dejan el resto SKIPPED/PROVIDER_UNAVAILABLE.
El mensaje y el transporte están implementados en el commit 2; el corte de lote está implementado en el commit 3.

### Transporte y mensaje (R10, commit 2)

EmailSenderPort recibe InvitationEmail (destinatario, asunto y contenido) y devuelve EmailDeliveryResult,
sin objetos de Spring ni excepciones SMTP. Su toString oculta el contenido. InvitationEmailComposer
selecciona el contenido que se muestra en HTML y texto plano. Incluye anfitrión, título, descripción y
plazo si existen, fechas locales más la zona, lugar presencial o plataforma en línea, enlace individual
y los textos de respuesta y pie. Ver [correos transaccionales](correos-transaccionales.md).
Para DATE_POLL lista las candidatas, las horas que existen, la zona y el plazo; no crea inicio o fin.
Neutraliza caracteres de control en asunto y nombres. Nunca incluye la URL, contraseña ni instrucciones
de la sala, otros invitados ni el correo de identidad del invitado. No hay plantilla editable.

SmtpEmailSenderAdapter usa un solo destinatario, remitente GTog por defecto, sin CC/BCC ni Reply-To. TLS obligatorio
en 587, tiempos de espera de 5/10/10 s y sin reintentos. Traduce errores mediante tipos y datos estructurados
de Jakarta Mail a RECIPIENT_REJECTED, INVALID_RECIPIENT o PROVIDER_UNAVAILABLE; nunca analiza sus mensajes.
Log WARN SMTP_SEND_FAILED con clase y correlationId, sin mensaje, causa, dirección ni enlace.

Solo un rechazo inequívoco del destinatario de ese mensaje evita el corte: RECIPIENT_REJECTED para
RCPT TO con dirección coincidente y código definitivo 550–553, o INVALID_RECIPIENT si se identifica esa
dirección como inválida. Remitente rechazado, autenticación fallida, conexión/timeout, errores de parseo
no atribuibles al destinatario y cualquier 5xx sin clasificar → PROVIDER_UNAVAILABLE y cuentan para el corte.
Un fallo de proveedor domina si la cadena también contiene rechazo del destinatario. No se inspeccionan
mensajes: se usan tipos, direcciones y comandos/códigos estructurados. Angus es de ejecución; su API pública
se consulta sin añadir dependencias. Si no se puede comprobar el rechazo, se clasifica como proveedor.

app.public-base-url define la base del enlace /r/{token}; app.mail.from y app.mail.from-name el remitente.
MAILJET_API_KEY y MAILJET_SECRET_KEY no se guardan en ficheros. Sin credenciales o remitente el transporte
devuelve EMAIL_NOT_CONFIGURED sin conectar y la aplicación arranca. Se trata como fallo de proveedor:
compensa reservas y cuenta para el corte del lote. El formateador recibe solo plataforma, nunca OnlineAccess;
el renderizador recibe texto público ya preparado, sin la URL de la sala. Los tests MIME serializan y decodifican Unicode y neutralizan CR/LF.
management.health.mail.enabled=false
evita conexiones en las sondas; propiedad comprobada contra el informe de condiciones de Boot 4.1.
El perfil test usa exclusivamente un adaptador falso que captura mensajes; el adaptador SMTP se prueba
con JavaMailSender simulado. El caso de uso y el endpoint de envío están conectados desde el commit 3.

### Lote y endpoint (R10, commit 3)

`POST /api/events/{id}/invitations/send`, autenticado y con CSRF, comprueba propiedad en aplicación:
evento ajeno → 404. Solo PUBLISHED, incluso sin invitados; DRAFT, CANCELLED y FINISHED → 409.
Sin cuerpo o con guestIds ausente/null toma todos en orden de alta. Con lista explícita sigue su orden;
lista vacía, repetidos, ids vacíos o máximo superado → 422, id ajeno al evento → 404. Toda la selección
se valida antes de consultar elegibilidad, reservar o enviar. No hay operaciones parciales ante entrada inválida.

SendInvitationsService consulta responses una vez para el lote, por eventId; solo utiliza sus tokens.
Antes de SMTP vuelve a comprobar propiedad, estado, presencia y correo del invitado, y su respuesta mediante
consulta puntual. Si ya respondió, compensa y salta ALREADY_ANSWERED. El correo de identidad
nunca se utiliza como destinatario. Persiste una carrera entre la última lectura y SMTP; no se añaden transacciones.

Respuesta 200 y Cache-Control: no-store exacto. results lleva guestId, status y code (FAILED) o reason
(SKIPPED). SENT lleva recorded: true si el registro se confirmó; false si falló tras aceptación SMTP.
Sin contactos, tokens ni mensajes internos. dailyLimit lleva limit, remaining y resetsAt, leído desde users
después del lote, también tras fallos o saltos. EMAIL_NOT_CONFIGURED es fallo de proveedor: compensa reservas
y cuenta para el corte tras tres; el resto sale SKIPPED/PROVIDER_UNAVAILABLE. Rechazar un destinatario rompe
la racha; los saltos de elegibilidad no son intentos ni la reinician. DAILY_LIMIT corta todos los restantes.

La aceptación SMTP seguida de fallo de registro conserva las reservas y devuelve SENT/recorded=false.
Log ERROR EMAIL_SENT_RECORDING_FAILED con clase y correlación, sin mensaje ni causa. El panel puede seguir
en NOT_SENT; un reenvío posterior podría duplicar el correo, acotado por máximo e intervalo. Ningún reenvío
automático. La compensación fallida se diagnostica con EMAIL_SEND_COMPENSATION_FAILED; al alcanzar el máximo
requiere intervención manual, incluso pasado el intervalo. Las pruebas usan correo falso y servidor real.
rest-api-mail.http es la prueba manual separada para correo real; realRecipient procede del entorno privado.

El test de revalidación simula con un spy una respuesta aparecida después de la lectura del lote y
comprueba ALREADY_ANSWERED, ausencia de correo y compensación. No hay test con dos hilos reales para
esa carrera. Las pruebas concurrentes reales de envío cubren doble petición y cuota del anfitrión.

## Aplicación y API

`GuestService` implementa `AddGuestUseCase`, `UpdateGuestUseCase`, `DeleteGuestUseCase` y `ListGuestUseCase`.
Primero carga el evento y comprueba la propiedad en aplicación. Evento ajeno o inexistente produce 404, antes
de procesar datos del invitado. El dominio valida las reglas y el puerto específico persiste la escritura parcial.

| Método | Ruta | Entrada | Resultado |
|---|---|---|---|
| `POST` | `/api/events/{id}/guests` | `GuestRequest(name, email, phone)` | 201 + `Location` + `GuestInvitationResponse` |
| `PUT` | `/api/events/{id}/guests/{guestId}` | Mismos campos; reemplaza contactos | 200 + `GuestResponse` |
| `DELETE` | `/api/events/{id}/guests/{guestId}` | `confirmDeleteResponse=false` por defecto | 204 |
| `GET` | `/api/events/{id}/guests` | — | 200 + lista de `GuestInvitationResponse` |

Todos requieren sesión; las escrituras requieren CSRF. No se aceptan en el contrato de entrada ids, token,
estado, canal ni fechas de envío. `Location` identifica `/api/events/{id}/guests/{guestId}`; no se añade un
`GET` individual en esta rebanada. Las anotaciones OpenAPI permanecen en `infrastructure/in/web`.

## Consulta pública y primera apertura (R7)

Todo ProblemDetail de `/api/invitations/**` pasa por InvitationProblemDetailAdvice después de que Spring
rellene instance: constante /api/invitations, detalle fijo, sin extensiones con datos de la petición y
no-store exacto. Las excepciones de dominio durante la rehidratación desde Mongo son errores 500 de
integridad almacenada, no errores 422 del invitado; no se registra el token ni los datos corruptos.

`GetInvitationUseCase` y `GetInvitationService` resuelven el token mediante `EventRepositoryPort.findByGuestToken`,
que aprovecha el índice existente. El GET de `InvitationController` no necesita principal autenticado ni CSRF. La respuesta se construye expresamente desde `InvitationView`, sin serializar el dominio.

| Estado | HTTP | Apertura | Acceso online |
|---|---|---|---|
| Token desconocido | 404 | Ninguna | Ninguno |
| DRAFT | Mismo 404 que desconocido | Ninguna | Ninguno |
| PUBLISHED | 200 | Primera visita desde NOT_SENT o SENT | Según LinkVisibility |
| CANCELLED | 200 con cancelledAt y cancellationReason | Ninguna | Nunca |
| FINISHED | 200 con su estado | Ninguna | Nunca |

La ausencia de transición actual a FINISHED no invalida los enlaces: la lectura pública ya contempla ese estado.
`InvitationNotFoundException` no recibe el token y su mensaje es constante. El handler usa una instancia fija
`/api/invitations`, evitando que ProblemDetail revele la credencial en la URI del error. Desconocido y borrador
producen el mismo cuerpo. Éxito y 404 llevan exactamente `Cache-Control: no-store`.

### Disponibilidad de invitado en una consulta

`PUT /api/invitations/{token}/availability` usa la credencial de la invitación y acepta `email` opcional como identidad. Las escrituras con sesión requieren CSRF.
Cuerpo: `{"pollRevision":0,"candidateDateIds":["candidate-1","candidate-2"]}`. La lista es
obligatoria, puede ser vacía para indicar «ninguna», y solo contiene ids distintos de candidatas
vigentes. Devuelve 200 con la invitación y `myAvailability` (revisión, candidatas,
`answeredAt` y `updatedAt`). Un invitado sin respuesta vigente no recibe ese bloque.

Se reutiliza la política de respuestas: PUBLISHED y plazo inclusivo, con Clock inyectado.
La primera respuesta de cada ronda siempre puede entrar en plazo. Cambiarla exige
`allowResponseChange`. Tipo incorrecto, ronda distinta, plazo vencido, estado cerrado o
cambio prohibido dan 409. Desconocido y DRAFT dan el mismo 404. Entrada de negocio inválida
da 422 y JSON ilegible, 400. Éxitos y errores mantienen no-store y los errores se sanean.

El bloque `availability` comparte la colección `responses` y el índice único
`(eventId, guestToken)`. Un upsert condicionado permite reemplazar una revisión menor,
o actualizar la misma si se permiten cambios. La primera fecha de respuesta se conserva
dentro de una revisión. Las lecturas públicas, envíos y confirmación de borrado usan la
revisión vigente. El borrado en cascada limpia el documento aunque sea de otra ronda.
La lectura de la ronda y la escritura viven en colecciones distintas: si la ronda cambia
entre ambas, el PUT devuelve 409 tras releer y cualquier escritura de la ronda anterior
queda invisible, sin poder sobrescribir una respuesta de la nueva.

### Votos de la consulta al cierre

El GET de invitación personal de un `DATE_POLL` omite `pollResults` mientras el plazo
siga abierto, incluido el instante exacto del vencimiento. Después, devuelve
`pollResults: {pollRevision, votes:[{name, answered, candidateDateIds}]}`. Las filas
siguen el orden de los invitados actuales. Una lista vacía con `answered=true` significa
«ninguna candidata». Con `answered=false` significa que no hay voto vigente.
Los votos huérfanos o de otra revisión quedan fuera. La vista previa del enlace público
y el PUT de disponibilidad no incluyen el bloque. El resultado lleva no-store exacto y
no incluye contactos, identificadores de invitados, tokens ni marcas de tiempo de sus votos.

### Contrato InvitationResponse

- `guest`: exclusivamente `name`, sin id ni contactos.
- `title`, `description`, `status`, `modality`, `startsAt`, `endsAt`, `timeZone`, `startsAtInstant` y `endsAtInstant`. En FIXED_DATE también se exponen `startDate` y los componentes opcionales disponibles. Los instantes solo se devuelven con fecha y hora.
- `eventType`: `FIXED_DATE` también para eventos antiguos sin discriminador, o `DATE_POLL`.
- `datePoll`, solo en consultas: candidatas con id, fecha y hora opcional, revisión y selección
  si existe. Se omiten las fechas definitivas y sus instantes mientras no existan. En consultas se
  omite `myResponse`; `myAvailability` aparece solo si existe disponibilidad en la revisión vigente.
  El PUT de asistencia sigue devolviendo 409 para consultas.
- `venue` completo si es presencial; opciones de respuesta únicamente con `id` y `label`.
- `allowResponseChange`, `responseDeadline`; datos de cancelación solo si corresponde.
- `onlineAccessInfo`: `platform`, `linkVisibility` y `hoursBefore`, sin secretos.
- `onlineAccess`: `url`, `roomId`, `password` e `instructions` solo cuando `Event.visibleOnlineAccess(...)` lo permite.
  Si está oculto, se omite el bloque completo y esos valores no aparecen en ningún otro campo.

No se devuelve hostId, lista de invitados, correo o teléfono de nadie, tokens, version, campos del documento
Mongo ni countsAsAttendance. Los DTOs públicos son propios y se construyen campo a campo; no reutilizan EventResponse.

`Clock` se inyecta en aplicación; su implementación normal es `Clock.systemUTC()`. El servicio obtiene un instante
por petición y lo usa tanto para la visibilidad como para openedAt. No llama a Instant.now() directamente.
ON_CONFIRMATION usa la respuesta propia: confirma si alguna opción seleccionada sigue vigente y tiene
countsAsAttendance=true. Sin una selección que cumpla ambas condiciones, no confirma. La lectura
defensiva no lanza por una opción ausente. D-CONFIRMED-LINK saldada en el commit 2 de R8.

### Escritura de OPENED

Si el invitado leído ya es OPENED, el servicio omite la escritura. Para NOT_SENT o SENT en PUBLISHED llama a
`EventGuestRepositoryPort.markGuestOpened`. El adaptador usa findAndModify con retorno del documento actualizado:

- Filtro de evento PUBLISHED y `$elemMatch` que une token y estado NOT_SENT/SENT del mismo invitado.
- `$set` posicional de OPENED y openedAt más `$inc` explícito de version en la misma operación.
- No reescribe el documento completo, no modifica a otros invitados, no toca sentAt y no exige una versión
  leída previamente: la condición sobre el estado decide quién gana la primera apertura.
- Una segunda apertura concurrente no coincide y no modifica fecha ni versión. El servicio reconsulta solo
  ante esa falta de coincidencia, para devolver el estado vigente o 404 si se eliminó la invitación.

R6 ya incrementaba version explícitamente y comprobaba su valor esperado en sus tres escrituras. R7 mantiene
el incremento por cambio real. Un save antiguo del anfitrión queda protegido: OptimisticLockingFailureException
ya tiene handler 409 con ProblemDetail y un test HTTP de cancelación concurrente. SENT en R11 preserva
OPENED y sus fechas e incrementa version únicamente cuando registra datos nuevos.

El endpoint no registra tokens. No deben habilitarse trazas de URLs ni consultas que contengan estas credenciales.
Quedan anotadas D-RATE-LIMIT y D-REFERRER: sin límite de peticiones en R7, y el frontend debe servir su página
con `Referrer-Policy: no-referrer` para evitar filtrar el token de la URL al cargar recursos externos.

## Borrado y cascada real (R8, commit 3)

`GuestResponseCleanupPort` declara `hasResponse(eventId, guestToken)` y `deleteResponse(eventId, guestToken)`.
Lo implementa `GuestResponseRepositoryAdapter` sobre `responses`; se elimina `NoGuestResponsesYetAdapter`.
La consulta y el borrado filtran por evento y token, sin afectar respuestas de otros invitados.

`GuestService.delete(...)` comprueba propiedad y estado, y exige `confirmDeleteResponse=true` si ya existe
respuesta; sin confirmación devuelve 409 y no modifica ninguno de los documentos. Retira primero al invitado
mediante el puerto de actualización parcial, sin comparar la versión esperada e incrementando `version`,
y solo después borra su respuesta.
Si la retirada falla, no llama a la limpieza y conserva invitado y respuesta. Si falla la limpieza, devuelve
500 saneado: el invitado ya no existe y el token produce 404, aunque la respuesta quede en la colección.
Se prioriza no perder una respuesta mientras su invitado sigue vivo.

La limpieza se intenta también si no había respuesta al consultar: puede haber llegado entre la consulta y
la retirada. No es una transacción: una respuesta que ya estaba en curso puede terminar después de la limpieza
y quedar inalcanzable. No se añade una colección, transacción ni tarea de recuperación automática.

## Opciones con respuestas (R8, commit 3)

El anfitrión puede renombrar o agregar opciones en PUBLISHED. No puede eliminar una opción con respuestas ni
cambiar su countsAsAttendance: ambos producen 409 con excepciones propias. Así no se cambia retroactivamente
la confirmación ni la visibilidad del enlace. El servicio consulta ids distintos del evento mediante
`GuestResponseRepositoryPort.findAnsweredOptionIds(...)` y los pasa a `Event.replaceResponseOptions(...)`.
En DRAFT no aplica esta protección; CANCELLED y FINISHED no permiten cambios. Ver `modelo-evento.md`.

**D-ORPHAN-OPTION:** un invitado puede responder con X mientras el anfitrión la elimina, después de la consulta
de ids con respuestas. No se resuelve con transacciones. La lectura pública conserva la respuesta propia,
pero una opción inexistente no confirma asistencia ni abre el enlace ON_CONFIRMATION.

## Respuesta propia (R8, commit 1)

`GuestResponse`, en `event/domain/model`, contiene `eventId`, `guestToken`, `responseOptionIds`,
`answeredAt` y `updatedAt`. Es independiente de `Guest` y se persiste en `responses`, con índices
centrales: único `(eventId, guestToken)` llamado `response_per_guest`, y no único sobre `eventId`.

`PUT /api/invitations/{token}/response` recibe:

```json
{ "responseOptionIds": ["yes-id", "drink-id"], "email": "guest@example.com" }
```

La selección debe contener al menos un identificador distinto del evento. El campo obsoleto
`responseOptionId` aún se acepta como entrada para una opción. Si aparecen ambas claves, incluso con
un valor nulo, la petición da 400. Toda escritura con sesión exige CSRF. Devuelve 200 con
`InvitationResponse` si la credencial acredita la participación elegida. Si el correo dirige la
respuesta a otra participación pendiente, devuelve solo `{response}`. Responder no marca la apertura.

| Regla | Excepción | HTTP |
|---|---|---|
| Token desconocido o DRAFT | `InvitationNotFoundException`, mismo detalle | 404 |
| Solo PUBLISHED, plazo inclusive y fin exclusivo, con Clock inyectado | `ResponseNotAcceptedException` | 409 |
| Selección ausente, vacía, repetida o con alguna opción ajena o desaparecida | `InvalidResponseOptionException` | 422 |
| Campo antiguo `comment` con contenido | `RESPONSE_COMMENT_REMOVED` | 422 |
| Email opcional con formato válido | `errors[].code=INVALID_EMAIL` | 422 |
| Ya respondió y allowResponseChange es false | `ResponseChangeNotAllowedException` | 409 |

El campo antiguo `comment` nulo o en blanco se acepta de forma transitoria y se descarta. Los textos
antiguos en la base no se leen ni se publican. El invitado publica explícitamente en el
[muro](modelo-comentario-evento.md) con su token individual. Email null o en blanco es ausente; el resto
se normaliza sin espacios exteriores y en minúsculas.
Se almacena en `Guest.identityEmail` junto a `userId`; `Guest.email` sigue siendo el contacto del
anfitrión. Los campos históricos en `responses` se ignoran al leer y permanecen físicamente intactos.

Con allowResponseChange=false se ejecuta un insert sin consultar existencia antes: el índice único decide
la carrera. El comando de inserción conserva `code` y `keyPattern` que el driver pierde al construir
MongoWriteException de insertOne. Solo el 11000 de la clave compuesta se transforma en 409. No se conserva
mensaje ni causa originales, que incluyen el token. Otro duplicado produce un 500 saneado, sin falsa
clasificación como respuesta existente. Con allowResponseChange=true se usa findAndModify con upsert:
`$setOnInsert` de answeredAt y `$set` del resto y updatedAt. Una colisión de inserción concurrente sobre la
misma clave reintenta solo la actualización atómica, sin lectura previa. La escritura sustituye el array
completo y retira el campo singular en la misma operación. Los documentos antiguos sin plural se leen
como listas de un elemento. El plural presente prevalece, también en la consulta de opciones utilizadas.
Si el plural está presente pero es nulo o inválido, la lectura da un error de almacenamiento saneado.

GET y PUT añaden `myResponse { responseOptionIds, answeredAt, updatedAt }`, sin email, ni token ni
identificadores internos. Si no hay respuesta se omite el bloque. `canChangeResponse` requiere respuesta
existente, allowResponseChange y las mismas condiciones de tiempo y estado. El plazo rige toda escritura,
incluida la primera: se acepta exactamente en el plazo, pero nunca en el instante exacto del fin.

La vista de fecha fija incluye `scheduleVersion`. El cliente copia el valor al PUT. Un valor omitido o
nulo equivale a cero por compatibilidad. Tras una reprogramación, una versión anterior o ausente
devuelve 409 `STALE_SCHEDULE`, con `no-store`, antes de escribir. Recarga la invitación, muestra la
nueva planificación y pide al invitado que vuelva a enviar. Cambiar título, ubicación o conexión no
incrementa la versión. La disponibilidad de `DATE_POLL` sigue usando únicamente `pollRevision`.

Si una respuesta gana la carrera antes de un cambio de horario confirmado, se incluye en el borrado.
Si el cambio gana primero, la respuesta antigua se rechaza. Los envíos siguen siendo manuales. Un
invitado que vuelve a estar pendiente recupera la elegibilidad habitual, con sus cuotas y estado de
envío conservados.

En fecha fija, GET y PUT incluyen además `canRespond` (boolean). Es true si el evento está PUBLISHED, no ha vencido el
plazo (inclusive), no se ha alcanzado el cierre exclusivo calculado por el evento y, si existe respuesta, allowResponseChange es true. El cierre de fecha fija usa la hora de fin si existe, o el comienzo del día siguiente a la fecha de fin o, si falta, a la de inicio.
Sin respuesta y con ventana abierta puede ser true aunque canChangeResponse sea false. Este último
conserva su significado: `existe respuesta && canRespond`. CANCELLED y FINISHED devuelven ambos false;
DRAFT sigue oculto con 404. Tras una primera respuesta sin cambios permitidos, el PUT devuelve 200 pero
su vista actualizada ya lleva canRespond=false, pues una siguiente escritura quedaría bloqueada.

La política de dominio `ResponseAcceptancePolicy`, obtenida desde Event con el instante del Clock
inyectado, comparte las reglas entre GET y PUT. La ventana se calcula únicamente en Event.acceptsResponses;
GuestResponse.create la exige mediante esa política y el caso de uso toma de ella el permiso de cambios
para elegir insert o upsert. El índice único impone una respuesta por invitado. El POST conjunto permite repetir una selección
inmutable cuando el solicitante acredita la participación y la ventana sigue abierta. Al vincular
una participación anónima desde su enlace personal, se puede conservar la selección vigente sin cambiarla. Los flags describen disponibilidad; el PUT conserva también
las validaciones de opción, correo y compatibilidad del campo retirado.

Las pruebas con Clock fijo comparan GET y PUT con cuerpo válido: primera respuesta, respuestas
existentes con/sin cambios, plazo vencido/exacto, fin anterior/exacto/posterior, CANCELLED y FINISHED.
Los tests de dominio cubren la política; las pruebas de concurrencia y privacidad se conservan.

Éxitos y errores conservan `Cache-Control: no-store` exacto; los errores usan instancia constante
`/api/invitations`. Los mensajes son constantes, sin eco de token, comentario ni email. JSON ilegible produce
400 saneado sin registrar el mensaje de Jackson. `InvitationViewFactory` comparte la proyección segura de
GET, PUT y calendario. El dominio calcula la confirmación con la respuesta ya cargada y las opciones vigentes,
sin consultas adicionales. ON_CONFIRMATION requiere al menos una selección vigente que cuente como asistencia.
La confirmación de otro invitado no da acceso.
Fuera de PUBLISHED, el acceso sigue oculto aunque la respuesta propia cuente como asistencia.

## Calendario público (R8, commit 4)

`GET /api/invitations/{token}/calendar` descarga `event.ics`, público sin sesión ni CSRF y sin exigir una
respuesta previa. Devuelve `text/calendar;charset=UTF-8`, `Content-Disposition: attachment; filename="event.ics"`
y `Cache-Control: no-store` exacto. No marca OPENED ni escribe el evento.

| Estado | Resultado |
|---|---|
| Token desconocido / DRAFT | Mismo 404 y detalle que R7, instancia `/api/invitations`, no-store exacto |
| PUBLISHED | 200 con calendario y enlace solo si es visible |
| CANCELLED | 409 con ProblemDetail, instancia constante y no-store exacto; no se descarga un archivo |
| FINISHED | 200; sin enlace online, porque visibleOnlineAccess exige PUBLISHED |

La tabla de 200 con archivo corresponde a FIXED_DATE. Sin hora de inicio se usa una fecha de día completo. Un rango de fechas sin horas se exporta con el fin exclusivo del día siguiente. Si la precisión de inicio y fin es distinta, el dato de fin figura en la descripción y no se escribe DTEND. Sin fecha de fin no se exporta DTEND. Una consulta DATE_POLL
devuelve 409, también en FINISHED, sin invocar iCal4j. Mantiene no-store exacto, instance constante y
ausencia del token en el cuerpo. El paso 7 añade la consulta de votos al cierre.

`DownloadInvitationCalendarService` carga la respuesta propia y reutiliza `InvitationViewFactory` para el
filtro del JSON. Solo pasa al puerto de renderizado una proyección `InvitationCalendarData`: id del evento,
título, descripción, inicio/fin locales, zona, venue, URL visible y el instante del Clock. Nunca tokens,
anfitrión, invitados, email, teléfono, comentario de respuesta, contraseña, sala ni instrucciones.
ON_CONFIRMATION muestra el enlace solo con una opción que cuenta; cambiar a otra lo oculta. HOURS_BEFORE
incluye el umbral exacto; ALWAYS puede mostrarlo antes de responder. Opción inexistente no confirma.

El adaptador `ICal4jInvitationCalendarAdapter`, en `infrastructure/out/calendar`, usa iCal4j 4.2.0. Incluye
VTIMEZONE y TZID para el inicio con hora, UID estable `eventId@gtog` (igual para los invitados del mismo evento)
y DTSTAMP del Clock. LOCATION combina nombre y dirección presencial, o la URL online visible, que también
va en la propiedad URL. La descripción es la del evento, nunca el comentario de respuesta.
iCal4j escapa los textos; el adaptador normaliza saltos y pliega a 75 octetos UTF-8 con CRLF y espacio de
continuación, sin dividir caracteres multibyte (el FoldingWriter de la librería cuenta caracteres).

La dependencia 4.2.0 se descargó desde Maven Central y se mostró dependency:tree antes del commit. Las
actualizaciones remotas de zonas están desactivadas en `src/main/resources/ical4j.properties`, con
`net.fortuna.ical4j.timezone.update.enabled=false`. Configurator lo lee al inicializarse antes de cualquier
uso del registro, sin depender de Spring. Los tests comprueban la configuración, la validez del archivo,
escapes, tildes/emojis, límite por octetos, lectura posterior y correspondencia de instantes al cambiar la hora.

## Alta por enlace público

El anfitrión solicita el enlace en borrador y este se genera al publicar; el interruptor y su invariante se
detallan en [modelo-evento.md](modelo-evento.md#enlace-público-de-alta). El enlace `/j/{joinToken}` es una
credencial independiente del enlace individual `/r/{guestToken}`; nunca se registran tokens, nombres o contactos.
Revocarlo no elimina a los invitados que ya entraron ni invalida sus enlaces individuales.

El POST público registra la inscripción y la respuesta en la misma operación. Acepta
`{name,email?,phone?,response}`. El nombre, de 1 a 100 caracteres sin controles, es necesario
para crear una participación sin sesión. El teléfono sigue siendo un contacto opcional normalizado
a E.164. Se descarta un teléfono duplicado sin identificar a su titular. Con sesión se usan el nombre
y correo de la cuenta. El correo aportado sin sesión se usa para la identidad del participante.

| Método | Ruta | Resultado |
|---|---|---|
| GET | `/api/invitations/join/{joinToken}` | 200 con vista previa y no-store. 404 para enlace desconocido, revocado, desactivado o DRAFT |
| POST | `/api/invitations/join/{joinToken}` | 201 con respuesta, enlace nuevo y cookie al crear. 200 con acuse al actualizar. |

La vista previa separa `canJoin` (ventana y cupo para nuevas plazas) de `acceptsResponses` (ventana
abierta). Incluye opciones y `scheduleVersion` para FIXED_DATE, o candidatas y `pollRevision` para DATE_POLL.
El GET no escribe ni revela contactos, anfitrión o secretos de sala. Solo recupera `invitationPath`
con cookie del invitado correspondiente. Cancelados y finalizados conservan la vista y rechazan
el POST con `JOIN_CLOSED`.

Para una plaza nueva, el `$push` impone los topes de invitados públicos (25 por defecto) y totales (500).
Al actualizar, la escritura de coordinación sobre el evento protege la planificación sin ocupar plaza.
La creación de cuenta, alta o vinculación del invitado y registro de la respuesta se confirman juntos.
El índice de `responses` conserva la unicidad por invitado. Si cambian el evento o el estado de cuenta,
la operación se vuelve a resolver o devuelve un conflicto. Las rutas de invitación usan siempre
`Cache-Control: no-store` y los errores conservan la instancia `/api/invitations`.

La cookie HttpOnly se emite solo en 201. Usa `gtog_join_<16 hex SHA-256(joinToken)>` como nombre y el token
personal como valor. Se restringe a `/api/invitations/join`, 30 días y SameSite=Lax por defecto.
Secure se deduce de la URL pública y puede configurarse. Reconoce únicamente un PUBLIC_LINK vigente
de ese evento. Un POST sin correo con la cookie propia actualiza esa participación si se permiten cambios.
Si el primer 201 se pierde y no hay enlace, correo ni cookie, un reintento puede crear otra participación
anónima. La cookie y el enlace público por sí solos no pueden vincular ese invitado a una cuenta.

El envío del anfitrión conserva `SKIPPED/UNVERIFIED_CONTACT` para PUBLIC_LINK, incluso si edita el contacto.
La activación es independiente, va a la identidad y solo se solicita al confirmar el primer vínculo
de una cuenta pendiente en ese evento. WhatsApp mantiene sus reglas.

## Acceso desde Participo

El vínculo se resuelve por `Guest.userId` dentro del evento. El token interno sigue sirviendo de clave de
respuesta y se omite del contrato. Las lecturas de Participo no marcan `OPENED`. El PUT autenticado
reutiliza `WriteParticipationUseCase` y verifica el vínculo dentro de su transacción de escritura.
La selección respeta el tipo de evento, `scheduleVersion` o `pollRevision`, los plazos, el estado
y el permiso de edición. No hay alta, consumo de plaza ni envío de correo en esa operación.

`PENDING` y `ANSWERED` se derivan de la respuesta propia vigente. En fecha fija la reprogramación
borra las respuestas afectadas. En una consulta, un voto de otra revisión no cuenta. Una lista
vacía en la revisión actual cuenta como respondida. `canRespond` y `canChangeResponse` se derivan
con la política de invitación. Los votos de terceros se devuelven únicamente en el GET de detalle
autorizado tras el plazo inclusivo, igual que en el GET del enlace personal.


## Eliminación definitiva del evento

Al borrar el evento desaparecen los invitados embebidos, sus contactos, vínculos de cuenta, reservas e
historial de envío y sus tokens individuales. También desaparece el token de inscripción pública.
La cookie del navegador deja de poder recuperar la participación. La transacción elimina todas las
respuestas por `eventId`, incluidas anteriores revisiones y filas huérfanas al retirar un invitado.
El borrado individual del invitado conserva su cascada actual.

El DELETE no genera correos. Una entrega SMTP ya autorizada puede terminar y su actualización posterior
de estado no puede recrear el evento. Los enlaces contenidos en esos mensajes quedan invalidados.

## Verificación

El total de tests y el estado de su última ejecución se registran únicamente en `docs/plan-iteracion-1.md`.
La cobertura se organiza por comportamiento:

- **R6:** alta, edición y borrado; nombre y contactos válidos, normalización E.164, duplicados, unicidad
  del token, propiedad, estados editables y escrituras parciales bajo concurrencia.
- **R7:** vista pública y privacidad del cuerpo completo y los logs; fechas locales/UTC, visibilidad online
  con Clock fijo, primera apertura idempotente y concurrente, bloqueo optimista y cabeceras exactas.
- **R8:** plazo y fin del evento, coherencia de `canRespond` con el PUT, respuestas concurrentes, validación
  y privacidad, enlace por asistencia, opciones publicadas, cascada de borrado y calendario público seguro.
- **R9:** contadores y filas desde invitados vivos, respuestas huérfanas y opciones desconocidas, correo
  de respuesta oculto y tokens solo en invitationPath, lectura por lote y ausencia de escrituras en panel/listado.
- **R10:** reservas y cuotas atómicas, límites temporales, compensaciones, corte del lote, privacidad y
  composición MIME del correo; transporte falso en tests, sin envíos reales, y fallo al registrar SENT.
- **R11:** grafemas y codificación de la URL, límites, generación sin escrituras, privacidad y lectura por
  lote; confirmación idempotente, teléfono requerido, preservación de OPENED/canal/fecha, concurrencia,
  bloqueo optimista y cierre del evento a mitad del lote.
- **Enlace público:** intención sin token en DRAFT, publicación/revocación y conservación al cerrar;
  topes y contactos bajo concurrencia, descarte silencioso, cookie propia/ajena y precedencia de errores,
  privacidad de cuerpo y logs, WhatsApp permitido y correo excluido incluso después de editar.
