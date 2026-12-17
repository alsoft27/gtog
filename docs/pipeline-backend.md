# Construcción y publicación del backend · 8.3.4.1.1

El workflow [Imagen del backend](../.github/workflows/backend-image.yml) es manual y
solo opera sobre `main` en `alsoft27/gtog`. Construye una imagen `linux/amd64`
independiente del entorno. Después de probarla y analizarla, publica esa misma imagen
en GHCR. La configuración de ejecución se aporta externamente según el
[contrato de despliegue](despliegue-backend.md).

## Primera ejecución autorizada

1. Como propietario, revisa [GitHub Packages de alsoft27](https://github.com/alsoft27?tab=packages).
   Si `gtog-backend` existe, verifica que sea **privado**, enlázalo al repositorio y comprueba
   en **Package settings → Manage Actions access** que `alsoft27/gtog` tenga acceso de
   escritura para publicar. Si el paquete es público o el acceso no está claro,
   detén el procedimiento. La identificación por repositorio se incluye también en
   `org.opencontainers.image.source`.
2. Con el workflow en `main` remoto y la ejecución autorizada, ve a
   **Actions → Imagen del backend → Run workflow**, selecciona `main` y pulsa
   **Run workflow**. El formulario no requiere parámetros.
3. Comprueba que `validate` y `publish` hayan terminado correctamente. Revisa los
   informes de Maven y Trivy y toma la referencia por digest del resumen de
   `publish`. Comprueba expresamente la visibilidad de cada paquete después de
   su primera publicación, y verifica el digest en **Packages**. Si el paquete
   quedó público, cámbialo a privado en **Package settings** y vuelve a comprobar
   la visibilidad. Autoriza el despliegue solo después de comprobar ambos datos.
   La referencia se entregará a `gtog_infra` en 8.3.4.1.3.

En `publish`, el registro autenticado debe responder con HTTP 404 y el código
`MANIFEST_UNKNOWN` para considerar que falta la etiqueta. Una denegación de acceso,
un 404 ambiguo, un fallo de conectividad u otro error detienen la publicación.
El diagnóstico muestra la operación y el estado, con un identificador de petición
y mensajes conocidos cuando están disponibles.

Las dos primeras ejecuciones se detuvieron en `check-publication` por HTTP 400
en el listado de paquetes de la cuenta personal, primero con el filtro
`visibility=private` y después de retirarlo. Ninguna llegó a `validate` ni a
`publish`. Se eliminó ese job, las consultas a la API REST de GitHub Packages,
`confirm_new_package` y la recuperación automática basada en recibos anteriores.
El propietario asume la comprobación de privacidad en Packages.

La tercera ejecución llegó a `validate` y se detuvo en `actions/setup-java`.
La acción buscaba el build exacto `25.0.5+8` y el catálogo de Temurin ofrecía
`25.0.5+8.0.LTS`. El runner solicita ahora `25.0.5` y registra el JDK resuelto
con `java -version`. La comprobación de `25.0.5+8` durante la inspección de la
imagen usa el Java del contenedor, que procede de la base fijada en el Dockerfile.

## Jobs y herramientas

| Job | Permisos del token | Tiempo máximo | Resultado |
| --- | --- | --- | --- |
| `validate` | `contents: read` | 45 min | Ejecuta Maven, construye una vez, prueba la imagen y aplica la política de Trivy. |
| `publish` | `contents: read`, `packages: write` | 15 min | Tras el éxito de `validate`, comprueba el artefacto y la etiqueta en GHCR, publica y verifica la descarga por digest. |

Se usa `ubuntu-24.04` hospedado por GitHub sobre x86_64, Temurin `25.0.5` en el runner,
Maven Wrapper `3.3.4` con Maven `3.9.16` y la caché Maven de `setup-java`.
El resumen registra la revisión y las versiones efectivas del runner, Java,
Maven, Docker y Buildx. La publicación se serializa con un grupo de concurrencia
común sin cancelar la ejecución que ya está en curso. El checkout descarta las
credenciales. Solo `publish` recibe permiso de escritura en GHCR con
`GITHUB_TOKEN`. El workflow carece de credenciales de Atlas, Mailjet, Mapbox y
producción.

| Acción | Versión | SHA |
| --- | --- | --- |
| `actions/checkout` | v5.0.0 | `08c6903cd8c0fde910a37f88322edcfb5dd907a8` |
| `actions/setup-java` | v5.0.0 | `dded0888837ed1f317902acf8a20df0ad188d165` |
| `actions/upload-artifact` | v4.6.2 | `ea165f8d65b6e75b540449e92b4886f43607fa02` |
| `actions/download-artifact` | v4.3.0 | `d3f86a106a0bac45b974a628896c90dbdf5c8093` |

### MongoDB efímero

El Mac sigue usando Atlas con `gtog_test`. GitHub Actions ejecuta la misma suite
con transporte de correo simulado y los perfiles declarados por cada prueba.
`mongo:8.0.40-noble` aporta un Replica Set de un nodo con transacciones, sin
volúmenes persistentes. Para Maven se publica en un puerto dinámico de
`127.0.0.1`, se espera a un PRIMARY y se proporciona una URI explícita de
`gtog_test` mediante `MONGODB_URI`, con `replicaSet` y `directConnection=true`.
La prueba de arranque existente comprueba desde el cliente Java la base efectiva
y el nombre único del Replica Set antes de ejecutar la suite estándar
`./mvnw -B -ntp clean verify`. La cuarta ejecución superó las 1.464 pruebas en
1 min 44 s, sin fallos, errores ni omisiones. Los tests de configuración
conservan sus propios perfiles y dobles. Tras generar el JAR, el trap de salida
falló al resolver una variable local de limpieza. Se corrigió ese patrón en
Maven y en el análisis de Trivy.
La quinta ejecución repitió las 1.464 pruebas sin fallos, errores ni omisiones
en 1 min 38 s, limpió correctamente el contenedor de Maven y publicó los
informes de pruebas.

Para las pruebas de la imagen se usa un segundo Replica Set con bases efímeras
`gtog_dev` y `gtog_prod`. Su red Docker es interna, sin IPv6, con gateway
aislado y sin puertos publicados. El pipeline retira contenedores, redes y
volúmenes anónimos incluso tras un fallo, y el runner es desechable.

### Pruebas sobre la imagen

- Inspección de arquitectura, Java, UID/GID `10001:10001`, UTC, puerto 8080,
  entrada exec, historial, ausencia de herramientas de build y de configuración
  de despliegue empaquetada. Se comprueba la marca de configuración externa.
- Siete arranques inválidos con `--network none`: perfil implícito, ubicación
  externa sin configurar, fichero indicado ausente, perfiles incompatibles,
  propiedad de base incompatible, base de la URI incompatible y producción
  incompleta. Se exige el diagnóstico previsto antes de iniciar MongoDB o Tomcat.
- Arranques `dev` y `prod` de la misma imagen, con ficheros sintéticos montados
  en solo lectura, verificación de la red aislada y del índice creado en la base
  correcta. Bash y `/dev/tcp` consultan desde dentro `/actuator/health` y deben
  obtener `200` y un único objeto JSON con `status: "UP"`. La sonda usa HTTP/1.0
  con cierre de conexión y valida el JSON con `jq` en el runner. El control de
  privacidad de ambos perfiles rechaza `components` y `details` de inmediato
  cuando la respuesta es saludable. `groups` es opcional. El SMTP sintético
  apunta al loopback.
- El pipeline envía SIGTERM y comprueba el inicio y la finalización del cierre
  ordenado de Tomcat, además del código de salida, con un máximo de 90 s.
  El smoke test no mide el drenaje de peticiones o colas bajo carga.

La quinta ejecución completó por primera vez la construcción y exportación
de Buildx para `linux/amd64`, pero agotó la espera de la sonda. La causa exacta
sigue sin confirmarse. Se reprodujo un defecto de la sonda anterior con JSON
válido que contenía espacios y con el cuerpo partido en *chunks*. El paso ahora
registra cada fase y el último resultado de salud. Ante un fallo, conserva el
código de salida y muestra, antes de limpiar, el estado del contenedor, sus
marcadores de arranque saneados y el diagnóstico de MongoDB cuando corresponde.

En la sexta ejecución, GTog arrancó en Docker con el perfil `dev`. Pasaron las
comprobaciones de configuración externa, permisos y aislamiento. MongoDB era
PRIMARY y el backend confirmó DNS y TCP. Actuator devolvió HTTP 200, pero la
sonda rechazó el objeto con el predicado que exigía exclusivamente
`{"status":"UP"}`. El campo `groups` de Actuator es la causa probable y el
contenido de la respuesta de esa ejecución sigue sin confirmarse. El diagnóstico
actual distingue el transporte, el cuerpo vacío, la sintaxis y la estructura
JSON, el estado raíz y la privacidad, sin mostrar el cuerpo.

### Trivy y evidencias

En la séptima ejecución terminaron correctamente los smoke tests de `dev` y
`prod`, incluidos configuración externa, aislamiento, salud, índices y apagado
ordenado. El primer análisis real de Trivy cubrió Ubuntu y Java y detectó cero
secretos. La política bloqueó la publicación por 21 hallazgos HIGH y CRITICAL.
También falló el borrado de la caché del escáner por permisos.

La corrección actualiza Spring Boot a 4.1.3, que gestiona Spring Framework
7.0.11, Jackson 2.x 2.21.8 y Jackson 3.x 3.1.8. `tomcat.version` fija 11.0.30
para incorporar correcciones posteriores a 11.0.27, incluido CVE-2026-133325.
Revisar y retirar esta sobrescritura cuando el BOM de Spring Boot gestione una
versión suficientemente corregida. La actualización dirigida de glibc en runtime
está descrita en el [contrato de despliegue](despliegue-backend.md#imagen-y-contrato-para-gtog_infra).

El 17 de diciembre de 2026, las pruebas, la construcción y la validación del
contenedor terminaron correctamente. Trivy bloqueó la publicación por
CVE-2026-150246 (HIGH) en `login` y `passwd` instalados en
`1:4.13+dfsg1-4ubuntu3.2`. Canonical fija el mínimo corregido para Noble en
`1:4.13+dfsg1-4ubuntu3.4`. Los dos binarios `linux/amd64` se descargaron desde
`noble-security` y se verificaron contra el tamaño y SHA-256 de su índice APT.
El Dockerfile incluye ambos paquetes en la actualización dirigida del runtime.
Una ejecución posterior encontró ambos paquetes en la versión corregida, pero
Trivy seguía informando que la corrección no estaba disponible.
[Ficha de Canonical](https://ubuntu.com/security/CVE-2026-150246),
[USN-9867-1](https://ubuntu.com/security/notices/USN-9867-1).

Se analiza el archivo de imagen con
`ghcr.io/aquasecurity/trivy:0.77.0@sha256:6c905f47039ccead7e05e9c452b9a880e02d5a410d7eb6b70fa71fd9f7f54a36`.
Cada ejecución descarga la base de vulnerabilidades y la de Java en una caché
efímera antes de analizar el sistema Ubuntu, los paquetes Java y posibles secretos
del sistema de archivos y de la configuración de imagen. El análisis se ejecuta
sin red y lee el archivo de imagen en solo lectura. Las descargas de bases y el
análisis usan el UID y GID del runner, con caché, `HOME` y `TMPDIR` en directorios
privados. Se bloquean las vulnerabilidades Critical, las High con corrección,
las High sin corrección hasta revisión expresa, y cualquier hallazgo de secretos.
Medium y Low se informan. Los fallos del analizador o de las bases y los informes
vacíos, inválidos o incompletos también bloquean. Una vulnerabilidad bloqueante
requiere revisar la evidencia antes de proponer cambios de bases o dependencias.

**Excepción temporal para CVE-2026-150246.** El evaluador solo la aplica a
hallazgos HIGH de `login` y `passwd` instalados exactamente en
`1:4.13+dfsg1-4ubuntu3.4`, con Ubuntu 24.04 en los metadatos de Trivy y la
versión corroborada por el inventario de paquetes de Ubuntu del mismo informe.
El hallazgo debe seguir figurando sin versión corregida en los datos de
Trivy. Si la evidencia falta o se contradice, se aplica el bloqueo. La
excepción caduca automáticamente el **20 de diciembre de 2026 a las 00:00 UTC**.
Si el informe de la imagen Noble deja de contener el CVE, el evaluador avisa
de que se puede retirar la excepción. La comprobación
en un workflow queda pendiente de una ejecución autorizada.
[Aviso oficial de Canonical](https://ubuntu.com/security/notices/USN-9867-1).

El informe saneado y el Summary separan los hallazgos totales, los bloqueos
efectivos y los hallazgos exceptuados. Cada excepción conserva el CVE, la
severidad, el paquete, la versión instalada, el motivo, el aviso oficial y la
caducidad. El informe conserva todos los hallazgos. El log y el Summary
distinguen fallos del escáner, informes inválidos, bloqueos por política y
errores de limpieza. La limpieza fallida bloquea la publicación y conserva
el informe ya generado.

La validación local de la corrección superó las 1.464 pruebas Maven en
`gtog_test` sin fallos, errores ni omisiones, y las 27 pruebas del pipeline,
incluidas las simulaciones de permisos y limpieza. El POM efectivo, el árbol
de dependencias y `BOOT-INF/lib` confirmaron las versiones corregidas.
El OpenAPI versionado conserva sus 51 operaciones y 81 esquemas. El generado
es idéntico al de la revisión anterior tras normalizar el puerto local
efímero, con 50 operaciones y 74 esquemas en ambas revisiones.

El resumen y los artefactos conservan recuentos, resultados, el informe JUnit
saneado y el informe Trivy saneado durante siete días. Los informes omiten
salidas de tests, excepciones, valores de secretos y fragmentos del informe de
secretos. El archivo de imagen y la identidad comprobada solo se transfieren si
pasan todos los controles y se conservan un día. El recibo de publicación verificada
se conserva siete días.

## Artefacto y verificación

El Dockerfile se construye una vez. `validate` guarda la imagen y registra el
SHA-256 del archivo, el ID de configuración, la identidad y orden de sus capas,
origen y revisión OCI, y la ejecución e intento de validación. `publish` descarga
por ID del artefacto y contrasta esos datos con el resultado del job de validación
y con los contenidos del archivo cargado. Tras el push, calcula el digest del
manifiesto devuelto por GHCR, comprueba la configuración remota y descarga por
digest para contrastar capas y etiquetas OCI. El ID de configuración local y el
digest del manifiesto identifican objetos distintos.

La etiqueta es `ghcr.io/alsoft27/gtog-backend:sha-<commit completo>`. La referencia
de despliegue es `ghcr.io/alsoft27/gtog-backend@sha256:<digest>`. Las etiquetas
OCI incluyen origen, revisión, título, versión y fecha UTC. El workflow conserva
las versiones explícitas de Temurin del Dockerfile y registra su procedencia
cuando Buildx la proporciona. La fijación de esas bases por digest se aprobará
después de revisar sus manifiestos y su estrategia de actualización.

Si la etiqueta ya existe, `publish` muestra su digest y se detiene. Ese digest
identifica la etiqueta existente y el fallo del job impide usarlo como evidencia
de una nueva publicación validada. Si el push terminó pero falló la verificación
posterior, el propietario debe revisar la ejecución y el estado del paquete antes
de autorizar cualquier uso. Mantén este workflow como único escritor de las
etiquetas `sha-*` para evitar carreras con publicaciones externas.

## Cierre del bloque

El 15 de diciembre de 2026, **Imagen del backend #8** completó la primera
publicación verificada en GHCR en 5 min 55 s. `validate` terminó correctamente
en 5 min 15 s y `publish` en 32 s. El bloque 8.3.4.1.1 queda cerrado.
[Ejecución 49499332394](https://github.com/alsoft27/gtog/actions/runs/49499332394).

- Maven superó 1.464 pruebas, con 0 fallos, errores u omisiones. La validación
  local del pipeline superó 27 pruebas.
- Se construyó una sola imagen `linux/amd64`, se rechazaron los siete arranques
  inválidos y pasaron los smoke tests de `dev` y `prod`. Se verificaron la
  configuración externa, los permisos, el aislamiento y el apagado ordenado
  mediante SIGTERM.
- `libc6`, `libc-bin` y `locales` quedaron en `2.39-0ubuntu8.13`.
  La transferencia de la imagen y la limpieza de los recursos temporales
  concluyeron correctamente.
- Trivy 0.77.0 cubrió Ubuntu y Java y superó la política. Registró 0 CRITICAL,
  0 HIGH, 76 MEDIUM, 5 LOW, 0 UNKNOWN y 0 secretos. Los hallazgos bloqueantes
  bajaron de 21 en la séptima ejecución a 0.
- GHCR publicó la revisión `b8df7a493dc550cdd267e4a2346df47fd562199c` con
  la etiqueta `sha-b8df7a493dc550cdd267e4a2346df47fd562199c` y generó el recibo
  de publicación con la referencia verificada
  `ghcr.io/alsoft27/gtog-backend@sha256:07fce92843b1653eb099ec756ad597ce3a3ac03034607383514ece831e8901fb`.

El paquete quedó inicialmente **público**. El propietario cambió la visibilidad
a **privado** en **Package settings** sin eliminar el paquete ni volver a
publicar la imagen. La comprobación posterior del acceso web sin autenticación
devolvió HTTP 404 en una ventana de incógnito. La descarga Docker anónima queda
fuera del alcance de esa comprobación.

## Lecciones para el pipeline del frontend

- Ejecutar los contenedores que escriban en montajes con el UID/GID del runner,
  rutas privadas de caché, `HOME` y temporales escribibles, y limpieza comprobada.
- Analizar el artefacto con Trivy, conservar el informe saneado y distinguir
  entre fallos del análisis, bloqueos de la política y fallos de limpieza.
- Construir una vez, transferir por ID de artefacto y comprobar su integridad e
  identidad antes de publicar. Registrar el digest del manifiesto confirmado.
- Usar el registro autenticado para comprobar las etiquetas y reservar la
  comprobación de privacidad en **Packages** para el propietario. Verificarla
  después de la primera publicación de cada paquete.
- Validar las condiciones que necesita el despliegue, como el estado de salud,
  sin exigir formas de respuesta ajenas al contrato. Mantener los controles de
  privacidad separados y registrar el diagnóstico antes de limpiar.

## Pendiente antes del despliegue

El siguiente bloque es **8.3.4.1.2 · Pipeline del frontend**. Quedan pendientes
la transferencia del contrato a `gtog_infra` en 8.3.4.1.3, la promoción por
digest, los límites de recursos, la disponibilidad y credenciales reales de
Atlas, los periodos de salud, el drenaje bajo carga, la recepción de señales
en el VPS y el comportamiento HTTPS detrás de Caddy.
