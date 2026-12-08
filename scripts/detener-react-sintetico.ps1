param([Parameter(Mandatory)][ValidatePattern('^[a-f0-9]{32}$')][string]$RunId)
$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$file = Join-Path $root "target\react-$RunId.json"
if (-not (Test-Path -LiteralPath $file)) { throw "No existe información de esta ejecución en $file." }
$state = Get-Content -Raw -LiteralPath $file | ConvertFrom-Json
if ($state.run -ne $RunId) { throw 'El identificador no coincide.' }

function Verified-Process($processId, $started, $port, $kind) {
    if (-not $processId) { return $null }
    $process = Get-CimInstance Win32_Process -Filter "ProcessId=$processId"
    if (-not $process) { return $null }
    if ($process.CreationDate.ToUniversalTime().Ticks -ne [long]$started) { throw "PID de $kind reutilizado; no se detendrá." }
    $listener = Get-NetTCPConnection -LocalAddress 127.0.0.1 -LocalPort $port -State Listen -ErrorAction SilentlyContinue
    if (-not $listener -or $listener.OwningProcess -ne $processId) { throw "No se pudo verificar el listener de $kind; no se detendrá." }
    return $process
}

$frontend = Verified-Process $state.frontendPid $state.frontendStarted $state.frontendPort 'Vite'
$backend = Verified-Process $state.backendPid $state.backendStarted $state.backendPort 'Spring'
if ($frontend) {
    if ($frontend.CommandLine -notmatch 'vite[\\/]bin[\\/]vite\.js') { throw 'El proceso de Vite no coincide; no se detendrá.' }
    Stop-Process -Id $frontend.ProcessId
}
if ($backend) {
    if ($backend.CommandLine -notmatch 'surefirebooter') { throw 'El proceso de Spring no coincide; no se enviará señal.' }
    & (Join-Path $PSScriptRoot 'detener-vista-h3.ps1') -RunId $RunId
}
Write-Host "Se solicitó detener la ejecución $RunId. No se afectaron otras instancias."
