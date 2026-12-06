# N3.1 — Diagnóstico de compatibilidad histórica

El [punto de entrada](../scripts/diagnostico-n3/diagnostico.sql) identifica la
estructura real, la cruza con Flyway y produce conteos agregados. La base del
gimnasio no se consultó. Un resultado completo describe el momento de la
lectura; por sí solo no autoriza migrar ni desplegar.

**Veredicto:** N3.1 recibió **APPROVED definitivo** de la revisión independiente;
H1–H6 están cerrados. La validación es experimental y conserva los límites de
plataforma, permisos y alcance descritos abajo. No se consultó producción y el
veredicto no autoriza una conexión productiva, una migración ni un despliegue.

## Ejecución posterior a la autorización

1. Obtener del responsable un servicio `libpq` llamado `nexo_diagnostico_ro`,
   con conexión TCP, TLS con identidad verificada para el destino autorizado y
   credenciales gestionadas fuera del repositorio y del comando. Obtener por
   separado estos parámetros aprobados y cargarlos en el entorno del proceso:

   | Variable | Valor autorizado |
   |---|---|
   | `NEXO_N3_DB` | Nombre efectivo de la base. |
   | `NEXO_N3_ROL` | Rol esperado, tanto de sesión como activo. |
   | `NEXO_N3_IP` | Dirección que devuelve `inet_server_addr()` del lado servidor; no la dirección del túnel o proxy del cliente. |
   | `NEXO_N3_PUERTO` | Puerto que devuelve `inet_server_port()` del lado servidor. |
   | `NEXO_N3_ESQUEMA` | `public`, único esquema admitido. |

   No deducir los valores de una conexión que todavía se está verificando. La
   misma sesión verifica la tupla antes del catálogo y de los datos. Solo se
   publica el alias, `public` y el resultado. La tupla no sustituye TLS ni
   distingue clústeres indistinguibles detrás de una infraestructura intermediaria.
2. Usar un rol dedicado, sin propiedad de objetos ni permisos administrativos,
   con `CONNECT`, `USAGE` en `public` y `SELECT` sobre las tablas del diagnóstico
   y el historial si existe. La consulta inspecciona privilegios directos, por
   columna y alcanzables por membresía, concesiones a `PUBLIC`, propiedad en
   el alcance y permisos de secuencias. El administrador debe confirmar que
   el rol y sus membresías no tengan otras vías de escritura, incluidas
   funciones `SECURITY DEFINER`, otras bases y esquemas u objetos no inspeccionados.
   `READ ONLY` es una protección independiente de esa verificación.
3. Desde la raíz del repositorio, con Python 3 y `psql` 15 o 16:

   ```sh
   python scripts/diagnostico-n3/ejecutar.py --servicio nexo_diagnostico_ro --salida nexo-n3.1.csv
   ```

   Usar el lanzador y conservar juntos sus módulos. La ruta de salida no debe
   existir. Configurar `connect_timeout=5` en el servicio autorizado y ejecutar
   fuera de ventanas de DDL y en horario de baja carga. El lanzador limita la
   corrida a 180 s, descarta el `stderr` bruto de `psql` y devuelve solo mensajes saneados.
4. Aceptar el CSV de datos solo con código `0` del lanzador y última fila
   `control,fin_rollback,completo,`. Código `4` significa destino no verificado
   (sin CSV) o datos omitidos (CSV técnico con `fin_rollback,omitido`). Un
   error de conexión, SQL, timeout o marcador faltante no publica la salida
   parcial de `psql`. El CSV validado se escribe en un temporal único del mismo
   directorio, se cierra y se publica mediante enlace duro atómico sin sobrescribir.
   Si el destino existe o el sistema no admite ese mecanismo, la publicación
   falla de forma segura. `ON_ERROR_STOP` cierra `psql` ante un error SQL y
   PostgreSQL revierte la transacción al cerrar la conexión.

Se usa `REPEATABLE READ READ ONLY` y `ROLLBACK`. Límites por sesión de
diagnóstico: 20 s por sentencia, 1 s por espera de lock y 15 s de inactividad
dentro de la transacción. Solo se solicitan los locks normales de lectura:
pueden interferir con DDL y el snapshot puede retener versiones de filas. Las
consultas pueden recorrer tablas completas. El script no llama a `fecha_arg`
ni a otras funciones de la aplicación.

