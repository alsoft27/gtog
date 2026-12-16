# Correos transaccionales de GTog

**Estado.** Implementación cerrada y aprobada funcional y visualmente el 2 de diciembre de 2026.
Las pruebas manuales con envíos reales fueron satisfactorias.

## Inventario

| Flujo | Asunto | Contenido y acción |
|---|---|---|
| Registro, reenvío e incorporación de una cuenta pendiente a un evento | Verifica tu correo en GTog | Motivo, vigencia e indicación de ignorarlo si no se solicitó. «Establecer mi contraseña» abre `/verify-email#token=…` para activar la cuenta. Los tres recorridos usan el mismo compositor GTog Fresh. |
| Recuperación | Restablece tu contraseña en GTog | Motivo, vigencia e indicación de ignorarlo si no se solicitó. «Restablecer mi contraseña» abre `/reset-password#token=…`. |
| Invitación presencial con fecha definida | Título del evento | Anfitrión, invitado, descripción si existe, fechas y horas informadas, zona, lugar, dirección y plazo si existe. «Ver invitación» abre `/r/{token}`. |
| Invitación en línea con fecha definida | Título del evento | Mismo compositor. Muestra la plataforma en lugar de la ubicación. |
| Invitación a una consulta | Título del evento | Mismo compositor. Muestra «Fecha por definir», candidatas con hora opcional, zona, plazo y lugar o plataforma. «Indicar disponibilidad» abre `/r/{token}`. |
| Reenvío al invitado | Título del evento | Mismo endpoint, compositor, enlace y reglas de elegibilidad, cuotas e intervalo que el primer envío. |
| Aviso al anfitrión por plazo vencido | Ha vencido el plazo de tu consulta · GTog | Explica que el plazo ha vencido e identifica la consulta. «Ver resultados» abre `/events/{id}/tracking`. |
| Aviso al anfitrión cuando todos responden | Todos los invitados han respondido · GTog | Identifica la consulta y explica que sigue abierta hasta el plazo. Mismo enlace al seguimiento. |

La verificación y el restablecimiento muestran, con unidades legibles, el mismo TTL que usa el servicio
para emitir el token. Los enlaces conservan el fragmento `#token=…`. La invitación conserva su token
individual. El aviso al anfitrión usa el identificador real del evento y no contiene un token. Todos se
construyen con `app.public-base-url`, que admite el entorno `PUBLIC_BASE_URL`.

## Composición y transporte

Los compositores de aplicación seleccionan los datos permitidos y devuelven un `MailContent` sin dependencias
de Spring ni HTML. `EmailHtmlRenderer` escapa el contenido y los atributos e inserta el resultado en
`src/main/resources/mail/message.html`. La alternativa de texto plano se deriva de los mismos datos.
Los vínculos de reunión, identificadores de sala, contraseñas e instrucciones de conexión quedan fuera
del correo, incluso cuando el acceso a la sala tiene visibilidad `ALWAYS` en la invitación web.

`SmtpEmailSenderAdapter` usa el SMTP existente y crea un `multipart/related` con un `multipart/alternative`
de texto plano y HTML, más el PNG oficial con `Content-ID: <gtog-logo>`. No requiere publicar el PNG en
un servidor. El recurso conserva su proporción y la cabecera usa `alt="GTog"`. Los mensajes mantienen
UTF-8, `Content-Language: es`, un destinatario y remitente predeterminado GTog. Las cabeceras SMTP
`X-Mailjet-TrackClick: 0` y `X-Mailjet-TrackOpen: 0` solicitan a Mailjet desactivar el seguimiento por
mensaje. La aplicación no incorpora un píxel. Las cuotas, reintentos, TLS y reclamación del aviso por
ronda se rigen por las reglas existentes.

La plantilla usa los colores de GTog Fresh, una sola columna fluida de hasta 560 px, tablas de presentación,
estilos esenciales inline, botón textual y URL de respaldo. Inter es opcional, con Arial y Helvetica de
respaldo. Los estilos móviles y oscuros complementan el diseño y dependen del cliente. El logo puede
quedar oculto aunque esté embebido. La acción principal y todo el contenido deben seguir legibles.

## Programación automática de invitaciones

Se programa después de que MongoDB confirma la publicación o el alta del anfitrión en un evento
publicado. Las escrituras rechazadas o de resultado indeterminado no generan trabajo. El ejecutor es
independiente del correo de autenticación y comparte con el envío manual el compositor GTog Fresh,
el transporte SMTP y las cuotas. Los límites de conexión, lectura y escritura SMTP siguen en
`spring.mail.properties.mail.smtp.*timeout` y son respectivamente 5, 10 y 10 segundos.

| Propiedad | Valor inicial |
|---|---:|
| `app.invitations.automatic.threads` | 1 |
| `app.invitations.automatic.queue-capacity` | 50 trabajos pendientes |
| `app.invitations.automatic.shutdown-seconds` | 30 segundos |

