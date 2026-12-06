#Requires -Version 7.2
[CmdletBinding()]
param(
    [string]$DbContainer = 'nexo-n41',
    [string]$AppContainer = 'nexo-n41-app',
    [string]$CurlContainer = $AppContainer,
    [string]$Database = 'nexo_n41_v9',
    [ValidatePattern('^[a-zA-Z_][a-zA-Z0-9_]*$')][string]$DbUser
)

$ErrorActionPreference = 'Stop'
$PSNativeCommandUseErrorActionPreference = $false
$OutputEncoding = [System.Text.UTF8Encoding]::new($false)
$curlUrl = 'http://127.0.0.1:18081'
$tag = [guid]::NewGuid().ToString('N')
$letters = -join ($tag.Substring(0, 12).ToCharArray() | ForEach-Object { [char](97 + [Convert]::ToInt32([string]$_, 16)) })
$cases = [ordered]@{
    'Contratacion, snapshot, fin inclusivo y token' = 'FAIL (sin verificar)'
    'Pago mixto, replay y anulacion' = 'FAIL (sin verificar)'
    'Asistencia pendiente, atribucion y duplicado' = 'FAIL (sin verificar)'
    'Descuento y reposicion de stock' = 'FAIL (sin verificar)'
}
$step = 'precondiciones'
$cookie = $null

function Require($Condition, [string]$Check) {
    if (!$Condition) { throw [System.InvalidOperationException]::new("N41: $Check") }
}

function Inspect([string]$Container, [string]$Template) {
    $result = docker inspect --type container --format $Template $Container 2>$null
    Require ($LASTEXITCODE -eq 0) 'No se pudo verificar un contenedor indicado'
    return $result
}

function Sql([string]$Query) {
    $result = $Query | docker exec -i -e 'PGOPTIONS=-c default_transaction_read_only=on -c statement_timeout=5000' `
        $dbId sh -c 'exec psql -X -qAt -w -v ON_ERROR_STOP=1 -U "${2:-${POSTGRES_USER:-postgres}}" -d "$1"' sh $Database $DbUser 2>$null
    Require ($LASTEXITCODE -eq 0) "SQL de solo lectura: $step"
    return $result
}

function Api([string]$Method, [string]$Path, [int]$Status, $Body = $null) {
    $argsCurl = @('--silent', '--show-error', '--max-time', '12', '--request', $Method, '--write-out', '\n%{http_code}')
    if ($Path -eq '/auth/login') {
        $argsCurl += @('--dump-header', '-', '--header', 'Content-Type: application/json', '--data-binary', '@-')
        $inputText = ConvertTo-Json -InputObject $Body -Compress
    } else {
        $argsCurl += @('--config', '-')
        $inputText = "header = `"Cookie: jwt=$cookie`""
        if ($null -ne $Body) {
            $json = ConvertTo-Json -Depth 8 -InputObject $Body -Compress
            $escaped = ConvertTo-Json -InputObject $json -Compress
            $inputText += "`nheader = `"Content-Type: application/json`"`ndata-binary = $escaped"
        }
    }
    $lines = @($inputText | docker exec -i $curlId curl --disable @argsCurl "$curlUrl$Path" 2>$null)
    Require ($LASTEXITCODE -eq 0 -and $lines.Count -gt 0) "Transporte HTTP: $step"
    Require ($lines[-1] -eq "$Status") "HTTP $($lines[-1]); esperado $Status ($step)"
    $payload = ($lines | Select-Object -SkipLast 1) -join "`n"
    if ($Path -eq '/auth/login') {
        $match = [regex]::Match($payload, '(?im)^Set-Cookie: jwt=([A-Za-z0-9_.-]+);')
        Require $match.Success 'No se recibio la cookie JWT'
        return $match.Groups[1].Value
    }
    if ($payload.Trim()) { return (ConvertFrom-Json -InputObject $payload -NoEnumerate) }
}

function New-TestMember([string]$Label) {
    $dni = [string](Get-Random -Minimum 90000000 -Maximum 99999999)
    $email = "n41-$tag-$Label@example.invalid"
    Require ((Sql "SELECT count(*) FROM socio WHERE dni='$dni' OR telefono='$dni' OR email='$email';") -eq '0') `
        'Colision de datos de ensayo; ejecutar nuevamente'
    $member = Api POST '/socios' 201 @{
        dni = $dni; nombre = "Ensayo Nexo $Label"; telefono = $dni
        email = $email; fechaNacimiento = '2000-01-01'
    }
    Require ($member.dni -eq $dni -and (Sql "SELECT count(*) FROM socio WHERE dni='$dni' AND email='$email';") -eq '1') `
        'La API y SQL no devolvieron el mismo socio nuevo'
    return $dni
}

