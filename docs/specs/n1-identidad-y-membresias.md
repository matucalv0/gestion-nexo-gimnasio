# N1: identidad financiera y decisiones comerciales

Estado: **CON-H7, N1.1 y el dominio integrado N1.2–N1.4 APPROVED exclusivamente en el entorno experimental**, incluidos los hallazgos H1–H4, según revisión independiente aceptada por el usuario. V10–V12 se aplicaron solo en sandbox; no hay validación productiva ni autorización de despliegue. Las decisiones comerciales D1–D6 están implementadas y verificadas en ese alcance.

## Identidad financiera

V8/V9 guardan una clave única por pago o gasto, pero no el comando original: por ejemplo, `fechaInicioMembresia` puede descartarse al encadenar y no puede reconstruirse de modo fiable desde el período resultante. Los registros mutables tampoco son un fingerprint histórico. Por eso no es seguro considerar equivalentes dos solicitudes comparando solo el resultado actual.

Implementación experimental: V10 añade `command_fingerprint` y `command_actor` anulables a pago y gasto, que ya conservan su clave única y resultado. `v1:` precede al SHA-256 de campos semánticos del comando. Un advisory lock transaccional derivado de tipo y clave serializa las peticiones antes de consultar; efecto, fingerprint y actor se confirman o revierten juntos. La clave histórica con fingerprint o actor nulo devuelve 409; actor diferente recibe 403. Sin clave se conserva el camino anterior sin garantía de deduplicación. El hash no se deriva de precios de catálogo ni de fechas calculadas. La estabilidad de identidad de actor y evolución del canonicalizador requieren revisión antes de despliegue.

El cliente conserva una lista de comandos y claves pendientes en sessionStorage. Al abrir cada flujo ofrece reintentar cada comando original, incluso tras recarga; crear una intención nueva requiere confirmación y no borra las anteriores. La entrada se elimina ante respuesta exitosa legible, confirmación de impacto obsoleta con nueva vista o señal estructurada de rechazo definitivo de superposición sin escritura. Otros errores conservan la intención. Las respuestas terminales se muestran como anuladas o eliminadas. El almacenamiento es por pestaña: no sincroniza dispositivos ni otras pestañas y puede desaparecer al cerrar la pestaña o el navegador; no es almacenamiento duradero. No guarda credenciales ni tokens, pero el comando puede contener identificadores necesarios para reconstruirlo.

Los comandos con clave vinculan su fingerprint a `uid:<id>` obtenido de `Usuario.id` mediante el principal autenticado. Una identidad sin ID estable se rechaza. Para registros experimentales previos que guardaron un username en `command_actor`, el replay de un usuario real devuelve 409: no se presume que un username todavía identifica al mismo usuario. Las operaciones V8/V9 sin fingerprint siguen rechazándose con 409. Las solicitudes sin clave no tienen garantía de idempotencia; en una alta v4 se conserva igualmente la huella para reconocer la clase de contratación al anular, sin atribuirle por ello una clave ni un actor.

Prueba adicional en `n11-close-race.log`: en PostgreSQL un competidor esperó realmente al ganador mediante `pg_blocking_pids`; el ganador revirtió y el competidor confirmó exactamente un gasto. MockMvc comprobó recuperación del mismo gasto después de cambiar el username manteniendo `Usuario.id`. `n11-close-regression.log`: 32 pruebas seleccionadas aprobadas. `n11-close-functional-existing.log`: las clases históricas `GastoServiceTest,PagoTest` produjeron 32 errores de arranque porque la guardia N0.5 bloquea su bootstrap no experimental; no se ejecutaron sus cuerpos y no se clasifican como fallos funcionales. La prueba Node cubre la recuperación de la utilidad, no los módulos completos contra el backend.

Validación posterior: `n11-payment-rollback.log` y `n11-final-validation.log` verifican con dos transacciones y `pg_blocking_pids` que una competidora de pago espera al ganador; este ejecuta y hace flush de un pago con producto y membresía, luego revierte, y la competidora confirma. Una conexión independiente observó un pago, dos detalles, stock 5→4 y una sola contratación. La regresión seleccionada final pasó 32 pruebas.

