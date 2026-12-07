# Validación focalizada del candidato JAR V14

Ejecutar solo en PostgreSQL 14.24 descartable y protegido, con datos sintéticos, red aislada y el JAR construido desde el commit definitivo. No utilizar datos reales, respaldos ni laboratorios del operador. Registrar el checksum del JAR, versión de PostgreSQL, resultados y errores sin credenciales ni cookies. Esta guía no autoriza despliegue.

## Preparación

1. Construir el JAR desde el HEAD consolidado y registrar su SHA-256. Arrancarlo únicamente contra una base sintética nueva; comprobar Flyway V1–V14 y `validate`. Preparar también una base sintética V13 y verificar su actualización a V14 sin alteración ficticia de historial.
2. Crear usuarios ADMIN y EMPLEADO y referencias sintéticas; verificar que los puertos y destinos son exclusivamente los del entorno descartable. Usar el procedimiento de topología y fixtures de [N4.1](../scripts/n41/README.md). No ejecutar `historico-sintetico.ps1`: sus expectativas D8 y ventas sin cotización son incompatibles.
3. Reutilizar `funcional.ps1` para su alcance de pagos mixtos y stock, solo tras verificar sus guardias y destinos sintéticos. Sus PASS no acreditan D9, D10 ni F1–F5. Completar por separado D7/D8 según ese README.

## Casos focalizados

| Caso | Acción y resultado esperado |
|---|---|
| D9 / F1 | ADMIN registra cobro anterior con catálogo $18.000 y comprobante $12.000: previa, detalle, contrato, pago y Finanzas muestran $12.000; fecha efectiva y registro real difieren. Rechazar descuento adicional, importe alterado con token y replay con clave reutilizada para otro importe. EMPLEADO recibe 403. |
| D9 combinado / F2 | Crear cobertura retroactiva en hueco y luego dos renovaciones CONTINUAR. Anular el primer pago: la primera renovación comienza hoy, la segunda continúa, sin alterar pagos, duración ni condiciones. Anular la primera renovación y comprobar linaje. Repetir con sucesor independiente preexistente: no se mueve. Un sucesor dependiente ya iniciado debe protegerse con 409 sin escrituras. |
| D10 / F3 | Corregir un contrato pagado conservando fechas inclusivas, pago y condiciones, con pendientes y una asistencia válida dentro del nuevo período. Confirmar y registrar nuevas visitas; la válida original permanece después de reiniciar el JAR y no se excede el cupo. Consulta de disponibilidad no escribe; anular libera la reserva y reevalúa. EMPLEADO recibe 403. |
| D10 / F4 | Simular pérdida de respuesta **después** del commit, recargar la misma pestaña y reintentar la intención guardada: mismo token y actor, un solo movimiento. Verificar que otro socio o administrador no puede recuperar esa intención como propia. |
| F5 | Previsualizar venta de producto, cambiar su precio antes de confirmar y verificar 409 sin pago ni cambio de stock. Aceptar expresamente nueva cotización, confirmar y cambiar otra vez el catálogo; replay con la misma clave devuelve el pago original sin segunda reducción de stock. Anular repone una sola vez. |
| H1/H2/H4/H5 | En navegador comprobar ficha, cancelación sin escrituras, vista coherente con confirmación, hora argentina y visibilidad de reprogramación según permisos. La aceptación estética previa no se reabre. |

Comparar antes y después con consultas de solo lectura a pagos, detalles, contratos, movimientos, asistencias y stock sintéticos. Verificar tokens obsoletos y rollback ante fallo inducido sin debilitar guardias. Si no puede ejecutarse un caso, marcarlo **pendiente**, no inferirlo de la evidencia anterior. D10 puede rechazar dependencias no resueltas; no forzar cambios ni inventar condiciones históricas.
