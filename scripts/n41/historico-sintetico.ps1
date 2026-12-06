#Requires -Version 7.2
# Este ejecutor escribe fixtures. Solo acepta el laboratorio sintetico identificado abajo.
$ErrorActionPreference = 'Stop'
$PSNativeCommandUseErrorActionPreference = $false
$db = 'nexo-n41-sint-pg'
$app = 'nexo-n41-sint-app'
$http = 'nexo-n41-sint-http'
$database = 'nexo_n41_sint'
$operator = Get-Credential -Message 'Cuenta ADMIN del laboratorio sintetico exclusivamente'

function Check($Condition, [string]$Test) {
    if (!$Condition) { throw "FAIL | $Test" }
}

$dbId = docker inspect --type container -f '{{.Id}}' $db
Check ($LASTEXITCODE -eq 0) 'Contenedor sintetico ausente'
foreach ($name in @($db, $app, $http)) {
    $network = docker inspect --type container -f '{{.HostConfig.NetworkMode}}' $name
    Check ($LASTEXITCODE -eq 0) 'Topologia sintetica incompleta'
    if ($name -eq $db) {
        Check ($network -eq 'none') 'Base sintetica con red incorrecta'
    } else {
        Check ($network -in @("container:$db", "container:$dbId")) 'Contenedor sintetico fuera de la red esperada'
    }
    Check ((docker inspect --type container -f '{{len .HostConfig.PortBindings}}' $name) -eq '0') 'Puerto publicado'
}

function Sql([string]$Query) {
    $result = $Query | docker exec -i $db psql -X -qAt -w -v ON_ERROR_STOP=1 -U postgres -d $database
    Check ($LASTEXITCODE -eq 0) 'SQL sintetico'
    return $result
}

function Http([string]$Method, [string]$Path, [int]$Status, $Body = $null) {
    $config = @()
    if ($cookie) { $config += "header = `"Cookie: jwt=$cookie`"" }
    if ($null -ne $Body) {
        $json = ConvertTo-Json -InputObject $Body -Compress -Depth 8
        $config += 'header = "Content-Type: application/json"'
        $config += "data-binary = $(ConvertTo-Json -InputObject $json -Compress)"
    }
    $options = @()
    if ($Path -eq '/auth/login') { $options += @('--dump-header', '-') }
    $lines = @(($config -join "`n") | docker exec -i $http curl --disable --silent --show-error --max-time 12 `
        --config - --request $Method --write-out '\n%{http_code}' @options "http://127.0.0.1:18081$Path")
    Check ($LASTEXITCODE -eq 0 -and $lines[-1] -eq "$Status") "HTTP $Method $Path (esperado $Status; devuelto $($lines[-1]))"
    $payload = ($lines | Select-Object -SkipLast 1) -join "`n"
    if ($Path -eq '/auth/login') {
        $match = [regex]::Match($payload, '(?im)^Set-Cookie: jwt=([A-Za-z0-9_.-]+);')
        Check $match.Success 'Cookie sintetica'
        return $match.Groups[1].Value
    }
    if ($payload.Trim()) { return (ConvertFrom-Json -InputObject $payload -NoEnumerate) }
}