`HistoricalGastoRunnerTest` reutiliza el contexto protegido y ejecuta métodos históricos con autoinyección y rollback por método. Gasto usa la clase original; Pago se compila desde una copia con literales de identificación y correo sustituidos por fixtures sintéticos para no usar datos posiblemente reales. No se cambiaron las reglas de las assertions. `n11-historical-both-final.log`: **32 cuerpos ejecutados; 31 pasan y uno falla**, el test histórico de gasto que espera replay exitoso con la misma clave y un importe/categoría/proveedor diferentes. El 409 actual es el cambio de contrato deliberado de N1.1, no un fallo de infraestructura. El primer intento de copia compilada usó la codificación predeterminada de Windows y falló un texto acentuado; al fijar UTF-8 ese fallo desapareció. No se ejecutó un control sobre un baseline pre-N1.1.

La revisión independiente completó los tres flujos frontend reales ante pérdida de respuesta después del commit, usando DOM simulado y transporte MockMvc hacia el contexto protegido y PostgreSQL descartable. El comando y la clave se conservaron y el reintento no duplicó fila, stock ni membresía según el flujo; `n11-independent-frontend-final.log` registra un método JUnit con tres flujos y seis POST, no tres pruebas JUnit separadas. Esta evidencia no sustituye una validación visual en navegador ni demuestra una recarga completa de página.

V10 se comprobó sobre instalación fresca y actualización V9 con datos sintéticos. `n11-complete-final.log` registra 32 pruebas seleccionadas verdes, incluidas comprobaciones contenidas en el smoke para replay, conflicto, concurrencia, terminales y legacy; la validación frontend posterior se describe arriba. No se afirma cobertura exhaustiva de autorización HTTP ni de todos los efectos sobre stock, ni RED/GREEN independiente de cada regla. No se ejecutó la suite funcional completa.

### Limitaciones y siguiente investigación

- `sessionStorage` está limitado a la misma pestaña y no garantiza retención tras cerrarla; no hay sincronización entre dispositivos.
- Los tres flujos se verificaron con DOM simulado y MockMvc, no con navegador completo; tampoco existe validación productiva.
- Una fila sintética con `socio.activo = NULL` falló al hidratar el `boolean` primitivo de `Socio`. En el próximo trabajo de membresías corresponde investigar compatibilidad y acordar el tratamiento; **no está demostrado que existan filas así en producción**. No consultar ni modificar datos productivos sin autorización.
- Las modificaciones recuperadas de `AsistenciaTest`, `PagoControllerTest`, `PagoTest`, `SocioControllerTest` y `SocioTest` quedan fuera de esta consolidación y pendientes de saneamiento y validación. La ampliación experimental no verificada de `HistoricalGastoRunnerTest` también queda fuera. No se consideran aprobadas ni se elimina su trabajo local.

Caracterización adicional registrada en `n11-complete-final.log`: en A había una cobertura actual, 30 días hasta el vencimiento actual y 300 pagados; tras eliminar la cuota intermedia se conservaron cobertura y 30 días, con 200 pagados y 100 eliminados. En B se pasó de una cobertura, 30 días y 200 pagados a ninguna cobertura actual, días no aplicables, 200 pagados y 100 eliminados tras el nuevo pago. Son sumas por estado de pago y diferencia SQL de fecha, no una verificación de todos los reportes financieros ni de la UI de días restantes.

En una carrera H6 se observó rechazo de asistencia por membresía vencida, anulación exitosa y renovación que cubrió el mismo período; en otra ejecución (`n11-h5-h6.log`) la asistencia quedó PENDIENTE y la renovación quedó futura. La barrera sincroniza el inicio, no fuerza orden interno. En una carrera H5 con pago mixto, stock inicial 5 bajó a 4 al pagar y terminó en 5; una anulación tuvo éxito y otra falló por bloqueo optimista, la membresía quedó inactiva y la asistencia histórica permaneció VALIDA. Son observaciones de intercalados específicos, no garantías generales.

El cliente debe conservar la clave y el comando pendiente ante respuesta incierta, incluidos recarga y renovación; confirmar explícitamente una intención nueva si cambia el comando o tras éxito. Una clave nueva no debe inferirse automáticamente por importe, socio ni cercanía temporal. El replay de pagos terminales devuelve el estado original sin reactivar y respeta la autorización del actor.

## Serialización propuesta por socio

Cada operación que escribe o depende de cobertura debe adquirir primero un bloqueo de fila sobre la identidad estable del socio, antes de consultar vigencia o modificar membresías, pagos y asistencias. Renovación, asignación directa, anulación/eliminación y registro de asistencia deben compartir la misma regla; si una operación involucra varios socios, ordenar las claves antes de bloquear. Bloqueos por socio distinto permiten progreso independiente. Precisar tratamiento de socios inexistentes y cambio de DNI antes de implementar; comprobar resultados con transacciones y conexiones separadas y barreras que prueben el bloqueo. Ninguna política de encadenamiento se decide mediante el lock.

