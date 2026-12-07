$ErrorActionPreference = 'Stop'
Set-Location (Split-Path -Parent $PSScriptRoot)
Get-ChildItem Env: | Where-Object Name -Match '^(pg|db[._-]|spring[._-]|jwt|mail|smtp)' |
    ForEach-Object { Remove-Item "Env:$($_.Name)" }
$env:JAVA_TOOL_OPTIONS = '-Duser.timezone=UTC'
.\mvnw.cmd '-Dnexo.test.postgres=14.24' '-Dnexo.preview.h3=true' '-Dtest=VistaPreviaH3Test' test
exit $LASTEXITCODE