$today = Sql 'SELECT fecha_arg(now())::text;'
Check ($today -match '^\d{4}-\d{2}-\d{2}$') 'Fecha comercial sintetica'
$cookie = Http POST '/auth/login' 200 @{ username = $operator.UserName; password = $operator.GetNetworkCredential().Password }
$operator = $null
try {
    # Dos cadenas de 31 dias a partir de hoy+5, dos fechas iguales, un usado/vencido,
    # un vencido con sucesor iniciado, y un contrato legacy ya situado en hoy.
    Sql @"
BEGIN;
DO 'BEGIN IF current_database() <> ''nexo_n41_sint'' THEN RAISE EXCEPTION ''Base no sintetica''; END IF; END';
INSERT INTO membresia(id_membresia,nombre,duracion_dias,precio_sugerido,activo,tipo_membresia,asistencias_por_semana)
VALUES (9201,'Plan Historico',31,45000,true,'FUNCIONAL',2);
INSERT INTO socio(dni,nombre,telefono,email,fecha_nacimiento,activo)
SELECT dni::text,'Ensayo Historico',dni::text,dni||'@example.invalid','2000-01-01',false
FROM generate_series(92000001,92000006) AS dni;
INSERT INTO socio_membresia(id_sm,dni_socio,id_membresia,fecha_inicio,fecha_hasta,precio,activo)
SELECT id,dni,9201,DATE '$today'+desde,DATE '$today'+hasta,45000,true FROM (VALUES
 (9211,'92000001',5,35),(9212,'92000001',36,66),(9213,'92000001',67,97),
 (9221,'92000002',5,35),(9222,'92000002',36,66),(9223,'92000002',67,97),
 (9231,'92000003',5,35),(9232,'92000003',5,35),
 (9241,'92000004',-40,-10),
 (9251,'92000005',-40,-10),(9252,'92000005',-9,21),
 (9261,'92000006',0,30)
) AS v(id,dni,desde,hasta);
INSERT INTO pago(id_pago,estado,dni_socio,dni_empleado,id_mediopago,monto,fecha)
SELECT id_sm,'PAGADO',dni_socio,'91999999',9101,45000,
       DATE '$today' - CASE WHEN id_sm IN (9213,9223) THEN 2 ELSE 4 END
FROM socio_membresia WHERE id_sm BETWEEN 9211 AND 9261;
INSERT INTO detalle_pago(id_pago,numero,id_sm,cantidad,precio_unitario)
SELECT id_pago,1,id_pago,1,45000 FROM pago WHERE id_pago BETWEEN 9211 AND 9261;
INSERT INTO asistencia(dni,fecha_hora,estado_asistencia)
VALUES ('92000004', (DATE '$today'-20)+time '15:00','VALIDA');
COMMIT;
"@

    $chainSql = @"
SELECT string_agg(concat_ws(':',sm.id_sm,sm.fecha_inicio-DATE '$today',sm.fecha_hasta-DATE '$today',
   sm.activo::text,p.estado,(sm.duracion_contratada IS NULL AND sm.modalidad_inicio IS NULL)::text),
   ',' ORDER BY sm.id_sm)
FROM socio_membresia sm JOIN detalle_pago d USING(id_sm) JOIN pago p USING(id_pago)
WHERE sm.dni_socio='92000001';
"@
    $null = Http PATCH '/pagos/9211/anular' 204
    Check ((Sql $chainSql) -ceq '9211:5:35:false:ANULADO:true,9212:5:35:true:PAGADO:true,9213:36:66:true:PAGADO:true') `
        'B1/B2 anulacion y reconstruccion de contratos de 31 dias'
    Check ((Sql "SELECT count(*) FROM cambio_cobertura WHERE id_pago=9211 AND operacion='RECONSTRUCCION' AND id_sm IN (9212,9213);") -eq '2') `
        'B2 trazabilidad de los dos movimientos'
    Check ((Sql "SELECT sum(monto) FROM pago WHERE dni_socio='92000001' AND estado='PAGADO';") -eq '90000.00') 'B2 importe retenido'
    Write-Output 'PASS B1/B2 | 1 anulado, 2 pagos conservados por 90000, rangos +5..+35 y +36..+66; 2 movimientos'
    $null = Http PATCH '/pagos/9212/anular' 204
    Check ((Sql $chainSql) -ceq '9211:5:35:false:ANULADO:true,9212:5:35:false:ANULADO:true,9213:5:35:true:PAGADO:true' -and
        (Sql "SELECT count(*) FROM cambio_cobertura WHERE id_pago=9212 AND operacion='RECONSTRUCCION' AND id_sm=9213;") -eq '1' -and
        (Sql "SELECT sum(monto) FROM pago WHERE dni_socio='92000001' AND estado='PAGADO';") -eq '45000.00') 'B4 segunda anulacion distinta'
    Write-Output 'PASS B4 | 2 anulados, 1 pago conservado por 45000, rango +5..+35; 1 movimiento adicional'

    $coverage = Http GET '/socios/92000002' 200
    Check ($coverage.diasRestantes -eq 0 -and @($coverage.contratacionesFuturas).Count -eq 3) 'B3 no hay cobertura hoy'
    $purchase = @{
        estado = 'PAGADO'; dniSocio = '92000002'; dniEmpleado = '91999999'; idMedioPago = 9101
        modalidadInicio = 'HOY'; idempotencyKey = 'n41-historico-alta'
        detalles = @(@{ idMembresia = 9201; cantidad = 1 })
    }
    $preview = Http POST '/pagos/vista-previa-cobertura' 200 $purchase
    Check ($preview.inicio -eq $today -and @($preview.cambios).Count -eq 3 -and
        @($preview.cambios | Where-Object operacion -eq 'REPROGRAMACION').Count -eq 3 -and
        (Sql "SELECT count(*) FROM pago WHERE dni_socio='92000002';") -eq '3') 'B3 vista previa no escribe y anuncia desplazamientos'
    $purchase.confirmacionImpacto = $preview.token
    $extra = Http POST '/pagos' 201 $purchase
    $extraId = [int]$extra.idPago
    Check ($extraId -gt 0 -and $extra.monto -eq 45000 -and
        (Sql "SELECT count(*) || '|' || sum(monto)::text FROM pago WHERE dni_socio='92000002' AND estado='PAGADO';") -eq '4|180000.00' -and
        (Sql "SELECT count(*) FROM socio_membresia s JOIN detalle_pago d USING(id_sm) WHERE d.id_pago=$extraId AND s.id_sm NOT IN (9221,9222,9223) AND s.fecha_inicio='$today' AND s.activo;") -eq '1' -and
        (Sql "SELECT string_agg((fecha_inicio-DATE '$today')::text,',' ORDER BY id_sm) FROM socio_membresia WHERE id_sm IN (9221,9222,9223);") -eq '31,62,93') 'B3 HOY genera otro cobro y otro contrato'
    $null = Http POST '/socios/92000006/asistencias' 200
    Check ((Sql "SELECT count(*) FROM asistencia WHERE dni='92000006' AND estado_asistencia='PENDIENTE' AND id_sm IS NULL;") -eq '1') `
        'B3 contrato legacy vigente sin snapshot no acredita cupo'
    Write-Output 'PASS evidencia B3 | HOY: 3->4 pagos, 135000->180000; crea contrato y desplaza los tres originales. Legacy vigente sin snapshot: asistencia pendiente'

    $purchase.dniSocio = '92000003'
    $purchase.Remove('confirmacionImpacto')
    $overlap = Http POST '/pagos/vista-previa-cobertura' 409 $purchase
    Check ($overlap.message -match 'superpuestas') 'Contratacion bloqueada por periodos iguales'
    $null = Http PATCH '/pagos/9232/anular' 204
    Check ((Sql "SELECT count(*) FROM socio_membresia WHERE id_sm=9231 AND activo AND fecha_inicio=DATE '$today'+5 AND fecha_hasta=DATE '$today'+35;") -eq '1' -and
        (Sql "SELECT count(*) FROM pago WHERE id_pago=9232 AND estado='ANULADO';") -eq '1') 'Contrato gemelo con pago propio'
    Write-Output 'PASS fechas iguales | vista previa 409; anulacion de uno conserva el otro en su rango'

    $before = Sql "SELECT min(fecha_hora)::text FROM asistencia WHERE dni='92000004';"
    $null = Http PATCH '/pagos/9241/anular' 204
    Check ((Sql "SELECT count(*) FROM pago JOIN detalle_pago USING (id_pago) JOIN socio_membresia USING (id_sm) WHERE id_pago=9241 AND estado='ANULADO' AND NOT activo AND fecha_inicio=DATE '$today'-40 AND fecha_hasta=DATE '$today'-10;") -eq '1' -and
        (Sql "SELECT min(fecha_hora)::text FROM asistencia WHERE dni='92000004' HAVING count(*)=1 AND bool_and(estado_asistencia='PENDIENTE' AND id_sm IS NULL);") -eq $before) 'B5 vencido con asistencia: conserva fila/instante pero cambia estado'
    $protected = Http PATCH '/pagos/9251/anular' 409
    Check ($protected.message -match 'ya inici' -and !$protected.impacto.token -and
        (Sql "SELECT count(*) FROM pago WHERE id_pago IN (9251,9252) AND estado='PAGADO';") -eq '2' -and
        (Sql "SELECT count(*) FROM cambio_cobertura WHERE id_pago=9251;") -eq '0' -and
        (Sql "SELECT count(*) FROM socio_membresia WHERE activo AND ((id_sm=9251 AND fecha_inicio=DATE '$today'-40 AND fecha_hasta=DATE '$today'-10) OR (id_sm=9252 AND fecha_inicio=DATE '$today'-9 AND fecha_hasta=DATE '$today'+21));") -eq '2') 'B5 sucesor iniciado intacto'
    Write-Output 'PASS evidencia B5 | vencido usado: 204 y asistencia VALIDA->PENDIENTE sin perder instante; sucesor iniciado: 409 sin cambios'

    $product = Http POST '/productos' 201 @{ nombre = 'Producto Ensayo Historico'; precioSugerido = 50; stock = 10 }
    $productId = [int]$product.idProducto
    $sale = @{
        estado = 'PAGADO'; dniEmpleado = '91999999'; idMedioPago = 9101
        detalles = @(@{ idProducto = $productId; cantidad = 2 })
    }
    $realSale = Http POST '/pagos' 201 $sale
    $duplicateSale = Http POST '/pagos' 201 $sale
    $validId = [int]$realSale.idPago
    $duplicateId = [int]$duplicateSale.idPago
    Check ($validId -ne $duplicateId -and (Sql "SELECT stock FROM producto WHERE id_producto=$productId;") -eq '6') 'B6 dos compras de dos unidades'
    $null = Http PATCH "/pagos/$duplicateId/anular" 204
    Check ((Sql "SELECT stock FROM producto WHERE id_producto=$productId;") -eq '8') 'B6 reposicion al anular'
    $again = Http PATCH "/pagos/$duplicateId/anular" 409
    Check ($again.message -match 'anulado' -and (Sql "SELECT stock FROM producto WHERE id_producto=$productId;") -eq '8' -and
        (Sql "SELECT count(*) FROM pago JOIN detalle_pago USING(id_pago) WHERE id_producto=$productId AND cantidad=2 AND ((id_pago=$validId AND estado='PAGADO') OR (id_pago=$duplicateId AND estado='ANULADO'));") -eq '2') 'B6 exactamente una reposicion'
    Check ((Sql 'SELECT fecha_arg(now())::text;') -eq $today) 'La fecha comercial no debe cambiar durante el ensayo'
    Write-Output 'PASS B6 | stock 10->6->8->8; 1 pago conservado y 1 anulado; segunda anulacion 409'
} finally {
    $null = Http POST '/auth/logout' 200
}