function New-Payment([string]$Member, [string]$Label, $Details) {
    return @{
        estado = 'PAGADO'; dniSocio = $Member; dniEmpleado = $employee; idMedioPago = $method
        modalidadInicio = 'HOY'; idempotencyKey = "n41-$tag-$Label"; detalles = $Details
    }
}

function PaymentState([string]$Member) {
    # Cada agregado se calcula por separado: no se duplica monto por las lineas.
    return (Sql @"
WITH p AS (SELECT * FROM pago WHERE dni_socio='$Member'),
     d AS (SELECT d.* FROM detalle_pago d JOIN p USING (id_pago))
SELECT json_build_object(
 'payments',(SELECT count(*) FROM p),
 'paid',(SELECT count(*) FROM p WHERE estado='PAGADO'),
 'voided',(SELECT count(*) FROM p WHERE estado='ANULADO'),
 'net',(SELECT coalesce(sum(monto),0) FROM p WHERE estado='PAGADO'),
 'lines',(SELECT count(*) FROM d),
 'totalLines',(SELECT coalesce(sum(cantidad*precio_unitario),0) FROM d),
 'productUnits',(SELECT coalesce(sum(cantidad),0) FROM d WHERE id_producto=$productId),
 'coverageLines',(SELECT count(*) FROM d WHERE id_sm IS NOT NULL AND cantidad=1 AND precio_unitario=125),
 'contracts',(SELECT count(*) FROM socio_membresia WHERE dni_socio='$Member'),
 'active',(SELECT count(*) FROM socio_membresia WHERE dni_socio='$Member' AND activo)
);
"@ | ConvertFrom-Json)
}

function Attendance([string]$Member, [int]$Payment, [string]$State) {
    return (Sql @"
SELECT json_build_object(
 'total',count(*),'instant',min(a.fecha_hora)::text,
 'correct',count(*) FILTER (WHERE fecha_arg(a.fecha_hora)='$today' AND a.estado_asistencia='$State'
   AND CASE WHEN '$State'='PENDIENTE' THEN a.id_sm IS NULL ELSE
     sm.activo AND fecha_arg(a.fecha_hora) BETWEEN sm.fecha_inicio AND sm.fecha_hasta
     AND EXISTS (SELECT 1 FROM detalle_pago d JOIN pago p USING(id_pago)
                 WHERE d.id_sm=a.id_sm AND p.id_pago=$Payment AND p.estado='PAGADO') END))
FROM asistencia a LEFT JOIN socio_membresia sm ON (a.dni,a.id_sm)=(sm.dni_socio,sm.id_sm)
WHERE a.dni='$Member';
"@ | ConvertFrom-Json)
}

function Stock([int]$Quantity, [int]$Version) {
    Require ((Sql "SELECT count(*) FROM producto WHERE id_producto=$productId AND stock=$Quantity AND version=$Version;") -eq '1') `
        "Stock/version esperados: $Quantity/$Version ($step)"
}

try {
    $dbId = Inspect $DbContainer '{{.Id}}'
    $appId = Inspect $AppContainer '{{.Id}}'
    $curlId = Inspect $CurlContainer '{{.Id}}'
    Require ((Inspect $dbId '{{.HostConfig.NetworkMode}}') -eq 'none') 'PostgreSQL no tiene red none'
    foreach ($id in @($dbId, $appId, $curlId)) {
        Require ((Inspect $id '{{len .HostConfig.PortBindings}}') -eq '0') 'Hay puertos publicados'
    }
    foreach ($id in @($appId, $curlId)) {
        $network = Inspect $id '{{.HostConfig.NetworkMode}}'
        Require ($network.StartsWith('container:') -and (Inspect $network.Substring(10) '{{.Id}}') -eq $dbId) `
            'La API o curl no comparte exclusivamente la red de PostgreSQL'
    }
    Require ((Sql 'SELECT current_database();') -eq $Database) 'Base inesperada'
    $today = Sql "SELECT fecha_arg(now())::text;"
    $employee = Sql "SELECT dni FROM empleado WHERE activo IS TRUE AND dni ~ '^[0-9]{7,8}$' ORDER BY dni LIMIT 1;"
    $method = Sql 'SELECT min(id_mediopago) FROM medio_pago;'
    Require ($today -match '^\d{4}-\d{2}-\d{2}$' -and $employee -match '^\d{7,8}$' -and $method -match '^[1-9]\d*$') `
        'Se requiere un empleado activo y un medio de pago existentes como referencias'
    Require ((Read-Host "Escrituras de ensayo en ${DbContainer}/${Database}. Escriba ENSAYO") -ceq 'ENSAYO') 'Ejecucion cancelada'
    $step = 'login ADMIN'
    $userInput = Read-Host 'Usuario ADMIN' -AsSecureString
    $passInput = Read-Host 'Contrasena ADMIN' -AsSecureString
    try {
        $cookie = Api POST '/auth/login' 200 @{
            username = [Net.NetworkCredential]::new('', $userInput).Password
            password = [Net.NetworkCredential]::new('', $passInput).Password
        }
    } finally {
        $userInput.Dispose()
        $passInput.Dispose()
    }

    $step = 'alta, fin inclusivo y snapshot de un dia'
    $memberA = New-TestMember 'Alfa'
    $name = "Ensayo Nexo $letters"
    $plan = Api POST '/membresias' 201 @{
        nombre = $name; duracionDias = 1; precioSugerido = 100
        tipoMembresia = 'FUNCIONAL'; asistenciasPorSemana = 1
    }
    $planId = [int]$plan.idMembresia
    Require ($planId -gt 0 -and (Sql "SELECT count(*) FROM membresia WHERE id_membresia=$planId AND nombre='$name';") -eq '1') `
        'El plan nuevo no coincide en SQL'
    $planLine = @{ idMembresia = $planId; cantidad = 1 }
    $first = Api POST '/pagos' 201 (New-Payment $memberA 'primero' @($planLine))
    $firstId = [int]$first.idPago
    $current = Api GET "/socios/$memberA/membresia-vigente" 200
    Require ($firstId -gt 0 -and $current.diasRestantes -eq 1) 'El dia de vencimiento debe contar como un dia vigente'
    $oldContract = [int](Sql "SELECT id_sm FROM detalle_pago WHERE id_pago=$firstId AND id_sm IS NOT NULL;")
    Require ($oldContract -gt 0) 'Pago sin contrato'
    $newPlan = Api PATCH "/membresias/$planId" 200 @{
        version = $plan.version; nombre = "$name Nuevo"; duracionDias = 7; precioSugerido = 125
    }
    $snapshot = "id_sm=$oldContract AND dni_socio='$memberA' AND inicio_contratado='$today' AND fin_contratado='$today' AND duracion_contratada=1 AND nombre_plan_contratado='$name' AND tipo_contratado='FUNCIONAL' AND cupo_semanal_contratado=1 AND precio=100 AND modalidad_inicio='HOY'"
    Require ($newPlan.duracionDias -eq 7 -and (Sql "SELECT count(*) FROM socio_membresia WHERE $snapshot AND activo AND fecha_inicio='$today' AND fecha_hasta='$today';") -eq '1') `
        'El snapshot debe conservar los valores originales tras editar el catalogo'

    $step = 'vista previa y reemplazo protegido'
    $replacement = New-Payment $memberA 'reemplazo' @($planLine)
    $preview = Api POST '/pagos/vista-previa-cobertura' 200 $replacement
    Require ($preview.token -and @($preview.cambios).Count -eq 1 -and $preview.cambios[0].idContrato -eq $oldContract -and
        $preview.cambios[0].operacion -eq 'REEMPLAZO') 'La vista previa debe identificar el contrato original'
    $rejected = Api POST '/pagos' 409 $replacement
    Require ($rejected.impacto.token -and (Sql "SELECT count(*) FROM pago WHERE dni_socio='$memberA';") -eq '1' -and
        (Sql "SELECT count(*) FROM cambio_cobertura WHERE id_sm=$oldContract;") -eq '0' -and
        (Sql "SELECT count(*) FROM socio_membresia WHERE dni_socio='$memberA';") -eq '1' -and
        (Sql "SELECT count(*) FROM socio_membresia WHERE $snapshot AND activo AND fecha_inicio='$today' AND fecha_hasta='$today';") -eq '1') `
        'El rechazo por falta de token debe dejar intactos pago y cobertura'
    $replacement.confirmacionImpacto = $preview.token
    $second = Api POST '/pagos' 201 $replacement
    $secondId = [int]$second.idPago
    Require ((Sql "SELECT count(*) FROM cambio_cobertura WHERE id_sm=$oldContract AND id_pago=$secondId AND operacion='REEMPLAZO';") -eq '1' -and
        (Sql "SELECT count(*) FROM socio_membresia WHERE $snapshot AND NOT activo;") -eq '1' -and
        (Sql "SELECT count(*) FROM socio_membresia sm JOIN detalle_pago d USING(id_sm) WHERE d.id_pago=$secondId AND sm.dni_socio='$memberA' AND sm.activo AND sm.fecha_inicio='$today' AND sm.fecha_hasta=DATE '$today'+6 AND sm.duracion_contratada=7 AND sm.precio=125;") -eq '1') `
        'Reemplazo, auditoria o periodo nuevo incorrectos'
    $cases['Contratacion, snapshot, fin inclusivo y token'] = 'PASS'

    $step = 'asistencia sin cobertura y baseline de stock'
    $memberB = New-TestMember 'Beta'
    $null = Api POST "/socios/$memberB/asistencias" 200
    $pending = Attendance $memberB 0 'PENDIENTE'
    Require ($pending.total -eq 1 -and $pending.correct -eq 1) 'Esperada una asistencia pendiente sin contrato'
    $product = Api POST '/productos' 201 @{ nombre = "$name Producto"; precioSugerido = 20; stock = 11 }
    $productId = [int]$product.idProducto
    $version = [int]$product.version
    Require ($productId -gt 0 -and (Sql "SELECT count(*) FROM producto WHERE id_producto=$productId AND nombre='$name Producto';") -eq '1') `
        'El producto nuevo no coincide en SQL'
    Stock 11 $version

    $step = 'pago mixto y replay exacto'
    $mixed = New-Payment $memberB 'mixto' @($planLine, @{ idProducto = $productId; cantidad = 3 })
    $payment = Api POST '/pagos' 201 $mixed
    $paymentId = [int]$payment.idPago
    Require ($paymentId -gt 0 -and $payment.monto -eq 185) 'Monto mixto distinto de 185'
    Stock 8 ($version + 1)
    $paid = PaymentState $memberB
    Require ($paid.payments -eq 1 -and $paid.paid -eq 1 -and $paid.net -eq 185 -and $paid.lines -eq 2 -and
        $paid.totalLines -eq 185 -and $paid.productUnits -eq 3 -and $paid.coverageLines -eq 1 -and
        $paid.contracts -eq 1 -and $paid.active -eq 1) 'Agregados del pago mixto incorrectos'
    $replay = Api POST '/pagos' 201 $mixed
    Require ($replay.idPago -eq $paymentId -and $replay.monto -eq 185 -and
        ((PaymentState $memberB | ConvertTo-Json -Compress) -ceq ($paid | ConvertTo-Json -Compress))) `
        'El replay debe devolver el mismo pago y conservar cantidades'
    Stock 8 ($version + 1)

    $step = 'atribucion y rechazo diario'
    $valid = Attendance $memberB $paymentId 'VALIDA'
    Require ($valid.total -eq 1 -and $valid.correct -eq 1 -and $valid.instant -eq $pending.instant) `
        'La misma asistencia debe quedar atribuida a cobertura pagada que incluye su fecha'
    $duplicate = Api POST "/socios/$memberB/asistencias" 409
    $afterDuplicate = Attendance $memberB $paymentId 'VALIDA'
    Require ($duplicate.message -match 'ya tiene una asistencia registrada' -and $afterDuplicate.total -eq 1 -and
        $afterDuplicate.correct -eq 1 -and $afterDuplicate.instant -eq $valid.instant) 'Duplicado diario altero la asistencia'

    $step = 'anulacion, reevaluacion y reposicion'
    $null = Api PATCH "/pagos/$paymentId/anular" 204
    Stock 11 ($version + 2)
    $voided = PaymentState $memberB
    Require ($voided.payments -eq 1 -and $voided.voided -eq 1 -and $voided.net -eq 0 -and $voided.lines -eq 2 -and
        $voided.totalLines -eq 185 -and $voided.productUnits -eq 3 -and $voided.coverageLines -eq 1 -and
        $voided.contracts -eq 1 -and $voided.active -eq 0) 'La anulacion debe conservar historia y quitar cobro vigente/cobertura'
    $after = Attendance $memberB 0 'PENDIENTE'
    Require ($after.total -eq 1 -and $after.correct -eq 1 -and $after.instant -eq $pending.instant) `
        'La anulacion debe devolver la misma asistencia a pendiente'
    $cases['Asistencia pendiente, atribucion y duplicado'] = 'PASS'
    $step = 'rechazo de segunda anulacion'
    $again = Api PATCH "/pagos/$paymentId/anular" 409
    Require ($again.message -match 'anulado' -and
        ((PaymentState $memberB | ConvertTo-Json -Compress) -ceq ($voided | ConvertTo-Json -Compress))) `
        'Segunda anulacion altero el pago o devolvio un conflicto distinto'
    Stock 11 ($version + 2)
    Require ((Sql 'SELECT fecha_arg(now())::text;') -eq $today) 'Cambio la fecha comercial durante el ensayo'
    $cases['Pago mixto, replay y anulacion'] = 'PASS'
    $cases['Descuento y reposicion de stock'] = 'PASS'
} catch {
    $reason = $_.Exception.Message
    if ($reason.StartsWith('N41: ')) { Write-Host $reason }
    else { Write-Host "N41: error inesperado ($step), linea $($_.InvocationInfo.ScriptLineNumber)" }
} finally {
    if ($cookie) {
        try { $null = Api POST '/auth/logout' 200 } catch { Write-Host 'No se pudo cerrar la sesion HTTP' }
        $cookie = $null
    }
}
foreach ($case in $cases.Keys) { Write-Output "$($cases[$case]) | $case" }
if ($cases.Values -contains 'FAIL (sin verificar)') { exit 1 }
exit 0
