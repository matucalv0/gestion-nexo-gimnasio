$ErrorActionPreference = 'Stop'
$carpeta = Join-Path (Split-Path -Parent $PSScriptRoot) 'target'
if (-not (Test-Path $carpeta)) { throw 'No hay una vista previa de H3 iniciada.' }
New-Item -Path (Join-Path $carpeta 'detener-vista-h3') -ItemType File -Force | Out-Null
