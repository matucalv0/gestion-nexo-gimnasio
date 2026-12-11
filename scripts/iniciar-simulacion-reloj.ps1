# Levanta una instancia LOCAL y descartable de Nexo con el reloj comercial
# simulable, sin cambiar el reloj del sistema operativo ni el de PostgreSQL.
#
# - PostgreSQL 16 en un contenedor efímero (127.0.0.1:55432, UTC como producción).
# - JVM en UTC a propósito, para demostrar que el día comercial no depende de ella.
# - El panel de simulación sólo existe si se pasa --nexo.reloj.simulacion-habilitada=true
#   y el perfil activo no es "prod".
#
# NO usar contra la base de producción. Los datos de este contenedor son sintéticos.

param(
    [string]$AdminPassword = 'admin-local-123',
    [int]$PuertoApp = 8080,
    [int]$PuertoDb = 55432,
    [switch]$Recrear
)

$ErrorActionPreference = 'Stop'
Set-Location (Split-Path -Parent $PSScriptRoot)

$contenedor = 'nexo-sim-reloj-db'

if ($Recrear) {
    docker rm -f $contenedor 2>$null | Out-Null
}

$existente = docker ps -a --filter "name=^$contenedor$" --format '{{.Names}}'
if (-not $existente) {
    Write-Host "Creando PostgreSQL descartable en 127.0.0.1:$PuertoDb ..."
    docker run -d --name $contenedor -p "127.0.0.1:${PuertoDb}:5432" `
        -e POSTGRES_DB=nexo_sim -e POSTGRES_USER=nexo -e POSTGRES_PASSWORD=nexo-local `
        postgres:16 | Out-Null
} else {
    docker start $contenedor | Out-Null
}

$listo = $false
for ($i = 0; $i -lt 60; $i++) {
    docker exec $contenedor pg_isready -U nexo -d nexo_sim 2>$null | Out-Null
    if ($LASTEXITCODE -eq 0) { $listo = $true; break }
    Start-Sleep -Seconds 1
}
if (-not $listo) { throw "PostgreSQL no respondió en el puerto $PuertoDb." }

# Variables exclusivas de este proceso: no se toca ningún .env ni la base real.
Get-ChildItem Env: | Where-Object Name -Match '^(pg|db[._-]|spring[._-]|jwt|mail|smtp)' |
    ForEach-Object { Remove-Item "Env:$($_.Name)" }

$env:DB_URL = "jdbc:postgresql://127.0.0.1:$PuertoDb/nexo_sim"
$env:DB_USER = 'nexo'
$env:DB_PASS = 'nexo-local'
$env:JWT_SECRET = 'local-simulacion-reloj-nexo-0123456789abcdef'
$env:ADMIN_INITIAL_PASSWORD = $AdminPassword
$env:JAVA_TOOL_OPTIONS = '-Duser.timezone=UTC'

Write-Host ""
Write-Host "Instancia local de simulación:"
Write-Host "  App:        http://127.0.0.1:$PuertoApp"
Write-Host "  Usuario:    admin"
Write-Host "  Clave:      $AdminPassword (sólo local)"
Write-Host "  PostgreSQL: 127.0.0.1:$PuertoDb (UTC, descartable)"
Write-Host "  JVM:        UTC (a propósito)"
Write-Host ""
Write-Host "Ejemplos (con la app corriendo en otra terminal):"
Write-Host "  `$s = Invoke-RestMethod -Method Post -Uri http://127.0.0.1:$PuertoApp/auth/login ``"
Write-Host "       -ContentType 'application/json' -Body '{`"username`":`"admin`",`"password`":`"$AdminPassword`"}' -SessionVariable session"
Write-Host "  Invoke-RestMethod -WebSession `$session http://127.0.0.1:$PuertoApp/simulacion/reloj"
Write-Host "  # 20:59:59, 21:00:00, 23:59:59 y 00:00:00 del día siguiente (hora argentina)"
Write-Host "  Invoke-RestMethod -Method Post -WebSession `$session ``"
Write-Host "       'http://127.0.0.1:$PuertoApp/simulacion/reloj/fecha?fecha=2026-03-31&hora=21:00:00'"
Write-Host "  Invoke-RestMethod -Method Post -WebSession `$session ``"
Write-Host "       'http://127.0.0.1:$PuertoApp/simulacion/reloj/fecha?fecha=2026-04-01&hora=00:00:00'"
Write-Host "  Invoke-RestMethod -Method Post -WebSession `$session http://127.0.0.1:$PuertoApp/simulacion/reloj/reiniciar"
Write-Host ""

.\mvnw.cmd spring-boot:run `
    '-Dspring-boot.run.arguments=--nexo.reloj.simulacion-habilitada=true --nexo.inicializacion.habilitada=true'
exit $LASTEXITCODE
