$ErrorActionPreference = 'Stop'
$workspace = (Resolve-Path (Join-Path $PSScriptRoot '../..')).Path
$credentials = Get-Content (Join-Path $workspace 'data/oracle-free/credentials.json') -Raw | ConvertFrom-Json
$env:MIG_ORACLE_SANDBOX_ENABLED = 'true'
$env:MIG_ORACLE_SANDBOX_URL = $credentials.url
$env:MIG_ORACLE_SOURCE_PASSWORD = $credentials.sourcePassword
$env:MIG_ORACLE_TARGET_PASSWORD = $credentials.targetPassword
Push-Location $workspace
try {
    & mvn -B -ntp '-Dtest=OracleSandboxIntegrationTest' test
    if ($LASTEXITCODE -ne 0) { throw 'Oracle sandbox integration test failed.' }
} finally { Pop-Location }