### Contrato backend N1.2

- `POST /pagos/vista-previa-cobertura` recibe el mismo comando que `POST /pagos` y devuelve fechas, cambios por contrato, días perdidos y `token`. No reserva cobertura. Para confirmar, enviar ese token en `confirmacionImpacto` con el mismo comando. Un impacto sin confirmación o una confirmación obsoleta devuelve HTTP 409 con `message` e `impacto` recalculado, siempre que la operación siga siendo válida.
- `modalidadInicio`: `CONTINUAR` explícito inicia después de la cadena continua vigente o, si no la hay, después del último vencimiento activo; sin cobertura anterior inicia hoy. Si el inicio resultante es retroactivo se aplican la opción operativa y las verificaciones del hueco. `HOY` usa la fecha comercial; `PERSONALIZADA` exige `fechaInicioMembresia`. Si se omite la modalidad, una fecha explícita equivale a `PERSONALIZADA`; en los demás casos se conserva el inicio ordinario anterior. Se rechazan coberturas sin fin verificable, solapamientos heredados, cantidad distinta de uno y movimiento de un período personalizado.
- Como excepción, con la opción operativa habilitada se admite inicio anterior y cobro actual únicamente en un hueco verificable y sin mover ni recortar otros contratos. El cobro conserva su fecha y permisos habituales; el cobro efectivamente anterior mantiene las restricciones y auditoría D9. Se confirma la vista previa y se aplican las reglas existentes de asistencia. Las contrataciones ordinarias conservan la reprogramación previamente aprobada de contratos futuros elegibles.
- En el alta, el lock de intención de N1.1 y su resolución de replay preceden a `SELECT … FOR UPDATE` sobre la fila del socio. V11 asigna una identidad inmutable independiente del DNI. La cobertura se relee bajo ese lock antes de persistir pago, detalles e historial. Las contrataciones ordinarias usan huella `v2`, D9 usa `v3` y el cobro actual con cobertura anterior en hueco usa `v4`. Las huellas históricas `v1` y las demás versiones se conservan y se verifican según el formato persistido; las claves históricas sin identidad verificable siguen rechazándose.
- V11 separa fechas contratadas y efectivas, guarda nombre, tipo, duración y cupo, y conserva la identidad del plan y el precio unitario pactado. Los movimientos actualizan solo cobertura efectiva y agregan una fila en `cambio_cobertura`. Los contratos antiguos conservan sus fechas y precios existentes, con snapshot desconocido; el nombre de catálogo solo sirve como etiqueta heredada de lectura. Un reemplazo completo deja el contrato anterior inactivo, con sus fechas conservadas como referencia.
- Los indicadores `diasRestantes`, `diasCoberturaContinua`, `finCoberturaContinua` y `contratacionesFuturas` usan el día comercial `America/Argentina/Buenos_Aires`. El laboratorio usa UTC en la JVM. Una cobertura declarada abierta por datos heredados se puede leer con horizonte indeterminado; las renovaciones no reinterpretan ese período.

### Reversiones y asistencias N1.3

- `PATCH /pagos/{id}/anular` y `DELETE /pagos/{id}` conservan estados terminales distintos y no generan devoluciones. La reconstrucción desplaza los períodos futuros dependientes de la cobertura retirada, manteniendo duración efectiva, orden, precio, snapshots y vínculo al pago. Se detiene ante una brecha preexistente. Si la contratación anulada desplazó períodos, las fechas anteriores de V11 solo se recuperan si los períodos siguen sin iniciarse y no hay cambios posteriores sobre ellos. V12 registra el movimiento como `RECONSTRUCCION`.
- Si cerrar la brecha requiere modificar un período iniciado, desplazar una fecha personalizada, resolver solapamientos nuevos o deshacer operaciones posteriores, la operación devuelve `409` con `message` e `impacto`. No se emite token de confirmación porque este backend no autoriza reinterpretar la historia automáticamente.
- La atribución es opcional y se limita a un contrato del mismo socio. La reevaluación preserva la fecha y hora de cada asistencia, y procesa las fechas afectadas y las bolsas de asistencia que comparten los contratos involucrados. Usa orden cronológico de asistencias y prioriza el contrato elegible que termina primero, manteniendo la atribución anterior cuando los vencimientos coinciden y hay cupo. El cupo aplica `ceil(asistenciasPorSemana × duraciónContratada / 7)`; un cupo cero o nulo en un snapshot significa ilimitado. Un período anterior sin snapshot no acredita cupo: una asistencia afectada queda `PENDIENTE` salvo que pueda atribuirse a una cobertura comprobable. V12 no reclasifica ni atribuye asistencias previamente registradas al migrar.
- Orden de bloqueo: alta con clave → intención N1.1 y replay → fila del socio → productos por ID ascendente. Reversión → fila estable del socio, si corresponde → fila del pago → productos por ID ascendente. El registro de asistencia, el cambio de DNI, la baja del socio y la asignación directa usan la misma fila del socio. La asignación directa no modifica contratos de terceros sin una confirmación y un pago al que vincular el historial del cambio.

