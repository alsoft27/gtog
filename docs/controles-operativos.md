# Controles operativos · 8.3.5.2

## Configuración dinámica

`operational_controls` reside en la base del perfil activo. El backend lee por
`_id` y utiliza el índice implícito. La colección y los documentos se prepararán
desde Atlas Data Explorer en 8.3.5.2.4. El permiso objetivo de la aplicación es
`find` sobre esta colección. Si el usuario conserva `readWrite` a nivel de base,
podrá escribir en ella. La separación efectiva requiere revisar los permisos
del resto de las colecciones al ajustar el rol. El motor y el adaptador carecen
de operaciones de escritura sobre esta colección.

Ejemplo completo de un control por ventana, editable como un documento:

```json
{
  "_id": "USER_REGISTRATION",
  "enabled": true,
  "monitoringEnabled": true,
  "notificationsEnabled": true,
  "windowSeconds": 300,
  "warningThreshold": 10,
  "criticalThreshold": 30,
  "maxAccepted": 50,
  "protection": {
    "enabled": true,
    "maxAccepted": 15,
    "cooldownSeconds": 600
  },
  "description": "Registros públicos admitidos por el backend",
  "updatedAt": { "$date": "2026-12-16T10:00:00Z" },
  "changeReason": "Configuración inicial"
}
```

Ejemplo de un interruptor global desactivado:

```json
{
  "_id": "OUTBOUND_EMAIL",
  "enabled": false,
  "monitoringEnabled": true,
  "notificationsEnabled": true,
  "description": "Pausa temporal de los correos salientes",
  "updatedAt": { "$date": "2026-12-16T10:00:00Z" },
  "changeReason": "Intervención operativa"
}
```

Los campos administrativos son opcionales y el adaptador no los lee.
`enabled` es obligatorio. Los controles por ventana requieren también los dos
indicadores de observación y avisos, la duración y ambos umbrales.
La ventana admite 1–900 s. Se exige `0 < warningThreshold < criticalThreshold`
y, si existe un máximo ordinario, `criticalThreshold <= maxAccepted`.
Los umbrales y máximos admiten hasta 1.000.000 unidades. Omitir
`maxAccepted` deja la operación en observación. Omitir `protection` o indicar
solo `"protection": {"enabled": false}` desactiva la reducción temporal.
Cuando está habilitada, exige máximo ordinario y un máximo reducido positivo
inferior tanto al máximo ordinario como al umbral crítico. El plazo reducido
admite 1–3.600 s. Los interruptores admiten los indicadores opcionales de
observación y avisos y prescinden de ventana y protección.

### Carga y cambios desde Atlas Data Explorer

1. En 8.3.5.2.4, selecciona el clúster y la base del perfil que vayas a
   configurar. Crea la colección `operational_controls` si falta.
2. Para la carga inicial, usa **Add Data → Insert Document**, cambia a modo
   JSON y pega el array de [operational-controls.initial.json](operational-controls.initial.json).
   Comprueba que se han insertado los **20 documentos**, incluido
   `OUTBOUND_EMAIL`, cada uno con su `_id` textual. Si la colección ya
   contiene configuraciones, revisa qué IDs faltan e inserta solo esos.
3. Para modificar una operación, filtra por su `_id`, por ejemplo
   `{"_id": "PUBLIC_JOIN"}`, abre **Edit Document** y guarda los cambios
   manteniendo el identificador y el resto de los campos obligatorios.
   Puedes registrar `changeReason` y `updatedAt` para dejar constancia del cambio.
4. Para deshabilitar, guarda `enabled: false`. Para reactivar, guarda
   `enabled: true` en el mismo documento. Usa `OUTBOUND_EMAIL` para
   suspender todo el correo. Para reactivar un tipo de correo, deben estar
   habilitados tanto su control propio como el global. El motor aplica una
   edición válida en el siguiente refresco satisfactorio.

