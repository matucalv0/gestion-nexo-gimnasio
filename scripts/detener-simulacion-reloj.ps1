# Detiene y elimina la instancia local de simulación del reloj comercial.
# No toca la base de producción ni el contenedor de docker-compose.

$ErrorActionPreference = 'Stop'
docker rm -f nexo-sim-reloj-db 2>$null | Out-Null
Write-Host 'Instancia local de simulación detenida.'