La aceptación experimental usa `AnulacionAsistenciaPostgresTest` para incidente A, reversiones, capacidad y rollback. Se comprueba con `pg_blocking_pids` la espera en seis cruces: dos anulaciones, renovación frente a anulación y los dos órdenes de asistencia frente a cada una. El estado final se lee desde conexiones independientes. `V12UpgradeTest` verifica la actualización desde V11, preservación de datos históricos, integridad del vínculo y cambio de DNI. El registro de la ejecución focalizada queda en `target/n13-final.log`.

### Integración frontend N1.4

Registrar pago y renovar en ficha consultan la vista previa antes de iniciar una compra y muestran fechas efectivas, pérdida de días y movimientos futuros. El comando confirmado se guarda completo en `sessionStorage`, incluida la confirmación de impacto. Un reintento sale del comando guardado; no recalcula fechas ni vuelve a consultar la vista previa. Un `409` con nuevo impacto descarta solo el intento rechazado y exige una confirmación posterior. Si el resultado sigue incierto, la intención se conserva. Los gastos mantienen su flujo existente.

### Operación y recuperación de v4

La opción `NEXO_COBERTURA_RETROACTIVA_COBRO_ACTUAL` es `false` por defecto. Para habilitar nuevas altas v4, establecerla en `true` en **todas** las instancias del mismo binario y reiniciarlas; comprobar `GET /pagos/capacidades` autenticado en cada instancia antes de habilitar el tráfico. Con `false`, la vista previa y el alta nuevos se rechazan en backend y la interfaz restringe nuevas fechas anteriores; la recuperación de intenciones persistidas no depende de la opción.

Antes de admitir la primera escritura v4, retirar del tráfico **todas las instancias incompatibles con v4** y esperar a que terminen sus solicitudes en vuelo. Verificar que todas las instancias que recibirán tráfico ejecutan un binario compatible con replay, anulación y reconstrucción v4, y comprobar sus capacidades; solo entonces restablecer el tráfico de escritura. No mantener instancias incompatibles atendiendo solicitudes sobre la misma base.

En el `docker-compose.yml` suministrado, definir la variable en el entorno de Compose o en su archivo de variables operativo; Compose la pasa al contenedor y usa `false` si falta. Cambiar ese valor por sí solo **no actualiza un contenedor existente**: con el tráfico detenido, recrear únicamente el servicio `app` con `docker compose up -d --no-deps --force-recreate app`, usando la imagen compatible ya aprobada. Comprobar la capacidad autenticada y el estado de la instancia antes de devolverle tráfico. El despliegue de una imagen nueva requiere su aprobación y procedimiento propios; estos comandos no constituyen autorización para ejecutarlo.

Para deshabilitar, retirar tráfico de escritura, esperar a que terminen las solicitudes en vuelo, configurar `false` y reiniciar todas las instancias; comprobar capacidades antes de restablecer tráfico y pedir que se recarguen las pantallas abiertas. Una solicitud admitida por una instancia aún habilitada puede confirmar hasta que termine: el cambio de entorno no cancela transacciones. No alternar instancias habilitadas y deshabilitadas durante operación normal. Un resultado incierto se reintenta con la misma clave y comando: el replay se resuelve antes de consultar la opción. Si no existe pago, se rechaza sin escritura y la intención permanece para revisión.

