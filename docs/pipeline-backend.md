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
   escritura para publicar. La identificación por repositorio se incluye también en
   `org.opencontainers.image.source`. Un paquete público bloquea el workflow.
2. En **Actions → Imagen del backend → Run workflow**, selecciona `main`. Marca
   `confirm_new_package` únicamente si comprobaste que el paquete aún no existe.
   GitHub crea inicialmente un paquete privado. Una vez publicado, confirma su
   visibilidad también en la interfaz de Packages.
3. Comprueba los resultados de los tres jobs y toma la referencia por digest del
   resumen de `publish`. Ese valor se entregará a `gtog_infra` en 8.3.4.1.3.

En un paquete privado comprobado, GHCR debe responder explícitamente
`MANIFEST_UNKNOWN` para considerar que falta la etiqueta. Si la consulta directa
de Packages devuelve 404, se lista el espacio personal con `package_type=container`
y se comprueba la visibilidad en los metadatos de `gtog-backend`. Un error del
listado o una página incompleta sin el paquete bloquean la ejecución. Un listado
completo sin coincidencia y un 404 de la consulta anónima requieren además
`confirm_new_package`. Si el paquete ya existe, se debe corregir el acceso de
Actions y mantener esa confirmación desmarcada.

La primera ejecución se detuvo en `check-publication` cuando el listado con
`visibility=private` devolvió HTTP 400 tras el 404 de la consulta directa.
`validate` y `publish` no llegaron a ejecutarse. Se ha retirado el filtro y se
ha añadido un diagnóstico con la operación, el estado HTTP, el identificador de
petición de GitHub cuando es válido y mensajes de una lista conocida. La siguiente
ejecución autorizada comprobará la compatibilidad con el token real de Actions.

## Jobs y herramientas

| Job | Permisos del token | Tiempo máximo | Resultado |
| --- | --- | --- | --- |
| `check-publication` | `contents: read`, `packages: read`, `actions: read` | 5 min | Verifica visibilidad, estado de la etiqueta y procedencia de una publicación previa. |
| `validate` | `contents: read` | 45 min | Ejecuta Maven, construye una vez, prueba la imagen y aplica la política de Trivy. |
| `publish` | `contents: read`, `packages: write` | 15 min | Verifica el artefacto de `validate`, publica si corresponde y verifica la descarga por digest. |

Se usa `ubuntu-24.04` hospedado por GitHub sobre x86_64, Temurin `25.0.5+8`,
Maven Wrapper `3.3.4` con Maven `3.9.16` y la caché Maven de `setup-java`.
El resumen registra la revisión y las versiones efectivas del runner, Java,
Maven, Docker y Buildx. La publicación se serializa con un grupo de concurrencia
común sin cancelar la ejecución que ya está en curso. El checkout descarta las
credenciales. El token temporal se usa en los pasos que consultan o publican;
el workflow carece de credenciales de Atlas, Mailjet, Mapbox y producción.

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
`./mvnw -B -ntp clean verify`. La referencia es 1.464 pruebas, sin fallos,
errores ni omisiones. Los tests de configuración conservan sus propios perfiles
y dobles. No se ha identificado una prueba que requiera un servicio exclusivo
de Atlas. La primera ejecución comprobará esa compatibilidad sobre todo el conjunto.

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
  obtener `200` con `{"status":"UP"}`. El SMTP sintético apunta al loopback.
- El pipeline envía SIGTERM y comprueba el inicio y la finalización del cierre
  ordenado de Tomcat, además del código de salida, con un máximo de 90 s.
  El smoke test no mide el drenaje de peticiones o colas bajo carga.

### Trivy y evidencias

Se analiza el archivo de imagen con
`ghcr.io/aquasecurity/trivy:0.77.0@sha256:6c905f47039ccead7e05e9c452b9a880e02d5a410d7eb6b70fa71fd9f7f54a36`.
Cada ejecución descarga la base de vulnerabilidades y la de Java en una caché
efímera antes de analizar el sistema Ubuntu, los paquetes Java y posibles secretos
del sistema de archivos y de la configuración de imagen. El análisis se ejecuta
sin red. Se bloquean las vulnerabilidades Critical, las High con corrección,
las High sin corrección hasta revisión expresa, y cualquier hallazgo de secretos.
Medium y Low se informan. Los fallos del analizador o de las bases y los informes
vacíos, inválidos o incompletos también bloquean. No existen exclusiones
automáticas. Una vulnerabilidad bloqueante requiere revisar la evidencia antes
de proponer cambios de bases o dependencias.

El resumen y los artefactos conservan recuentos, resultados, el informe JUnit
saneado y el informe Trivy saneado durante siete días. Los informes omiten
salidas de tests, excepciones, valores de secretos y fragmentos del informe de
secretos. El archivo de imagen y la identidad comprobada solo se transfieren si
pasan todos los controles y se conservan un día. El recibo de publicación verificada
se conserva siete días.

## Artefacto y recuperación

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

En una nueva ejecución manual, una etiqueta existente solo se reutiliza cuando
su digest y configuración tienen un recibo vigente de una ejecución anterior
satisfactoria de este workflow en `main` para esa revisión. Una etiqueta sin
recibo válido bloquea, aunque las anotaciones coincidan. Si la ejecución se
interrumpió entre el push y la verificación final, usa **Re-run failed jobs**
en la misma ejecución mientras conserve el artefacto de validación. `publish`
compara la etiqueta con ese artefacto y puede dejar el recibo sin volver a
publicarla. Si el artefacto o el recibo expiraron, o si hay discrepancias, detén
la publicación y solicita revisión del propietario. El procedimiento automático
no elimina paquetes ni sustituye etiquetas. Mantén este workflow como único
escritor de las etiquetas `sha-*` para evitar carreras con publicaciones externas.

## Pendiente antes de publicar o desplegar

La primera ejecución autorizada verificará el conjunto Maven y la arquitectura,
la construcción real, los arranques de la imagen, la política aplicada a un
informe real y el acceso efectivo a GHCR. La validación posterior en
infraestructura incluye promoción por digest, límites de recursos, disponibilidad
y credenciales reales de Atlas, periodos de salud, drenaje bajo carga,
recepción de señales en el VPS y comportamiento HTTPS detrás de Caddy.
