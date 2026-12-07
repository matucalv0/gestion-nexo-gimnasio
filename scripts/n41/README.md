# N4.1: ejecución funcional y decisión sobre saneamiento

**Estado actual:** D7 y D8 están aprobados en el entorno experimental; queda construir el JAR definitivo y completar N4.1. **Parte A: 4/4 PASS** corresponde al candidato anterior, en PostgreSQL sintético con API HTTP real, y no verifica D7/D8. Sobre la copia migrada, la ejecución de Parte A queda a cargo del operador.

La sección de saneamiento y `historico-sintetico.ps1` preservan la evidencia **anterior a D7/D8**, no describen la capacidad actual. No ejecute ese script contra el candidato definitivo: su expectativa B3 de asistencia pendiente contradice D8 y fallará. Para D7/D8 use el procedimiento sintético de abajo; no escribe en una copia de datos reales.

El ejecutor histórico tampoco incorpora la cotización vinculante exigida ahora por F5 para ventas solo de productos. Es un registro histórico, no una prueba mantenida del candidato actual; adaptar únicamente esas ventas no resolvería sus expectativas incompatibles con D8. `funcional.ps1` es un ejecutor distinto y sus resultados históricos no acreditan esta corrección de F2.

## Ejecutar Parte A en la copia migrada

Desde la raíz del worktree, en **PowerShell 7.2 o superior**:

```powershell
pwsh -NoProfile -File .\scripts\n41\funcional.ps1
```

Los destinos predeterminados son `nexo-n41`, `nexo-n41-app` y `nexo_n41_v9`; `curl` debe estar disponible dentro del contenedor de la aplicación. El ejecutor verifica la red aislada y el acceso SQL por socket local antes de pedir confirmación. `psql` usa `POSTGRES_USER` del contenedor o `postgres`; si corresponde otro rol local con acceso de solo lectura, ejecute con `-DbUser <rol>`. El ejecutor no pide una contraseña de PostgreSQL ni cambia la autenticación del contenedor.

1. Confirme con `ENSAYO` y escriba el usuario y la contraseña de una cuenta local **ADMIN** en los dos campos ocultos. La contraseña y la cookie viajan por la entrada estándar al `curl` dentro del contenedor. La salida contiene estados y comprobaciones, sin IDs de personas ni respuestas HTTP completas.
2. El script usa un empleado activo y un medio de pago existentes como referencias. Crea dos socios ficticios, un plan, un producto y las operaciones del ensayo. Las consultas SQL son independientes y de solo lectura; no ejecuta conciliaciones. Ejecútelo dentro de un mismo día comercial argentino.
3. `0` significa cuatro PASS; `1` indica una comprobación fallida o escenarios que no se pudieron verificar. Las escrituras sintéticas permanecen en la copia, incluso si se interrumpe la ejecución. Cada ejecución usa marcas nuevas; no hay borrado automático.

| Escenario funcional | Resultado sintético | Comprobación |
|---|---|---|
| Contratación, snapshot, vencimiento y reemplazo | PASS | Contrato de un día vigente el día de su vencimiento. Editar el catálogo conserva nombre, precio, tipo, cupo, duración y fechas del snapshot original. Sin token, 409 sin pago nuevo; con token, nuevo contrato de 7 días, original inactivo y un movimiento auditado. |
| Pago mixto, replay y anulación | PASS | Membresía 125 + 3 productos de 20 = 185. Replay 201 con el mismo ID; siguen siendo un pago, dos líneas y un contrato. Anulación 204 conserva las líneas, deja cero importe pagado para el socio e inactiva el contrato; segunda anulación 409. |
| Asistencia, atribución y reevaluación | PASS | Una pendiente sin contrato pasa a válida con el mismo instante y fecha comercial incluida en la cobertura del pago. Duplicado diario 409. Tras la anulación, vuelve a pendiente, sin perder el instante. |
| Stock | PASS | 11 → 8 después de vender tres unidades → 8 tras replay → 11 tras anular → 11 ante la segunda anulación. La versión del producto aumenta solo en los dos cambios efectivos. |

