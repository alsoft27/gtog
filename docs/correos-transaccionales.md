# Correos transaccionales de GTog

**Estado.** Implementación cerrada y aprobada funcional y visualmente el 2 de diciembre de 2026.
Las pruebas manuales con envíos reales fueron satisfactorias.

## Inventario

| Flujo | Asunto | Contenido y acción |
|---|---|---|
| Registro y reenvío de verificación | Verifica tu correo en GTog | Motivo, vigencia e indicación de ignorarlo si no se solicitó. «Verificar mi correo» abre `/verify-email#token=…`. Ambos flujos usan el mismo compositor. |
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
2. **Cuenta.** Arranca sin `APP_AUTH_AUTOVERIFYEMAIL`. Ejecuta `rest-api-verify.http` por pasos
   con una cuenta nueva. Antes de verificar puedes solicitar un reenvío tras el intervalo
   de autenticación. Para recuperación, llama a `POST /api/auth/forgot-password` con la cuenta de
   prueba y su CSRF y abre el enlace recibido.
3. **Invitaciones.** Crea y publica cada variante con un anfitrión verificado, añade un invitado con
   un buzón controlado y envíale la invitación. `rest-api-mail.http` automatiza el recorrido básico
   con el bypass local, que solo admite un frontend en localhost o 127.0.0.1. Para usar otro host,
   emplea una cuenta ya verificada y el flujo normal. Repite el envío respetando la cuota y el intervalo.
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