El apagado normal concede ese plazo para drenar la cola. Al agotarse, abandona lo que quede en cola
e intenta interrumpir el trabajo en curso. Un envío ya autorizado puede terminar. La cola vive en
memoria. Un reinicio, la saturación, un trabajo interrumpido o un fallo de proveedor pueden dejar
correos sin procesar. El rechazo no ejecuta SMTP en el hilo HTTP y la escritura confirmada se
conserva. La recuperación es manual, dentro de los límites vigentes. Si SMTP aceptó el mensaje
pero el registro falló, se conservan las reservas. El panel puede seguir sin constancia y un envío
manual posterior podría duplicarlo. Aceptación SMTP significa aceptación por el proveedor.

Si se deshabilita `OUTBOUND_EMAIL`, los trabajos aún pendientes comprueban
el permiso al comenzar. Los lotes comprueban además cada destinatario.
La omisión conserva la escritura ya confirmada y permite recuperar el envío
manualmente después de reactivar el correo. En verificación, recuperación
y avisos, el permiso se toma antes de iniciar la emisión del token o la
reclamación del aviso. [Controles operativos de correo](controles-operativos.md#correo).

Micrometer registra `gtog.invitations.automatic.jobs` con `outcome=accepted|rejected|failed`,
`gtog.invitations.automatic.recipients` con `outcome=processed|smtp_accepted|skipped|failed` y
`gtog.invitations.automatic.queue.size` como indicador de trabajos pendientes. `processed` suma
los tres resultados de destinatarios y `failed` en trabajos indica una excepción técnica que
interrumpe el trabajo. Las métricas se registran en el proceso. Se mantiene la exposición actual
de Actuator. Los diagnósticos de rechazo, fallo y apagado omiten destinatarios y enlaces.

## Vistas previas sin SMTP

```bash
mvn test -Dtest=EmailPreviewsTest -Dgtog.email.previews=true
```

El índice `execution-logs/email-previews/index.html` agrupa siete archivos HTML y siete archivos de
texto con datos ficticios. El generador usa los mismos compositores y el mismo HTML productivo. Para
la inspección en disco, sustituye la referencia CID por el PNG local contiguo. Git ignora ese directorio.

## Validación manual de envíos

1. Prepara un backend de desarrollo con credenciales SMTP de Mailjet y `MAIL_FROM` verificado.
   Fija `PUBLIC_BASE_URL` a la URL de Angular accesible desde el dispositivo que abrirá el correo.
   Mantén direcciones y tokens de prueba en el entorno privado del cliente HTTP.
2. **Cuenta.** Ejecuta `rest-api-verify.http` por pasos con un buzón controlado. El login debe
   devolver 401 hasta que el titular establezca la contraseña. Comprueba el reenvío tras el intervalo
   de cuota, la activación y el login posterior. Prueba la recuperación desde esa cuenta activa y
   comprueba que la sesión anterior se revoca al cambiar de contraseña.
3. **Invitaciones.** Crea cada variante con un anfitrión activado y un invitado con buzón controlado
   antes de publicar. Comprueba el envío al publicar y repite añadiendo un nuevo invitado tras
   publicar. Revisa el panel y el buzón. [rest-api-mail.http](../rest-api-mail.http) documenta la
   comprobación automática y el reenvío manual opcional sujeto a cuota e intervalo.
4. **Aviso de consulta.** Usa `rest-api-poll-notice.http` con una cuenta verificada, primero sin enlace
   público y con todos los votos, y en otro evento con enlace activo dejando vencer el plazo.
   Comprueba que cada ronda genera un aviso al anfitrión. Con sesión, el enlace lleva al seguimiento.
   Sin sesión, la guarda actual de Angular redirige a `/login` y el login termina en `/events`.
   Tras autenticarse hay que abrir de nuevo el enlace para ir al seguimiento concreto.
   La recuperación automática del destino se recoge como [mejora futura del frontend](plan-iteracion-1.md#8-notas-para-el-frontend)
   y no bloquea el MVP.
5. **Clientes.** Repite en Gmail web y móvil, Outlook clásico y web, y Apple Mail en escritorio y
   móvil. Revisa modo claro y oscuro, pantalla estrecha, imágenes desactivadas, zoom y botón con
   teclado. Inspecciona la versión original o de texto para comprobar CID, fragmentos, acentos,
   saltos de línea, ausencia de imágenes de seguimiento y enlaces sin redirecciones de Mailjet.
   Comprueba la recepción en el buzón. SMTP aceptado no implica entrega.

La representación y el tratamiento del CID por cada cliente, la entrega y los encabezados que conserva
Mailjet requieren esta comprobación manual. La suite del backend inspecciona el MIME local y utiliza
transporte simulado.
