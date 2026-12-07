# Roadmap integrado de estabilización Nexo

> **Estado vigente:** D1–D10 y el candidato V14 cuentan con revisión independiente aprobada en el alcance experimental documentado. La interfaz H1, H2, H4 y H5 fue aceptada por el propietario; F1–F5 quedaron cerrados. No hay validación del JAR definitivo, validación productiva ni autorización de despliegue. Los apartados históricos siguientes se conservan como contexto y no prevalecen sobre este estado.

### Cierre del candidato V14

H1 renovó la ficha; H2 incorporó vista previa y confirmación; H4 muestra fecha y hora comercial argentina; H5 hace visible la reprogramación. D9 separa fecha efectiva y momento de registro del cobro, y D10 corrige cobertura abonada sin otro ingreso. F1 protege el importe acreditado; F2 reconstruye dependencias explícitas; F3 conserva asistencias válidas; F4 recupera el token D10 en la misma pestaña; F5 exige aceptar la cotización vigente de productos.

La implementación registró 3/3 pruebas focales con Chromium y PostgreSQL 14.24 para F1–F5, y 8/8 para la corrección final F2, incluidas instalación limpia y actualización V13→V14. La revisión independiente aprobó F1, F3, F4 y F5; posteriormente aprobó F2 y su linaje explícito. Las evidencias son experimentales con datos sintéticos, no una validación del JAR definitivo. V1–V13 permanecen idénticas al commit `43211ee8da187448f063124828b52001182d916b`.

**Límites:** D10 puede rechazar correcciones con dependencias sin resolver; las condiciones históricas no acreditadas no se inventan y D8 usa el cupo del plan asociado cuando falta snapshot. Los cobros mixtos tardíos requieren precio de producto coherente con la cotización. El reintento en navegador depende de la misma pestaña. [Validación focalizada del JAR V14](VALIDACION-CANDIDATO-V14.md).

## Estado y límites

N0 general conserva pendientes de reconciliación; su estado no impide la aceptación experimental acotada de CON-H7 y N1.1. Ese cierre no aprobaba por sí mismo el resto de N1; N1.2–N1.4 recibieron después su propia revisión y aprobación experimental. Las áreas de N1 no incluidas en ese dominio siguen sin aprobación. `AUDITORIA-CONCURRENCIA.md` conserva sus IDs H1–H10: aquí se nombran `CON-H1`–`CON-H10`. La correspondencia `MEM-H1`–`MEM-H11` fue aportada por el usuario como **referencia secundaria**, no se recuperó el documento original. Ningún otro hallazgo queda cerrado por proximidad.

### Cierre experimental y próximo trabajo

