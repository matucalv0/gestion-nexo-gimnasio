param([ValidatePattern('^([a-f0-9]{32})?$')][string]$RunId = '')
$ErrorActionPreference = 'Stop'
$carpeta = Join-Path (Split-Path -Parent $PSScriptRoot) 'target'
if (-not (Test-Path $carpeta)) { throw 'No hay una vista previa de H3 iniciada.' }
$suffix = if ($RunId) { "-$RunId" } else { '' }
New-Item -Path (Join-Path $carpeta "detener-vista-h3$suffix") -ItemType File -Force | Out-Null