[Administración de documentos en Atlas](https://www.mongodb.com/docs/atlas/atlas-ui/documents/).

### Arranque y refresco

En producción, todas las operaciones del catálogo actual exigen un documento
explícito y permanecen en `UNCONFIGURED` hasta que llegue su primera
configuración válida. El catálogo incluye escrituras, autenticación, vistas
previas de activación que manejan tokens y trabajos de correo. La salud y las
consultas ordinarias quedan fuera de ese catálogo. En desarrollo y pruebas
se aplican estos valores predeterminados si falta el documento:

| Operación | Ventana | Advertencia / crítico / máximo | Reducción |
| --- | ---: | --- | --- |
| `USER_REGISTRATION` | 300 s | 10 / 30 / 50 | 15 durante 600 s |
| `LOGIN` | 60 s | 60 / 100 / 120 | — |
| `ACCOUNT_ACTIVATION` | 300 s | 20 / 60 / 100 | — |
| `ACCOUNT_ACTIVATION_PREVIEW` | 300 s | 40 / 100 / 200 | — |
| `ACTIVATION_RESEND`, `PASSWORD_RECOVERY`, `PASSWORD_RESET` | 300 s | 10 / 30 / 50 por operación | — |
| `EVENT_CREATION` | 300 s | 20 / 50 / sin máximo | — |
| `EVENT_PUBLICATION` | 300 s | 10 / 25 / sin máximo | — |
| `GUEST_ADDITION`, `GUEST_BATCH_ADDITION` | 300 s | 150 / 400 / sin máximo por operación | — |
| `PUBLIC_JOIN` | 60 s | 40 / 100 / 150 | 75 durante 120 s |
| `PARTICIPATION_RESPONSE` | 60 s | 100 / 250 / sin máximo | — |
| `COMMENT_PUBLICATION` | 60 s | 30 / 75 / 120 | — |
| `AUTOMATIC_INVITATIONS` | 60 s | 10 / 25 / sin máximo | — |
| `MANUAL_INVITATIONS` | 60 s | 10 / 25 / 40 | — |
| `VERIFICATION_EMAIL`, `PASSWORD_RECOVERY_EMAIL` | 60 s | 20 / 60 / 100 por operación | — |
| `POLL_NOTICES`, `OUTBOUND_EMAIL` | — | Interruptor habilitado | — |

El refresco en desarrollo y producción inicia la primera lectura al arrancar,
en un hilo dedicado y sin demora inicial. Después espera 30 s desde el fin de
cada lectura. Puede ajustarse con
`app.operational.refresh-interval` entre 1 s y 10 min. Una lectura consulta
únicamente el catálogo y aplica un límite de ejecución de 3 s en MongoDB.
Un fallo de selección o conexión se rige por los límites del cliente MongoDB.
El perfil de pruebas permite un refresco manual para evitar temporizadores en la suite.

Cada lectura publica una instantánea inmutable con las filas válidas. Las filas
ausentes o inválidas conservan el valor previo de esa operación, incluida una
desactivación. `OUTBOUND_EMAIL` es el control común de los cinco tipos de
envío y les aplica su suspensión global. Los fallos de lectura conservan la
instantánea completa. La sonda de salud sigue comprobando MongoDB con su
propio indicador y queda disponible durante el refresco. Al recuperar
conectividad, el siguiente refresco válido aplica los cambios. Al
reiniciar, las operaciones sensibles de producción vuelven a quedar suspendidas
hasta leer su documento. Editar el documento completo para restaurar una
política. Las ediciones concurrentes del mismo documento se resuelven por la
última escritura aplicada en Atlas.

Se pueden suministrar políticas predeterminadas completas desde el fichero
externo, con la misma validación. Para operaciones sensibles de producción
sigue siendo obligatorio el documento en Atlas. Ejemplo de propiedades:

```properties
app.operational.refresh-interval=30s
app.operational.defaults.event-creation.enabled=true
app.operational.defaults.event-creation.monitoring-enabled=true
app.operational.defaults.event-creation.notifications-enabled=true
app.operational.defaults.event-creation.window-seconds=300
app.operational.defaults.event-creation.warning-threshold=20
app.operational.defaults.event-creation.critical-threshold=50
```

## Admisión, ventana y estados

Cada operación usa un historial por segundos del reloj monotónico. El tramo
`t` conserva los intentos y las unidades admitidas de ese segundo. Para una
ventana de `n` segundos y reloj en `t`, cuentan los tramos desde
`t - n + 1` hasta `t`. Así, el tramo 0 de una ventana de 300 s cuenta
en el segundo 299 y deja de contar en el 300. La granularidad es un segundo,
con una diferencia inferior a un segundo respecto a la edad exacta de cada petición. Cada
operación conserva como máximo 900 tramos para permitir ampliar su ventana
sin perder consumos recientes. La admisión y la actualización de contadores
son atómicas por operación. Una petición ponderada se admite entera o se
rechaza entera. MongoDB solo interviene en el refresco.

Se distinguen los estados `UNCONFIGURED`, `DISABLED`, `NORMAL` y `PROTECTED`,
y los niveles de observación normal, advertencia y crítico. El máximo se
compara con unidades admitidas. Los umbrales se comparan con unidades
intentadas. Cuando está habilitada, la reducción temporal comienza al alcanzar
el umbral crítico. Su plazo vence aunque siga entrando tráfico. Después del
vencimiento transcurre al menos una ventana normal de la duración que tenía al
activar la reducción antes de que pueda activarse de nuevo. La desactivación
manual prevalece y las unidades consumidas siguen expirando con normalidad.
Cambiar umbrales o ventana conserva el historial.
Si cambia el máximo reducido, se aplica a la reducción en curso y se conserva
su fecha de vencimiento. Desactivar la reducción en Atlas termina esa reducción
al aplicar la nueva política. La decisión permite calcular una espera orientativa
cuando se conoce la próxima liberación de capacidad o el fin de la reducción.

Los presupuestos son agregados para la instancia única. Reiniciar borra los
contadores operativos y las reducciones en curso. Los interruptores manuales
se recuperan desde Atlas.

## Entradas, contabilización y cobertura

La anotación `@OperationalControl` se declara en las entradas MVC. El advisor
se registra con el creador de proxies de infraestructura de Spring. Seguridad,
CSRF y la deserialización de la entrada se aplican antes del advisor. La
admisión antecede a la ejecución del caso de uso y sus reintentos. Un rechazo
operativo anterior al caso de uso se aplica de forma uniforme, con independencia
del estado de una cuenta o la existencia de un recurso. Una llamada interna
entre servicios queda dentro de la admisión de su frontera original.

Cada petición cuenta una vez. En alta por lote, una petición pondera tantas
unidades como invitados presentados, con mínimo de una unidad. La entrada
autenticada y las dos entradas de invitación comparten la ventana de
`PARTICIPATION_RESPONSE`. El alta pública usa su propia ventana, incluso
cuando incluye una primera respuesta. Las tres rutas de publicación en el
muro comparten un control y conservan la frecuencia por autor y la idempotencia.

| Operación | Frontera | Evidencia |
| --- | --- | --- |
| `USER_REGISTRATION` | `POST /api/auth/register` | `OperationalWiringIntegrationTest`, seguridad, CSRF y ausencia de escrituras ante 503 |
| `LOGIN` | `POST /api/auth/login` | `OperationalWiringIntegrationTest`, `LoginProtectionTest` y regresión de sesiones |
| `ACCOUNT_ACTIVATION` | `POST /api/auth/verify-email` | Advisor y OpenAPI en `OperationalWiringIntegrationTest`, regresión de activación |
| `ACCOUNT_ACTIVATION_PREVIEW` | `POST /api/auth/verify-email/preview` | Advisor y OpenAPI, regresión de la vista previa |
| `ACTIVATION_RESEND` | `POST /api/auth/resend-verification` | Advisor y OpenAPI, regresión de verificación |
| `PASSWORD_RECOVERY` | `POST /api/auth/forgot-password` | Advisor y OpenAPI, regresión de recuperación |
| `PASSWORD_RESET` | `POST /api/auth/reset-password` | Advisor y OpenAPI, regresión de restablecimiento |
| `EVENT_CREATION` | `POST /api/events` | Advisor y OpenAPI, regresión de creación |
| `EVENT_PUBLICATION` | `POST /api/events/{id}/publish` | Advisor y OpenAPI, `AutomaticInvitationsIntegrationTest` |
| `GUEST_ADDITION` | `POST /api/events/{id}/guests` | Advisor y OpenAPI, regresión de alta individual |
| `GUEST_BATCH_ADDITION` | `POST /api/events/{id}/guests/batch` | Advisor y OpenAPI, regresión de alta por lotes |
| `PUBLIC_JOIN` | `POST /api/invitations/join/{joinToken}` | Advisor y OpenAPI, `PublicJoinIntegrationTest` |
| `PARTICIPATION_RESPONSE` | `PUT /api/invitations/{token}/response`, `PUT /api/invitations/{token}/availability` y `PUT /api/participations/{eventId}/response` | Presupuesto compartido, saneado, regresión de participaciones y conteo único con reintento en `ParticipationWriteIntegrationTest` |
| `COMMENT_PUBLICATION` | `POST` en los muros de anfitrión, invitación y participación | Advisor y OpenAPI, regresión de idempotencia y del límite por autor |
| `AUTOMATIC_INVITATIONS` | Inicio del trabajo de invitaciones y cada destinatario | `AutomaticInvitationsIntegrationTest`, cola pendiente y recuperación manual |
| `MANUAL_INVITATIONS` | `POST /api/events/{id}/invitations/send` y cada destinatario | Advisor y OpenAPI, interrupción y compensación en `InvitationSendingIntegrationTest` |
| `VERIFICATION_EMAIL` | Trabajo de verificación y admisión previa a reserva y emisión | `VerificationEmailServiceTest`, trabajo pendiente |
| `PASSWORD_RECOVERY_EMAIL` | Trabajo de recuperación y admisión previa a reserva y emisión | `ForgotPasswordServiceTest`, trabajo pendiente |
| `POLL_NOTICES` | Ciclo del planificador y permiso previo a cada reclamación | `DatePollPublicationIntegrationTest`, pausa y escaneo ordinario tras reactivar |
| `OUTBOUND_EMAIL` | Interruptor efectivo de los cinco tipos de correo | Precedencia en `OperationalControlEngineTest`, pruebas de lote, cola y avisos |

Para incorporar una operación, ampliar el catálogo y su ejemplo de Atlas,
anotar la entrada HTTP o proteger la frontera del trabajador, definir la
unidad y comprobar las rutas alternativas, el escenario sin efectos y la
correspondencia de OpenAPI. Para nuevos correos, incluir su operación en el
grupo que depende de `OUTBOUND_EMAIL` y comprobar el permiso antes de los
efectos irreversibles.

### Login

El límite global usa el motor. Un control adicional reserva plazas para
cuatro verificaciones simultáneas. Conserva hasta 4.096 identificadores en
memoria. Las claves son HMAC calculados con una clave aleatoria de proceso y
el identificador presentado, con espacios exteriores retirados y en
minúsculas. Se aplica el mismo cálculo a cuentas existentes, pendientes e
inexistentes. Los cinco fallos de credenciales en 300 s provocan una pausa
de 60 s. Una autenticación válida limpia los fallos acumulados. Los errores
técnicos y los rechazos operativos quedan fuera del contador individual. Si
la tabla llega a su máximo, conserva las entradas activas y aplica el
presupuesto global a las nuevas claves hasta liberar espacio. Un tercero
que conozca un correo puede provocar pausas breves sobre ese identificador.
La recuperación de contraseña conserva su propio control.

| Propiedad externa | Inicial |
| --- | ---: |
| `app.operational.login.window-seconds` | 300 |
| `app.operational.login.pause-seconds` | 60 |
| `app.operational.login.failures` | 5 |
| `app.operational.login.concurrent` | 4 |
| `app.operational.login.capacity` | 4096 |

### Correo

`OUTBOUND_EMAIL` prevalece sobre los cinco controles individuales. Un
trabajo en cola vuelve a pedir admisión al comenzar. Los lotes de
invitaciones evalúan cada destinatario antes de reservar y vuelven a
comprobarlo antes de SMTP. Si la suspensión llega entre ambos puntos,
compensan las reservas como en el resto de omisiones. Los destinatarios
restantes quedan sin enviar y el lote manual los identifica como
`SKIPPED / OPERATION_DISABLED`. Un envío ya iniciado puede finalizar.

Los trabajos de autenticación piden el último permiso justo antes de reservar
cuota y emitir el token. Los avisos lo piden antes de reclamar el envío.
La admisión inicia ese intento individual, que puede completar su escritura
y SMTP. Así se preservan el token anterior y los avisos pendientes cuando
el control rechaza el intento. Los avisos admitidos siguen el tratamiento
existente de fallos de proveedor. Inscripción, publicación y alta de
invitados conservan sus escrituras ya confirmadas.

Para recuperar invitaciones omitidas, reactivar el correo y usar el envío
manual sujeto a reservas, cuotas e intervalos. Para autenticación, el usuario
puede solicitar un nuevo reenvío o recuperación. El siguiente escaneo ordinario
procesa avisos que sigan pendientes y no se hayan reclamado. Las respuestas
uniformes de autenticación conservan su semántica cuando se admite la
solicitud HTTP. El control de un trabajo de correo opera después de esa
solicitud y no cambia su resultado.

## Métricas

| Métrica bajo `gtog.operational` | Unidad y etiquetas |
| --- | --- |
| `received`, `admitted`, `rejected` | Una entrada HTTP, trabajo o decisión de destinatario. Etiquetas `operation`, `boundary` y `reason` para rechazos. |
| `completed` | Una finalización HTTP o de trabajo admitido. `outcome` indica ejecución correcta, rechazo de negocio o error técnico. |
| `transitions` | Cambio observado de estado o nivel, incluidos inicio y fin de protección. Etiquetas `operation` y `transition`. El refresco también observa las transiciones sin tráfico. |
| `refresh.failures` | Lectura fallida o lectura con documentos inválidos, identificada por `reason`. |
| `configuration.age`, `enabled` | Antigüedad en segundos de la última fila válida y habilitación efectiva por operación. La edad permanece sin valor hasta la primera lectura. |
| `smtp.attempts`, `smtp.completed` | Llamadas efectivas al transporte y resultado `accepted` o `failed`. Una aceptación del proveedor no acredita entrega. |

Las métricas de la cola automática y sus resultados por destinatario
siguen disponibles. Las etiquetas operativas derivan de enumeraciones del
backend. El registro del refresco incluye códigos de diagnóstico, nombres del
catálogo y tipos de error, sin valores de documentos ni credenciales. La
exposición de Actuator conserva la sonda de salud.

## Alertas operativas por Telegram

El bot privado recibe señales de operación y seguridad del backend para el
equipo de infraestructura. Cada línea contiene un texto fijo y, si corresponde,
el nombre de la operación. Las comprobaciones de umbral usan unidades intentadas
en la ventana, con la misma ponderación que el motor. El texto y el diagnóstico
local se generan a partir de códigos del backend.

| Señal | Cuándo se genera |
| --- | --- |
| Advertencia y crítico | Al subir desde normal a advertencia o al entrar en crítico. Un salto directo a crítico genera el aviso crítico. La bajada de crítico a advertencia no repite el aviso. |
| Protección automática | Al iniciar la reducción y al terminar por vencimiento o por un cambio de política. El refresco detecta el vencimiento aun sin tráfico. |
| Suspensión y reactivación manual | Cuando cambia `enabled` entre dos documentos válidos de la misma operación. `OUTBOUND_EMAIL` genera su propio aviso para la suspensión global, sin repetirlo en los cinco controles subordinados. La primera política válida establece la referencia. |
| Lectura no disponible y restaurada | Una alerta tras dos fallos consecutivos de lectura, seguida de una recuperación al volver a leer. |
| Documento ausente o inválido y restaurado | Una alerta por operación tras dos lecturas del catálogo que confirmen la anomalía, seguida de una recuperación cuando se obtiene un documento válido. En producción se esperan los 20 documentos. En desarrollo una ausencia inicial permite usar el valor predeterminado. |

`monitoringEnabled` controla la observación de umbrales.
`notificationsEnabled` habilita los avisos de umbral, protección y cambios
manuales de esa operación. El diagnóstico de salud de la configuración depende
solo de la habilitación global de Telegram, ya que el documento puede faltar o
ser inválido. Los interruptores del array inicial tienen los avisos desactivados.
Para recibir avisos de suspensión manual de `OUTBOUND_EMAIL` o `POLL_NOTICES`,
activa `notificationsEnabled` en sus documentos de Atlas. Las pausas por cuenta
de login se observan mediante la métrica agregada de rechazos.

Las señales permanecen en una cola en memoria de 64 entradas. Un trabajador
dedicado agrupa hasta 20 en un mensaje cada 5 s desde el fin del trabajo
anterior. Se admite una señal del mismo tipo y operación como máximo cada
5 min. La deduplicación también se aplica a los dos avisos globales de
lectura. Al llenarse la cola se descartan nuevas señales y se incrementa
`gtog.operational.alerts.dropped`. Los envíos tienen un único intento de
aplicación y el reinicio descarta la cola y la memoria de deduplicación.
El arranque carece de mensaje de prueba y de avisos de estado inicial.

`gtog.operational.alerts.delivery` cuenta mensajes con `outcome=accepted`
para HTTP 2xx y `outcome=failed` para fallos de transporte y demás códigos HTTP.
El backend registra `OPERATIONAL_TELEGRAM_DELIVERY_FAILED` una vez por racha
de fallos y `OPERATIONAL_TELEGRAM_DELIVERY_RECOVERED` al aceptar el siguiente
envío. La entrega es de mejor esfuerzo. El contrato de configuración,
salida de red y activación se detalla en la
[guía de despliegue](despliegue-backend.md#alertas-operativas-por-telegram).

## Contrato y traspaso a Angular

Las entradas protegidas añaden `429` con `OPERATION_RATE_LIMITED` y `503`
con `OPERATION_DISABLED`. El segundo cubre una suspensión manual o una
operación que espera su primera configuración válida. Ambos devuelven
`application/problem+json` con `Cache-Control: no-store`. `Retry-After` indica
segundos cuando el plazo se conoce. En el origen CORS admitido, el navegador
puede leer esta cabecera. Los mensajes de los controles son uniformes y sus
instancias permanecen saneadas. El muro conserva su código `COMMENT_RATE_LIMIT`.

Angular debe mostrar un mensaje de espera o indisponibilidad según el código,
conservar los datos del formulario y ofrecer reintento manual. Las escrituras
quedan fuera de los reintentos automáticos. En invitaciones manuales, un
`200` con `SKIPPED / OPERATION_DISABLED` describe solo a los destinatarios
omitidos. El `401` de inicio de sesión o de participación y los rechazos
de CSRF mantienen sus circuitos existentes. El [OpenAPI](openapi.json)
mantiene las 51 operaciones. La sincronización con `gtog_app`, los permisos de
Atlas y la validación en OVH corresponden a sus etapas autorizadas.

## Criterios de aceptación de 8.3.5.2.2

- Las 19 entradas HTTP pasan por el advisor después de seguridad y CSRF.
  Los reintentos de una escritura y las llamadas internas conservan una
  única admisión por entrada.
- Suspender una operación impide sus nuevas escrituras. La pausa global de
  correo preserva las altas confirmadas, los avisos pendientes, los tokens
  ya emitidos y las cuotas de destinatarios omitidos durante un lote.
- Los límites global e individual de login permanecen independientes, con
  diagnóstico agregado y sin identificadores. Las métricas se registran
  sin ampliar la exposición de Actuator.
- El contrato generado y el versionado coinciden en los rechazos operativos.
  Las integraciones se verifican con `gtog_test` y transporte simulado.
