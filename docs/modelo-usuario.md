# Modelo de datos: Usuario

Estado tras R5, R10 y R12: registro, login, logout, protección e invalidación de sesiones, cuota del anfitrión,
verificación de correo, puerta de creación y recuperación de contraseña.

---

## Agregado y persistencia

`User` vive en el dominio y `UserDocument` en el adaptador MongoDB. La inscripción pendiente
genera un UUID, valida el nombre y normaliza el correo recortándolo y convirtiéndolo a minúsculas.
El índice único sobre `users.email` y el upsert con `$setOnInsert` conservan la primera inscripción
aunque dos solicitudes coincidan. Las solicitudes posteriores conservan también las cuentas ya verificadas.

| Campo en `users` | Uso |
|---|---|
| `id`, `name`, `email` | Identidad, nombre obligatorio y correo único normalizado |
| `passwordHash`, `timeZone` | Se establecen al activar. La zona debe ser válida para `ZoneId.of` |
| `emailVerified`, `activatedAt` | Activa solo si `emailVerified=true`. La fecha identifica las activaciones del nuevo flujo |
| `verificationHash`, `verificationExpiresAt` | Hash SHA-256 y caducidad de la verificación vigente. Índice parcial único `user_verification_hash` |
| `emailSendsInWindow`, `windowStartedAt` | Cuota de invitaciones, independiente de la de autenticación |
| `authEmailSends`, `authEmailWindowStartedAt`, `lastAuthEmailAt` | Cuota de autenticación. La ausencia equivale a cero o null |

Las actualizaciones de cuentas existentes son parciales, para conservar los contadores concurrentes.
Para activar o recuperar una cuenta, `Password.validateRaw` exige el mínimo de 8 que aplica
`String.length()` y un máximo de **72 bytes UTF-8**. Tras validar, `PasswordHasherPort` delega
en el mismo BCrypt de Spring Security que comprueba las credenciales en login. Los hashes de cuentas
verificadas existentes se leen sin revalidar la contraseña que los originó.

## Participación vinculada (8.4)

Las referencias a participaciones viven en los invitados embebidos del evento. `User` conserva su
identificador, su correo normalizado con índice único y el estado de activación. El adaptador de
`ParticipantAccountLookupPort` proyecta estos datos y el nombre a partir del correo normalizado.
La consulta no crea ni modifica cuentas, no devuelve credenciales y no envía correo.

`ParticipantAccountWritePort` inserta la cuenta pendiente en la misma transacción de la respuesta.
Si otro registro gana el índice único, se vuelve a resolver la identidad. Una actualización
condicionada al estado leído incrementa `participationWriteFence` y coordina la respuesta con
la activación. El campo interno puede faltar en documentos antiguos y no se devuelve en la API.

La sesión permite consultar los vínculos anteriores a la activación cuando el registro ya está activo.
El listado obtiene el nombre del anfitrión por `hostId` mediante el puerto de nombres. Su adaptador
proyecta solo identificador y nombre de `users`; un perfil ausente se representa con un nombre nulo.


El borrado definitivo de un evento no modifica cuentas, credenciales, tokens de autenticación ni
cuotas globales ya consumidas. Desaparece solo el vínculo embebido en ese evento. Un correo de
verificación de cuenta ya encolado puede llegar de forma independiente.

## API HTTP

Todas las escrituras de cuenta requieren cookie `XSRF-TOKEN` y cabecera `X-XSRF-TOKEN`.
La primera carga anónima de `GET /api/auth/me` puede emitir la cookie junto con el 401.