## Informe agregado y decisión

El CSV no trae encabezado; las cuatro columnas son
`bloque,control,estado,cantidad`. `cantidad` puede ser un conteo, versión o CRC32;
en el bloque `destino` contiene el esquema `public`. Un campo vacío significa que no se midió o no aplica; **0**
significa que el control ejecutado no encontró filas. Las filas no contienen
identificadores de clientes, actores, claves de idempotencia ni datos de
conexión. No se exporta un listado individual. Antes de compartir fuera del
equipo autorizado, aplicar la política de supresión de conteos pequeños.

```csv
bloque,control,estado,cantidad
destino,nexo_diagnostico_ro,verificado,public
catalogo,esquema_v1_v13,coincide,5
flyway,V6,pendiente,0
impacto_precondicion,equivalencia_v6_v7,verificable_en_snapshot,
impacto,V6_asistencias_candidatas,predicado_en_snapshot,2
impacto,V6_asistencias_a_eliminar,pendiente,2
impacto,V7_asistencias_candidatas_despues_de_v6,predicado_en_snapshot,1
impacto,V7_asistencias_a_eliminar_despues_de_v6,pendiente,1
datos,brechas_entre_contratos_activos,contexto,1
datos,controles_atribucion,no_aplica_pre_v12,
control,fin_rollback,completo,
```

Para decidir, resumir el reporte con: fecha de la corrida, versión PostgreSQL,
perfil físico identificado, historial/checksums conciliados o no, conteos de
V6/V7, bloqueos, casos de conciliación, observaciones legítimas o ambiguas,
controles omitidos y decisión pendiente con su motivo. El ejemplo anterior es
sintético.

| Estado | Criterio |
|---|---|
| `incompatible`, `omitido_precondicion`, `postgresql_no_admitido` | Bloquea una decisión de despliegue. Revisar tipos, objetos, permisos o plataforma. No usar el resultado de un esquema cercano como sustituto del perfil real. |
| Flyway `incompleto`, `fallido`, `incompatible` o ausente | Bloquea la actualización hasta explicar procedencia, checksums y orden de `installed_rank`. El baseline, si existe, debe ser el primero y no acredita ejecución previa. No se anuncian pendientes si el historial no se concilia. Cero filas fallidas no descarta un fallo revertido transaccionalmente. |
| V6/V7 con conteo positivo o `no_verificable` | Las candidatas satisfacen el predicado; para V7 el conteo supone que V6 quitó sus candidatas. Eso no acredita eliminaciones. Triggers, reglas, FK entrantes, triggers de evento o un perfil incompatible impiden verificar el efecto. En un perfil sin esas diferencias se proyecta el efecto sobre el snapshot, condicionado a esos mismos datos y a una migración exitosa. Si el historial no se concilia, el escenario es hipotético. |
| `bloquea_operacion` con conteo positivo | Identificar el flujo afectado antes de desplegar. Una incompatibilidad para leer entidades o usar una operación necesaria bloquea el despliegue; un caso histórico acotado puede conciliarse antes de habilitar ese flujo. |
| `conciliar` con conteo positivo | Revisar con evidencia y contexto; no prueba por sí solo una necesidad de reparar ni de bloquear todo el sistema. |
| `contexto` o `contexto_columna_ausente` | Puede conservarse. No tratar como error sin evidencia adicional. |
| `no_aplica_*` | El control no ejecutó esa consulta porque la versión no tiene esos objetos, o ya incluye la migración cuya proyección se solicita. |

### Qué cuenta cada grupo de datos

