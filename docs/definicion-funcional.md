# gtog — Definición funcional

Qué hace la aplicación y qué requisitos cumple. El estado de la implementación, las decisiones y la deuda
están en `plan-iteracion-1.md`; el contrato técnico de cada agregado, en `modelo-evento.md`,
`modelo-invitado.md` y `modelo-usuario.md`. Los esquemas HTTP están en [OpenAPI](openapi.json).

**Estado:** el backend del MVP (iteración 1) está implementado de R1 a R12, incluida la verificación de correo
y la recuperación de contraseña. También está cerrada la consulta de fechas por definir.
El alcance funcional del primer MVP quedó congelado el 2 de diciembre de 2026, tras la aprobación
de los [correos transaccionales GTog Fresh](correos-transaccionales.md).
El bloque 8.2 de seguridad de autenticación está aprobado y cerrado tras la validación funcional con
el frontend Angular actualizado en `gtog_app`. Los requisitos de publicación siguen pendientes en el
[bloque 8.3 del plan](plan-iteracion-1.md#bloque-83--requisitos-previos-a-publicar).

**Evolución aprobada para la primera publicación.** El
[bloque 8.4](plan-iteracion-1.md#bloque-84--experiencia-del-invitado-y-participación-vinculada-a-cuentas)
mantiene la participación sin cuenta cuando se omite el correo y añade la posibilidad de vincularla
a una cuenta GTog. La etapa 8.4.2 registra el alta pública y la respuesta a la vez. Un participante
sin correo conserva su enlace y cookie. Con correo, una cuenta pendiente puede recibir un enlace
de activación y actualizar su respuesta en plazo. Una cuenta activa debe iniciar sesión para escribir.
Conocer el correo de una cuenta pendiente permite actualizar su respuesta cuando el evento lo permite.
Esa autorización devuelve solo un acuse y no otorga acceso a su enlace, al muro ni a la información
privada del evento. Se mantiene la enumeración indirecta de cuentas activas como riesgo aceptado,
pendiente de la validación del despliegue. Los [controles operativos](controles-operativos.md)
pueden suspender temporalmente una operación y pausar el correo sin revertir
publicaciones, altas ni registros ya confirmados.

---

## 1. Qué es gtog

Organizar un evento exige dos trabajos que suelen hacerse en herramientas distintas: definir el evento y
perseguir a los invitados. Lo segundo acaba en un grupo de WhatsApp, una hoja de cálculo y el anfitrión
contando cabezas a mano. gtog junta las dos cosas con una restricción autoimpuesta: **el invitado no debe
hacer nada que no haría por un mensaje normal.** Ni instalar una aplicación, ni crearse una cuenta, ni
recordar una contraseña.

Dos rasgos lo distinguen de las herramientas existentes:

- **Convocatoria sin fricción.** El anfitrión invita con los contactos que ya tiene y el invitado entra por
  un enlace único.
- **El evento no termina cuando termina.** Cada evento tiene un muro de texto para sus participantes,
  accesible después de la fecha de fin. Los participantes pueden interactuar sin confirmar asistencia.

## 2. Actores

| Actor | Descripción | Cuenta |
|---|---|---|
| **Anfitrión** | Crea el evento y lo controla. Persona o empresa. | Sí |
| **Invitado por enlace** | Entra con su enlace único, ve el evento y responde. Su identidad es el token. | No, nunca |
| **Persona con enlace público del evento** | Se da de alta con nombre y recibe su enlace individual. | No |

Actores posteriores al MVP: co-organizador, invitado registrado y administrador de plataforma (§8).

---

## 3. El recorrido completo

**Crear el evento con fecha definida.** El anfitrión define el título, una fecha de inicio y la zona horaria.
La descripción, la hora de inicio y la fecha de fin son opcionales. Puede indicar una hora de fin solo
junto con la fecha de fin. El fin no puede ser de un día anterior al inicio. En el mismo día, si ambas
horas están informadas, la de fin debe ser posterior. Una hora ausente se conserva como tal.

- **Presencial:** nombre del lugar y dirección obligatorios. Las indicaciones y el identificador externo
  son opcionales. Las coordenadas son opcionales y se informan juntas, dentro de sus rangos. El anfitrión
  puede escribir el lugar directamente. Una futura visualización de mapas pertenece al frontend.
- **En línea:** plataforma, enlace de la reunión y, opcionalmente, identificador de sala y contraseña. El
  anfitrión decide cuándo se muestra el enlace: al confirmar asistencia, N horas antes del inicio, o siempre. Para fecha definida, la segunda opción exige hora de inicio.

**Definir cómo se responde en fecha definida.** Las opciones de respuesta no son fijas: el anfitrión define entre dos y cinco,
con el texto y el orden que quiera, y marca cuáles cuentan como asistencia. Por defecto, "Asisto" y "No
asisto". Configura además si el invitado puede comentar, si puede cambiar su respuesta y un plazo opcional.

**Añadir invitados.** El anfitrión los da de alta con nombre y correo, teléfono o ambos. El teléfono se normaliza a E.164, porque de ahí
dependen los enlaces de WhatsApp. Cada invitado recibe un token único e irrepetible que genera su enlace.
Se pueden dar de alta varios en una sola operación, todo o nada, con todos los errores por posición. El
backend admite por defecto hasta 100 por petición y 500 por evento, configurables. El alta rápida en serie
sigue siendo trabajo del frontend (RF-2.4). La futura importación CSV y desde agenda usará el mismo endpoint
de lote; no se implementan esos importadores en esta iteración.

También puede pedir un enlace público: en borrador es una intención y el enlace se crea al publicar.
Cualquiera con él se da de alta inmediatamente con nombre; el contacto es opcional. Por defecto hay 25
plazas de este origen, dentro del máximo de 500. Si un contacto ya está en el evento se descarta en silencio,
sin revelar a quién pertenece. Revocar y reactivar crea otro enlace; los invitados existentes se conservan.
No reciben correo de gtog, aunque se edite después su contacto; sí pueden recibir enlaces WhatsApp con teléfono.

**Enviar las invitaciones.** El canal se elige por invitado:

- **Correo:** al publicar una fecha definida o una consulta, GTog programa el envío a los invitados elegibles
  con correo de contacto. Si el anfitrión añade invitados tras publicar, el envío automático se limita
  a esas altas confirmadas. Añadir en borrador o editar el evento o el contacto no dispara envíos.
  Siguen disponibles el envío y el reenvío manual con las mismas cuotas y límites. La publicación y el alta
  se confirman independientemente del resultado de Mailjet.
- **WhatsApp:** envío asistido. La aplicación genera un enlace `wa.me` con el mensaje ya redactado, el
  anfitrión lo abre y pulsa enviar desde su propia cuenta, y después confirma el envío.
- **Copiar el enlace:** para pegarlo en cualquier otro medio.

Los canales disponibles dependen de los datos del invitado: sin teléfono, WhatsApp no está disponible.

**Responder.** El invitado abre su enlace, normalmente desde el móvil. Ve el evento con las fechas en su
zona horaria, el lugar o la información de conexión, y las opciones del anfitrión. Elige una o varias
opciones, puede participar en el muro y descargar un calendario. Puede indicar un correo opcional
para vincular su participación a una cuenta, conforme al bloque 8.4. Ese correo de identidad no se usa
para enviar invitaciones ni se muestra al anfitrión como contacto.

**Seguir las respuestas.** El panel muestra contadores por opción, quién no ha contestado y el estado de cada
invitación: sin enviar, enviada, abierta, respondida. Con una honestidad deliberada: de un mensaje de
WhatsApp nunca se sabrá si llegó, solo si el invitado abrió el enlace, y "enviada" por correo significa
aceptada por el proveedor, no entregada. La interfaz no debe fingir lo contrario.

---

## 4. Alcance del MVP

**Entra:** cuenta de anfitrión; evento presencial o en línea; invitados del anfitrión por correo o teléfono,
o alta por enlace público con contacto opcional; invitación por
correo o WhatsApp; opciones de respuesta configurables; página pública del invitado sin registro; panel de
seguimiento.

**No entra:** multimedia, reacciones ni conversaciones en el muro, modalidad híbrida, importación desde agenda, carga CSV,
acompañantes, campos adicionales, check-in, cuentas de empresa, recordatorios automáticos, Telegram, plantilla
de mensaje editable, aplicación móvil.

**Ampliación implementada: eventos con fecha por definir.** El anfitrión propone fechas
candidatas con fecha obligatoria y hora opcional, sin hora de fin, y un plazo obligatorio para contestar.
El invitado puede indicar disponibilidad en una, varias o ninguna. Una lista vacía se distingue de no
haber respondido. Cambiar las candidatas invalida las disponibilidades anteriores.
Se conserva solo la última respuesta. Después de vencer el plazo, los invitados ven, desde su enlace
personal, los nombres y votos de la ronda vigente y distinguen quién marcó «ninguna» de quién no votó.
El anfitrión consulta el seguimiento durante la votación y decide qué hacer con el evento al cierre.
Esta consulta termina con el resultado. Al vencer el plazo, o si todos los invitados han respondido y no hay enlace público activo,
GTog avisa por correo únicamente al anfitrión, una vez por ronda. El aviso anticipado mantiene
la votación abierta hasta el plazo. Ambos avisos enlazan al seguimiento del evento, que exige sesión.
El desarrollo se divide en pasos en el plan. Desde el paso 2 se puede crear y consultar
un borrador `DATE_POLL`, y editar sus datos generales conservando las candidatas. Admite entre dos y
diez fechas distintas (máximo configurable), mezclando horas opcionales, y plazo obligatorio. El paso 3
permite reemplazar candidatas: los cambios reales avanzan la revisión e invalidan la ronda anterior,
mientras que repetir o reordenar la conserva. Invitados, tokens y estados de invitación no cambian.
Desde el paso 4 se publica sin fecha definitiva, se muestra en los enlaces públicos y permite convocar
por correo o WhatsApp. Los mensajes muestran candidatas, horas opcionales, zona y plazo, sin inventar
inicio ni fin. Las invitaciones por correo incluyen la descripción cuando existe y tienen alternativas
HTML y texto plano. El alta pública mantiene sus restricciones y usa el plazo como ventana. La disponibilidad
se registra por invitación y revisión, con un plazo inclusivo. Las consultas no aceptan una respuesta
de asistencia. El calendario de una consulta devuelve 409. Los eventos de fecha
definida mantienen el flujo completo; omitir `eventType` conserva `FIXED_DATE`, también en documentos antiguos.

**Estados del evento:** `DRAFT → PUBLISHED`, más `CANCELLED` (solo desde `PUBLISHED`, irreversible).
`FINISHED` existe en el modelo pero ningún mecanismo lleva un evento a ese estado. El anfitrión puede eliminar definitivamente sus eventos en cualquiera de los cuatro estados.

---

## 5. Requisitos del MVP

Estado: ✓ implementado · F frontend · ✗ fuera o aplazado. El detalle de cada comportamiento
está en los modelos.

### Cuenta y acceso

| ID | Requisito | Estado |
|---|---|---|
| RF-1.1 | Registro con nombre y correo, activación con contraseña e inicio de sesión | ✓ R5 |
| RF-1.2 | Activación previa al inicio de sesión y verificación desde la base de datos al crear eventos | ✓ R12 |
| RF-1.3 | Recuperación de contraseña | ✓ R12 |
| RF-1.4 | Perfil mínimo: nombre, correo y zona horaria IANA | ✓ |
| RF-1.5 | Listado de eventos con estado y contadores (`totalGuests`, `answered`, `pending`, `attending`) | ✓ R9 |
| RF-1.6 | Diseño responsivo; la página del invitado se diseña primero para móvil | F |

### Invitados y envío

| ID | Requisito | Estado |
|---|---|---|
| RF-2.1 | Alta del anfitrión con nombre y correo o teléfono, al menos uno; el contacto es opcional en el alta pública | ✓ R6 |
| RF-2.2 | Teléfono guardado en E.164 | ✓ R6 |
| RF-2.3 | Validación de formato de correo y teléfono | ✓ R6 |
| RF-2.4 | Alta rápida en serie | F |
| RF-2.5 | Duplicados por correo o teléfono dentro del evento | ✓ R6 |
| RF-2.6 | Editar y eliminar en DRAFT o PUBLISHED; con respuesta exige confirmación y borra la respuesta en cascada | ✓ R6, R8 |
| RF-2.7 | Token único por invitado que genera su enlace | ✓ R6 |
| RF-2.8 | Canal elegido por invitado: correo o WhatsApp | ✓ |
| RF-2.9 | Canales disponibles según los datos del invitado | ✓ |
| RF-2.10 | Correo por SMTP, solo con el evento publicado, invitados HOST y sin respuesta previa; PUBLIC_LINK se omite sin cuota | ✓ R10 |
| RF-2.11 | WhatsApp asistido: generar enlaces `wa.me` con el mensaje redactado | ✓ R11 |
| RF-2.12 | Telegram | ✗ aplazado |
| RF-2.13 | Confirmar el envío de WhatsApp, declarativo e idempotente | ✓ R11 |
| RF-2.14 | Envío en bloque por canal | ✓ R10, R11 |
| RF-2.15 | Plantilla editable con variables | ✗ fuera del MVP |
| RF-2.16 | Copiar el enlace individual; el mensaje de WhatsApp sirve de alternativa de copia | ✓ |
| RF-2.17 | Reenvío a quien no ha respondido, también a quien abrió el enlace | ✓ |
| RF-2.18 | Alta de varios invitados en una sola operación, todo o nada, con todos los errores por posición | ✓ |
| RF-2.19 | Alta inmediata por enlace público del evento: se crea al publicar si se pidió, es revocable, nombre obligatorio y contacto opcional; 25 plazas por defecto y dentro del máximo total | ✓ |
| RF-2.20 | Envío automático a invitados elegibles al publicar y al confirmar nuevas altas del anfitrión en eventos publicados. | ✓ 8.4.10 backend |

### Ubicación y acceso del evento

| ID | Requisito | Estado |
|---|---|---|
| RF-3.1 | Modalidad presencial o en línea, nunca ambas | ✓ R3 |
| RF-3.2 | Presencial: nombre y dirección obligatorios; coordenadas en pareja y `placeId` opcionales | ✓ R3 (autocompletado: F) |
| RF-3.3 | Mapa con marcador arrastrable | F |
| RF-3.4 | Indicaciones adicionales en texto libre | ✓ R3 |
| RF-3.5 | Mapa embebido y botón "cómo llegar" en la página del invitado | F |
| RF-3.6 | En línea: plataforma, enlace, sala y contraseña opcionales | ✓ R3 |
| RF-3.7 | Visibilidad del enlace: al confirmar, N horas antes, o siempre | ✓ R3, R7, R8 |
| RF-3.8 | El filtrado del enlace se hace en el backend, nunca en el cliente | ✓ R7 |
| RF-3.9 | Notificar a los invitados un cambio de ubicación tras publicar | pendiente de decisión |

La ubicación o conexión se puede actualizar en borradores y publicados, aunque la fecha de inicio
haya pasado, mientras el estado siga siendo PUBLISHED. Los cambios conservan las respuestas y se ven
al abrir la invitación. La notificación automática de RF-3.9 queda fuera de esta edición.

### Opciones de respuesta de los eventos con fecha definida

| ID | Requisito | Estado |
|---|---|---|
| RF-4.1 | El anfitrión define las opciones al crear el evento | ✓ R2 |
| RF-4.2 | Conjuntos predefinidos: viven en el frontend como listas que el cliente envía | F |
| RF-4.3 | Opciones propias: etiqueta y si cuenta como asistencia | ✓ R2 |
| RF-4.4 | Entre dos y cinco; al menos una cuenta como asistencia | ✓ R2 |
| RF-4.5 | Orden definido por el anfitrión | ✓ R2 |
| RF-4.6 | Interruptor de comentario en la respuesta | Retirado. Los comentarios se publican en el muro |
| RF-4.7 | Interruptor de cambio de respuesta y plazo | ✓ R8 |
| RF-4.8 | Edición de opciones en DRAFT y, con límites, en PUBLISHED | ✓ R8 |
| RF-4.9 | Panel con el conteo por opción y los invitados sin responder | ✓ R9 |
| RF-4.10 | En fecha definida se puede elegir una o varias opciones distintas en una sola respuesta | ✓ |
| RF-4.11 | En fecha definida publicada, cambiar fecha, hora o zona borra las respuestas con confirmación si existen | ✓ |

Cada cambio de respuesta sustituye la selección anterior completa, mientras el evento admita respuestas y el anfitrión
permita modificarlas. El panel cuenta a cada invitado una vez como respondido y una vez como asistente si
alguna de sus opciones vigentes cuenta como asistencia. También distingue las personas de las selecciones.
El porcentaje por opción se calcula sobre quienes respondieron, por lo que la suma puede superar el 100 %.

**Plazo (RF-4.7).** Se aplica a primeras respuestas, cambios e inscripción pública. El evento debe seguir
publicado. El plazo es inclusivo, pero el cierre del evento es exclusivo. Si existe fecha y hora de fin,
se cierra en ese instante. Si solo hay fecha de fin, se cierra al iniciar el día siguiente en la zona
del evento. Si falta la fecha de fin, se cierra al iniciar el día siguiente de la fecha de inicio.
El plazo, si es anterior, cierra antes. Esto no cambia el estado a FINISHED.

En fecha definida, un borrador permite cambiar o quitar el plazo. Publicado, permite cambiarlo antes
del instante de inicio si existe hora, o hasta el día anterior al inicio si solo hay fecha. El plazo
no puede ser posterior al inicio conocido, o al día de inicio si falta la hora. Un plazo pasado es válido.
DATE_POLL mantiene su plazo obligatorio y sus reglas de votación.

Al cambiar la planificación de un publicado, se puede cambiar el plazo en la misma operación aunque
haya pasado el inicio anterior. Si el anfitrión omite el plazo, se conserva y se valida contra el nuevo
horario. Se conservan invitados, opciones, enlaces y envíos. El invitado vuelve a estar pendiente y
puede responder si la nueva planificación lo permite, tras consultar la invitación actualizada.

**Opciones en PUBLISHED (RF-4.8).** Se pueden renombrar y añadir. No se puede eliminar una opción con
respuestas ni cambiar su `countsAsAttendance`, porque cambiaría retroactivamente quién está confirmado y quién
ve el enlace de la sala.

---

## 6. Flujos principales

**Crear y publicar.** Datos básicos → modalidad y ubicación → opciones de respuesta → invitados → publicar.
Publicar programa el correo de los invitados elegibles. WhatsApp y la copia del enlace siguen disponibles.

Si se activó la intención de enlace público, publicar genera `/j/{joinToken}`. En borrador no hay enlace.
La persona abre la vista previa y registra el alta con su primera respuesta. Si crea una participación,
recibe su propio `/r/{token}`. La cookie permite recuperar esa participación desde el mismo navegador.
Al consultar una participación pendiente por correo sin credencial propia, el resultado es un acuse. Cancelar o finalizar conserva la vista con
canJoin=false y bloquea el alta; desactivar o revocar el enlace da el mismo 404 que uno inventado.

**Activar una cuenta.** El anfitrión indica nombre y correo. El registro responde 202 y solicita
el envío del correo de activación en segundo plano. El titular abre el enlace y establece su
contraseña. La aplicación consulta con CSRF los datos del token sin consumirlo. El titular puede editar el nombre y confirmar la contraseña. El correo se muestra como solo lectura. Al activar, la aplicación envía el token, nombre, contraseña y zona horaria con CSRF.
La cuenta queda habilitada al guardar estos datos y consumir el token. Después, el anfitrión inicia
sesión. Mientras la cuenta está pendiente, el login devuelve 401 y se puede solicitar un reenvío por
correo, con respuesta uniforme y cuota propia.

**Recuperar el acceso (RF-1.3).** La solicitud responde 202 exista o no la cuenta. El correo se envía
en segundo plano a cuentas activas, con un token de un solo uso y una hora de vigencia. El servidor
comprueba la contraseña nueva antes de consumir el token. Una contraseña fuera de los límites
devuelve 422 y permite corregirla. Tras cambiar la contraseña se revocan las sesiones anteriores,
aunque falle la limpieza posterior de tokens. El anfitrión vuelve a iniciar sesión con la nueva
contraseña. Las operaciones de recuperación son públicas y requieren CSRF.


**Responder una invitación con fecha definida.** Las consultas muestran sus candidatas y registran
la disponibilidad con su propia operación por invitación y revisión.

1. El invitado abre su enlace sin sesión ni contraseña. Un token desconocido y un evento en borrador dan el
   mismo 404. La primera apertura pasa al invitado a `OPENED`.
2. Ve solo su nombre y los datos públicos del evento: fechas locales, zona e instantes UTC. Nunca el anfitrión,
   contactos, otros invitados, tokens ni qué opciones cuentan como asistencia.
3. En un evento en línea recibe siempre plataforma y regla de visibilidad. URL, sala, contraseña e
   instrucciones llegan solo si el evento está publicado y se cumple la regla. Con "al confirmar", solo quien
   eligió al menos una opción vigente que cuenta como asistencia.
4. Un evento cancelado o finalizado devuelve 200 con su estado, para que los enlaces ya repartidos sigan
   siendo útiles, sin acceso en línea.
5. Responde con una o varias opciones del evento y un correo
   opcional. Puede cambiar su respuesta si el anfitrión lo permite y el plazo está abierto.
6. La respuesta indica `canRespond` y `canChangeResponse`, calculados en el servidor con la misma política que
   el envío, para que el frontend no reimplemente las reglas.
7. Puede descargar el archivo de calendario `.ics`, que no incluye contactos ni token y respeta el mismo
   filtro de la sala que el JSON.

**Seguir las respuestas.** El panel del evento da los totales (invitados, respondidos, pendientes,
asistentes), los contadores por opción en su orden y una fila por invitado con contacto, canal, estado de la
invitación y su respuesta. El correo que el invitado dejó al responder no se expone nunca.
En una consulta de fechas, el panel presenta el total de personas por candidata,
quién sigue pendiente y quién contestó que no tiene disponibilidad. Una persona
puede contar en varias candidatas. El listado refleja respondidos y pendientes de
la ronda vigente. La consulta no suma asistentes confirmados.

**Muro de texto (RF-5.1).** Está disponible por defecto. El anfitrión y los invitados con enlace individual
publican, consultan por páginas y borran sus propias publicaciones. El anfitrión puede moderar cualquiera
de su evento. En borrador solo accede el anfitrión. En finalizado sigue activo. Al cancelar, el muro se
mantiene visible en solo lectura para los participantes. Responder, reprogramar o cambiar candidatas
son acciones independientes del muro.

---

### Participo con una cuenta GTog

Después de iniciar sesión, el invitado puede abrir las participaciones vinculadas a su cuenta, incluidas las
que acumuló mientras estaba pendiente de activación. Puede consultar eventos publicados, finalizados y
cancelados, responder cuando el evento lo permita, descargar el calendario disponible y usar el muro con
la misma autoría del enlace individual. Un evento organizado por el usuario aparece en Participo solo
si también contiene una participación vinculada a su cuenta.

El listado muestra la respuesta vigente y sus capacidades de edición. Un voto sin candidatas y una
respuesta negativa cuentan como respondidos. Si el evento cambia de planificación y la respuesta anterior
pierde vigencia, la participación queda pendiente. Solo el detalle de una consulta muestra los votos
visibles tras el plazo. El listado omite credenciales de reunión y contactos.


### Eliminación definitiva del evento

El anfitrión puede borrar un evento propio en `DRAFT`, `PUBLISHED`, `CANCELLED` o `FINISHED`.
Desaparecen el evento, invitados, respuestas y muro. Se invalidan los enlaces y desaparece de
Organizo y Participo. Las cuentas y los demás eventos se conservan. Cancelar mantiene su flujo.
La eliminación es irreversible y no genera notificaciones. La confirmación en interfaz corresponde
a 8.4.8.

## 7. Reglas de seguridad del producto

- El token del enlace individual es aleatorio, largo y único. Participo autoriza mediante sesión y vínculo con el invitado. Exige CSRF en las escrituras, y la baja del invitado impide accesos posteriores. Los tokens no se exponen en Participo ni aparecen en logs o errores.
- Las respuestas públicas con credenciales llevan `Cache-Control: no-store` exacto.
- Un evento ajeno devuelve 404, nunca 403: un 403 confirmaría que ese identificador existe.
- Los secretos de la sala virtual no salen del servidor mientras no se cumpla la regla de visibilidad.

---

## 8. Después del MVP

Capacidades previstas y no construidas, sin numeración de requisitos porque no están comprometidas.

- **Ampliación del muro.** Fotos, conversaciones y reacciones, así como moderación avanzada y límites de
  almacenamiento.
- **Aplicación móvil.** Importación desde la agenda del teléfono, cámara directa al muro, notificaciones push,
  check-in por código QR y consulta sin conexión.
- **Más modalidades y datos del evento.** Modalidad híbrida (exige que la respuesta indique el canal de
  asistencia), acompañantes, campos adicionales por invitado, lista de espera y cupo.
- **Organización.** Co-organizadores, cuentas de empresa con varios usuarios, tipos de evento con plantillas,
  duplicar un evento, exportación de la lista de invitados.
- **Comunicación.** Recordatorios automáticos, notificaciones al invitado, plantilla de mensaje editable y
  Telegram si se comprueba que su enlace permite dirigir un contacto concreto.
- **Respuesta manual del anfitrión.** Registrar una respuesta recibida por otro medio. `GuestResponse` ganaría
  un campo `source`, con ausencia equivalente a "invitado" y sin migración.

El diseño completo de la visión original (siete módulos con sus requisitos) está en la versión 0.1 de este
documento, recuperable del historial de Git.

## 9. Fuera del producto

- Cobros, venta de entradas, gestión de proveedores y presupuesto del evento.
- Mensajería privada entre invitados.
- Lectura automática de contactos, seguidores o mensajes de WhatsApp, Instagram o X: esas plataformas no lo
  permiten a terceros. El producto usa la agenda del dispositivo y enlaces compartibles, que cubren la misma
  necesidad.
