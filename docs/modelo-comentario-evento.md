# Muro de texto del evento

El muro está disponible por defecto. Un participante publica texto para las personas autorizadas de ese
evento. Esta operación es independiente de confirmar asistencia, votar candidatas, abrir la invitación o
inscribirse mediante el enlace público. La API toma la identidad del anfitrión de su sesión y la del
invitado del token individual. El enlace de alta da acceso al muro solo después de obtener una invitación
individual.

Un enlace individual sigue autorizando la lectura del muro. Si el invitado está vinculado a una cuenta activa,
publicar y borrar exigen la sesión de esa cuenta. `canPost` y `canDelete` reflejan esa restricción.
Toda escritura con sesión exige CSRF. El muro reutiliza el bloqueo por cuenta de la activación y comprueba
el estado actual dentro del bloqueo. El autor sigue siendo el identificador de invitado.

## Dominio y ciclo de vida

`EventComment` es una entidad independiente del hexágono `event`. Contiene identificador opaco, evento,
autor interno con tipo `HOST` o `GUEST`, nombre visible al publicar, texto y fecha UTC del `Clock`.
`EventCommentPolicy` decide si se puede publicar y quién puede moderar. `EventWallUseCase` y
`EventWallService` comparten la lógica para ambas rutas. El caso de uso verifica el propietario o resuelve
el invitado actual antes de acceder al repositorio.

| Estado | Consulta y publicación | Borrado |
|---|---|---|
| DRAFT | Solo anfitrión | Anfitrión |
| PUBLISHED y FINISHED | Anfitrión e invitados vigentes | Invitado, solo propias. Anfitrión, cualquiera de su evento |
| CANCELLED | Consulta para participantes vigentes | Solo lectura, también para el anfitrión |

El plazo, las fechas y el cupo de inscripción quedan fuera de la política. Un invitado eliminado o con
token revocado pierde acceso. Las publicaciones anteriores conservan su autor visible. Cambiar de nombre
afecta a lo que se publique después. Revocar el enlace de alta no revoca los tokens individuales ya emitidos.
Reprogramar, borrar respuestas, cambiar candidatas y cancelar conservan las publicaciones.

## Persistencia y concurrencia

MongoDB guarda una publicación por documento en `event_comments`. El agregado `Event` y
`GuestResponse` quedan separados. Los índices se crean en `MongoIndexInitializer`:

| Nombre | Campos y alcance |
|---|---|
| `event_comment_feed` | `(eventId ASC, createdAt DESC, _id DESC)`, parcial con `visible: true` |
| `event_comment_request` | Único `(eventId, authorType, authorId, requestId)` |
| `event_comment_bucket` | Único `(eventId, authorType, authorId, postingBucket)` |

El cursor representa la fecha y el ID del último elemento. La consulta busca estrictamente después del
cursor en ese orden, incluye solo el evento autorizado y funciona aunque se haya borrado el elemento
de referencia. Las publicaciones nuevas anteriores al cursor se ven al volver a cargar la primera página.
La paginación es en vivo. El máximo por página es 50 y el valor por defecto es 20.

Cada autor puede publicar una vez por evento en cada intervalo fijo de diez segundos, calculado en UTC.
Dos publicaciones pueden estar separadas por menos de diez segundos si caen a lados opuestos del límite.
Las escrituras concurrentes se resuelven por los índices únicos. Un reintento con la misma
`Idempotency-Key` y el mismo texto normalizado devuelve el resultado original. Tras borrar, la clave
sigue reservada. Un borrado usa una condición sobre evento, identificador y, para invitados, autor.
En el mismo update retira texto, nombre y fecha. Permanecen el identificador, el evento, el tipo e ID
internos del autor, la clave, el intervalo y el indicador de visibilidad. No hay TTL en esta versión.
El borrado del evento purga sus publicaciones por `eventId` en la misma transacción.

La publicación usa `EventConsistencyPort.write`, revalida el acceso en cada intento y coordina la
escritura con el documento de evento antes de comprobar idempotencia, frecuencia e insertar.
En invitados vinculados, el bloqueo por cuenta se toma antes de iniciar la transacción. Un conflicto de
índice aborta el intento y el adaptador no consulta después del fallo sobre esa sesión.

La eliminación de un comentario sigue siendo una actualización sin upsert. Si el evento se borra en paralelo,
el cambio se aplica antes de la limpieza o ya no encuentra el documento. Borrar un evento limpia todas las
filas de `event_comments`, incluidas las invisibles que conservan las reservas de idempotencia y frecuencia.
El límite por participante no sustituye al límite general pendiente por IP de las rutas públicas.

## Contrato HTTP

| Método | Anfitrión con sesión | Invitado con token individual | Resultado |
|---|---|---|---|
| GET | `/api/events/{id}/comments` | `/api/invitations/{token}/comments` | 200 con `{items,nextCursor,canPost}`; parámetros opcionales `limit` y `cursor` |
| POST | `/api/events/{id}/comments` | `/api/invitations/{token}/comments` | 201 con comentario y `Location`; 200 con comentario al repetir |
| DELETE | `/api/events/{id}/comments/{commentId}` | `/api/invitations/{token}/comments/{commentId}` | 204 sin cuerpo |