| Método y ruta | Entrada | Resultado |
|---|---|---|
| `POST /api/auth/register` | `{name,email}` | 202 sin cuerpo y sin sesión. Uniforme para direcciones nuevas, pendientes y verificadas. Nombre o correo inválidos → 422 |
| `POST /api/auth/resend-verification` | `{email}` | Público. 204 sin cuerpo uniforme. Correo inválido → 422 |
| `POST /api/auth/verify-email/preview` | `{token}` | 200 con `{name,email}`. No consume el token. Token inválido, caducado o usado → 400 |
| `POST /api/auth/verify-email` | `{token,name,newPassword,timeZone}` | 200 sin cuerpo y sin sesión. Token inválido, caducado o usado → 400. Nombre, contraseña o zona inválidos → 422 y el token sigue disponible |
| `POST /api/auth/login` | `{email,password}` | 200, perfil y cookie de sesión. Cuenta pendiente, inexistente o credenciales incorrectas → 401 |
| `GET /api/auth/me` | Sesión | 200 con `id`, `name`, `email`, `timeZone` y `emailVerified` actual |
| `POST /api/auth/forgot-password` | `{email}` | 202 sin cuerpo uniforme. Solo envía a cuentas verificadas dentro de su cuota. Correo inválido → 422 |
| `POST /api/auth/reset-password` | `{token,newPassword}` | 200 sin cuerpo y sin sesión. Contraseña inválida → 422 antes del consumo. Token inválido, caducado o usado → 400 |
| `POST /api/auth/logout` | CSRF | 204, también sin sesión previa. Lo atiende el filtro |

El [contrato OpenAPI versionado](openapi.json) detalla esquemas, errores y cabeceras.
Los errores de token dan el mismo 400 con `instance=/api/auth` y `Cache-Control: no-store` exacto.

## Verificación de correo y activación

El ejecutor de correo busca por email, reserva cuota, emite y envía. El registro y el reenvío encolan
el trabajo. Cuentas inexistentes, verificadas o limitadas no reciben correo. La cuota de autenticación
permite una emisión cada cinco minutos y cinco por ventana de 24 horas, contando la inicial. El ejecutor
tiene 2 hilos base, 4 como máximo y cola de 100. Saturación y fallos se registran con clase y correlación.
Se conserva la reserva ante fallo de transporte y no hay reintento automático.
La primera participación vinculada de una cuenta pendiente en cada evento solicita el mismo correo
tras confirmar el commit. Una edición de respuesta no lo solicita. Las cuotas pueden impedir un
recordatorio. Si el proceso cae entre el commit y el encolado, la participación queda registrada. Si MongoDB
no confirma el commit tras los reintentos, tampoco se encola el correo. En ambos casos queda disponible
el reenvío para la cuenta pendiente. El correo del formulario de activación es de solo lectura.

El mensaje fijo GTog Fresh lleva `/verify-email#token=…`. El valor se genera con 32 bytes de
`SecureRandom` codificados en base64url. Se guarda únicamente su hash SHA-256. La emisión reemplaza
el hash en el mismo documento pendiente. La vigencia predeterminada es 24 horas. Se compara
`verificationExpiresAt > Clock`, sin un TTL sobre `users`, porque borraría la cuenta pendiente.

La entrada se valida antes de escribir. Tras resolver el token, el caso de uso calcula el hash BCrypt
y comprueba de nuevo la caducidad al aplicar la operación. Una sola actualización condicionada al id,
estado pendiente y token vigente establece nombre, contraseña, zona y verificación, y retira el hash y la
caducidad del token. Dos solicitudes concurrentes solo pueden activar una vez. Si la escritura no se
aplica, el enlace vigente permite reintentar. Si el cliente recibe un error después de que Mongo ya haya
aplicado la activación, puede iniciar sesión con la contraseña que estableció.

Las cuentas verificadas existentes conservan sus credenciales. Las pendientes antiguas mantienen
id, nombre, correo y cuotas. Su contraseña anterior queda inutilizable y se sustituye al activar.
Un enlace legado vigente en `auth_tokens` aún puede activar una cuenta pendiente que no haya recibido
un token del nuevo formato. Su consumo efectivo lo impone la transición del usuario a verificado,
y el documento legado caduca por el TTL existente. Un reenvío del formato nuevo invalida ese enlace.

## Autenticación por sesión