El ejecutor reproduce los comportamientos de `PagoDuracionPostgresTest` (fechas, conservación, confirmación y replay) y `AnulacionAsistenciaPostgresTest` (atribución, reversión y reposición), a través de HTTP. No se ejecutaron suites completas.

## Evidencia histórica anterior a D7/D8: operaciones disponibles entonces

Los 8 grupos, 17 pagos y ARS 308.000 son candidatos a confirmar comercialmente. La igualdad de importes, productos o fechas no determina qué pago es legítimo. Los resultados siguientes describen la operación sobre un **ID elegido**; no identifican duplicados de la copia real.

| Operación | Disponibilidad | Evidencia y límites |
|---|---|---|
| 1. Anular el pago duplicado de un futuro heredado sin snapshot | **Sí, condicionada** | `PATCH /pagos/{id}/anular` → 204 en la cadena sintética. Puede anular uno de dos contratos de fechas idénticas si cada uno tiene su propio pago; conserva el otro. Si ambos pagos apuntan al **mismo** contrato, `PagoService.revertirPago` devuelve 409 mientras exista otro pago no terminal vinculado (`revisionFocalizadaContratoCompartidoYFechaComercial`, evidencia existente). Una vinculación ambigua o rango no verificable también bloquea. |
| 2. Reconstruir los futuros legítimos | **Sí, condicionada** | Tras anular el primero, quedan dos contratos, cada uno de 31 días, con los mismos pagos e IDs: `hoy+5…+35` y `hoy+36…+66`, dos movimientos `RECONSTRUCCION`. El servicio recorre la cadena contigua, conserva duración efectiva inclusiva y orden, y respeta brechas y fechas expresamente pactadas. La ausencia de snapshot no se rellena y el inicio sigue siendo futuro. |
| 3. Adelantar hoy el mismo contrato ya abonado, sin otro cobro | **No soportada** | `POST /pagos/vista-previa-cobertura` calcula una contratación nueva, sin escribir. Confirmar `HOY` mediante `POST /pagos` convirtió **3 pagos por ARS 135.000 en 4 por ARS 180.000**, creó un nuevo contrato y desplazó los tres originales. `SocioController` solo expone lectura del historial contractual; `PATCH /membresias/{id}` modifica catálogo. `SocioService.asignarMembresia` tampoco es un endpoint de adelanto: inserta otro contrato. Un legado sin snapshot ya situado en hoy dejó la asistencia **pendiente** por falta de cupo acreditable. |
| 4. Anular sucesivamente dos duplicados de una cadena | **Sí, condicionada** | Dos PATCH 204 sobre pagos distintos de la misma cadena; quedó un pago de ARS 45.000 con el mismo contrato y rango `hoy+5…+35`. El segundo PATCH generó un movimiento adicional. Cada operación evalúa la cadena vigente; no se deben confirmar ambas en bloque ni decidir el orden solo por la fecha del cobro. |
| 5. Anular pagos de períodos vencidos o utilizados | **Parcial** | Un vencido con asistencia histórica se anuló: pago, detalle, contrato desactivado y fecha de asistencia permanecieron, pero la asistencia pasó de `VALIDA` a `PENDIENTE`. La anulación no conserva necesariamente la clasificación anterior. Con un sucesor ya iniciado que tendría que moverse, devolvió 409 sin cambios y sin token que permita forzarlo. La reevaluación puede reasignar si hay otra cobertura elegible y cupo (caso existente `atribuyeAlternativaYRespetaCupo`). |
| 6. Anular una compra duplicada de producto | **Sí, condicionada** | Dos compras independientes de dos unidades: stock 10 → 6. Anular la duplicada repuso dos, 6 → 8; repetir el PATCH dio 409 y quedó en 8. `PagoService.revertirPago` repone la cantidad de los detalles: confirmar que se descontó en su momento y que no fue compensada manualmente. |

**Propuesta histórica, ahora implementada:** D7 incorporó la operación administrativa y D8 adoptó la regla explícita de usar el cupo del catálogo para contratos históricos. El resultado B3 de esta tabla y la salida histórica inferior no son expectativas del candidato definitivo.

## Comprobación manual D7/D8 del JAR definitivo

