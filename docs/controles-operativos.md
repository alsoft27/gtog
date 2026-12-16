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
se recuperan desde Atlas. La instrumentación y la clasificación de resultados
de negocio se incorporarán en 8.3.5.2.2.

### Correo y siguientes subbloques

`OUTBOUND_EMAIL` tiene precedencia sobre verificación, recuperación, invitaciones
automáticas y manuales y avisos de consultas. En 8.3.5.2.2 se conectará el control
antes de reservar cuota, emitir tokens, reclamar avisos o iniciar trabajos
pendientes. La suspensión preservará las operaciones de negocio ya confirmadas.
Una operación admitida puede terminar. La instrumentación AOP, la distinción de
fallos de login por identificador y el contrato HTTP se incorporan en 8.3.5.2.2.
Telegram corresponde a 8.3.5.2.3. La configuración de Atlas, los permisos y la
validación en OVH corresponden a 8.3.5.2.4.
