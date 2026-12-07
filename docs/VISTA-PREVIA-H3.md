# Revisar cobros tardíos y correcciones de cobertura

Esta vista previa usa datos ficticios y PostgreSQL 14.24 descartable. Solo escucha en `127.0.0.1`. Cada arranque vuelve a sembrar los casos; detenerla descarta los cambios hechos durante la revisión.

## Iniciar y detener

En PowerShell, desde el worktree `nexo-membresias-d1-d6`, con Docker Desktop en ejecución y Java 17:

```powershell
powershell -NoProfile -File .\scripts\iniciar-vista-h3.ps1
```

Cuando la consola indique que está disponible, abrir [http://127.0.0.1:8187/login.html](http://127.0.0.1:8187/login.html). Los dos usuarios sintéticos usan la contraseña `Demo-Nexo-H3-2026!`.

Para una ejecución independiente con puerto dinámico, generar un identificador hexadecimal de 32 caracteres:

```powershell
$run = [guid]::NewGuid().ToString('N')
.\scripts\iniciar-vista-h3.ps1 -Port 0 -RunId $run
```

La línea `NEXO_PREVIEW_READY` informa identificador, PID y puerto efectivo. Antes de conectar, verificar que coinciden con esta ejecución y con el PID propietario del listener `127.0.0.1` mediante `Get-NetTCPConnection`. Detener desde otra terminal con `.\scripts\detener-vista-h3.ps1 -RunId <identificador>`; no utilizar la señal de otra instancia.

| Usuario | Permisos |
|---|---|
| `nexo-demo-admin` | Puede registrar cobros tardíos, corregir cobertura y anular pagos. |
| `nexo-demo-empleado` | Puede usar el pago habitual; las acciones retroactivas no aparecen. |

Desde otra terminal, en el mismo worktree:

```powershell
powershell -NoProfile -File .\scripts\detener-vista-h3.ps1
```

## Recorrido de aceptación

Los períodos se calculan respecto del día argentino al iniciar. Para cada caso, buscá al socio por el DNI indicado.

| Caso | Qué probar |
|---|---|
| **Ana `97000001` · cobro faltante** | Registrar un pago de **Funcional demo**, seleccionar **El cobro se realizó otro día**, elegir dos días atrás, ingresar $12.000 netos y escribir un motivo. Dejar **Desde hoy** como inicio. La confirmación debe distinguir la fecha de cobro del período y mostrar $18.000 solo como referencia. En Finanzas, buscar el ingreso de $12.000 en la fecha efectiva. |
| **Bruno `97000002` · cobro y cobertura anteriores** | Hacer lo mismo, pero elegir **Fecha personalizada** con inicio dos días atrás. La vista previa debe mostrar una asistencia pendiente atribuible. Cancelar una vez y verificar que la selección se conserva; confirmar y buscar la asistencia validada en su día original. |
| **Carla `97000003` · duplicados y corrección** | En el historial de pagos, verificar y anular **#9707** y **#9708**. Conservar **#9703**. En **Futuras → Corregir fechas de cobertura**, indicar dos días atrás y el motivo. Revisar las dos fechas, la asistencia pendiente y el cobro adicional de $0. El historial debe conservar el pago #9703 y la ficha debe mostrar el mismo período de 30 días desplazado. En una sesión recién sembrada, también se puede probar D7 en otra sesión de revisión. |
| **Diego `97000004` · vigente e historial** | Probar los filtros y **Ver más membresías**. Revisar una renovación desde hoy y cancelar el aviso de pérdida. Una corrección que alcance la cobertura legítima debe quedar bloqueada. |
| **Elena `97000005` · vínculo ambiguo** | La membresía futura referencia dos pagos. El sistema no debe ofrecer una corrección para ese vínculo. |

Repetí el caso de Bruno y la ficha de Carla en modo móvil. Para revisar D7 después de confirmar D10, reiniciá la vista previa: ambos flujos actúan sobre el mismo contrato de Carla.

En un cobro tardío ingresá el importe neto abonado por la membresía, tal como figura en el comprobante. Si difiere del catálogo, la confirmación muestra ambos importes. No se aplica otro descuento sobre el importe neto y las condiciones de acceso del plan se conservan.

Si se pierde la respuesta de una corrección, entrá de nuevo a la ficha en la misma pestaña y elegí **Reintentar** en Membresías. La recuperación envía el token original; preparar otra corrección es una acción separada.