Ejecutar exclusivamente en una base **sintética nueva y descartable**, con PostgreSQL 14.24 y el JAR definitivo arrancado en la topología aislada de abajo. No usar una copia real. Sembrar primero el ADMIN y las referencias `puesto`, `empleado` y `medio_pago` como indica «Reproducir la evidencia sintética». No ejecutar `historico-sintetico.ps1`. Los IDs de este fixture son fijos: usar una base nueva y completar todo en el mismo día comercial argentino.

1. En PowerShell, crear los fixtures (el `psql` es el del contenedor sintético):

```powershell
@'
BEGIN;
INSERT INTO membresia(id_membresia,nombre,duracion_dias,precio_sugerido,activo,tipo_membresia,asistencias_por_semana)
VALUES (9701,'N41 D7 D8 sintetico',7,100,true,'FUNCIONAL',1);
INSERT INTO socio(dni,nombre,telefono,email,fecha_nacimiento,activo)
VALUES ('97000001','D7 sintetico','97000001','d7@example.invalid','2000-01-01',false),
       ('97000002','D8 sintetico','97000002','d8@example.invalid','2000-01-01',false);
INSERT INTO socio_membresia(id_sm,dni_socio,id_membresia,fecha_inicio,fecha_hasta,precio,activo)
SELECT 9701,'97000001',9701,fecha_arg(now())+5,fecha_arg(now())+11,100,true
UNION ALL
SELECT 9702,'97000002',9701,fecha_arg(now())-2,fecha_arg(now())+4,100,true;
INSERT INTO pago(id_pago,estado,dni_socio,dni_empleado,id_mediopago,monto)
VALUES (9701,'PAGADO','97000001','91999999',9101,100),
       (9702,'PAGADO','97000002','91999999',9101,100);
INSERT INTO detalle_pago(id_pago,numero,id_sm,cantidad,precio_unitario)
VALUES (9701,1,9701,1,100),(9702,1,9702,1,100);
INSERT INTO asistencia(dni,fecha_hora,estado_asistencia)
VALUES ('97000002',(fecha_arg(now())-1)+time '15:00','VALIDA');
COMMIT;
'@ | docker exec -i nexo-n41-sint-pg psql -X -v ON_ERROR_STOP=1 -U postgres -d nexo_n41_sint
```

2. Abrir una consola con `docker exec -it nexo-n41-sint-pg psql -X -U postgres -d nexo_n41_sint` y guardar el resultado de la siguiente consulta como **antes**; repetirla después de la consulta D8 y comparar el JSON completo, incluidas versiones, estados y movimientos:

```sql
SELECT json_build_object(
 'socios',(SELECT json_agg(s ORDER BY dni) FROM socio s WHERE dni IN ('97000001','97000002')),
 'contratos',(SELECT json_agg(sm ORDER BY id_sm) FROM socio_membresia sm WHERE id_sm IN (9701,9702)),
 'pagos',(SELECT json_agg(p ORDER BY id_pago) FROM pago p WHERE id_pago IN (9701,9702)),
 'detalles',(SELECT json_agg(d ORDER BY id_pago,numero) FROM detalle_pago d WHERE id_pago IN (9701,9702)),
 'cantidades_d7',(SELECT json_build_object('pagos',(SELECT count(*) FROM pago WHERE dni_socio='97000001'),
                                          'contratos',(SELECT count(*) FROM socio_membresia WHERE dni_socio='97000001')),
 'asistencias',(SELECT json_agg(a ORDER BY dni,fecha_hora) FROM asistencia a WHERE dni IN ('97000001','97000002')),
 'movimientos',(SELECT json_agg(c ORDER BY id) FROM cambio_cobertura c WHERE id_sm IN (9701,9702))
)::text;
```

