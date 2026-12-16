# gtog — Plan, decisiones y deuda técnica

Es el documento para retomar el proyecto: dónde estamos, qué queda, qué se
decidió y por qué, qué está pendiente de decidir y qué deuda hay. Qué hace la aplicación está en
`definicion-funcional.md`; el contrato técnico de cada agregado, en `modelo-evento.md`, `modelo-invitado.md` y
`modelo-usuario.md`. Las instrucciones para el agente están en `AGENTS.md`.

---

## 1. Dónde estamos

**Alcance funcional del primer MVP cerrado y congelado** desde el 2 de diciembre de 2026, tras la
aprobación definitiva de los correos transaccionales GTog Fresh. El trabajo pendiente de validación,
las mejoras futuras y los bloqueadores de despliegue público conservan su estado en este plan.

El backend del MVP está implementado de R1 a R12. **Bloque 8.2 aprobado y cerrado** tras la
validación funcional satisfactoria con el frontend actualizado en `gtog_app`. Los requisitos
bloqueantes de publicación quedan en el [bloque 8.3](#bloque-83--requisitos-previos-a-publicar),
pendiente de inicio. Las mejoras evolutivas siguen en el backlog.
Los recorridos y ejemplos del API están en [casos-de-uso.md](casos-de-uso.md), con la verificación de rutas, seguridad y resultados.

`mvn clean verify` de 8.4.2 contra `gtog_test`: 1.337 pruebas, 0 fallos, 0 errores y 0 omitidas.
`mvn clean verify`: 1.319 tests, 0 fallos, 0 errores y 0 omitidos tras los correos GTog Fresh.
La edición publicada se verificó con 1.299 tests.
La selección múltiple en fecha fija se verificó con 1.293 tests.
Los ajustes anteriores de fecha fija y ubicación se verificaron con 1.273 tests.
El paso 8 verificó 1.261 tests y añadió seis casos. El paso 7 añadió un caso de integración, el paso 6 añadió cuatro casos y el paso 5, doce. El paso 4 añadió 35 casos: 10 de dominio, 5 de compositores
y 20 con servidor real. Adapta solo las dos expectativas temporales de publicación del paso 2;
los tests de mensajes de fecha fija permanecen intactos. El paso 3 añadió 56 casos sin modificar tests anteriores. El paso 2 añadió 58 casos
y adaptó el constructor del unitario de creación, conservando sus aserciones. En el paso 1 el listado
pasó de nueve a diez campos para incluir `eventType`.
La verificación anterior de `a85d4e6` sufrió errores DNS de Atlas al arrancar tres contextos;
tras recuperarse la red, aquella suite pasó sin cambios de código ni tests entre ambas ejecuciones.
Las ejecuciones negativas de mutación se conservan solo como evidencia, no como resultado de la suite final.
El endpoint del lote está verificado con servidor real, privacidad y regresión individual. Las mutaciones
de duplicados y capacidad hicieron fallar sus tests concurrentes y quedaron restauradas, sin versionarlas.
Repetirlo desde la terminal antes de cerrar cambios que no sean solo Markdown; la excepción documental
exige la misma base de código en verde, según AGENTS.md. Stack: Java 25, Spring Boot 4.1, MongoDB Atlas,
Maven por defecto, springdoc-openapi, iCal4j 4.2.0, libphonenumber 9.0.43, Mailjet por SMTP.

### Rebanadas cerradas

| Rebanada | Qué quedó |
|---|---|
| Crear evento | `POST /api/events` en `DRAFT`, con validación completa y opciones por defecto |
| R1 | Detalle y listado del anfitrión autenticado |
| R2 | Opciones de respuesta (2 a 5) con identidad estable al editar |
| R3 | Ubicación presencial o acceso en línea, con regla de visibilidad del enlace |
| R4 | Editar, publicar y cancelar: máquina de estados con precondiciones |
| R5 | Registro, login, logout, sesión, CSRF y comprobación de propiedad en la capa de aplicación |
| R6 | Invitados dentro de `event`: alta, edición, borrado y listado, con teléfono E.164 y token de 32 bytes |
| R7 | Página pública del invitado y primera apertura atómica |
| R8 | Plazo editable, respuesta del invitado, confirmación real, opciones protegidas y cascada, calendario `.ics` |
| R9 | Panel de un evento y contadores en el listado |
| Fecha fija — selección múltiple | Una respuesta por invitado con sustitución atómica de las opciones, lectura de BSON antiguo y nuevos recuentos en el panel |
| Edición publicada | El cambio efectivo de un horario fijo borra respuestas con confirmación y exige la versión vigente al responder |
| Muro de texto | Validado funcionalmente y aprobado. Consulta paginada, publicación y moderación por sesión o invitación individual. Independiente de respuestas y planificación |
| Cookie CSRF | Se emite en el primer `GET` fuera de invitaciones. Toda escritura con sesión exige CSRF. |
| Errores HTTP | 401 y 403 escritos como `ProblemDetail`, y advice MVC con detalle fijo y `instance` constante |
| R10 | Correo: reservas atómicas, cuota diaria, transporte Mailjet, endpoint de envío y cabecera `Content-Language: es` |
| Correos GTog Fresh | Implementación cerrada y aprobada funcional y visualmente. Pruebas manuales satisfactorias con envíos reales. [Inventario y validación](correos-transaccionales.md) |
| `canRespond` | Disponibilidad de respuesta calculada con la misma política que el `PUT` |
| R11 | WhatsApp asistido: generar enlaces y confirmar el envío. Telegram aplazado |
| R12 — Sesiones (commit 1) | Login manual con rotación de id y registro compartido, sin renovar XSRF-TOKEN. SessionInvalidationPort, igualdad del principal por userId y expiración con 401 ProblemDetail directo, instance constante y no-store exacto |
| R12 — Verificación y bloque 8.2 | Registro pendiente con 202 uniforme. Activación y consumo efectivos en una escritura. Login solo para cuentas activas. Bypass retirado |
| R12 — Recuperación y bloque 8.2 | 202 uniforme y correo asíncrono a cuentas activas. Reset valida antes de consumir, cambia el hash y revoca sesiones antes de limpiar tokens |
| Invitados — concurrencia (commit A) | Edición con arrayFilters y unicidad explícita, y borrado parcial, sin comparar versión esperada; preservan aperturas y cuotas. Tests autorizados de concurrencia y reserva obsoleta actualizados al nuevo comportamiento |
| Invitados — lote (commits 1 y 2) | POST /api/events/{id}/guests/batch, todo o nada y errores por posición; dominio compartido con el individual y una escritura atómica, con unicidad y capacidad en el filtro. RF-2.18 implementado; RF-2.4 sigue en frontend |
| Invitados — enlace público | RF-2.19: intención en borrador, token al publicar, interruptor revocable, alta inmediata con contacto opcional y cookie de fricción. Topes atómicos 25/500, descarte silencioso de contactos, origen en panel y exclusión del correo; WhatsApp permitido |
| Tipos temporales — paso 1 | `EventSchedule` y `FixedDateSchedule`; `eventType=FIXED_DATE` en persistencia y vistas, también para documentos antiguos sin discriminador. Base de compatibilidad de la ampliación, en `024d09a` |
| Borradores DATE_POLL — paso 2 | Alta, detalle, listado y edición de datos generales; candidatas con id, fecha y hora opcional, sin fin, y plazo obligatorio. Máximo configurable 10; sin opciones de asistencia ni fechas de relleno |
| Candidatas DATE_POLL — paso 3 | PUT /api/events/{id}/candidate-dates con revisión propia, selección que se limpia al cambiar y reintentos idempotentes. Reordenar no invalida. Concurrencia con @Version y conservación de invitados/cuotas. |
| Publicación DATE_POLL — paso 4 | Publicación sin fecha definitiva, proyección pública de candidatas, OPENED, alta por enlace protegida por revisión/selección y mensajes de correo/WhatsApp compartidos. Calendario sin fecha: 409. |
| Disponibilidad DATE_POLL — paso 5 | PUT público de disponibilidad múltiple, lista vacía explícita, última respuesta en responses y escritura condicionada por revisión. Lecturas públicas, envíos y confirmación de borrado usan solo la ronda vigente |
| Seguimiento DATE_POLL — paso 6 | Panel privado por candidata con personas, pendientes y sin disponibilidad. Listado con totales de ronda vigente y lecturas agrupadas por tipo. |
| Votos al cierre DATE_POLL — paso 7 | GET de invitación personal con nombres y votos de la ronda vigente después del plazo inclusivo. Vista previa pública sin resultados. |
| Aviso al anfitrión DATE_POLL — paso 8 | Tarea periódica, aviso al vencer el plazo o al responder todos sin enlace público, reclamación atómica por revisión y correo exclusivo al anfitrión. |

### Endpoints

```
POST   /api/auth/register          POST   /api/auth/login          POST   /api/auth/logout
POST   /api/auth/verify-email      POST   /api/auth/resend-verification
POST   /api/auth/forgot-password   POST   /api/auth/reset-password
GET    /api/auth/me

POST   /api/events                 GET    /api/events              GET    /api/events/{id}
PUT    /api/events/{id}            PUT    /api/events/{id}/response-options
PUT    /api/events/{id}/venue      PUT    /api/events/{id}/online-access
PUT    /api/events/{id}/response-deadline
PUT    /api/events/{id}/candidate-dates
POST   /api/events/{id}/publish    POST   /api/events/{id}/cancel
GET    /api/events/{id}/dashboard
GET    /api/events/{id}/public-invitation   PUT /api/events/{id}/public-invitation

POST   /api/events/{id}/guests     GET    /api/events/{id}/guests
POST   /api/events/{id}/guests/batch
PUT    /api/events/{id}/guests/{guestId}   DELETE /api/events/{id}/guests/{guestId}

POST   /api/events/{id}/invitations/send
POST   /api/events/{id}/invitations/whatsapp-links
POST   /api/events/{id}/invitations/whatsapp-sent

GET    /api/invitations/{token}    PUT    /api/invitations/{token}/response
GET    /api/invitations/join/{joinToken}   POST /api/invitations/join/{joinToken}
PUT    /api/invitations/{token}/availability
GET    /api/invitations/{token}/calendar        (lectura pública mediante enlace individual)

GET    /api/participations         GET /api/participations/{eventId}
PUT    /api/participations/{eventId}/response
GET    /api/participations/{eventId}/calendar
GET    /api/participations/{eventId}/comments   POST /api/participations/{eventId}/comments
DELETE /api/participations/{eventId}/comments/{commentId}
```

El [contrato OpenAPI versionado](openapi.json) recoge esquemas, seguridad y errores de estas rutas.
Salud pública en `/actuator/health`. Con el perfil `local` también están disponibles `/v3/api-docs` y `/swagger-ui.html`.

### Recorridos manuales

Archivos `.http` ejecutables con el cliente HTTP de IntelliJ, contra un servidor real.

- Los recorridos `rest-api.http`, `rest-api-join.http`, `rest-api-mail.http` y
  `rest-api-whatsapp.http` usan anfitriones ya activados en desarrollo. Configura sus credenciales
  en el entorno privado de IntelliJ. El recorrido de correo envía un mensaje real en su paso de envío.
- `rest-api-verify.http` comprueba registro 202, login 401 de una cuenta pendiente, activación con
  contraseña y primer login válido. Requiere un buzón controlado y SMTP real autorizado.
- `rest-api-participations.http` comprueba lectura y escritura con sesión, ambos tipos de respuesta,
  calendario y muro. Usa una cuenta activa con participaciones vinculadas. Pendiente para 8.4.6.
- `rest-api-poll-notice.http`: manual con SMTP real, una cuenta anfitriona verificada y valores
  `realRecipient` y `pollNoticePassword` del entorno privado. Comprueba un aviso en el buzón,
  anticipado o al vencer el plazo según el enlace público. Preparado, pendiente de ejecución manual.

---

## Verificaciones manuales con servicios reales

Estas comprobaciones son manuales; los tests automáticos no confirman por sí solos el comportamiento de los servicios reales.

**HECHO:**

- Correo: un envío real llegó a la bandeja de entrada con el asunto (tilde, guion y emoji) y el cuerpo íntegros.
- El enlace del correo contiene un token que la API acepta: GET de la invitación con respuesta 200.
- Correos transaccionales GTog Fresh: validación funcional y visual aprobada tras pruebas satisfactorias
  con envíos reales.
- WhatsApp con el invitado ya abierto: la confirmación devolvió MARKED.

**PENDIENTE DE CONFIRMAR:**

- SPF, DKIM y DMARC en PASS, comprobados con «Mostrar original».
- El registro de actividad de Mailjet.
- El límite de 3 envíos y el rechazo del siguiente intento con LIMIT_REACHED.
- El correo de un evento en línea sin la URL de la sala.
- WhatsApp en orden normal: confirmar y después abrir.
- El estado final del panel tras cada orden de apertura y confirmación.
- Que el texto de WhatsApp llegue íntegro.

---

## 2. Lo que queda

### Bloque 8.4 · Experiencia del invitado y participación vinculada a cuentas

Diseño aprobado para la primera publicación. El correo sigue siendo opcional. Con correo, la participación
puede quedar vinculada a una cuenta pendiente o activa. Los requisitos de despliegue de 8.3 siguen vigentes.

| Etapa | Alcance |
|---|---|
| 8.4.1 | Aprobada y cerrada. Modelo de identidad en `Guest`, políticas de resolución y vinculación, persistencia y pruebas. |
| 8.4.2 | Aprobada y cerrada técnicamente. Alta y respuesta conjunta, activación con nombre editable y CSRF en las escrituras de invitación con sesión. |
| 8.4.3 | Aprobada y cerrada técnicamente. Listado, detalle, respuesta, calendario y muro con sesión. |
| 8.4.4 y 8.4.5 | Integración en `gtog_app`. |
| 8.4.6 | Validación integral, sincronización documental y pruebas manuales. |
| 8.4.7 | Aprobada y cerrada técnicamente. Eliminación definitiva de eventos y sus dependencias en backend. |
| 8.4.8 | Pendiente. Confirmación visual, integración y validación del borrado en frontend. |
| 8.4.10 | Backend aprobado y cerrado técnicamente. Envío automático de invitaciones al publicar y confirmar nuevas altas del anfitrión. Adaptación y validación del frontend pendientes. |

El usuario aprobó íntegramente la implementación y la verificación de 8.4.1.
`mvn clean verify` contra `gtog_test` completó 1.329 pruebas, sin fallos,
errores ni omisiones. Incluye nueve pruebas de dominio y ocho de integración de la etapa.
`git diff --check` pasó y el contrato HTTP versionado conserva el contenido anterior.

`Guest` sigue embebido en `Event`. El vínculo opcional guarda `userId` y `identityEmail`, separado
del correo de contacto. Los invitados y las respuestas históricos no se vinculan por coincidencia
de correos. El campo de correo del contrato público
de respuestas conserva su comportamiento durante 8.4.1.

El índice único de `users.email` y el de `responses(eventId, guestToken)` se conservan. La unicidad
de usuario y correo de identidad dentro de un evento se comprueba en el agregado y en la condición
de la actualización parcial de `events`, que incrementa `version`. Un índice multiclave no impone
unicidad entre dos elementos del mismo array. La vinculación conserva el id y token del invitado,
su origen, las cuotas y las publicaciones del muro.

La sesión prevalece sobre la identidad aportada por el cliente. Con una cuenta activa, una escritura
vinculada exige su propia sesión. El riesgo aceptado de actualizar una participación de una cuenta
pendiente conociendo su correo y la enumeración indirecta de cuentas activas mantienen vigentes las
medidas contra abuso de 8.3. Si una participación anónima ya existe, solo su enlace individual válido
permite vincularla. La cookie de alta y el enlace público no conceden esa autorización.

8.4.2 aplica la política al POST de inscripción y a ambos PUT personales. `EventConsistencyPort`
coordina la creación de cuenta, el alta o vínculo y la respuesta. Una escritura condicional sobre el
usuario coordina las respuestas con la activación. Publicar o borrar comentarios de un invitado vinculado
usa el bloqueo por cuenta de la activación. El correo se encola al confirmar el commit, con las cuotas
y el reenvío existentes. Se conservan los documentos históricos. Consulta el [contrato](openapi.json)
y los [recorridos HTTP](casos-de-uso.md).

El usuario aprobó íntegramente la implementación y la verificación técnica de 8.4.2. La suite
`mvn clean verify` completó 1.337 pruebas en Atlas sobre `gtog_test`, sin fallos, errores ni omisiones
y con transporte de correo de pruebas. Incluye 11 pruebas de integración dedicadas a estos cambios,
además de la regresión del alta pública, fecha fija, consultas y muro. También pasaron
`git diff --check`, las comprobaciones estáticas de arquitectura y las de OpenAPI versionado y generado.

Las comprobaciones manuales quedan pendientes para 8.4.6. Incluyen el recorrido de interfaz con dos
perfiles de navegador y la comprobación de entrega a un buzón controlado cuando se autorice.
Los pasos están en los [casos de uso](casos-de-uso.md#validación-manual-de-842-con-gtog_app).

Para adaptar `gtog_app` en 8.4.4 y 8.4.5, quedan identificados los documentos que deberá sincronizar:

- [Contrato OpenAPI versionado](openapi.json).
- [Definición funcional](definicion-funcional.md).
- [Casos de uso y comprobaciones manuales](casos-de-uso.md).

Se mantienen los riesgos aceptados de actualizar por correo una
participación de cuenta pendiente y de enumeración indirecta de cuentas activas. Si el proceso cae
entre la confirmación de la transacción y el encolado del correo, la participación queda registrada
y el titular puede solicitar el reenvío. Los [requisitos previos a publicar del bloque 8.3](#bloque-83--requisitos-previos-a-publicar)
incluyen la protección frente al abuso, el tratamiento de credenciales y la restricción de una única
instancia.

8.4.3 reúne la API de Participo bajo `/api/participations`. Autoriza por `Guest.userId`, añade
el índice no único `event_participant_user` y consulta en lotes eventos, respuestas propias y
nombres de anfitrión. Reutiliza respuesta, proyección de invitación, calendario y muro. Solo el
detalle GET muestra votos de la ronda vigente tras el plazo. `PENDING` y `ANSWERED` se calculan
sin historial adicional. Se conserva la ventana de una escritura de muro ya autorizada en
paralelo con una baja o cancelación.

El usuario aprobó íntegramente la implementación y la verificación técnica de 8.4.3. Con esta
aprobación termina el desarrollo del backend del bloque 8.4.

`mvn clean verify` de 8.4.3 pasó en Atlas sobre `gtog_test` con 1.345 pruebas, 0 fallos, 0 errores
y 0 omitidas. Las ocho pruebas de integración dedicadas cubren listado por lotes, activación,
planificación, calendario, privacidad, sesión, CSRF y muro compartido. Pasaron `git diff --check`
y las comprobaciones de arquitectura y OpenAPI versionado y generado. Se usó correo de pruebas.

Las fuentes acumuladas para sincronizar con `gtog_app` en 8.4.4 y 8.4.5 son el
[OpenAPI versionado](openapi.json), la [definición funcional](definicion-funcional.md) y los
[casos de uso](casos-de-uso.md). Cubren vínculo, alta, activación, respuesta y Participo.
Las comprobaciones de ambos recorridos y del correo controlado quedan pendientes para
[8.4.6](casos-de-uso.md#validación-manual-de-843-en-846).

### Eliminación definitiva de eventos (8.4.7)

El usuario aprobó íntegramente la implementación y la verificación técnica del backend.

Criterios de aceptación verificados:

- El anfitrión puede borrar definitivamente un evento propio en cualquier estado. Evento inexistente,
  ajeno o ya borrado devuelve el mismo `404`.
- El `204` requiere commit confirmado de la transacción que elimina el evento y sus filas en
  `responses` y `event_comments`. Un fallo de limpieza revierte el borrado completo. Un resultado
  indeterminado del commit conserva el error técnico. Los enlaces quedan invalidados y el evento
  sale de Organizo y Participo.
- Una inscripción, respuesta o publicación concurrente no deja huérfanos. Una edición tardía no recrea
  el evento. Se conservan las cuentas, otras participaciones y los consumos previos de cuota.
- El DELETE no genera correo. Una entrega autorizada antes del borrado puede terminar después.
- La confirmación visual y las pruebas manuales integrales del borrado corresponden a 8.4.8.
  Los requisitos de publicación de 8.3 siguen pendientes.

Contrato en [OpenAPI](openapi.json), [caso de uso](casos-de-uso.md#uc-8--eliminación-definitiva-de-un-evento)
y [modelo de evento](modelo-evento.md#eliminación-definitiva-del-evento-847).

`mvn clean verify` pasó en Atlas sobre `gtog_test` con 1.370 pruebas, 0 fallos, 0 errores y 0 omitidas.
Las 25 pruebas de integración dedicadas cubren eliminación, rollback y concurrencia. Los doce cruces de
concurrencia ejercitan ambos órdenes entre el DELETE y el alta pública, las dos rutas de respuesta y los
tres accesos al muro. Pasaron OpenAPI versionado y generado, las comprobaciones estáticas de arquitectura
y `git diff --check`. Se usó correo de pruebas.

Para 8.4.8, sincronizar con `gtog_app` el [OpenAPI versionado](openapi.json), la
[definición funcional](definicion-funcional.md) y los [casos de uso](casos-de-uso.md).
El [recorrido HTTP de borrado](../rest-api-delete-event.http) queda como referencia de validación.

### Envío automático de invitaciones (8.4.10)

El usuario aprobó íntegramente la implementación y la verificación técnica del backend.

Criterios de aceptación verificados:

- Publicar `FIXED_DATE` o `DATE_POLL` programa el envío a invitados elegibles con correo. Solo las
  nuevas altas confirmadas en `PUBLISHED` producen sus propios envíos. Las ediciones y las altas
  confirmadas en borrador no disparan correos.
- El alta por lotes es atómica. Se programa después de confirmar la escritura. Un resultado
  indeterminado no programa correos. El rechazo del trabajo y los fallos de transporte conservan
  la publicación o el alta confirmadas.
- El envío manual comparte reservas, cuotas, elegibilidad y transporte. La primera reserva automática
  exige el contador inicial en MongoDB. Las actualizaciones posteriores al SMTP no recrean documentos.
- El contrato conserva rutas, respuestas y esquemas. El panel conserva el significado de `NOT_SENT`.
  La cola es acotada y de mejor esfuerzo. El reenvío manual permite recuperar los casos no procesados
  cuando lo permiten las reglas vigentes. Véase [configuración y métricas](correos-transaccionales.md#programación-automática-de-invitaciones).

`mvn clean verify` terminó con 1.392 pruebas, 0 fallos, 0 errores y 0 omitidas. La suite usó
Atlas exclusivamente sobre `gtog_test` y transporte de correo simulado. Incluye dos pruebas
unitarias del ejecutor y veinte de integración de esta etapa. Los cruces con publicación, alta,
envío manual, cancelación y borrado usan sincronización explícita. Pasaron las comprobaciones
estáticas de arquitectura y `git diff --check`.

El OpenAPI versionado conserva las 51 operaciones. Solo cambian cinco descripciones,
comprobadas contra el OpenAPI generado. La alineación general de los dos documentos,
incluidos errores comunes que añade el contrato versionado, sigue en el backlog.

Para la integración posterior en `gtog_app`, sincronizar [docs/openapi.json](openapi.json),
[docs/definicion-funcional.md](definicion-funcional.md) y [docs/casos-de-uso.md](casos-de-uso.md).
En el último paso de creación y en el alta en eventos publicados, indicar que GTog intenta enviar
el correo automáticamente. Mostrar la confirmación de publicación o alta con independencia del
correo, refrescar el panel y mantener el reenvío manual. La validación con buzón controlado
y la adaptación visual quedan pendientes.

### Eventos con fecha por definir — implementación cerrada

Se incorpora sin alterar los eventos existentes. El paso 1 introdujo `EventType`, la configuración
temporal del dominio y el discriminador `eventType` en Mongo y en las vistas. Ausente equivale a
`FIXED_DATE`; rehidratar documentos antiguos no provoca escrituras de migración. El paso 2 incorpora
borradores `DATE_POLL` con candidatas y plazo obligatorio: alta, consulta y edición de datos generales.
El paso 4 incorpora publicación, vistas públicas, alta por enlace y mensajes con candidatas.
El paso 5 registra y muestra la última disponibilidad de la revisión actual. El paso 6 la resume
en el panel y el listado. El paso 7 muestra votos a los invitados tras el plazo y el paso 8 avisa
al anfitrión. No hay migración ni nuevas dependencias.

Orden de implementación aprobado, con verificación completa antes de cada commit y sin push:

1. **Compatibilidad temporal (cerrada):** tipo explícito, fechas fijas encapsuladas y lectura de documentos antiguos.
2. **Borradores de consulta (cerrada):** entre 2 y 10 candidatas, con tope configurable, id, fecha obligatoria
   y hora opcional, sin fin; plazo obligatorio.
3. **Cambios de candidatas (cerrada):** revisión propia e invalidación lógica al cambiar fechas;
   repetir una configuración o reordenarla no invalida. Se mantienen invitados, tokens, aperturas y cuotas.
4. **Publicación y difusión (cerrada):** publicar sin fecha definitiva y adaptar vistas públicas, alta por enlace y mensajes.
5. **Disponibilidad (cerrada):** respuesta múltiple, incluida lista vacía explícita; última versión, revisión vigente,
   plazos y cambios controlados atómicamente. Una revisión nueva permite volver a contestar.
6. **Seguimiento (cerrado):** totales y personas por candidata, pendientes y no disponibles, sin consultas por evento.
7. **Votos al cierre (cerrado):** mostrar nombres y votos de la ronda vigente en el enlace personal después
   del plazo inclusivo. El anfitrión decide qué hacer con el evento al ver el resultado.
8. **Aviso al anfitrión (cerrado):** correo al vencer el plazo o cuando todos respondan sin enlace público activo,
   una vez por revisión; Clock, reclamación atómica, transporte falso en tests y recorrido manual.

Reglas acordadas: la disponibilidad no equivale a confirmación de asistencia. Editar candidatas
invalida respuestas; si venció el plazo, el anfitrión debe cambiarlo para reabrir la consulta.
Los invitados no proponen fechas. Solo se guarda su última respuesta, sin histórico de versiones.
El aviso va únicamente al anfitrión por correo y no cierra las respuestas anticipadamente; los invitados
ven la elección en la aplicación o se enteran por sus propios medios. Un aviso automático a invitados
queda para una funcionalidad futura. Las protecciones del enlace público, privacidad, límites y cuotas
existentes siguen aplicándose.

### Punto de reanudación anterior, tras el paso 4 — 25 de noviembre de 2026

Este apartado conserva el estado verificado al cerrar el paso 4. El paso 7 se redefinió después;
ver «Votos al cierre» para el alcance vigente. En este punto **los pasos 1 a 4 estaban cerrados
y el siguiente era el 5**.
Aunque la petición de continuidad sitúa el trabajo en la implementación del paso 4, este ya terminó
en `0bd61ee`. No queda una implementación parcial de ese paso ni se ha empezado el 5.

En aquella comprobación, `main` estaba en `0bd61ee` y el árbol estaba limpio. Las cifras
siguientes corresponden a las ejecuciones completas realizadas hasta ese punto.

| Paso | Estado real y evidencia | Cambios y pruebas realizadas |
|---|---|---|
| 1. Compatibilidad temporal | Completado — `024d09a`; 1.089 tests en verde | `EventType`, `EventSchedule` y `FixedDateSchedule`; discriminador ausente leído como FIXED_DATE sin migrar ni escribir al consultar. Tipo expuesto en DTOs propios. `FixedDateScheduleTest` y `FixedDateCompatibilityIntegrationTest`: validación temporal, zona/cambios horarios y recorrido de documentos antiguos. |
| 2. Borradores de consulta | Completado — `1de2721`; 1.147 tests en verde | `CandidateDate` y `DatePollSchedule`, creación y edición de borradores sin inicio/fin, plazo obligatorio, de 2 a 10 candidatas por defecto (`app.events.max-candidate-dates`). Fecha y hora opcional persistidas sin valores ficticios. `DatePollScheduleTest`, `DatePollConfigTest` y `DatePollDraftIntegrationTest`: reglas, configuración, contratos HTTP y BSON. |
| 3. Cambios de candidatas | Completado — `03b9b10`; 1.203 tests en verde | PUT de candidatas con `pollRevision`, distinta de `version`; cambios reales avanzan ronda y limpian selección, reordenar conserva ambas e idéntico no escribe. Guardado con bloqueo optimista. `CandidateDatesTest` y `CandidateDatesIntegrationTest`: revisiones obsoletas/futuras, idempotencia, concurrencia real y conservación de invitados, tokens, aperturas y cuotas. |
| 4. Publicación y difusión | Completado — `0bd61ee`; 1.238 tests en verde | Publicación sin fecha definitiva; proyección pública de candidatas, OPENED, alta pública con filtro de revisión/selección y mensajes de correo/WhatsApp con formato compartido. `DatePollPublicationTest`, `DatePollInvitationComposerTest` y `DatePollPublicationIntegrationTest`: privacidad de cuerpos/logs, salas ocultas, calendario 409, plazo inclusivo, carreras de configuración y apertura concurrente. |
| 5. Disponibilidad | Pendiente; siguiente paso | No existe todavía endpoint ni modelo de disponibilidad múltiple. |
| 6. Seguimiento | Pendiente; depende del 5 | El panel/listado de asistencia actual no calcula disponibilidad por candidata. |
| 7. Votos al cierre | Pendiente en ese momento | La elección de fecha prevista entonces quedó sustituida por la consulta de votos tras el plazo. |
| 8. Aviso al anfitrión | Pendiente; depende de revisión, disponibilidad y seguimiento | No está implementada la detección del cierre ni el envío del aviso por ronda. |

Las cuatro ejecuciones terminaron con cero fallos, errores y omitidos. Sus registros locales, ignorados
por Git, son `execution-logs/date-poll-step-1-final-verify.log`,
`execution-logs/date-poll-step-2-final-verify.log`,
`execution-logs/date-poll-step-3-final-verify.log` y `execution-logs/date-poll-step-4-verify.log`.
Son evidencia histórica; no hay que repetir los pasos ni sus pruebas de reproducción para retomarlos.
Las decisiones detalladas de los pasos 2, 3 y 4 están en §3 y los contratos en los modelos existentes.

**Límite al cerrar el paso 4.** `InvitationViewFactory` descarta respuestas de asistencia para
DATE_POLL y devuelve `canRespond=false`, `canChangeResponse=false` y sin `myResponse`.
El PUT de asistencia no sirve para disponibilidad y rechaza consultas; el calendario de DATE_POLL
da 409 incluso en FINISHED. El alta pública sí admite invitados dentro del plazo mediante
`ResponseAcceptancePolicy`. El filtro Mongo protege tipo, revisión y selección leídos, además de las
condiciones existentes, sin comparar la versión del evento por una apertura de otro invitado.
La invalidación del paso 3 es por revisión: todavía no hay respuestas de disponibilidad que invalidar
ni filtros de lectura/escritura de esas respuestas. La selección preparada no es una funcionalidad cerrada.

**Acción que seguía al cerrar el paso 4:** comenzar el paso 5, no rehacer el 4.
Leer `definicion-funcional.md`, `modelo-evento.md` y `modelo-invitado.md`; revisar los puertos/adaptadores
de `responses`, `ResponseAcceptancePolicy` y las vistas públicas. Introducir la disponibilidad como
concepto propio, sin convertir las candidatas en `ResponseOption`, y su operación pública de respuesta
múltiple (PUT `/api/invitations/{token}/availability`, todavía no existente). Mantener la colección
`responses` y el índice único `(eventId, guestToken)`; concretar el bloque de disponibilidad y su escritura
atómica con revisión antes de incorporarlos. Los pasos 5 a 8 se describen más abajo.

**Dependencias y decisiones que debe respetar el trabajo restante:**

- Paso 5: una respuesta con lista vacía significa «ninguna fecha», distinta de no responder; solo se
  conserva la última versión. La escritura debe impedir que una respuesta de una ronda antigua pise
  la vigente. Una ronda nueva permite responder de nuevo aunque `allowResponseChange=false`.
  Reutilizar el Clock y la política temporal; el plazo es obligatorio e inclusivo, sin fin ficticio.
- Al incorporar disponibilidad, revisar también los consumidores de respuestas: proyección pública,
  elegibilidad para correo/WhatsApp y confirmación/cascada del borrado. Una respuesta de una revisión
  antigua no debe seguir contando como respuesta vigente. Conservar el funcionamiento de FIXED_DATE.
- Paso 6: partir de invitados actuales, ignorar respuestas huérfanas o de rondas antiguas; una persona
  puede contar en varias candidatas. Usar lecturas agrupadas, sin una consulta de respuestas por evento.
- Paso 7: la versión vigente del plan muestra votos al cierre. La decisión de qué hacer con el
  evento pertenece al anfitrión. La disponibilidad no equivale a confirmación de asistencia.
- Paso 8: correo únicamente al anfitrión, al vencer el plazo o si todos respondieron y no hay enlace
  público activo; una vez por revisión. Solo avisar: no cerrar antes ni notificar automáticamente a
  invitados. Clock inyectado, reclamación atómica y transporte falso en tests.
- Mantener las protecciones del enlace público, las cuotas y la exclusión del correo de PUBLIC_LINK,
  los DTOs explícitos, el filtrado de secretos de sala y el saneamiento de errores sin tokens/logs.
- Para los pasos que entonces quedaban, se acordó cubrir dominio sin Spring, servidor real y concurrencia con hilos cuando
  proceda; probar revisión obsoleta, respuesta vacía, límites exactos del Clock y compatibilidad fija.
  Ejecutar Maven en primer plano, una ejecución a la vez, con suite completa verde antes de cada commit.

Los apartados siguientes documentan cómo se concretaron el almacenamiento por revisión y la reclamación del aviso.

`AGENTS.md` ya referencia la definición funcional, este plan, los casos de uso y los tres modelos;
también remite a §2 para esta ampliación. Todas esas rutas existen. No requiere otra copia del plan
ni cambios de referencias para continuar; su tamaño comprobado es 27.698 bytes, inferior a 28 KB.

### Disponibilidad por ronda — paso 5 completado

La suite completa pasó con 1.250 tests, sin fallos, errores ni omitidos. La ejecución está registrada
en `execution-logs/date-poll-step-5-verify.log`. Las pruebas cubren selección múltiple y vacía,
plazo inclusivo, cambios simultáneos, una escritura tardía de otra ronda y elegibilidad para
envíos y borrado. Dos pruebas del paso 4 actualizan el indicador que antes era provisional.

El PUT público `/api/invitations/{token}/availability` recibe `pollRevision` y `candidateDateIds`.
Una lista vacía indica que ninguna fecha sirve. GET y PUT muestran `myAvailability` solo cuando la
respuesta corresponde a la revisión vigente. Reutilizan la política temporal y los indicadores de la
invitación. La asistencia de fecha fija conserva su contrato.

Mongo guarda el bloque `availability` en `responses` con el índice único existente. La actualización
atómica admite una revisión superior a la almacenada y, si se permiten cambios, la misma. Una ronda
obsoleta no sobrescribe una más nueva. Como la revisión del evento y su respuesta viven en colecciones
distintas, una edición concurrente puede dejar persistida una respuesta obsoleta que queda invisible.
El servicio relee el evento y devuelve 409 si detecta un cambio de ronda durante el PUT. La limpieza
por borrado del invitado retira respuestas vigentes u obsoletas. Los envíos y la confirmación de borrado
solo consideran la revisión vigente.

### Seguimiento de disponibilidad — paso 6 completado

La suite completa pasó con 1.254 tests en `execution-logs/date-poll-step-6-verify.log`.
La integración comprueba el desglose de la ronda vigente, la privacidad y ausencia de
escrituras del panel, y la lectura agrupada en un listado de ambos tipos.

El panel añade `availability` a `DATE_POLL`. Expone las candidatas en el orden del
anfitrión, cuántas personas están disponibles y quiénes son. Una selección vacía
cuenta como respuesta y distingue a quien no puede en ninguna fecha de quien aún
está pendiente. Se ignoran respuestas de rondas anteriores o de invitados retirados.
El listado usa los mismos criterios de ronda, con hasta una lectura agrupada por
tipo de evento. El contrato de fecha fija se conserva.

### Votos al cierre — paso 7 completado

La suite completa pasó con 1.255 tests en `execution-logs/date-poll-step-7-verify.log`.
La prueba con servidor real comprueba el límite inclusivo, la revisión vigente, la privacidad
y la ausencia de resultados en la vista previa pública.

El paso 7 se reorientó por decisión del usuario. GTog recoge disponibilidades y
muestra el resultado, y el anfitrión decide qué hacer con el evento. En esta ampliación
no hay selección de fecha definitiva, adaptación del calendario ni cambios de acceso
a la sala. Se conserva el campo de selección preparado por pasos anteriores.

El GET personal muestra `pollResults` solo cuando el Clock supera el plazo en la zona
del evento. A la hora exacta del plazo todavía se puede votar, según las reglas de
escritura. El resultado usa una lectura agrupada y el mismo filtro por revisión del
panel. Expone solamente nombre, `answered` y candidatas marcadas por invitado actual.
El enlace público de alta no muestra votos. No se envían avisos a invitados.

### Aviso al anfitrión — paso 8

**Implementación verificada.** La suite completa pasó con 1.261 tests en
`execution-logs/date-poll-step-8-verify.log`. Los ocho pasos quedan cerrados.
El recorrido con SMTP real está preparado y sigue pendiente de ejecución manual.

Una tarea periódica revisa consultas publicadas con alguna ronda sin reclamar. Usa el
reloj inyectado y, para un aviso previo al cierre, exige al menos un invitado actual,
todos con voto vigente y sin enlace público activo. Una lista vacía cuenta como voto.
Después del plazo inclusivo se puede avisar aunque quede alguien pendiente o siga activo
el enlace público. El aviso previo no cierra la votación ni muestra los votos antes de tiempo.

Se usa el correo verificado del anfitrión y el transporte existente, sin tocar
las cuotas de invitaciones ni de autenticación. Mongo reclama la ronda en una escritura
que compara revisión, estado y versión leídos. Conserva la marca al rehidratar y editar.
Una revisión nueva puede recibir su propio aviso. Si el proveedor falla o el proceso se
interrumpe tras reclamar, no se reintenta: puede perderse el aviso, pero no se intenta
enviarlo dos veces. Los logs no incluyen correos ni tokens.

`app.events.poll-notice-enabled` vale true por defecto y se desactiva en el perfil test.
`app.events.poll-notice-interval=PT1M` es el retraso inicial y entre exploraciones
terminadas. No se notifica a los invitados. Hay un recorrido SMTP manual en §1.
El botón «Ver resultados» apunta a `<app.public-base-url>/events/{id}/tracking`.
Sin sesión, Angular redirige a `/login` y después abre `/events`. Se puede volver a abrir el enlace
tras iniciar sesión para llegar al seguimiento.

### Ajustes de fecha fija y ubicación para Angular

- FIXED_DATE admite fecha de inicio y zona, con hora de inicio y fin opcionales. Se conservan
  los formatos anteriores de escritura y lectura HTTP y la lectura de Mongo sin migración.
- El cierre exclusivo usa el instante de fin informado o el comienzo del día siguiente a la
  fecha de fin disponible, o a la fecha de inicio si falta fin. El plazo inclusivo puede cerrar
  antes. La política es común a respuestas y altas públicas. La transición automática a
  FINISHED sigue en D-FINISHED.
- HOURS_BEFORE exige hora de inicio en FIXED_DATE. DATE_POLL conserva sus reglas.
- Venue exige nombre y dirección. Las coordenadas son opcionales y deben ir en pareja y en
  rango. El identificador externo y las indicaciones son opcionales. La edición rechaza
  un lugar enviado para ONLINE.
- El calendario exporta fechas sin hora como fechas de día completo; los mensajes y las vistas
  conservan la precisión original. Los esquemas y ejemplos están en [OpenAPI](openapi.json).

### Aplazado

- **Telegram.** Sin endpoint. El enlace `t.me/share/url=` del diseño original está mal formado y la hipótesis
  de que abre un selector de chat y no un contacto concreto sigue sin verificar.
- **Frontend Angular.** Desarrollo en el repositorio `gtog_app`. Notas del backend en §8.

---

## 3. Decisiones tomadas

### Borradores con fecha por definir — paso 2

- `eventType` es explícito e inmutable. Omitirlo al crear conserva `FIXED_DATE`. `DATE_POLL` lleva
  `datePoll.candidateDates`; no admite inicio/fin definitivos ni opciones de asistencia no vacías.
- Candidatas con id generado, fecha obligatoria y hora de inicio opcional, sin hora de fin, en el orden
  configurado y con la zona del evento. No se repite una fecha aunque cambie la hora. Entre dos y
  `app.events.max-candidate-dates` (10 por defecto; configuración menor de 2 impide el arranque).
- El plazo es obligatorio en todas las escrituras de consultas. Creación, edición general y plazo
  específico comparten validación de dominio. No se compara con un inicio definitivo inexistente.
- El límite de candidatas se aplica al crear y reemplazar; reducirlo no impide leer datos existentes. Persistencia
  embebida con fecha/hora como texto ISO, sin instantes auxiliares ni migración de eventos fijos.
- La validación web condicional conserva el 400 anterior al faltar inicio/fin en fecha fija. Las reglas
  de candidatas y plazo dan 422. Modalidad, propiedad, CSRF y correo verificado mantienen sus reglas.
- Editar datos generales de una consulta conserva ids, fechas, horas e intención pública; se incluye
  `eventType=DATE_POLL` en el PUT. Las candidatas cambian por su endpoint específico (paso 3);
  desde el paso 4 las consultas se publican sin fechas definitivas.

### Publicación y difusión de consultas — paso 4

- Publicar DATE_POLL conserva candidatas, revisión, invitados y cuotas; no crea inicio, fin ni opciones
  de asistencia. La intención del enlace público genera su token en la misma escritura de publicación.
- Invitación y vista previa de alta usan una proyección pública propia de candidatas/revisión, sin
  contactos ni metadatos de Mongo. Inicio/fin e instantes definitivos se omiten. OPENED sigue siendo
  atómico y solo en PUBLISHED; CANCELLED/FINISHED conservan sus vistas con la sala oculta.
- Hasta el paso 5, canRespond/canChangeResponse son false y no hay myResponse en consultas. El PUT
  de asistencia devuelve 409 sin escribir. El calendario sin fecha definitiva devuelve 409 saneado,
  también en FINISHED; el calendario de fecha fija conserva su comportamiento.
- ALWAYS conserva su regla. HOURS_BEFORE se oculta sin un inicio definitivo; ON_CONFIRMATION sigue
  sin tratar la disponibilidad como confirmación de asistencia. La vista previa solo muestra plataforma.
- El alta pública usa el plazo obligatorio, inclusive, sin fin ficticio. Su filtro añade tipo, revisión y
  selección a zona/plazo/fin y a los topes y contactos. Una carrera de configuración devuelve JOIN_CLOSED;
  una apertura concurrente no bloquea porque no se compara version. Revisión ausente equivale a cero.
- Correo y WhatsApp comparten formato temporal: candidatas, horas opcionales, zona y plazo; sin línea
  de fin ni secretos de sala. Se mantienen transporte falso en tests, privacidad, cuotas y límites; las
  invitaciones PUBLIC_LINK siguen excluidas del correo. La cota WhatsApp de 2000 no cambia.
- Se adaptan solo las dos expectativas temporales del paso 2 que exigían bloquear publicación:
  DatePollScheduleTest y DatePollDraftIntegrationTest; conservan las comprobaciones de integridad.
  Las pruebas de mensajes de fecha fija no se modifican.

### Cambios de candidatas — paso 3

- PUT /api/events/{id}/candidate-dates recibe `{pollRevision,candidateDates:[{id?,date,startTime?}]}`.
  Sesión, CSRF y propiedad en aplicación. DRAFT/PUBLISHED, sin convertir eventos de fecha fija;
  CANCELLED/FINISHED dan 409. Conserva validaciones de cantidad, fechas únicas y horas opcionales.
- `pollRevision` arranca en cero, también si falta en Mongo, y es distinta de `version`. Un cambio real
  de fecha/hora, alta o baja avanza una ronda y quita la selección. Los ids conocidos se conservan;
  sin id se reutiliza la misma fecha/hora o se genera uno. No se guarda historial.
- Idéntico es no-op sin escritura. Reordenar guarda el orden, conservando revisión y selección.
  Una edición obsoleta que cambia las candidatas da 409; repetir un cambio ya aplicado con la revisión
  anterior sigue siendo idempotente. Una revisión futura siempre da 409; ausente/negativa, 422.
  Una candidata ya eliminada en una pantalla antigua da 409, no el 422 de un id desconocido con revisión actual.
- Se usa guardado completo con @Version. El 409 concurrente es seguro y el cliente reintenta tras
  recargar. Invitados, tokens, aperturas y cuotas se conservan. Editar datos generales o el plazo no
  reinicia la ronda ni la selección; los campos nuevos se conservan en el mapper.
- La invalidez de disponibilidades se define por revisión. Cambiar candidatas no reescribe respuestas; el paso 5 aplica la revisión al escribir y consultar disponibilidades.
  `selectedCandidateDateId` queda preparado y se limpia al cambiar candidatas; queda reservado sin operación de selección.
- Cambiar candidatas no prorroga el plazo. El anfitrión puede fijar un nuevo plazo obligatorio también
  en PUBLISHED cuando se trata de una consulta, sin depender de un inicio definitivo inexistente.

### R12 — Verificación de correo y recuperación de contraseña

R12 introdujo sesión de servidor, verificación previa a crear eventos y recuperación por correo.
El bloque 8.2 sustituye el registro con contraseña y el bypass local de R12 por activación previa al login.
Las reglas operativas y de persistencia vigentes están en el [modelo de usuario](modelo-usuario.md).
Se conservan los fragmentos de URL, las cuotas de autenticación separadas, el ejecutor acotado y
la puerta de creación consultada desde MongoDB. El login rota y registra la sesión sin renovar XSRF-TOKEN.
La recuperación expira las sesiones antes de limpiar los tokens y coordina el cambio de credenciales
con el login mediante un conjunto fijo de bloqueos en la instancia.


### Producto

**Alta por enlace público (RF-2.19).** Alta inmediata sin aprobación: nombre obligatorio y contacto opcional.
El anfitrión puede fijar intención en DRAFT, pero el enlace solo nace al publicar, en la misma escritura.
En PUBLISHED se activa idempotentemente, se desactiva destruyendo el token y se reactiva con otro distinto.
token != null implica enabled=true y status != DRAFT; al cancelar o finalizar se conserva inerte.
GET del interruptor permite consultar el enlace conservado; PUT en CANCELLED/FINISHED devuelve 409.
La vista pública cerrada sigue dando 200 con canJoin=false; POST da JOIN_CLOSED, salvo cookie válida:
En el flujo original, ALREADY_JOINED se comprobaba antes de la ventana. Desde 8.4.2, la cookie identifica la participación propia para actualizarla en plazo.

Tope configurable app.guests.public-link-max=25, dentro de app.guests.max-per-event=500, ambos dentro
de la escritura atómica. La política temporal es ResponseAcceptancePolicy con Clock, sin duplicación.
Si cualquier contacto normalizado ya existe, se descartan ambos en silencio antes de escribir, nunca se
devuelve el enlace existente. Conflicto conocido y camino normal usan la misma lectura/escritura; ante
una carrera, solo un reintento sin contactos. PUBLIC_LINK no recibe correo de gtog (UNVERIFIED_CONTACT),
ni siquiera tras editarlo, sin consumir cuota o reserva; WhatsApp sí se permite con teléfono.
source ausente = HOST y joinedAt solo para PUBLIC_LINK, sin migración. Ver los modelos para cookie y API.
La mutación que admitía cookies de un HOST o de un PUBLIC_LINK ajeno hizo fallar ambos casos y quedó
restaurada; no se versiona. Las pruebas parametrizadas de precedencia usan servidor real, sin csrf() de MockMvc.

**El invitado no crea cuenta; el token es su credencial.** Cualquier fricción de registro baja la tasa de
respuesta. El coste es que la seguridad del enlace es toda la que hay, y por eso el token es aleatorio, largo
y nunca derivado de otros datos.

**WhatsApp es envío asistido, no automático.** Ninguna plataforma permite a terceros enviar mensajes sin una
cuenta de empresa verificada, plantillas aprobadas y coste por mensaje, ni expone la lista de contactos. Lo
que funciona es la agenda del teléfono y el enlace compartible. El mensaje sale de la cuenta del anfitrión:
por eso, a diferencia del correo, no tiene cuota ni reservas, y `SENT` es una declaración suya
(D-WHATSAPP-TRUST).

**El correo sí sale de la infraestructura de gtog**, así que lleva reservas atómicas por invitado (3 envíos,
1 hora entre envíos) y una cuota por anfitrión (100 cada 24 horas), configurables. Texto plano fijo en
español, un destinatario, sin Reply-To y con un pie que identifica al anfitrión. Nunca incluye la URL de la
sala. `SENT` significa aceptado por el proveedor, no entregado.

**Las opciones de respuesta las define el anfitrión.** Convierte un enum fijo en datos. A cambio, el modelo
conserva la identidad de cada opción al renombrarla, porque las respuestas la referencian.

**Un evento es presencial o en línea, nunca ambos.** El híbrido obliga a que la respuesta indique el canal de
asistencia, lo que acopla ubicación y opciones.

**La fecha la fija el anfitrión.** La ampliación de consulta de disponibilidad entre candidatas está aprobada
y en desarrollo (§2); no seleccionará automáticamente una ganadora ni confundirá disponibilidad con asistencia.

**El plazo de respuesta aplica a toda escritura** y se interpreta en la zona del evento. El anfitrión lo
cambia en DRAFT o en PUBLISHED antes del inicio, y nunca puede ser posterior al inicio, de modo que no se
puede reabrir un evento terminado ni volver a mostrar la sala de uno cerrado. Se descartó permitir cambiarlo
después del evento: la idea era alimentar el muro social, y el muro depende de estar invitado, no de la
asistencia.

**El acceso al muro social depende de estar invitado**, no de haber respondido ni confirmado. La confirmación
solo gobierna la visibilidad del enlace de la sala en `ON_CONFIRMATION` y exige una opción con
`countsAsAttendance = true` que siga vigente. Se aplica el mismo criterio al calendario y al contador
de asistentes.

**En fecha fija, cada invitado tiene una respuesta con una o varias opciones.** El PUT sustituye
toda la selección. MongoDB escribe solo el array canónico. Lee el valor singular cuando falta el
plural y aplica esa misma precedencia al proteger opciones usadas. Un plural presente e inválido es
un error de almacenamiento, sin recurso al valor anterior. Es una evolución sin migración masiva.

**El correo que el invitado deja al responder se mantiene, opcional y sin uso.** Nunca se muestra al
anfitrión ni a otros invitados. Cualquier uso futuro exige aprobación expresa y confirmar la dirección antes
de escribirle, porque la operación pública acepta cualquier dirección sin que su dueño lo sepa.

**Una opción con respuestas no puede eliminarse ni cambiar su `countsAsAttendance`** en un evento publicado:
cambiaría retroactivamente quién está confirmado y quién ve el enlace.

**Sin plantilla de mensaje editable** en el MVP. Un motor de plantillas es un cambio aparte.

### Arquitectura y datos

**Hexagonal.** El dominio no lleva anotaciones de framework, y el modelo de dominio y el documento de
persistencia son clases distintas con un mapper en medio. Es la concesión que casi todo el mundo hace para
ahorrarse el mapeo y la que vacía la arquitectura. Un hexágono por contexto: `event` (que incluye a los
invitados, porque no tienen vida independiente del evento y comparten agregado y documento) y `user`.

**La autorización de recursos vive en la capa de aplicación**, no en anotaciones del controlador. Es una
regla de negocio y debe poder probarse sin Spring. Un evento ajeno da 404, no 403.

**MongoDB con colecciones separadas por patrón de escritura**, no por entidad: `users`; `events`, con
opciones e invitados embebidos; `responses`, un documento por respuesta de invitado, que es la escritura
concurrente que justificó separarlas; las escrituras concurrentes sobre `events` (aperturas, reservas de
envío, confirmaciones) son parciales y atómicas. `event_comments` es independiente para permitir paginar el
muro sin cargar el agregado. Desde 8.4.7, publicar un comentario usa una transacción con coordinación
sobre el evento para impedir huérfanos. Publicar un evento modifica un solo documento con control
optimista. El envío automático de 8.4.10 se programa después de confirmar esa escritura.

**Las respuestas van fuera del evento.** Embebidas, veinte invitados contestando a la vez se pisarían.

**`ANSWERED` no se almacena, se deriva** de la existencia de la respuesta. Responder solo escribe en
`responses`. Las transacciones cubren reprogramación, alta y respuesta, lecturas coherentes y el alta de comentarios y el borrado definitivo de 8.4.7. Los contadores del panel parten de `guests[]` y buscan su
respuesta, nunca cuentan documentos de `responses`: una respuesta huérfana no infla los totales.

**La unicidad se impone con índices, no con código.** Un invitado por token, una respuesta por invitado y
evento, un correo por usuario. Las comprobaciones previas fallan bajo concurrencia.

**Las escrituras sobre un invitado son parciales y atómicas**, con `$elemMatch`, condiciones dentro del filtro
e incremento de `version`, nunca un `save()` del evento completo. Mismo criterio para `users`. Así una
apertura concurrente no bloquea al anfitrión, y un `save()` con una versión anterior falla con 409.

Las escrituras sobre un invitado no comparan la versión esperada. Antes, el alta, la edición y el borrado
devolvían 409 si otro invitado abría su enlace entre la lectura y la escritura. Corregido en `9e929d4` y
`65ab6ec`.

**Alta en lote, todo o nada.** Una sola actualización con $push/$each, ausencia de contactos normalizados y
tokens, y capacidad comprobada dentro del filtro. app.guests.max-batch=100 y app.guests.max-per-event=500;
el segundo límite también se aplica al alta individual, con 409 y code=CAPACITY_EXCEEDED. No hay altas dentro
de POST /api/events. Rechazar no modifica el documento ni version, y el orden de alta es el de la petición.
El acceso de anfitrión exige una cuenta activa. El alta de invitados conserva la comprobación de propiedad del evento.

El endpoint usa @RequestBody normal: cuerpo ausente/ilegible → 400 del framework antes de comprobar propiedad;
con JSON válido, propiedad → 404, estado → 409, lista vacía/null o excesiva → 422, todos los errores de elemento
→ 422, duplicados contra el evento y capacidad → 409. No se difiere la deserialización. Los duplicados internos
marcan ambos índices. Éxito y rechazos del lote llevan no-store exacto; errores con detail e instance constantes
y solo index/code, nunca contactos ni nombres. La respuesta 201 reutiliza el DTO individual, sin cambiar las
cabeceras del endpoint individual. CSV y agenda futuros reutilizarán el lote; no forman parte de esta entrega.

**La cascada del invitado retira primero al invitado y después su respuesta.** Sin transacción: si falla la
limpieza queda una respuesta inalcanzable, nunca una respuesta perdida con su invitado vivo.

**Las fechas se guardan como hora local más zona**, y el instante se calcula al leer. Si cambian las reglas
horarias de un país, un instante almacenado dejaría de corresponder a la hora prevista.

**Sin herramienta de migraciones.** Mongock no tiene compatibilidad confirmada con Spring Boot 4. Los índices
se crean en el arranque con un componente idempotente.

### Seguridad y errores

**Sesión de servidor con cookie `HttpOnly`, no JWT.** El único cliente es Angular. Una cookie `HttpOnly`
elimina la exfiltración por XSS y es más difícil de hacer mal que un JWT en el navegador. Reversible cuando
exista la app móvil.

**Fijación de sesión en R5.** El login de R5 no rotaba el id de sesión (fijación de sesión). Corregido en
8252fe8, junto con el registro de sesiones para poder invalidarlas por usuario.
La auditoría posterior quitó temporalmente la rotación y el registro por separado: fallaron sus tests
de rotación e invalidación, respectivamente; ambas condiciones se restauraron sin versionar la mutación.
Con servidor real se comprueba también el cambio A→B usando la misma cookie: el id antiguo deja de servir,
invalidar A no afecta a B e invalidar B sí lo rechaza. Logout y expiración eliminan los ids del registro.

**CSRF.** Login y registro lo conservan. Solo se excluyen las peticiones a `/api/invitations/**` sin sesión
autenticada. Cualquier escritura con sesión, incluidas las de Participo y las de invitación, exige el
valor crudo de la cookie `XSRF-TOKEN` en la cabecera. Un rechazo CSRF es 403.

**Rutas públicas:** `/api/invitations/**`, `GET /actuator/health` y los POST de registro, login,
activación, reenvío de verificación y recuperación. Actuator solo expone salud y oculta sus detalles
y componentes. El OpenAPI generado y Swagger UI están habilitados únicamente con el perfil
`local`. El contrato versionado sigue en `docs/openapi.json`.
El resto de los controladores exige sesión. `POST /api/auth/logout` lo atiende un filtro antes
de la autorización y responde 204 con CSRF válido incluso sin sesión previa.
Participo exige sesión y verifica el vínculo en el servidor. Un evento inexistente, ajeno, borrador o
con participación eliminada devuelve el mismo 404.

**El enlace de la sala se filtra en el servidor.** Si viajara en la respuesta confiando en que Angular no lo
pinte, sería legible desde las herramientas del navegador. Solo se devuelve con el evento publicado y
cumpliéndose la regla.

**Los tokens nunca aparecen en logs, errores ni cuerpos ajenos.** Las respuestas con credenciales llevan
`Cache-Control: no-store` exacto, y los tests lo comparan con el valor completo para no pasar con las
cabeceras anti-caché que Spring Security añade por defecto.

**Errores HTTP.** Los handlers de seguridad escriben 401 y 403 como `ProblemDetail` sin `sendError`. Un error
resuelto con `sendError` despacha a `/error`, donde un anónimo termina en 401. El advice MVC extiende
`ResponseEntityExceptionHandler` y fija un detalle por estado, `instance` constante (`/api/invitations` o
`/api/errors`) y `no-store`, sin datos de la petición. Un fallback `Exception → 500` registra solo la clase y
un identificador de correlación. No se aplica `dispatcherTypeMatchers(ERROR).permitAll()`: el cuerpo por
defecto de Boot incluye la ruta pedida, y en las invitaciones esa ruta lleva el token.

**Alcance de los errores saneados.** Instancia constante y detalle fijo en `/api/invitations/**`, en los
errores de seguridad y en el advice MVC. En invitaciones lo garantiza el punto único
`InvitationProblemDetailAdvice`: se ejecuta después de que Spring rellene `instance`, reconstruye cada
ProblemDetail sin datos de la petición y fija `Cache-Control: no-store` exacto. Admite únicamente code y
errors con claves y valores de lista blanca; ninguna extensión arbitraria. En errores del alta pública
elimina Set-Cookie: un 406 tras preparar un 201 podía heredar la cookie. La negociación JSON se hace ahora
antes del alta y el test compara también el BSON completo para demostrar que no escribe. Conserva solo
detalles constantes conocidos; los nuevos reciben uno fijo por estado. Los filtros de seguridad escriben
su ProblemDetail directamente. Solo los errores de dominio de las rutas del anfitrión admiten detalle
variable e instancia derivada de su ruta; nunca contactos de otras personas. Los errores de correo
inválido y ya registrado ya no repiten la dirección aportada (422 y 409, respectivamente).

Spring rellena instance con la ruta cuando un ProblemDetail no la fija; un handler genérico de dominio
exponía el token en /api/invitations/**. Corregido con un punto único de saneamiento.
Las excepciones de dominio al reconstruir un evento desde Mongo se envuelven en
`StoredDataIntegrityException`: son 500 con detalle fijo, no 422 del cliente. Se registra únicamente la
clase del fallo, la correlación y el id del evento, sin mensaje, causa, token ni datos.
Las pruebas con servidor real cubren las tres rutas públicas originales, además de GET/POST join,
y errores 400, 404, 405, 406, 409, 415, 422 y
500, incluido un error de dominio genérico en cada ruta. Desactivar temporalmente el punto único hizo
fallar los seis casos esperados; quedó restaurado.

### Convenciones

Código, rutas e identificadores en inglés; documentación y comentarios en español. Jakarta valida formato; las
reglas de negocio se validan en el dominio y salen como 422. Sin Lombok. Tests de integración contra una base
de datos real, nunca embebida. Se trabaja por rebanada vertical, directamente sobre `main` hasta el primer
despliegue, por decisión del usuario. Entonces se reconsiderará el uso de ramas `feat/` y `fix/`.

---

## 4. Decisiones pendientes

| Decisión | Bloquea | Notas |
|---|---|---|
| RF-3.9: notificar un cambio de ubicación tras publicar | Edición publicada y enlace actualizado | La notificación automática sigue fuera del alcance |
| Causa del emoji roto en WhatsApp | Nada | Medir con `searchParams.get("text")`; ver §5 |
| Remitente `gtog@gtog.es`: buzón con alguien detrás, o `no-reply@` | Nada | El cuerpo dice que no admite respuestas |
| `FINISHED`: automático por fecha o manual | Nada | D-FINISHED |
| Eliminar un borrador | Nada | D-DELETE-DRAFT |
| Telegram | Nada | Verificar primero su enlace |
| Uso futuro del correo de la respuesta | Nada | Aprobación expresa y doble confirmación |
| Gestión futura de invitados PUBLIC_LINK | Nada | Verificar su contacto o convertirlos en invitados normales; editar no cambia source ni permite el correo |

---

## 5. Observaciones abiertas

**Emoji en WhatsApp.** En una prueba manual, el emoji del título llegó como un carácter de reemplazo mientras
las tildes y el guion largo llegaron bien. El mismo título se vio correcto en el asunto y el cuerpo del
correo. Causa sin determinar: la codificación de la URL de `wa.me` en nuestro código, o cómo WhatsApp
interpreta el parámetro. Medir `new URL(url).searchParams.get("text")` sobre la URL final y compararlo con
`message`. Si el defecto es nuestro, añadir un test sobre la URL final con 🎉, 👨‍👩‍👧‍👦, 🇪🇸 y 👍🏽. La
prueba manual se rehízo sin emoji en el título.

**Límite de longitud de `wa.me`.** La cota de 2000 caracteres sobre la URL final es conservadora y no está
verificada contra WhatsApp. Un emoji ocupa unos 12 caracteres al codificarse, así que un título con muchos
puede disparar `MESSAGE_TOO_LONG` para todo el evento.

---

## 6. Deuda técnica abierta

| # | Deuda | Consecuencia |
|---|---|---|
| D-BOUNCES | No se procesan rebotes ni quejas del proveedor | `SENT` es aceptado, no entregado; direcciones inválidas dañan la reputación del dominio |
| D-REGISTER-RATE-LIMIT | Registro y login sin límite de peticiones | Abuso de creación de cuentas; las cuotas de correo no lo sustituyen |
| D-RATE-LIMIT | Rutas públicas de invitación sin límite | La entropía del token impide adivinarlo, no el tráfico repetido sobre un enlace conocido |
| D-PUBLIC-JOIN-ABUSE | Alta pública sin límite por IP | Se pueden gastar las 25 plazas desde fuera de un navegador; la cookie no lo impide. Bloqueador junto a D-RATE-LIMIT |
| D-REFERRER | Política de `Referer` del frontend | La página del invitado lleva el token en la URL: debe servirse con `Referrer-Policy: no-referrer` |
| D-SECURE-COOKIE | `JSESSIONID` sin `Secure` en desarrollo | Verificar que Boot lo activa detrás de HTTPS |
| D-WHATSAPP-TRUST | `SENT` por WhatsApp es declarativo | Límite aceptado; mostrarlo en el frontend |
| D-EMAIL-NOT-SENT | La cita al responder no se envía | Sin rebanada aprobada; el correo de la respuesta no se usa |
| D-ORPHAN-OPTION | Un invitado puede responder con una opción mientras el anfitrión la elimina | La opción histórica queda en el panel con `known=false` y suma en el total de selecciones. Solo las opciones vigentes cuentan para el desglose y la asistencia |
| D-LIST-SCALE | El listado calcula contadores en memoria, sin paginar | Una sola consulta de respuestas evita N+1 pero no limita el volumen |
| D-FINISHED | Ningún mecanismo lleva un evento a `FINISHED` | La regla "no responder tras el fin del evento" cubre el hueco |
| D-DELETE-DRAFT | No se puede eliminar un borrador | Tampoco cancelarlo |
| D-5 | Integraciones sobre `gtog_test` | El Mac usa Atlas y no ejecuta dos sesiones de prueba en paralelo sobre la base compartida. En GitHub Actions, la misma suite con perfil `test` usa un Replica Set MongoDB efímero de un nodo por ejecución, con correo simulado. Las pruebas conservan sus perfiles declarados y no usan Atlas en CI. |
| expectedVersion | El parámetro expectedVersion de addGuest se conserva por compatibilidad con los tests, pero el adaptador no lo utiliza: delega en addGuests | Retirar la firma obsoleta cuando se autorice; no vuelve a introducirse como condición de escritura |
| D-6 | Sin herramienta de migraciones | Sin cambio de esquema versionado hasta que haya datos reales |

**Saldadas:** D-1 y D-2 (seguridad y `hostId`, R5), D-3 (índice de `guests.token`, R6), D-4 (indicador de
salud de Mongo), D-7 (opciones en eventos publicados, R8), D-CONFIRMED-LINK (R8) y D-ERROR-FORMAT.

### Límites conocidos, no deuda

- **Cookie de alta:** es fricción, no una barrera. Quitarla, usar otro nombre o cliente permite otra alta;
  el tope público acota el daño por evento. Solo reconoce un PUBLIC_LINK vivo del mismo evento.
- **Origen inmutable al editar:** un invitado PUBLIC_LINK sigue excluido del correo de gtog aunque el
  anfitrión cambie después su contacto. Verificarlo y convertirlo en normal es gestión futura, no implementada.

- **Ventana del alta por enlace:** se comprueba con la lectura previa y el Clock. El filtro Mongo verifica
  que plazo, fin y zona siguen siendo los leídos, pero no reevalúa el reloj. Si el cierre se alcanza entre
  esa comprobación y el alta, el invitado puede quedar creado y no poder responder después (409).

- **Responder mientras se envía:** hay una ventana entre la última lectura y el SMTP. Sin transacciones entre
  Mongo y el proveedor, no se puede garantizar exclusión absoluta. Solo se prueba con un spy.
- **SMTP aceptado y fallo al registrar `SENT`:** se informa `SENT` con `recorded=false`, no se reenvía y el
  panel puede mostrar `NOT_SENT`. Un reenvío posterior puede duplicar el correo, acotado por el tope de 3.
- **Compensación fallida al llegar al máximo de 3:** esperar el intervalo no libera el tope. Requiere
  intervención manual; el log `EMAIL_SEND_COMPENSATION_FAILED` la delata. Sin recuperación automática.
- **Errores que genera Tomcat antes de llegar a Spring** siguen viéndose como 401 para un anónimo.
- **Logs en DEBUG:** con `org.springframework.web` en DEBUG o `spring.mvc.log-resolved-exception`, la ruta de
  invitación con su token puede aparecer en los logs del framework.
- **Invalidación de sesiones:** implementada con SessionRegistry desde el commit 1 de R12, válida solo
  con una instancia y sesiones en memoria. El filtro rechaza cada sesión expirada en su siguiente acceso.
- **Versión y escrituras completas:** editar evento, opciones, candidatas, publicar y cancelar reescriben el documento
  completo y mantienen la comparación de versión esperada. Una apertura concurrente puede causar 409: es el
  resultado seguro y el cliente reintenta. Las escrituras parciales de invitado no necesitan esa comparación;
  alta individual, lote, edición y borrado ya no la usan. Todas siguen incrementando version para proteger los save completos.
- **Edición y borrado de invitados:** dos pestañas sobre la misma ficha son de última escritura. Una respuesta
  que llega entre la comprobación y la retirada se borra después del invitado, aunque no se hubiera confirmado.
  Si el invitado desaparece antes de retirarlo, devuelve 404 y no se limpia su respuesta.
- **Registro pendiente:** conserva el primer nombre inscrito para ese correo. El titular puede activar
  la cuenta usando el enlace que recibe, aunque otra persona la haya inscrito. El registro y el reenvío
  responden uniformemente y no revelan si el correo existe.
- **Cola de recuperación:** forgot-password no puede limitarse por dirección para correos inexistentes,
  porque no hay documento donde guardar el contador. Un anónimo puede llenar la cola del ejecutor con
  direcciones inventadas y hacer que se pierdan correos legítimos. Se mitiga con el límite por IP
  (D-REGISTER-RATE-LIMIT), que es bloqueador de despliegue.
- **Correo de autenticación:** una caída del proveedor de correo gasta intentos del límite de autenticación
  del usuario. La reserva se conserva, se registra clase y correlación y no hay reintentos automáticos.
- **Lote cancelado a mitad:** la confirmación de WhatsApp devuelve 409 conservando las marcas previas. Es
  aceptable porque la operación es idempotente.

---

## 7. Bloqueadores de despliegue público

### Bloque 8.2 · Aprobado y cerrado

- Revocación de sesiones tras cambiar credenciales, incluso ante fallo de limpieza de tokens. Se coordina
  con el login para rechazar autenticaciones basadas en el hash anterior.
- Registro y reenvío uniformes. La cuenta pendiente se activa en una escritura al establecer la contraseña
  definitiva con el token del correo. Cuentas verificadas existentes preservadas. Bypass local retirado.
- Validación del máximo BCrypt de 72 bytes UTF-8 antes de usar tokens de activación o recuperación.
- Actuator público limitado a salud sin detalle. Swagger UI y OpenAPI generado desactivados por defecto
  y habilitados con el perfil `local`. Contrato versionado disponible.
- `mvn clean verify` completado contra `gtog_test` con 1.312 pruebas, cero fallos, errores u omisiones,
  y transporte de correo simulado. Pasaron las comprobaciones estáticas de arquitectura, OpenAPI
  y `git diff --check`. El usuario confirmó el resultado satisfactorio de las pruebas funcionales
  con `gtog_app` actualizado y aprobó definitivamente las correcciones.

Recorrido manual de referencia para futuras regresiones: registrar desde un navegador sin sesión, activar desde
otro navegador con el enlace del correo y entrar con la nueva contraseña. Probar un 422 de longitud
UTF-8 sin perder el enlace, un reenvío y la recuperación desde dos sesiones. Comprobar la disponibilidad
de Swagger con y sin `local` y la respuesta pública de salud. La parte de correo real se ejecuta en
desarrollo, con un buzón controlado y autorización para el envío.

### Bloque 8.3 · Requisitos previos a publicar

Infraestructura inicial de 8.3.1 y 8.3.2 cerrada. La primera publicación del
backend en GHCR está verificada y el despliegue del MVP sigue pendiente.

**8.3.3.1 · Dockerización y perfiles del backend.** Implementación aprobada y cerrada,
incluida la externalización de la configuración. Una imagen por versión y arquitectura
sirve para `dev` y `prod`. La imagen exige perfil explícito y fichero externo.
El desarrollo local fuera del contenedor conserva `dev` por defecto.
El [contrato de despliegue](despliegue-backend.md) recoge los ejemplos de ambos entornos,
la precedencia, las validaciones de arranque, las sondas y el apagado.

GitHub Actions verificó la construcción y la ejecución de la imagen `linux/amd64`
con ambos perfiles, la inspección de la imagen, el usuario de ejecución, Trivy,
la sonda y el apagado ordenado. Quedan pendientes en infraestructura la promoción
por digest, los límites de memoria, el drenaje bajo carga y las comprobaciones
con los servicios y certificados del entorno real.

La referencia consolidada pasó 1.426 pruebas. Con la externalización, `mvn -o clean verify`
pasó 1.464 pruebas, con 0 fallos, errores u omisiones. Las integraciones usaron exclusivamente
`gtog_test` y correo simulado. El JAR ejecutable no contiene los ficheros de producción
ni de pruebas y rechazó nueve arranques inválidos antes de inicializar MongoDB o Tomcat.
`docs/openapi.json` sigue idéntico al de la referencia consolidada y pasó `git diff --check`.

**8.3.4.1.1 · Pipeline de construcción y publicación del backend.** Cerrado el
15 de diciembre de 2026 tras la ejecución **Imagen del backend #8**. Se validó
una única imagen `linux/amd64`, con 1.464 pruebas Maven superadas, siete
rechazos de arranque esperados, smoke tests de ambos perfiles y apagado por
SIGTERM. Trivy 0.77.0 redujo de 21 a 0 los hallazgos bloqueantes y la limpieza
concluyó correctamente. GHCR confirmó el digest y generó el recibo de publicación.
El propietario cambió el paquete de público a privado y comprobó que el acceso
web sin autenticación devolvía HTTP 404. El
[pipeline y sus criterios de validación](pipeline-backend.md) documentan la
decisión de utilizar MongoDB efímero en GitHub Actions, la construcción única,
los arranques aislados, la política de Trivy y la publicación por digest con
verificación manual de privacidad, además del digest y las evidencias del cierre.
Las 1.464 pruebas del backend son la referencia del control de publicación.
La transferencia del contrato a `gtog_infra` queda para 8.3.4.1.3. La promoción
por digest, los recursos, Atlas real, HTTPS y Caddy permanecen pendientes.

Dos ejecuciones se detuvieron en `check-publication` por HTTP 400 al listar los
paquetes de la cuenta personal, con y sin el filtro de visibilidad. El workflow
simplificado pasa de `validate` a `publish` sin consultar la API REST de Packages.
Conserva el control de etiquetas y la verificación por digest en GHCR. El propietario
comprueba la privacidad en Packages y la recuperación de publicaciones es manual.
La tercera ejecución llegó a `validate` y se detuvo en `actions/setup-java` al
resolver `25.0.5+8`. El runner solicita ahora Temurin `25.0.5` y registra la versión
efectiva. La cuarta ejecución superó las 1.464 pruebas Maven con MongoDB efímero
en GitHub Actions en 1 min 44 s, sin fallos, errores ni omisiones. Tras generar
el JAR, el paso falló al limpiar el contenedor porque el trap de salida usaba una
variable local fuera de su ámbito. Se corrigieron los traps de Maven y Trivy.

La quinta ejecución repitió las 1.464 pruebas con MongoDB efímero en 1 min 38 s,
sin fallos, errores ni omisiones. Limpió los recursos de Maven, publicó los informes
y completó la primera construcción Docker para `linux/amd64`. La validación se
detuvo en la sonda de salud. Su causa exacta sigue sin confirmarse. Se corrigió
la comparación literal del cuerpo HTTP y se añadió diagnóstico de perfil,
fase, estado y conectividad antes de limpiar.

La sexta ejecución confirmó el arranque en Docker con perfil `dev`, la carga de
la configuración externa, los permisos, el aislamiento de red y la conectividad
DNS y TCP hacia MongoDB. Actuator respondió HTTP 200. La sonda rechazó la respuesta
por exigir un objeto cuya única propiedad fuese `status: "UP"`. La presencia de
`groups` es la causa probable y sigue sin confirmación directa. Se separó la
validación del estado del control de privacidad para ambos perfiles.

La séptima ejecución completó por primera vez ambos smoke tests de Docker,
con configuración externa, permisos, red aislada, salud, índices y cierre
ordenado verificados. Trivy analizó Ubuntu y Java sin detectar secretos y
bloqueó la publicación por 21 hallazgos HIGH y CRITICAL. La caché del escáner
también impidió completar la limpieza por permisos.

La corrección incorpora Spring Boot 4.1.3, Tomcat 11.0.30 mediante una única
sobrescritura, actualización dirigida de glibc en Noble y ejecución de Trivy
con el UID y GID del runner. Consultar el
[pipeline y su política](pipeline-backend.md#trivy-y-evidencias). La validación
local superó 1.464 pruebas Maven en `gtog_test` y 27 pruebas del pipeline,
confirmó las versiones del JAR y verificó que el OpenAPI se conserva.
La octava ejecución confirmó `libc6`, `libc-bin` y `locales` en
`2.39-0ubuntu8.13`, la transferencia íntegra, el nuevo análisis y la publicación.
[Ejecución 49499332394](https://github.com/alsoft27/gtog/actions/runs/49499332394).

**Siguiente bloque · 8.3.4.1.2 · Pipeline del frontend.** Reutilizar las lecciones
sobre permisos de contenedores, Trivy, transferencia de artefactos, verificación
en GHCR y simplicidad de las validaciones.

**8.3.5.2 · Monitorización y protección de casos de uso.** El firewall y
aislamiento de Docker de 8.3.5.1 están cerrados en infraestructura. El diseño
de 8.3.5.2 está aprobado. El [modelo de controles operativos](controles-operativos.md)
recoge la configuración en Atlas, las reglas de arranque y el interruptor de correo.

| Subbloque | Alcance y estado |
| --- | --- |
| 8.3.5.2.1 | Motor de admisión, ventanas, configuración dinámica y refresco. Aprobado y consolidado. |
| 8.3.5.2.2 | Integración en entradas HTTP y trabajadores, control por cuenta en login, Micrometer y contrato HTTP. Aprobado y consolidado. |
| 8.3.5.2.3 | Alertas deduplicadas mediante el bot privado de Telegram. Consolidado tras la verificación local. |
| 8.3.5.2.4 | Validación integral, permisos de Atlas y despliegue interno autorizado en OVH. Pendiente. |

La verificación local de 8.3.5.2.1 superó 1.478 pruebas Maven en `gtog_test`
con correo simulado, sin fallos, errores ni omisiones. Incluye 14 pruebas nuevas
de motor, refresco, concurrencia e integración. El motor compiló con Java 25
sin bibliotecas externas y el OpenAPI de ese subbloque se conservó byte a byte.
El [array inicial para Atlas](operational-controls.initial.json) contiene los
20 controles del catálogo, incluido `OUTBOUND_EMAIL`. Su carga corresponde
a 8.3.5.2.4. La revisión de cierre validó los 20 documentos contra el lector
BSON, la expiración al segundo 300, el máximo de 900 tramos y la primera
lectura en perfil `prod` con un adaptador simulado.

En 8.3.5.2.2 la regresión final ejecutó 1.492 pruebas en `gtog_test` con
correo simulado, sin fallos, errores ni omisiones. Incluyó 14 pruebas nuevas.
El contrato versionado conserva las 51 operaciones y coincide con el
generado en los rechazos operativos de las 19 rutas protegidas y en el
motivo de omisión del envío manual.

La revisión de cierre confirmó 15 controles en 19 entradas HTTP, cuatro en
trabajadores y el interruptor maestro de los cinco flujos de correo. La
regresión anterior sigue vigente sobre el mismo código. El traspaso a Angular
y los límites operativos quedan documentados en el
[contrato para el frontend](controles-operativos.md#contrato-y-traspaso-a-angular).

8.3.5.2.3 incorpora alertas de umbral, protección, suspensión manual y
salud de la configuración. El JDK envía lotes con cola acotada y configuración
externa. `mvn clean verify` superó 1.502 pruebas en Atlas sobre `gtog_test`
con correo y Telegram simulados, sin fallos, errores ni omisiones. Incluyó
10 pruebas nuevas. La activación y la comprobación en el chat privado se incluyen en el
[contrato para infraestructura](despliegue-backend.md#alertas-operativas-por-telegram).

Requisitos pendientes antes de publicar:

- Validar en el despliegue los límites por operación de autenticación y rutas
  públicas, incluida la protección del alta pública frente al agotamiento de plazas.
  La limitación por IP queda para después del MVP.
- Limitar el tamaño de las peticiones HTTP y proteger el acceso directo al backend para que las peticiones
  pasen por los límites de infraestructura.
- Verificar HTTPS, cookies `Secure` y `SameSite`, origen CORS y recorrido CSRF con la topología real.
- Servir `Referrer-Policy: no-referrer` para los enlaces con credenciales y excluir o enmascarar tokens en
  logs y trazas de aplicación, proxy y alojamiento.
- Configurar URL pública, MongoDB, SMTP y secretos mediante el entorno. Verificar que la base elegida
  admite las transacciones utilizadas y que el usuario de la aplicación puede crear los índices.
- Validar el remitente y comprobar SPF, DKIM y DMARC en `PASS` con un envío controlado. Gestionar rebotes
  y quejas en Mailjet y comprobar que el proveedor no reescribe los enlaces con tokens.
- Mantener una única instancia del backend mientras la coordinación y la revocación de sesiones se
  mantengan en memoria.
- Tener en cuenta la [configuración y las métricas del envío automático](correos-transaccionales.md#programación-automática-de-invitaciones).
  La cola es en memoria y la recuperación ante pérdida de trabajos es manual, dentro de las cuotas vigentes.

### Mejoras evolutivas

- Paginar el listado y optimizar las consultas de eventos cuando el volumen lo justifique.
- Acotar las tareas periódicas y el procesamiento de avisos de acuerdo con su volumen medido.
- Alinear OpenAPI generado y versionado.
- Valorar el rechazo de la contraseña actual en recuperación, conservando el token ante ese rechazo.
- Evolucionar la identificación automática de invitados mediante invitaciones por correo.

## 8. Notas para el frontend

**Contrato de 8.2 adoptado en `gtog_app`.** Las fuentes son [OpenAPI](openapi.json),
[definición funcional](definicion-funcional.md), [UC-1](casos-de-uso.md#uc-1--alta-del-anfitrión),
[modelo de usuario](modelo-usuario.md) y [correos transaccionales](correos-transaccionales.md).

- En registro, pedir nombre y correo, tratar el 202 vacío como solicitud recibida y mostrar instrucciones
  para revisar el buzón. Quitar el inicio de sesión automático y el tratamiento del 409 de correo duplicado.
- Abrir `/verify-email#token=…`, pedir y confirmar la nueva contraseña, capturar la zona IANA del
  navegador y enviar `{token,newPassword,timeZone}` solo al confirmar el formulario. Ante 422 conservar
  el token y mostrar el error de campo. Ante 400 ofrecer reenvío. Tras 200 llevar al login.
- Ofrecer reenvío por correo desde una vista pública y tratar 204 como mensaje uniforme. Mantener el
  bootstrap CSRF en las pantallas públicas de cuenta.
- Aplicar validación de contraseña en activación y recuperación. Mínimo 8 con `password.length`
  y máximo 72 con `new TextEncoder().encode(password).length`. Mantener el error del servidor
  como autoridad. En un 401 de una sesión anterior, limpiar el estado de sesión local.



- **Mejora futura, no bloqueante para el MVP.** Tras iniciar sesión, recuperar el destino original
  al que se intentó acceder sin sesión en una ruta protegida. Hoy el inicio de sesión lleva a
  `/events`. Un ejemplo es el enlace al seguimiento del evento en el aviso de consulta de fechas.

- Compartir el componente del muro entre el detalle del anfitrión y la invitación individual. Usar
  `canPost`, `canDelete`, `nextCursor` y `Idempotency-Key`. Mostrar nombres y contenido como texto
  e indicar su visibilidad al participante. Quitar `allowComment` del editor y `comment` de la respuesta.
  Ver el [contrato del muro](modelo-comentario-evento.md#contrato-http).

- Habilitar la edición en `DRAFT` y `PUBLISHED`, aunque el inicio haya pasado. En publicado, dejar
  modalidad y tipo en solo lectura. En `DATE_POLL`, conservar zona, candidatas y configuración del PUT
  general. Las operaciones específicas de plazo y candidatas tienen sus propias reglas.
- Ante `RESPONSE_RESET_CONFIRMATION_REQUIRED`, mostrar `affectedResponses` como el recuento en ese momento.
  Advertir que confirmar borra también las respuestas recibidas hasta aplicar el cambio. Reenviar el PUT
  con `confirmResponseReset: true` solo tras confirmación. Omitir el plazo en publicado lo conserva.
- En el formulario de invitación de fecha fija, usar la versión del GET en cada PUT. Ante
  `STALE_SCHEDULE`, recargar y mostrar el nuevo horario antes de permitir otro envío.

- Ruta de entrada `/j/{joinToken}`; llamadas join con withCredentials para que el navegador guarde y envíe
  la cookie HttpOnly. Usar alreadyJoined e invitationPath propios y redirigir a `/r/{token}` tras el alta.
  En DRAFT mostrar "El enlace público se creará al publicar". En PUBLISHED ofrecer copiar, desactivar y
  generar uno nuevo (desactivar y reactivar). Advertir al anfitrión que cualquiera con el enlace entra y,
  en línea con visibilidad al confirmar, ve la sala tras responder que asiste. Cerrado: mostrar el estado,
  canJoin=false y el enlace inerte conservado al anfitrión.
- Los nombres de invitados por enlace son texto de un anónimo: pintarlos siempre como texto, nunca como
  HTML; neutralizar en cualquier exportación futura a CSV los que empiecen por =, +, - o @.

- Tras POST /api/events, el asistente hace una sola llamada a POST /api/events/{id}/guests/batch.
  Si falla, no se guardó ningún invitado del lote y errors da el índice de base cero y el código de cada
  fila afectada, sin datos personales. En ese flujo, el borrador recién creado queda sin invitados y se
  puede reintentar. Los formatos pueden validarse en el navegador, pero la autoridad es el servidor.
  Los errores globales, como capacidad, estado o cuerpo ilegible, no tienen errores por fila.

- La página del invitado se diseña primero para móvil y se sirve con `Referrer-Policy: no-referrer`.
- `canRespond` y `canChangeResponse` vienen calculados: no reimplementar el plazo, el fin del evento ni el
  estado.
- En FIXED_DATE, usa campos de fecha y hora separados. Conserva `00:00` si se eligió.
  Deshabilita HOURS_BEFORE si falta hora de inicio. Para el lugar presencial basta nombre y dirección.
- El invitado no ve qué opciones cuentan como asistencia. En DATE_POLL, mostrar `pollResults` solo
  cuando el servidor lo devuelva. Una selección vacía con `answered=true` significa «ninguna».
- Mostrar `SENT` como "enviada" o "marcada como enviada", nunca como entregada. En el panel, un invitado puede
  ser `OPENED` con canal `WHATSAPP`.
- WhatsApp: abrir los enlaces de uno en uno tras un gesto del usuario, porque los navegadores bloquean varias
  pestañas a la vez; confirmar tras cada envío; mostrar `message` como alternativa de copia. Si aparece
  `MESSAGE_TOO_LONG`, sugerir acortar el título.
- Dev: usar un proxy de desarrollo para que la API sea del mismo origen, porque Angular no añade la cabecera
  `X-XSRF-TOKEN` a URLs absolutas hacia otro origen.
- El correo opcional de la respuesta debe describir para qué se guarda: "Opcional. Se guarda con tu
  respuesta; el organizador no lo ve."
- Los conjuntos predefinidos de opciones son listas del frontend que el cliente envía al crear el evento.
- En `FIXED_DATE`, usa selección múltiple con al menos una opción. Restaura las marcas desde
  `myResponse.responseOptionIds` y envía la lista completa en cada PUT. Usa `canRespond` y
  `canChangeResponse` para habilitar el formulario. Una selección histórica ausente del catálogo vigente
  puede mostrarse como histórica, pero no se vuelve a enviar.
- En el panel de fecha fija, muestra `response.selectedOptions` por fila, con alternativa de texto para
  `known=false` y `label=null`. Usa `totals.answered` para personas y `totals.totalSelections` para
  selecciones. `byOption[].percentage` ya viene en escala 0–100; la suma puede superar el 100 %.
  Los campos singulares de salida desaparecen de fecha fija. Los DTOs de disponibilidad de DATE_POLL se conservan.

---

## 9. Qué significa "terminada" una rebanada

1. `mvn clean verify` en verde, ejecutado desde la terminal; excepción para commits solo Markdown con
   el mismo código ya verificado y comprobación del diff, según AGENTS.md.
2. Test unitario de dominio por cada regla de negocio nueva.
3. Test de integración del endpoint, con al menos un caso de error. Con servidor real, sin `csrf()` de
   MockMvc, cuando importa el despacho de errores o la cookie.
4. Sin anotaciones de framework en `domain/`.
5. Documentada en OpenAPI, con anotaciones solo en `infrastructure/in/web`.
6. Cada afirmación de seguridad o concurrencia tiene su test y se comprueba que el test falla al quitar
   temporalmente la condición que protege. Los tests de concurrencia usan hilos reales.
7. Evidencia con fichero y línea en el informe de cierre.
8. Documentación actualizada y commit convencional en inglés.
9. `AGENTS.md` por debajo de 28 KB, comprobado con `wc -c AGENTS.md`; el material de referencia se mantiene en los documentos enlazados.