POST y DELETE de anfitrión y Participo requieren sesión y CSRF. El enlace individual conserva su acceso anónimo para invitados sin cuenta activa. Toda escritura de invitación con sesión exige CSRF. Los éxitos llevan `Cache-Control: no-store`. Los
errores son `ProblemDetail`; la instancia pública es siempre `/api/invitations`. El DTO es común y
excluye tokens, contactos e identificadores internos del autor. La cabecera `Location` del POST de
invitado es relativa y excluye el token.

En Participo se usan `/api/participations/{eventId}/comments` y
`/api/participations/{eventId}/comments/{commentId}`. El autor es el mismo `GUEST` con el mismo
`guestId` que al acceder desde un enlace individual. La clave de idempotencia, el límite de diez
segundos y el permiso para borrar comentarios propios se comparten. Un vínculo eliminado deja de
autorizar las peticiones posteriores. Se conserva la ventana residual documentada para escrituras
en curso que ya pasaron la última verificación antes de una baja o cancelación simultánea.


```http
POST /api/invitations/AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA/comments
Content-Type: application/json
Idempotency-Key: 2a7fa126-25d5-4037-8044-9bc97997614c

{"text":"Llevaré algo para compartir 🎉\n¿Nos vemos en la entrada?"}
```

```http
HTTP/1.1 201 Created
Content-Type: application/json
Cache-Control: no-store
Location: comments/451c51f8-c17e-48f6-b443-4616c1ec32ed

{
  "id":"451c51f8-c17e-48f6-b443-4616c1ec32ed",
  "authorType":"GUEST",
  "authorName":"Ana",
  "text":"Llevaré algo para compartir 🎉\n¿Nos vemos en la entrada?",
  "createdAt":"2027-06-05T16:30:00Z",
  "canDelete":true
}
```

```http
GET /api/events/event-demo/comments?limit=20
Cookie: JSESSIONID=sesion-ficticia
```

```http
HTTP/1.1 200 OK
Content-Type: application/json
Cache-Control: no-store

{
  "items":[{
    "id":"451c51f8-c17e-48f6-b443-4616c1ec32ed",
    "authorType":"GUEST",
    "authorName":"Ana",
    "text":"Llevaré algo para compartir 🎉\n¿Nos vemos en la entrada?",
    "createdAt":"2027-06-05T16:30:00Z",
    "canDelete":true
  }],
  "nextCursor":null,
  "canPost":true
}
```

```http
DELETE /api/events/event-demo/comments/451c51f8-c17e-48f6-b443-4616c1ec32ed
Cookie: JSESSIONID=sesion-ficticia; XSRF-TOKEN=csrf-ficticio
X-XSRF-TOKEN: csrf-ficticio
```

```http
HTTP/1.1 204 No Content
Cache-Control: no-store
```

| Estado | Situación |
|---|---|
| 400 | JSON, parámetros o UUID de idempotencia inválidos, clave ausente o campos adicionales de publicación |
| 401 | Falta sesión del anfitrión |
| 403 | CSRF del anfitrión ausente o inválido |
| 404 | Evento ajeno o inexistente, invitación inválida o en borrador, comentario ausente o ajeno al invitado |
| 409 | `WALL_READ_ONLY`, `COMMENT_IDEMPOTENCY_CONFLICT` o `COMMENT_DELETED` |
| 415 | Tipo de contenido no admitido |
| 422 | `INVALID_TEXT`: texto ausente, en blanco, con controles inválidos o más de 500 puntos de código |
| 429 | `COMMENT_RATE_LIMIT`, con `Retry-After` en segundos |
| 500 | Error interno saneado |

Ejemplo de límite de frecuencia en la ruta del invitado:

```http
HTTP/1.1 429 Too Many Requests
Content-Type: application/problem+json
Cache-Control: no-store
Retry-After: 7

{
  "type":"about:blank",
  "title":"Too Many Requests",
  "status":429,
  "detail":"Comment posting limit reached",
  "instance":"/api/invitations",
  "code":"COMMENT_RATE_LIMIT"
}
```

## Retirada del campo de respuesta y consumo Angular

El campo `comment` desaparece de `GuestResponse`, de `myResponse` y de las respuestas del panel.
`allowComment` desaparece de la creación, edición y consulta del evento y de la invitación. El PUT de
respuesta admite transitoriamente `comment` ausente, nulo o en blanco. Con texto devuelve 422
`RESPONSE_COMMENT_REMOVED`. Los valores antiguos quedan fuera de las lecturas, sin publicación
retroactiva ni limpieza masiva de MongoDB.

Usar los mismos DTOs en `/events/:id` y `/r/:token`, con un servicio que seleccione la URL por contexto.
Conservar el cursor como opaco, usar `canPost` y `canDelete` para controlar la interfaz y volver a
comprobar el resultado del servidor en cada operación. Informar antes de publicar de que el texto será
visible a los participantes. Generar un UUID por intento lógico y reutilizarlo solo al reintentar el mismo
texto. Ante 429 respetar `Retry-After`; ante 409 por cancelación refrescar el muro. Pasar de `/j/:joinToken`
al enlace individual tras el alta. Mostrar nombres y texto mediante interpolación, con saltos de línea
por CSS, sin `innerHTML` ni Markdown.