| Controles | Unidad e interpretación |
|---|---|
| Contratos compartidos, sin pago vinculado y activos vinculados solo a terminales | Contratos. No agrupa compras por coincidencia de fecha/importe. `PAGADO` y `PENDIENTE` son no terminales; la reversión se bloquea si otro pago no terminal comparte el contrato. Una asignación directa puede explicar un contrato sin pago. |
| Pagos con contrato de otro socio/sin socio o con varios detalles de membresía | Pagos no terminales distintos. La reversión actual rechaza esos vínculos; la consulta de múltiples unidades, en cambio, cuenta detalles y no presume que se hayan dado varios períodos. |
| Detalles de cantidad inválida y detalles no reponibles | Detalles con cantidad nula, cero o negativa. El subconjunto de productos en pagos no terminales señala reversiones que no pueden reponer stock; en membresías exige conciliación del cobro. |
| Stock, versión y desbordamientos | Productos con stock negativo o versión nula; para desbordamiento, pares pago–producto cuya suma positiva no cabe en `integer` al reponer. No es un kardex. El stock negativo no debería existir bajo el check validado: si falta o difiere, el catálogo lo señala y omite datos. |
| Fechas, períodos superpuestos, brechas y fines abiertos | Contratos o transiciones, no pares ni días. Se excluyen de la cadena los rangos inválidos e inactivos; los extremos son inclusivos. Se compara con el máximo fin previo por socio. Un fin abierto impide afirmar la siguiente brecha. Un fin abierto o brecha puede ser legítimo; una renovación puede requerir conciliación. |
| Precio desconocido y snapshot | Contratos. Antes de V11 todo snapshot está fuera del esquema; después se mide su ausencia. No inferir un precio, duración, tipo ni cupo a partir del catálogo mutable. Valores de enum desconocidos pueden impedir hidratación; cupo negativo requiere revisión. |
| Estado de socio | Socios con `activo` nulo o booleano divergente de la cobertura efectiva actual, incluida la abierta. Se usa el día comercial de Buenos Aires; el booleano no acredita una baja administrativa. |
| Asistencias huérfanas, duplicadas, pendientes, estado/fecha inválidos | Filas o excedentes por socio y día UTC−3 para duplicados. Pendiente puede ser legítimo. El estado nulo se separa de un valor no reconocido por la aplicación. |
| Asistencias válidas sin cobertura o atribución comprobable | Filas `VALIDA` sin período activo finito en la fecha comercial; desde V11 se distingue si existe un período con condiciones conocidas y desde V12 la falta de atribución y su coherencia temporal. No prueba ausencia de cobertura en el momento original, ni calcula agotamiento histórico del cupo. |
| Historial de cobertura e identidad de comando | Cambios con rangos no finitos o invertidos. En pagos/gastos con clave se separan identidad incompleta (409), actor anterior a `uid:` (`formato_username`, 409) y `uid:` cuyo sufijo no puede coincidir exactamente con el `Long` emitido por el backend (403). `formato_username` es la rama histórica del backend; no acredita que el texto pertenezca a un usuario. Un UID emitible tampoco acredita el principal ni el fingerprint de una futura solicitud. |

### Versión y límites del perfil

La referencia se obtuvo aplicando las migraciones originales con Flyway en
PostgreSQL 16. Las firmas comparan seis categorías: tablas, columnas
(incluidos tipos y defaults), restricciones, índices, secuencias y `fecha_arg`.
Si hay deriva, el CSV indica categorías distintas respecto de la versión más
cercana e inventaría objetos relevantes bajo nombres del repositorio. Un
perfil interrogable puede existir sin historial; sus datos son evaluables,
pero no se confirman pendientes de Flyway. Los perfiles son estrictos: un índice
adicional sobre una tabla inventariada o una definición equivalente emitida
de otra forma por PostgreSQL puede llevar a `incompatible`.

El diagnóstico admite servidores PostgreSQL 14.24, 15 y 16 en `public` con
`public.flyway_schema_history`. El cliente `psql` debe ser 15 o 16 incluso
con un servidor 14.24: `psql` 14 no reconoce `\getenv`. En PostgreSQL 14,
una instalación nueva concede por defecto `CREATE` sobre `public` a `PUBLIC`;
si esa concesión existe, el diagnóstico bloquea los controles de datos.
Para V9 en 14.24 se reconoce además la firma completa de restricciones
`1a877d776861a679c59abc8dac1722de`, reproducida tras `pg_dump` y restauración
de V9 sintético. Las demás categorías deben coincidir exactamente con V9;
el historial se verifica por separado. La firma original sigue admitida.
No se autorizan otros esquemas, tablas particionadas/heredadas o RLS en el
perfil medido. El catálogo no certifica todos los permisos, comportamiento de
triggers ajenos al control V6/V7, valores actuales de secuencias, capacidad,
tiempos de DDL ni efectos de escritura concurrente. No reemplaza un
ensayo completo de migración y recuperación sobre copia autorizada.

## Repetir la validación experimental

```powershell
.\mvnw.cmd '-Duser.timezone=UTC' '-Dtest=DiagnosticoHistoricoPostgresTest' test
```

