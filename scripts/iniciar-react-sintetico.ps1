param(
    [ValidateRange(1024, 65535)][int]$FrontendPort = 5177,
    [ValidatePattern('^([a-f0-9]{32})?$')][string]$RunId = ''
)
$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$target = Join-Path $root 'target'
New-Item -ItemType Directory -Force -Path $target | Out-Null
if (Get-NetTCPConnection -LocalPort $FrontendPort -State Listen -ErrorAction SilentlyContinue) {
    throw "El puerto $FrontendPort ya está ocupado; elegí otro con -FrontendPort."
}
$run = if ($RunId) { $RunId } else { [guid]::NewGuid().ToString('N') }
$backendLog = Join-Path $target "react-$run-backend.log"
$backendErr = Join-Path $target "react-$run-backend.err"
$frontendLog = Join-Path $target "react-$run-vite.log"
$frontendErr = Join-Path $target "react-$run-vite.err"
$stateFile = Join-Path $target "react-$run.json"
foreach ($existing in @($stateFile, $backendLog, $backendErr, $frontendLog, $frontendErr,
                        (Join-Path $target "detener-vista-h3-$run"))) {
    if (Test-Path -LiteralPath $existing) { throw "Ya existe información de RunId $run; elegí otro." }
}

function Is-Descendant([int]$pidToCheck, [int]$rootPid) {
    for ($i = 0; $i -lt 12 -and $pidToCheck -gt 0; $i++) {
        if ($pidToCheck -eq $rootPid) { return $true }
        $process = Get-CimInstance Win32_Process -Filter "ProcessId=$pidToCheck"
        if (-not $process) { return $false }
        $pidToCheck = [int]$process.ParentProcessId
    }
    return $false
}

$backend = Start-Process powershell.exe -PassThru -WorkingDirectory $root -RedirectStandardOutput $backendLog `
    -RedirectStandardError $backendErr -ArgumentList @('-NoProfile','-File',"`"$PSScriptRoot\iniciar-vista-h3.ps1`"",'-Port','0','-RunId',$run,'-R11')
Write-Host "Iniciando vista sintética. RunId: $run"
Write-Host "Registro: $backendLog"
$ready = $null
for ($i = 0; $i -lt 180; $i++) {
    if (Test-Path $backendLog) {
        $ready = Select-String -Path $backendLog -Pattern "NEXO_PREVIEW_READY run=$run pid=(\d+) port=(\d+)" | Select-Object -Last 1
        if ($ready) { break }
    }
    if ($backend.HasExited) { throw "La vista sintética terminó. Revisá $backendLog y $backendErr." }
    Start-Sleep -Seconds 1
}
if (-not $ready) { throw "No llegó la señal de inicio. RunId: $run; revisá $backendLog. No se inició Vite." }
$backendPid = [int]$ready.Matches[0].Groups[1].Value
$backendPort = [int]$ready.Matches[0].Groups[2].Value
$listener = Get-NetTCPConnection -LocalAddress 127.0.0.1 -LocalPort $backendPort -State Listen -ErrorAction Stop
if ($listener.OwningProcess -ne $backendPid -or -not (Is-Descendant $backendPid $backend.Id)) {
    throw "No se pudo verificar el proceso sintético; no se iniciará Vite. RunId: $run."
}
$backendProcess = Get-CimInstance Win32_Process -Filter "ProcessId=$backendPid"
$state = @{ run = $run; backendPid = $backendPid; backendPort = $backendPort
    backendStarted = $backendProcess.CreationDate.ToUniversalTime().Ticks
    frontendPort = $FrontendPort; frontendPid = $null; frontendStarted = $null }
$state | ConvertTo-Json | Set-Content -Encoding UTF8 -LiteralPath $stateFile

$frontendDir = Join-Path $root 'frontend'
if (-not (Test-Path (Join-Path $frontendDir 'node_modules\.bin\vite.cmd'))) {
    throw "Faltan dependencias. Ejecutá npm ci en frontend. Detené la vista con -RunId $run."
}
$command = "Set-Location -LiteralPath '$($frontendDir.Replace("'","''"))'; `$env:NEXO_SYNTHETIC_PORT='$backendPort'; & npm.cmd run dev -- --host 127.0.0.1 --port $FrontendPort --strictPort --bypass-lock"
$vite = Start-Process powershell.exe -PassThru -WorkingDirectory $frontendDir -RedirectStandardOutput $frontendLog `
    -RedirectStandardError $frontendErr -ArgumentList @('-NoProfile','-Command',"`"$command`"")
$frontListener = $null
for ($i = 0; $i -lt 60; $i++) {
    $frontListener = Get-NetTCPConnection -LocalAddress 127.0.0.1 -LocalPort $FrontendPort -State Listen -ErrorAction SilentlyContinue
    if ($frontListener) { break }
    if ($vite.HasExited) { throw "Vite terminó. Revisá $frontendLog y $frontendErr. RunId: $run." }
    Start-Sleep -Seconds 1
}
if (-not $frontListener -or -not (Is-Descendant ([int]$frontListener.OwningProcess) $vite.Id)) {
    throw "No se pudo verificar Vite; revisá $frontendLog. RunId: $run."
}
$frontProcess = Get-CimInstance Win32_Process -Filter "ProcessId=$($frontListener.OwningProcess)"
$state.frontendPid = $frontProcess.ProcessId
$state.frontendStarted = $frontProcess.CreationDate.ToUniversalTime().Ticks
$state | ConvertTo-Json | Set-Content -Encoding UTF8 -LiteralPath $stateFile
Write-Host "URL: http://127.0.0.1:$FrontendPort/"
Write-Host "Usuarios: nexo-demo-admin / nexo-demo-empleado; clave: Demo-Nexo-H3-2026!"
Write-Host "Detener: .\scripts\detener-react-sintetico.ps1 -RunId $run"
Write-Host "Usá un perfil de navegador separado: las cookies se comparten entre puertos del mismo host."