El login de una cuenta activa rota el id previo y registra la sesión. La estrategia compartida
no renueva la cookie CSRF al autenticar. El principal se compara por `userId`.
El login comprueba bajo un bloqueo por usuario que el hash autenticado sigue siendo el actual antes
de escribir la sesión. La activación y el restablecimiento usan el mismo bloqueo para cambiar las
credenciales y expirar las sesiones previas. La coordinación usa un conjunto fijo de bloqueos
en memoria. El filtro invalida la sesión expirada en el siguiente acceso y devuelve 401
con `instance=/api/errors` y `no-store`. El despliegue requiere una única instancia.

La puerta de creación de eventos sigue leyendo `emailVerified` de la base de datos mediante
`HostEmailVerificationPort`. El endpoint `/me` conserva la lectura del estado vigente.

## Recuperación de contraseña

Los tokens de recuperación se guardan en `auth_tokens` como hash SHA-256, propósito, usuario,
caducidad y fecha de emisión. Se conserva el TTL y los índices únicos por hash y por usuario y
propósito. El enlace `/reset-password#token=…` caduca en una hora por defecto. Se consume por
`find-and-delete` condicionado a propósito y caducidad. La fecha de emisión impide usar después de
activar un token de recuperación anterior a la activación. Los enlaces de recuperación legados de
cuentas ya verificadas antes de este cambio conservan su compatibilidad.

El caso de uso valida la contraseña, consume el token y calcula BCrypt. El update parcial cambia
el hash solo si la cuenta está verificada y el token corresponde a esa activación. Después expira
las sesiones y limpia los demás tokens. Un fallo en la limpieza no restaura las sesiones anteriores.
Si falla el hash o la escritura tras consumir, hay que solicitar otro enlace. La recuperación no
activa cuentas pendientes ni inicia sesión.

Los tests usan el ejecutor síncrono y el transporte capturador del perfil `test`. El recorrido
[rest-api-verify.http](../rest-api-verify.http) es manual y requiere un buzón controlado.

## Cuota de correo (R10, commit 1)

HostSendQuotaPort se define en event/domain/port/out; HostSendQuotaAdapter vive en la infraestructura
de user y escribe users con MongoTemplate. La dependencia apunta desde infraestructura hacia el dominio
consumidor, nunca desde event hacia user. No se crean colecciones ni índices adicionales.

La reserva usa un único findAndModify con pipeline condicionado. Una ventana ausente o con 24 h cumplidas
inclusive empieza con contador 1 y windowStartedAt=ahora; una vigente solo incrementa por debajo del máximo.
No hay lectura previa para decidir la escritura. Se trata de 24 h desde la primera reserva, no del día civil.
La compensación comprueba la misma ventana y contador positivo, lo decrementa y elimina el inicio si queda
en cero. No libera cuota de una ventana posterior ni produce valores negativos. Se ejecuta una sola vez,
sin reintentos automáticos, antes de compensar al invitado; su fallo deja al invitado reservado.

read consulta el documento tras el lote para obtener dailyLimit: limit, remaining y resetsAt. Una ventana
vigente devuelve windowStartedAt+24h; una ausente o vencida devuelve null y todo el límite disponible, sin
escribir. Clock se obtiene en aplicación y los puertos reciben el instante. Los mappers conservan ambos
campos al rehidratar; no se exponen en AuthUserResponse. Los campos ausentes se leen como 0/null.

users no tiene @Version. Sus actualizaciones deben ser parciales: $set/$inc sobre los campos afectados,
nunca leer y save() del usuario existente, porque pisaría las cuotas concurrentes. La inserción inicial
de registro se mantiene. R12 actualiza emailVerified y la contraseña de esta forma.

El endpoint de R10 devuelve dailyLimit desde esta lectura después de todo el lote, no desde una estimación
en memoria. Un fallo SMTP (incluido EMAIL_NOT_CONFIGURED) compensa primero la cuota del anfitrión y luego
la reserva del invitado. La aceptación SMTP seguida de fallo al registrar SENT conserva ambas; no reenvía.
Las cuotas no sustituyen el límite de registro/login, aún bloqueador del despliegue público. La identidad de la participación se vincula mediante el flujo transaccional anterior.

## Fuera de alcance por ahora

- Roles de usuario (hoy solo existe el rol de anfitrión).