Después de la primera escritura v4 **no volver al binario V14 anterior**: no reconoce esa huella ni reconstruye necesariamente sus dependencias de forma segura. La recuperación es este mismo binario con la opción `false`; conserva lecturas, replay, anulación, reconstrucción, asistencias, operaciones ordinarias y D9/D10. No modificar huellas ni datos históricos para facilitar un rollback. Ante una falla de este binario, mantener escrituras detenidas hasta disponer de una versión compatible con v4 y validarla antes de reanudar.

El código `COBERTURA_RETROACTIVA_SUPERPUESTA_SIN_ESCRITURA` identifica únicamente el rechazo de una nueva alta de cobro actual por superposición, después de verificar replay y antes de escritura comercial. El cliente retira solo esa clave; no interpreta texto ni descarta otras respuestas 409.

La ficha diferencia el estado de cobertura de cada contrato, el estado financiero de los pagos y la disponibilidad de asistencias. Muestra los días del período vigente y la cobertura continua por separado. El tablero ordena las alertas por el final de la cobertura continua. Las reversiones explican sus efectos y presentan los conflictos devueltos por el servidor sin ofrecer un mecanismo para forzarlos.

| Decisión | Implementación y evidencia |
|---|---|
| D1 | Advertencia previa de pérdida de días; fecha personalizada con cobertura vigente en `MembresiasFrontendTest` (C). |
| D2 | Vista previa de movimientos y rechazo de una confirmación obsoleta (C), con persistencia verificada por PostgreSQL. |
| D3 | Eliminación desde Finanzas (A), actualización de cobertura e historial y conflicto visible al anular el reemplazo de C. |
| D4 | Inicio predeterminado desde hoy, recuperación de cobertura y renovación anticipada desde ficha (B). |
| D5 | Ambos indicadores en ficha, último día inclusivo en tablero, duración y brechas en `PagoDuracionPostgresTest` y `CoberturaTemporalTest`. |
| D6 | Cupo y condiciones congeladas en ficha; visita reevaluada al recuperar cobertura (B). Los casos sin evidencia y las carreras de asistencia se ejercitan en `AnulacionAsistenciaPostgresTest`. |

`MembresiasFrontendTest` pasó en Chromium headless a 1280×850 y 390×840, con fragmentos y módulos reales. Un relay local transmite las llamadas a MockMvc autenticado y al contexto protegido; no hay conexión a una aplicación externa. El escenario de respuesta truncada después del commit compara el comando original con su replay tras recargar. Se comprobaron el tablero, los flujos A/B/C, la renovación anticipada, el rechazo por impacto obsoleto y el conflicto histórico. El navegador no ejercita el login visual, un servidor externo, gráficos provenientes de CDN ni otros motores. La suite histórica no se adapta en N1.4; continúa excluida cuando requiere un arranque incompatible con la guardia o fixtures no aprobados para el laboratorio.

Evidencia: `target/n14-navegador.log` y `target/n14-final.log`. `MembresiasFrontendTest` busca Chrome o Edge local (o el ejecutable indicado por `NEXO_TEST_BROWSER`); usa Node con WebSocket integrado. El smoke `NexoContextSmokeTest` se ejecuta con `-Dnexo.review.frontend=true` para incluir el transporte MockMvc con DOM simulado de los flujos de pago, renovación y gasto. La prueba de navegador complementa ese control; la revisión independiente N1.2–N1.4 se registra a continuación.

#### Veredicto y resultados N1.2–N1.4

La revisión independiente emitió **APPROVED** para el dominio integrado N1.2–N1.4 y para los cuatro hallazgos H1–H4, exclusivamente en el entorno experimental.

| Verificación | Resultado |
|---|---|
| Regresión previa a las correcciones, incluido Chromium | 56 pruebas pasaron; 0 fallos, errores u omisiones (`target/n14-final.log`). |
| Corrida final de correcciones H1–H4 | 13 pruebas pasaron; 0 fallos, errores u omisiones (`target/n14-correcciones-green.log`). |
| Instalación y actualización | PostgreSQL descartable: instalación limpia V1–V12 y actualizaciones V9→V10, V10→V11 y V11→V12. V1–V10 permanecen sin cambios; V11–V12 son las versiones revisadas. |
| Configuración externa heredada | `HostOverrideConfigurationTest` e `InheritedDbConfigurationTest` pasaron por separado con valores sintéticos (`target/n14-host-override.log`, `target/n14-db-inherited.log`). |
| Recuperación en Node | `node src/test/js/financial-intent.test.mjs` pasó. |
| Suites históricas | 15 clases con `@SpringBootTest` fuera del arranque protegido, no ejecutadas. No se cuentan como fallos ni como aprobadas. |