Para reproducir con servidor 14.24, agregar `'-Dnexo.test.postgres=14.24'`
y tener disponible también la imagen fijada de PostgreSQL 16.15 para extraer
el cliente `psql`. El cliente se ejecuta dentro del contenedor descartable 14.24.
Ejecutar las pruebas desde una sesión sin variables de conexión externas; el
sandbox crea su propia base y sus credenciales.

Usa los contenedores descartables del `PostgresSandbox` existente y ejecuta
el punto de entrada real de `psql` como rol lector. Solo la prueba instala
migraciones y carga fixtures. Compara huellas de todas las tablas públicas y
valores de secuencias antes y después de cada diagnóstico. En el fixture de
V5, hay seis asistencias: V6 debe quitar las dos huérfanas; V7 debe quitar una
duplicada adicional de las cuatro restantes y conservar la de hora más reciente.
La prueba compara la predicción con las migraciones originales en el sandbox.

La corrida de corrección registra **4 pruebas, 0 fallos, 0 errores y 0 omisiones**
en `target/n3-correcciones-final.log`. Conservó la verificación V1–V13, las proyecciones
V6/V7 y las huellas de datos y secuencias. Las regresiones cubren `UPDATE` por
columna, membresías indirectas y propiedad; orden invertido y baseline fuera
de lugar; `BEFORE DELETE` que impide un borrado; versión bajo colación ICU,
errores de SQL y conexión saneados, CSV incompleto, actores históricos y destino
discrepante. Esa corrida usó PostgreSQL 16.15. Las cuatro pruebas también
pasaron con servidor 14.24 y cliente 16.15 (`target/pg14-n31.log`); las firmas
de catálogo V1–V13 coincidieron con la referencia existente.

Las seis pruebas focalizadas de publicación pasaron sin fallos:
`python -B -m unittest discover -s scripts/diagnostico-n3 -p test_publicacion.py -v`.
Cubren publicación exitosa, escritura parcial, error de cierre, destino
existente, destino creado concurrentemente y sistema sin soporte de enlaces
duros. Usan `psql` simulado y no conectan con PostgreSQL.

## Identificar el punto de partida

Las versiones V1–V13 son posibles puntos de referencia, no una lista de estados
reales garantizados. También puede existir una base anterior a Flyway, una línea
base, una instalación parcial o un esquema modificado fuera de Flyway. V1 usa
`CREATE TABLE IF NOT EXISTS`, por lo que su aplicación sobre tablas existentes
no demuestra que tengan sus columnas, tipos, claves ni restricciones esperadas.
Una entrada de baseline tampoco prueba que las migraciones anteriores hayan
sido ejecutadas. Verificar historial, checksums, éxito y esquema efectivo antes
de determinar las migraciones pendientes; una fila fallida, discrepancia o
historial ausente exige investigación, no reparación automática.

## Migraciones: precondiciones y riesgos

| Versión | Elementos relevantes y condiciones a verificar si está pendiente |
|---|---|
| V1 | Crea tablas, claves y restricciones solo si no existen. Una tabla histórica existente puede diferir. `detalle_pago.cantidad` es integer anulable; `producto.version` es integer anulable; `socio.activo` es boolean anulable. |
| V2 | Índices sobre asistencia, contrataciones y nombre de socio; requieren tablas y columnas compatibles. `IF NOT EXISTS` no acredita que un índice homónimo tenga la definición esperada. |
| V3 | Crea descuento si no existe; añade `pago.id_descuento` y FK sin `IF NOT EXISTS`. Una columna o restricción preexistente homónima puede impedirla; la tabla existente también debe ser compatible. |
| V4 | Crea secuencia de DNI provisional si no existe; comprobar definición y colisiones antes de usarla, sin consumir valores durante el diagnóstico. |
| V5 | Elimina dos FK por nombre y las recrea con `ON UPDATE CASCADE`; requiere nombres, columnas y referencias compatibles. Los huérfanos impedirían crear las FK. |
| V6 | Recrea FK de socio y **elimina asistencias huérfanas** antes de crear su FK. Cuantificar el posible borrado y solicitar decisión explícita antes de cualquier actualización. Otras FK pueden fallar por huérfanos o diferencias de esquema. |
| V7 | **Elimina asistencias duplicadas** por socio y fecha UTC−3, conservando la última; crea función e índice único. Cuantificar filas que se perderían; una función o índice homónimo no acredita equivalencia. |
| V8–V9 | Añaden claves de idempotencia anulables e índices únicos parciales en pago y gasto. Claves no nulas duplicadas impedirían crear los índices; verificar tipo y definición de objetos preexistentes. |
| V10 | Añade fingerprint y actor anulables a pago y gasto, sin `IF NOT EXISTS`. Columnas ya existentes pueden impedir la migración. Una clave histórica sin fingerprint o actor no permite replay confiable. |
| V11 | Añade identidad de cobertura única a socio; versión y snapshot contractual a contratación; crea historial `cambio_cobertura` con FK e índices. Objetos homónimos pueden impedirla. El check acepta los cuatro campos contractuales principales todos nulos o todos completos y coherentes con duración inclusiva. No reconstruye condiciones históricas. |
| V12 | Añade unicidad `(dni_socio,id_sm)`, atribución opcional y FK compuesta diferible en asistencia, check de estado e índice parcial; amplía operaciones del historial. Requiere objetos y nombres esperados. No atribuye asistencias históricas. |
| V13 | Añade `version integer NOT NULL DEFAULT 0` a socio, membresía y descuento; requiere las tres tablas y que las columnas no existan. No corrige `producto.version`. |