| Área | Resultado y límite |
|---|---|
| CON-H7 | Aprobado: transacciones de escritura verificadas con lecturas independientes; RED/GREEN registrado en `n11-h7-*.log`. |
| N1.1 backend | Aprobado: identidad por comando y actor, replay, conflicto, concurrencia, rollback y migración V9→V10 en PostgreSQL descartable. |
| N1.1 frontend | Aprobado para los tres flujos ante pérdida de respuesta tras commit, mediante módulos reales con DOM simulado y transporte MockMvc, no navegador completo. `n11-independent-frontend-final.log`. |
| Limitaciones | `sessionStorage` se limita a la misma pestaña y puede perderse al cerrarla; no hay validación ni equivalencia productiva. |
| N1.2 · Renovaciones y cobertura contractual | Aprobado en alcance experimental: D1, D2, D4, D5, D6.2 y serialización de renovaciones (CON-H4). V11 conserva el `NULL` histórico de `Socio.activo`; la lectura tolera ese valor sin inferir vigencia ni reparar filas. |
| N1.3 · Reconstrucción y asistencia | Aprobado en alcance experimental: D3 y D6.1. El incidente A, la conservación contractual y las esperas reales de bloqueo CON-H5/H6 se ejercitaron en PostgreSQL protegido. V12 atribuye asistencias sin rellenar registros históricos. |
| N1.4 · Integración frontend | Aprobado en alcance experimental: Chromium verificó A/B/C y la recuperación exacta de pagos; pasaron 56 pruebas de regresión y dos controles de guardia con configuración sintética. La [evidencia consolidada](specs/n1-identidad-y-membresias.md#veredicto-y-resultados-n12n14) reúne N1.2–N1.4. |
| H1–H4 · Hallazgos de revisión | Cerrados en alcance experimental: contrato compartido (H1), intenciones idénticas (H2), fecha comercial (H3) y cobertura futura (H4). La corrida final pasó 13 pruebas focalizadas, sin fallos ni omisiones. |

La especificación vigente y sus límites están en `docs/specs/n1-identidad-y-membresias.md`. Este roadmap está versionado en `docs/ROADMAP-INTEGRADO-NEXO.md`.

### N2 · Integridad previa al despliegue

**Cierre definitivo de N2: APPROVED exclusivamente en el entorno experimental**, incluidos los cuatro hallazgos H1–H4 de su revisión independiente. N2 corrige ajustes de stock y ediciones obsoletas, unifica la lectura de vigencia en Rutinas y evita el envío simultáneo duplicado dentro de una instancia. La validación usó PostgreSQL descartable protegido, datos sintéticos, Chromium y SMTP simulado. Las aprobaciones previas conservan su alcance; el cierre no autoriza desplegar.

| Hallazgo | Estado y defecto reproducido | Corrección y prueba | Riesgo residual y clasificación |
|---|---|---|---|
| CON-H8 · Stock | En el baseline, un ajuste leído antes de una venta devolvía 200 y podía sobrescribir el stock vendido. N1 ya ordenaba los bloqueos de altas y reversiones. | El ajuste y la baja usan el mismo bloqueo por producto; el ajuste verifica la versión de lectura bajo ese bloqueo. El alta y la edición rechazan stock negativo. La reposición rechaza cantidades históricas inválidas o que desborden el stock. `IntegridadN2PostgresTest` observa esperas con `pg_blocking_pids` en venta/venta, venta/anulación y ambos órdenes de venta/ajuste; comprueba dos ventas A/B y B/A, la última unidad y el rollback de pagos, detalles, productos y contrato. Chromium comprueba el 409 y el ajuste posterior a la recarga. | **Bloqueante corregido en experimental.** Una reversión de un detalle inválido requiere conciliación manual. |
| CON-H9 · Ediciones | El baseline aceptaba una edición obsoleta de socio. En pagos y gastos no hay edición de importes registrada; los contratos conservan snapshots y el protocolo de N1. | Los formularios de producto, socio, plan y descuento envían la `version` obtenida en lectura. La API devuelve 409 con indicación de recargar ante una versión ausente u obsoleta o una actualización optimista que pierde la contienda. V13 agrega versiones solo a socio, plan y descuento; producto conserva la que ya tenía. `IntegridadN2PostgresTest` solapa ediciones de las tres entidades, verifica el ganador desde otra conexión y comprueba el cambio de DNI con cascada y versión. | **Bloqueante corregido en experimental.** Desplegar frontend y backend juntos; los clientes de edición con formularios anteriores necesitan recargar y enviar la versión. |
| MEM-H5 · Cantidad | N1 ya rechaza cantidad distinta de uno por detalle de membresía en compras nuevas. La interfaz fija una unidad y deshabilita el campo para esos detalles. | Se verifica que vista previa y alta rechazan cantidad 2 sin cobrar, consumir stock ni otorgar cobertura. La prueba acepta dos renovaciones independientes; Chromium comprueba el campo deshabilitado y las cantidades de los comandos reales. | **Sin bloqueante vigente.** Los pagos históricos quedan para N3 si se detectan inconsistencias. |
| MEM-H10 · Estado de socio | El `NULL` histórico se hidrata desde V11. Rutinas todavía leía `Socio.activo`; con `NULL` y cobertura vigente mostraba una señal distinta de la ficha. | Rutinas usa cobertura contractual en fecha comercial. Los fixtures distinguen ausencia de cobertura, cobertura futura, cobertura vigente aunque `activo` sea `NULL` y baja explícita que desactiva los contratos vigentes o futuros. La lectura conserva los `NULL`. | **Deuda técnica/comercial para N3.** El booleano no acredita una baja administrativa permanente; `false` y `NULL` no se concilian automáticamente ni se presume su presencia en producción. |
| CON-H10 · Avisos | El baseline permitió que el disparo manual entrara durante un envío en curso y enviara el mismo aviso. | Tras la revisión, cron y disparo manual se excluyen durante toda la corrida, desde antes de leer la fecha comercial. Un disparo superpuesto recibe 409 sin enviar correos. Los éxitos se recuerdan en memoria por tipo y socio para el día más reciente; una fecha anterior no borra ese registro. Un fallo declarado admite un nuevo disparo. | **Deuda técnica residual aceptada.** La deduplicación no atraviesa reinicios ni instancias. SMTP puede dar un resultado incierto. |

**Evidencia:** `target/n2-baseline.log` reproduce los 200 indebidos sobre `cf254fcd`. `target/n2-final.log`: **18 pruebas pasaron**, sin fallos, errores ni omisiones. Incluye instalación V1→V13, actualización sobre V12 con fixtures, PostgreSQL con conexiones independientes, regresión de pagos, gastos, membresías y asistencias, y Chromium. Se ejecutó con la guardia vigente, sin variables externas de base de datos y con la JVM en UTC. `node src/test/js/financial-intent.test.mjs` también pasó. La suite histórica `PagoValidationTest` quedó bloqueada en una corrida preliminar por su arranque fuera de la guardia; sus cuerpos no se ejecutaron.

**Correcciones de revisión N2 (H1–H4).** `target/n2-review-probe.log` conserva el RED: edición aplicada a otro socio con el mismo DNI y versión, truncamiento de `1.5` en un pago mixto, envío manual antes del 409 y pérdida de éxitos ante una fecha rezagada. El formulario de socio envía versión e identidad V11, que se comparan bajo bloqueo. El campo `cantidad` rechaza fracciones en la vista previa y el alta, y admite decimales de valor entero exacto. `target/n2-cierre.log`: **21 pruebas pasaron**, sin fallos, errores ni omisiones, incluidas las regresiones de PostgreSQL, Chromium y concurrencia con correo simulado. V1–V13 quedan intactas.

### N3.1 · Diagnóstico histórico aprobado

El [diagnóstico de solo lectura](diagnostico-historico-n3.1.md) incorpora las
correcciones H1–H6 de la revisión independiente: permisos efectivos en el
alcance, orden de Flyway, precondiciones para las proyecciones V6/V7, errores
saneados, actores históricos y verificación del destino efectivo. La corrida
`target/n3-correcciones-final.log` pasó cuatro pruebas en PostgreSQL 16.15 protegido,
incluidos V1–V13 y los borrados sintéticos de dos filas en V6 y una en V7.
La revisión independiente otorgó **APPROVED definitivo** a N3.1 y cerró H1–H6.
Además, seis pruebas focalizadas de publicación CSV pasaron, incluidos escritura
parcial, error de cierre y creación concurrente del destino. La publicación
atómica sin reemplazo requiere soporte de enlaces duros; si no está disponible,
aborta. No se consultó producción ni se autorizó desplegar; V1–V13 y las
aprobaciones experimentales anteriores se conservan.

### D7 y D8 · Reprogramación abonada y cupos históricos

**Cierre: APPROVED en entorno experimental.** D7 permite al ADMIN previsualizar y adelantar el primer contrato futuro elegible ya abonado, con confirmación ligada al estado, sin otro cobro y conservando identidad y duración; la cadena afectada se registra y las asistencias se reevalúan. D8 usa el cupo vigente del plan asociado para contratos históricos sin snapshot, según confirmación del propietario; los contratos con snapshot conservan sus condiciones congeladas. Para históricos, un cambio posterior de catálogo afecta el cupo. No se rellenan snapshots ni se ejecutan atribuciones masivas.

La revisión independiente aprobó D7 y detectó en D8 una disponibilidad sobreestimada para una asistencia histórica sin `id_sm`. La corrección comparte el cálculo de atribución con el registro, sin aplicar cambios durante la consulta; la revisión focal posterior emitió **APPROVED** y cerró ese único hallazgo.

**Evidencia experimental previa:** `ReprogramacionPostgresTest`, `PagoDuracionPostgresTest`, `MembresiasFrontendTest` con Chromium y dos métodos de `AnulacionAsistenciaPostgresTest` pasaron sobre PostgreSQL 14.24 descartable protegido. Tras la corrección D8, se reprodujo primero el fallo 0 esperado / 1 obtenido y pasaron `disponibilidadConsideraAsistenciaHistoricaSinAtribuir` y `reconstruccionAtribucionYContiendaSobreServiciosReales`; la revisión independiente volvió a ejecutar ambos con resultado favorable. Los casos incluyen igualdad de registros al consultar, snapshot, empate e ilimitado. Estas evidencias no equivalen a una validación del JAR definitivo ni a una autorización productiva.

**Siguiente paso:** construir el JAR definitivo y completar N4.1. Los ejecutores anteriores no verifican D7/D8; el procedimiento y los pasos manuales sintéticos están en [scripts/n41/README.md](../scripts/n41/README.md). V1–V13 permanecen intactas respecto de `f8b08c60c4b2d6d5662081cb705684a28a8cb01e`.

**Pendientes reservados para N3:**

- Conciliar pagos históricos con cantidades inválidas o múltiples unidades de membresía, sin modificarlos automáticamente.
- Resolver productos históricos con `version = NULL` y cantidades históricas inválidas que impidan reponer stock.
- Acordar la interpretación de `Socio.activo` heredado, incluida su relación con cobertura, `NULL` y baja administrativa; no presumir registros afectados en producción.
- Preparar la actualización y vuelta atrás de aplicación y esquema sobre una copia autorizada antes de cualquier intervención en producción.

**Limitaciones residuales aceptadas:** la deduplicación de avisos es por instancia y no sobrevive a reinicios; SMTP puede producir resultados inciertos. Las 15 suites históricas permanecen fuera del arranque protegido y no se consideran aprobadas. `sessionStorage` conserva las intenciones solo en la misma pestaña y puede perderse al cerrarla. No se ha demostrado equivalencia productiva.

### Cierre N1.2–N1.4 y hallazgos H1–H4

La revisión independiente emitió **APPROVED** para el dominio integrado N1.2–N1.4 y para los cuatro hallazgos, exclusivamente en el entorno experimental:

| Hallazgo | Cierre verificado |
|---|---|
| H1 · Contrato compartido | Anular o eliminar devuelve HTTP 409 si otro pago no terminal referencia el mismo contrato; la comprobación ocurre bajo el bloqueo del socio y antes de escribir. Una conexión independiente confirmó que pagos, contrato, stock, asistencia e historial quedaron intactos. |
| H2 · Intenciones idénticas | La interfaz permite reintentar el comando original, registrar una operación nueva independiente o cancelar. Cancelar conserva la pendiente; la operación nueva exige otra vista previa y confirmación, usa otra clave y crea otro contrato; el reintento no vuelve a previsualizar. |
| H3 · Fecha comercial | Filtros, contadores y cálculos de cobertura usan la fecha de `America/Argentina/Buenos_Aires`. Con otra fecha en la sesión PostgreSQL, el último día siguió contando como un día vigente en ficha, listado y tablero. |
| H4 · Cobertura futura | Los socios con cobertura exclusivamente futura aparecen en Programados y en Todos, y quedan fuera de Vencidos y Sin membresía; el contador Todos usa el total real de la búsqueda. |

Evidencia: `target/n14-revision-focal.log` (RED de H1, H3 y H4), `target/n14-h2-red.log` (RED de H2) y `target/n14-correcciones-green.log` (13 pruebas, 0 fallos, 0 errores, 0 omisiones). La regresión previa a las correcciones fue `target/n14-final.log` (56 pruebas verdes).

Limitaciones residuales:

- La aprobación es experimental: no hay validación productiva, equivalencia con producción ni autorización de despliegue.
- La evidencia corregida es focalizada (13 pruebas) sobre PostgreSQL descartable y Chromium headless local; la regresión completa de 56 pruebas es anterior a las correcciones H1–H4.
- Las 15 suites históricas con `@SpringBootTest` permanecen fuera del arranque protegido; no se adaptaron ni se ejecutaron y no se cuentan como aprobadas.
- V11 tolera el `NULL` histórico de `Socio.activo` en lectura, pero no repara filas ni infiere vigencia; no está demostrado que existan tales filas en producción.
- `sessionStorage` sigue limitado a la misma pestaña y puede perderse al cerrarla; no hay sincronización entre dispositivos.
- La cobertura de navegador se limita a Chromium headless con relay local; no ejercita login visual, servidor externo, gráficos por CDN ni otros motores.

### Evidencia histórica anterior a N1.1

| Tipo | Evidencia / alcance |
|---|---|
| Confirmado estáticamente | `CON-H1`: UI regenera clave por envío; `CON-H2`: lookup de clave sin comparación de payload; `CON-H5`: reversión no revierte en ese método las asistencias validadas; `CON-H10`: deduplicación de correo limitada a ejecución. No son pruebas concurrentes ejecutadas. |
| Hipótesis / dependiente de ejecución | `CON-H3` contienda de clave, `CON-H4` renovaciones solapadas, `CON-H5` doble reversión, `CON-H6` carrera asistencia, `CON-H7` escritura read-only, `CON-H8` deadlock/conflicto de stock, `CON-H9` ediciones perdidas. Las calificaciones originales prevalecen. |
| Dominio | Los IDs y las descripciones fueron aportados por el usuario; las referencias de código están revalidadas estáticamente abajo. No se ejecutaron pruebas ni se atribuyó causalidad productiva. |
| Incidentes cliente | A, B y C están preservados abajo según relato del usuario; B es compatible con el código, no una causa productiva demostrada. |
| Base actual | 28 archivos selectivos preservan contenido del respaldo; 6 archivos nuevos no aparecen en `git diff` ordinario y están listados en CSV/`git status`. El candidato es parcial. |

## Dependencias y etapas

| Hito | Alcance / dependencias | Criterio de aceptación |
|---|---|---|
| N0-A preservación y reconciliación | Matriz, resolución por archivo y copia externa protegida; no inferir legitimidad por hash. | Rutas inciertas resueltas, revisión y aprobación, Git y procedencia verificables. |
| N0-B seguridad de pruebas | Guardia fail-closed antes de datasource/Flyway; PostgreSQL descartable, entorno saneado y pruebas de rechazo sin conectar. | Guardias verificadas; migraciones solo en contenedor identificado, conexiones independientes y rollback; N0 aún requiere aceptación. |
| N0-C línea base | JDK 17/Maven, compilación, suite aislada, migraciones e inspección de recursos; comparación con artefacto cuando esté autorizado. | Resultados reproducibles y límites de procedencia documentados. Equivalencia productiva no es requisito para caracterizar un candidato aislado. |
| N1-A caracterización | Con reglas aprobadas, reproducir `CON-H1`–`CON-H7` y MEM asociados, sin suponer equivalencia. | Prueba por hallazgo, solapamiento comprobado, HTTP/estado final, controles de operaciones legítimas, evidencia RED o hipótesis refutada. |
| N1-B integridad financiera | Identidad de intención/replay/terminal (`CON-H1`–`CON-H3`, `CON-H5`) y políticas de pagos/gastos/duplicados físicos. | No duplicar un mismo cobro ante retry, rechazar payload distinto, preservar dos cobros legítimos, anulación única; cada CON y MEM evaluado por separado. |
| N1-C membresías/asistencia | Renovación, vigencia, cupos, anulación, fecha manual y asistencia (`CON-H4`–`CON-H6` y MEM que se identifiquen). | Períodos y límites aprobados, dos operaciones independientes preservadas, pendientes y huecos verificados en PostgreSQL real descartable. |
| N1-D catálogo/concurrencia | `CON-H7`–`CON-H9`, stock, ediciones y reportes; requiere escenarios demostrados. | Conflictos/rollback observables y no pérdida de operaciones legítimas; evitar locks globales indiscriminados. |
| N1-E comunicaciones | `CON-H10` solo si política requiere deduplicación entre ejecuciones. | Política de fallos/reintentos y límites de SMTP aceptados; no afirmar exactly-once sin soporte externo. |

## Decisiones comerciales previas

1. Identidad de un mismo cobro real entre empleados y reconciliación de resultados inciertos; claves distintas no demuestran intenciones legítimas distintas.
2. Encadenamiento, solapamientos, períodos inclusivos, fecha personalizada, pagos múltiples y renovación programada.
3. Reversión histórica, asistencias pendientes y efecto de anulaciones sobre membresías posteriores.
4. Cupos históricos versus catálogo mutable, estados de membresía con vencimiento nulo, precio/descuento y reporte financiero.
5. Respuesta y retención de clave tras anulación/eliminación; compatibilidad con clientes antiguos.

Las decisiones comerciales D1–D6 fueron aprobadas posteriormente. N1.2–N1.4 las implementan y quedaron aprobadas en alcance experimental, incluidos H1–H4. Los puntos de esta sección se conservan como antecedentes.

### Preparación histórica de N0.6

Tras demostrar N0.5, comenzar con **caracterización** de `CON-H1–H3`/`MEM-H8` (mismas claves y diferentes intenciones, respuesta perdida), luego `CON-H4–H6`/`MEM-H1–H3,H6,H9` (renovaciones, anulación, asistencia y escenarios cliente A/B/C), y `CON-H7`/`MEM-H11` (readOnly). Agregar `MEM-H4–H7` (duración, cantidad, causalidad y cupo) y `MEM-H10` (estado persistido) en el mismo laboratorio.

Las pruebas de caracterización documentan qué hace hoy el candidato; las **normativas** requieren aprobación de reglas comerciales y no se hacen pasar cambiando expectativas. Cada hallazgo conserva su propio resultado y evidencia. Deben verificar respuestas, estado persistido, rollback, dos conexiones solapadas donde corresponda y ausencia de pérdida de operaciones legítimas.

## Correspondencia integrada y referencias estáticas

Las rutas `services/`, `repository/` y `entity/` se abrevian respecto de `repositorio-antiguo/src/main/java/com/nexo/gestion/`; `resources/` respecto de `repositorio-antiguo/src/main/`. Esta tabla conserva observaciones históricas previas a N1.1; varias rutas recuperadas recibieron cambios posteriores. Sus conclusiones sobre H1–H3 y H7 no describen el estado aprobado actual.

| Área CON | MEM relacionado — referencia secundaria del usuario | Evidencia en candidato |
|---|---|---|
| CON-H1–H3 | MEM-H8 concurrencia e idempotencia | `services/PagoService.java:169-196`; `services/GastoService.java:37-68`; `resources/static/js/pages/registrar-pago.js:635-656`. Misma clave no compara payload; UI genera otra por envío. |
| CON-H4 | MEM-H8, MEM-H1 reversión, MEM-H2 vigencia, MEM-H3 fecha | `services/PagoService.java:115-149`; `repository/SocioMembresiaRepository.java:15-22`. Máximo futuro precede override y no comprueba inicio actual. Solapamiento concurrente es hipótesis. |
| CON-H5 | MEM-H1, MEM-H6 asistencia y MEM-H8 | `services/PagoService.java:151-163,339-393`: valida pendientes y reversión desactiva membresía del detalle; no recalcula posteriores ni revierte esas asistencias en ese método. Consecuencias requieren pruebas. |
| CON-H6 | MEM-H6, MEM-H9 zona | `services/SocioService.java:347-380,438-458`; V7 `fecha_arg`. Intercalado y zona efectiva pendientes de prueba. |
| CON-H7 | MEM-H11 baja catálogo readOnly | `services/MembresiaService.java:15-16,45-49`: hereda readOnly; pérdida efectiva depende de proveedor y no está demostrada. |
| CON-H8 | Sin equivalente directo, stock | `entity/Producto.java:19-36`; `services/PagoService.java:215-223,381-384`. Conflicto/deadlock por reproducir. |
| CON-H9 | Relación indirecta con MEM-H7 cupo mutable | `services/SocioService.java:438-456`: cupo consulta catálogo actual; edición perdida es hipótesis separada. |
| CON-H10 | Sin equivalente directo, notificaciones | `services/MembresiaNotificacionJob.java:35-83`; deduplicación local a ejecución, no prueba de envío duplicado. |

Otros MEM: **MEM-H4** `PagoService.java:145` suma duración y `entity/SocioMembresia.java:67-72` incluye extremos; definir duración comercial. **MEM-H5** `PagoService.java:204-240,248-249` multiplica cantidad/precio pero invoca una renovación por detalle. **MEM-H10** `Socio.activo` se actualiza en `PagoService.java:285-288,388-392`, mientras vigencia deriva de consultas de fechas; su divergencia concreta requiere prueba. Estos hechos estáticos no establecen impacto de datos desplegados.

## Escenarios obligatorios reportados por el cliente

- **A:** cuota duplicada genera días adicionales; eliminar el pago duplicado no corrige adecuadamente la vigencia. Diseñar prueba con dos pagos y eliminación, preservando distinción entre duplicado real y dos compras legítimas; comprobar períodos y saldo.
- **B:** eliminar una membresía vigente deja períodos futuros; un nuevo pago se encadena después y el socio permanece sin cobertura hoy. Secuencia compatible con las lecturas y reversión citadas, **no causa productiva demostrada**; verificar estado y cobertura por fecha.
- **C:** se necesita fecha personalizada con membresía activa; la interfaz la restringe (`registrar-pago.js:720-732`) y el backend prioriza vencimiento (`PagoService.java:117-126`). Probar HTTP/UI y acordar política de solapamiento antes de cambiar contrato.