| Hallazgo | Corrección y evidencia |
|---|---|
| H1 · Contrato compartido | Anular y eliminar devuelven HTTP 409 si otro pago no terminal referencia el mismo contrato. La comprobación ocurre bajo el bloqueo del socio y antes de cualquier escritura. Con el fixture del reviewer, una conexión independiente confirmó que ambos pagos, el contrato, el stock, la asistencia y el historial quedaron intactos; la interfaz muestra el motivo del rechazo. RED en `target/n14-revision-focal.log`. |
| H2 · Intenciones idénticas | La interfaz ofrece Reintentar, Registrar una operación nueva independiente y Cancelar. Chromium comprobó que cancelar conserva la pendiente; registrar una nueva pide otra vista previa y confirmación, genera otra clave y crea otro contrato; y reintentar recupera el comando original sin volver a previsualizarlo. RED en `target/n14-h2-red.log`. |
| H3 · Fecha comercial | Los filtros, contadores y cálculos de cobertura usan la fecha de `America/Argentina/Buenos_Aires`. Con una fecha distinta en la sesión PostgreSQL, el último día siguió contando como un día vigente en ficha, listado y tablero. RED en `target/n14-revision-focal.log`. |
| H4 · Cobertura futura | Los socios con cobertura exclusivamente futura aparecen en Programados y en Todos, y quedan fuera de Vencidos y Sin membresía. El contador Todos usa el total real de la búsqueda, incluso con otro filtro seleccionado. RED en `target/n14-revision-focal.log`. |

La revisión verificó el impacto y la reconfirmación en C; la identidad del replay y la atribución de asistencia en B; y la atomicidad de la reversión de A frente a renovaciones y asistencias concurrentes. La cobertura del navegador se limita a Chromium headless con relay local; algunos toques emulados usan activación del elemento tras verificar que es alcanzable.

Limitaciones residuales:

- La aprobación es experimental: no hay validación productiva, equivalencia con producción ni autorización de despliegue.
- La corrida corregida es focalizada (13 pruebas) sobre PostgreSQL descartable y Chromium headless local; la regresión completa de 56 pruebas es anterior a las correcciones H1–H4.
- Las 15 suites históricas con `@SpringBootTest` siguen fuera del arranque protegido; no se adaptaron ni se ejecutaron y no se cuentan como aprobadas.
- V11 tolera el `NULL` histórico de `Socio.activo` en lectura, pero no repara filas ni infiere vigencia; no está demostrado que existan tales filas en producción.
- `sessionStorage` se limita a la misma pestaña y puede perderse al cerrarla; no sincroniza dispositivos ni otras pestañas.
- La prueba de navegador no ejercita login visual, servidor externo, gráficos por CDN ni otros motores.

## Decisiones para cliente

| Tema | Ejemplo | Recomendación para deliberación |
|---|---|---|
| Encadenamiento automático | Vigente hasta día 30; nueva cuota hoy | Iniciar el día siguiente al final de la cadena continua confirmada; definir qué ocurre ante huecos. |
| Inicio hoy o personalizado | Vigente hasta día 30, se solicita día 10 | Rechazar una superposición con explicación o requerir confirmación explícita; no ignorar la fecha silenciosamente. |
| Períodos futuros | Se elimina la cuota actual y existe una futura | Permitir decidir si cubrir desde hoy o preservar el futuro; no prolongar silenciosamente la brecha. |
| Duplicado intermedio | Tres cuotas consecutivas; se elimina la segunda | Explicar efectos y pedir política para conservar o reprogramar la tercera; registrar auditoría. |
| Asistencias históricas | Se revierte un período que cubrió visitas | Preservar el hecho histórico de asistencia; decidir separadamente su estado contractual y auditoría. |
| Duración y días restantes | Inicio día 1, plan de 30 días | Definir fecha final inclusiva o intervalo semiabierto; aplicar la misma convención a UI, SQL y servicios. |
| Condiciones congeladas | Cambia el catálogo tras un pago | Conservar precio, duración y condiciones acordadas por período; definir qué excepciones permiten cambios posteriores. |

Esta tabla conserva recomendaciones históricas, anteriores a la aprobación de D1–D6, y no sustituye esas decisiones. CON-H7, N1.1 y el dominio integrado N1.2–N1.4 permanecen cerrados en el alcance experimental descrito, incluidos H1–H4. No existe aprobación productiva ni autorización de despliegue.
