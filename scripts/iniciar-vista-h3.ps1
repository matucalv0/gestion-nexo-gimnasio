param(
    [ValidateRange(0, 65535)][int]$Port = 8187,
    [ValidatePattern('^([a-f0-9]{32})?$')][string]$RunId = '',
    [switch]$R11
)
$ErrorActionPreference = 'Stop'
Set-Location (Split-Path -Parent $PSScriptRoot)
Get-ChildItem Env: | Where-Object Name -Match '^(pg|db[._-]|spring[._-]|jwt|mail|smtp)' |
    ForEach-Object { Remove-Item "Env:$($_.Name)" }
$env:JAVA_TOOL_OPTIONS = '-Duser.timezone=UTC'
.\mvnw.cmd '-Dnexo.test.postgres=14.24' '-Dnexo.preview.h3=true' "-Dnexo.preview.port=$Port" "-Dnexo.preview.run=$RunId" "-Dnexo.preview.r11=$($R11.ToString().ToLowerInvariant())" '-Dtest=VistaPreviaH3Test' test
exit $LASTEXITCODE