3. Con el ADMIN sintético autenticado en una sesión HTTP del laboratorio, ejecutar `GET /socios/97000002/asistencias-disponibles`: debe responder **200 `{"disponibles":0}`**. Repetir la consulta SQL del paso 2: debe ser idéntica a **antes**, sin atribución ni cambio de estado, versión o movimiento. Luego ejecutar `POST /socios/97000002/asistencias`: debe responder **200**. En SQL, verificar dos filas: la de ayer `VALIDA` con `id_sm=9702` y la de hoy `PENDIENTE` con `id_sm IS NULL`; repetir el GET y comprobar disponibles 0.
4. Para D7 ejecutar `GET /socios/97000001/membresias/9701/reprogramacion/vista-previa`. Debe responder **200**, `cobroAdicional: 0`, un contrato `idSm: 9701`, duración 7, inicio nuevo hoy, fin nuevo hoy+6 y cupo semanal 1 `deCatalogo: true`. Con el `token` recibido y el mismo ADMIN ejecutar `POST /socios/97000001/membresias/9701/reprogramacion` con `{"token":"<token>"}`: debe responder **204**. Repetir el SQL del paso 2 y verificar contrato 9701 activo con fechas hoy…hoy+6, snapshot todavía nulo, pago 9701 y su detalle idénticos a **antes**, sin pagos ni contratos adicionales y un movimiento `REPROGRAMACION` para 9701. La versión del contrato puede cambiar por la reprogramación.

Los métodos y rutas anteriores pueden ejecutarse desde Swagger UI del mismo laboratorio autenticado o con un cliente HTTP en la misma red aislada; no publicar puertos ni registrar credenciales o cookies. Si no se dispone de ese cliente, el resultado queda **pendiente**, no se infiere del PASS anterior. Los controles automatizados aprobados de snapshot, empate e ilimitado se describen en el roadmap; este procedimiento manual no los reemplaza.

Por ejemplo, en otra consola PowerShell, con `nexo-n41-sint-http` de la topología inferior y sin imprimir secretos:

```powershell
$cred = Get-Credential -Message 'ADMIN sintetico'
$login = @{username=$cred.UserName; password=$cred.GetNetworkCredential().Password} | ConvertTo-Json -Compress
$headers = $login | docker exec -i nexo-n41-sint-http curl --disable -sS -i -H 'Content-Type: application/json' --data-binary '@-' http://127.0.0.1:18081/auth/login
$cookie = [regex]::Match(($headers -join "`n"), '(?im)^Set-Cookie: (jwt=[A-Za-z0-9_.-]+);').Groups[1].Value
if (!$cookie) { throw 'Login sintetico fallido' }
Remove-Variable cred,login,headers
function N41Api($method, $path, $body = $null) {
    $config = "header = `"Cookie: $cookie`""
    if ($null -ne $body) {
        $json = $body | ConvertTo-Json -Compress
        $config += "`nheader = `"Content-Type: application/json`"`ndata-binary = $(ConvertTo-Json -InputObject $json -Compress)"
    }
    $config | docker exec -i nexo-n41-sint-http curl --disable -sS --config - -X $method -w "`nHTTP %{http_code}`n" "http://127.0.0.1:18081$path"
}
N41Api GET '/socios/97000002/asistencias-disponibles'
# Comparar ahora el SQL del paso 2.
N41Api POST '/socios/97000002/asistencias'
N41Api GET '/socios/97000002/asistencias-disponibles'
$vista = N41Api GET '/socios/97000001/membresias/9701/reprogramacion/vista-previa'
$vista[-1] # Verificar HTTP 200.
$objetoVista = ($vista | Select-Object -SkipLast 1) -join "`n" | ConvertFrom-Json
$objetoVista | Select-Object contratos,cobroAdicional # Verificar condiciones antes de confirmar.
$token = $objetoVista.token
N41Api POST '/socios/97000001/membresias/9701/reprogramacion' @{token=$token}
N41Api POST '/auth/logout'
Remove-Variable cookie,token,vista,objetoVista
Remove-Item Function:N41Api
```

## Reproducir la evidencia sintética

La evidencia histórica usó un build **separado** del HEAD `f8b08c60c4b2d6d5662081cb705684a28a8cb01e`, no el JAR candidato. Para comprobar el candidato definitivo, construir desde el HEAD definitivo y usar su JAR. Ejecución con PostgreSQL `14.24`, Java 17 y curl `8.10.1`, imágenes locales (`--pull never`). El mecanismo crea tres contenedores sintéticos, sin puertos publicados ni acceso externo.

En un worktree de laboratorio con Maven y dependencias en caché:

```powershell
.\mvnw.cmd -o -DskipTests package
docker run --pull never -d --name nexo-n41-sint-pg --network none -e POSTGRES_DB=nexo_n41_sint -e POSTGRES_HOST_AUTH_METHOD=trust postgres:14.24
docker run --pull never -d --name nexo-n41-sint-app --network container:nexo-n41-sint-pg --entrypoint sleep eclipse-temurin:17-jre infinity
docker run --pull never -d --name nexo-n41-sint-http --network container:nexo-n41-sint-pg --entrypoint sleep curlimages/curl:8.10.1 infinity
docker cp target/gestion-0.0.1-SNAPSHOT.jar nexo-n41-sint-app:/tmp/n41.jar
$jwt = [Convert]::ToBase64String([Security.Cryptography.RandomNumberGenerator]::GetBytes(32))
docker exec -d -e DB_URL=jdbc:postgresql://127.0.0.1:5432/nexo_n41_sint -e DB_USER=postgres -e DB_PASS=unused -e JWT_SECRET=$jwt nexo-n41-sint-app sh -c 'java -jar /tmp/n41.jar --server.port=18081 --server.address=127.0.0.1 --cron.membresia.notificacion=- --spring.jpa.show-sql=false --logging.level.org.hibernate.SQL=WARN --logging.level.org.springframework.security=WARN --logging.level.com.nexo.gestion=INFO >/tmp/synthetic.log 2>&1'
Remove-Variable jwt
```

Una vez iniciada la aplicación sintética, siembre una sola vez el operador y las referencias. Elija una contraseña exclusiva para este laboratorio y utilícela al ingresar como `n41sint`.

```powershell
$secret = Read-Host 'Contrasena solo para el ADMIN sintetico' -AsSecureString
$encoded = [Convert]::ToBase64String([Text.Encoding]::UTF8.GetBytes([Net.NetworkCredential]::new('', $secret).Password))
try {
@"
BEGIN;
CREATE EXTENSION pgcrypto;
INSERT INTO puesto(id_puesto,nombre) VALUES (9101,'Sintetico');
INSERT INTO empleado(dni,nombre,telefono,email,fecha_nacimiento,id_puesto)
VALUES ('91999999','Sintetico','91999999','empleado@example.invalid','2000-01-01',9101);
INSERT INTO medio_pago(id_mediopago,nombre) VALUES (9101,'Sintetico');
INSERT INTO usuario(activo,password,rol,username,empleado_dni)
VALUES (true,crypt(convert_from(decode('$encoded','base64'),'UTF8'),gen_salt('bf')),'ADMIN','n41sint','91999999');
COMMIT;
"@ | docker exec -i nexo-n41-sint-pg psql -X -v ON_ERROR_STOP=1 -U postgres -d nexo_n41_sint
} finally {
    $secret.Dispose()
    Remove-Variable secret, encoded
}
pwsh -NoProfile -File .\scripts\n41\funcional.ps1 -DbContainer nexo-n41-sint-pg -AppContainer nexo-n41-sint-app -CurlContainer nexo-n41-sint-http -Database nexo_n41_sint -DbUser postgres
```

Salida observada históricamente con `historico-sintetico.ps1` antes de D7/D8; **no ejecutar ese script con el candidato definitivo**:

```text
PASS B1/B2 | 1 anulado, 2 pagos conservados por 90000, rangos +5..+35 y +36..+66; 2 movimientos
PASS B4 | 2 anulados, 1 pago conservado por 45000, rango +5..+35; 1 movimiento adicional
PASS evidencia B3 | HOY: 3->4 pagos, 135000->180000; crea contrato y desplaza los tres originales. Legacy vigente sin snapshot: asistencia pendiente
PASS fechas iguales | vista previa 409; anulacion de uno conserva el otro en su rango
PASS evidencia B5 | vencido usado: 204 y asistencia VALIDA->PENDIENTE sin perder instante; sucesor iniciado: 409 sin cambios
PASS B6 | stock 10->6->8->8; 1 pago conservado y 1 anulado; segunda anulacion 409
```
