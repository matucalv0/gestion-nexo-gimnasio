# N1: identidad financiera y decisiones comerciales

Estado: **CON-H7 y N1.1 backend, frontend y general APPROVED exclusivamente en el entorno experimental**, según revisión independiente aceptada por el usuario. V10 se aplicó solo en sandbox; no hay validación productiva ni autorización de despliegue. Las reglas comerciales de membresías siguen pendientes.

## Identidad financiera

V8/V9 guardan una clave única por pago o gasto, pero no el comando original: por ejemplo, `fechaInicioMembresia` puede descartarse al encadenar y no puede reconstruirse de modo fiable desde el período resultante. Los registros mutables tampoco son un fingerprint histórico. Por eso no es seguro considerar equivalentes dos solicitudes comparando solo el resultado actual.

Implementación experimental: V10 añade `command_fingerprint` y `command_actor` anulables a pago y gasto, que ya conservan su clave única y resultado. `v1:` precede al SHA-256 de campos semánticos del comando. Un advisory lock transaccional derivado de tipo y clave serializa las peticiones antes de consultar; efecto, fingerprint y actor se confirman o revierten juntos. La clave histórica con fingerprint o actor nulo devuelve 409; actor diferente recibe 403. Sin clave se conserva el camino anterior sin garantía de deduplicación. El hash no se deriva de precios de catálogo ni de fechas calculadas. La estabilidad de identidad de actor y evolución del canonicalizador requieren revisión antes de despliegue.

El cliente conserva una lista de comandos y claves pendientes en sessionStorage. Al abrir cada flujo ofrece reintentar cada comando original, incluso tras recarga; crear una intención nueva requiere confirmación y no borra las anteriores. Solo una respuesta exitosa con cuerpo legible resuelve y elimina su entrada. Las respuestas terminales se muestran como anuladas o eliminadas. El almacenamiento es por pestaña: no sincroniza dispositivos ni otras pestañas y puede desaparecer al cerrar la pestaña o el navegador; no es almacenamiento duradero. No guarda credenciales ni tokens, pero el comando puede contener identificadores necesarios para reconstruirlo.

Los nuevos fingerprints se vinculan a `uid:<id>` obtenido de `Usuario.id` mediante el principal autenticado. Una identidad sin ID estable se rechaza. Para registros experimentales previos que guardaron un username en `command_actor`, el replay de un usuario real devuelve 409: no se presume que un username todavía identifica al mismo usuario. Las operaciones V8/V9 sin fingerprint siguen rechazándose con 409, y las solicitudes sin clave mantienen el comportamiento heredado sin garantía de idempotencia.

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

Estas recomendaciones no son reglas aprobadas. CON-H7 está cerrado solo en el alcance experimental descrito; quedan por caracterizar días restantes, agregados financieros, H6 y los escenarios de reversión concurrente aún no demostrados.