Todas las migraciones pendientes deben revisarse en orden, incluidas las
anteriores a V11. Además de la compatibilidad lógica importan permisos, espacio,
duración, locks, transacciones y una estrategia de respaldo y recuperación
probada. El diagnóstico no autoriza ejecutar Flyway.

## Clasificación provisional de hallazgos a medir

| Hallazgo | Interpretación y posible impacto |
|---|---|
| Asistencias huérfanas o duplicadas antes de V6/V7 | Riesgo concreto de borrado por migración pendiente. Bloquear la actualización hasta cuantificar, preservar y decidir. |
| Contrato referenciado por más de un pago no terminal | Ambiguo: no demuestra cobro duplicado. La reversión puede devolver 409; conciliación individual controlada. |
| Contratación sin pago vinculado | Ambigua: puede ser asignación directa legítima, no evidencia de error. No deducir causalidad. |
| Superposición activa | Puede impedir nuevas operaciones o reconstrucciones; requiere conciliación y contexto. No deducir un duplicado financiero. |
| Brecha o cobertura futura | Puede ser legítima; informar separadamente y no clasificar como error por sí sola. |
| Fechas invertidas, fin nulo o duración incoherente | Fechas invertidas requieren investigación. Fin nulo puede representar cobertura abierta heredada: no inferir su final, aunque algunas operaciones se bloqueen. |
| Cantidad nula, cero o negativa en detalle | No cumple la regla actual; puede impedir reversión de stock. Conciliar sin alterar pagos. |
| Cantidad de membresía mayor que uno | Distinguir cobro y cobertura efectivamente otorgada; no inferir automáticamente que sea duplicado ni decidir una reparación sin evidencia. |
| Stock negativo o `producto.version` nula | Riesgo para operaciones actuales; una restricción ausente, no validada o datos heredados pueden explicar el stock. El saldo histórico no puede reconstruirse solo desde el stock actual sin movimientos completos. |
| `socio.activo` nulo o diferente de la cobertura actual | Clasificar como desconocido o divergencia, no como baja administrativa ni error automático. Usar fecha comercial argentina para la cobertura. |
| Asistencia sin cobertura o atribución comprobable | Ausencia de evidencia, no prueba de asistencia ilegítima. V12 no atribuye registros históricos; una asistencia pendiente puede ser legítima. |
| Snapshot contractual ausente | Condiciones desconocidas, esperado en datos históricos; no sustituir con el catálogo mutable ni declararlo error. |
| Check, FK, índice, tipo o columna incompatible | Determinar impacto según migraciones pendientes y operaciones; discrepancias no resueltas bloquean una decisión segura de despliegue. |

Las referencias individuales, si fueran necesarias, deben mantenerse en un
canal restringido y separadas de cualquier informe agregado. No incluir en el
informe compartible nombres, DNI, correos, teléfonos ni otros datos personales.
Los conteos pequeños también pueden identificar indirectamente a una persona;
evaluar supresión o agrupación antes de compartir.
