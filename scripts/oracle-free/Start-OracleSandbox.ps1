param([int]$Port=8080)
$ErrorActionPreference = 'Stop'
$workspace = (Resolve-Path (Join-Path $PSScriptRoot '../..')).Path
$privateDir = Join-Path $workspace 'data/oracle-free'
$credentials = Get-Content (Join-Path $privateDir 'credentials.json') -Raw | ConvertFrom-Json
$env:MIG_ORACLE_SANDBOX_ENABLED = 'true'
$env:MIG_ORACLE_SANDBOX_URL = $credentials.url
$env:MIG_ORACLE_SOURCE_PASSWORD = $credentials.sourcePassword
$env:MIG_ORACLE_TARGET_PASSWORD = $credentials.targetPassword
$env:MIGBOARD_PORT = [string]$Port
$jar = Join-Path $workspace 'mig-web/target/mig-web-0.2.0.jar'
if (!(Test-Path -LiteralPath $jar)) { throw 'Build the application using mvn package first.' }
$pidFile = Join-Path $privateDir 'server.pid'
if (Test-Path -LiteralPath $pidFile) {
    $previousId = [int](Get-Content -LiteralPath $pidFile)
    $previousProcess = Get-CimInstance Win32_Process -Filter "ProcessId = $previousId"
    if ($previousProcess -and $previousProcess.CommandLine.Contains($jar)) { Stop-Process -Id $previousId }
}
$listener = Get-NetTCPConnection -LocalPort $Port -State Listen -ErrorAction SilentlyContinue
if ($listener) { throw "Port $Port is already in use. Stop the previous MIG BOARD server or choose -Port 8081." }
$serverProcess = Start-Process -FilePath (Get-Command java).Source -ArgumentList '-jar',('"'+$jar+'"') -WorkingDirectory $workspace -WindowStyle Hidden -RedirectStandardOutput (Join-Path $workspace 'target/server.log') -RedirectStandardError (Join-Path $workspace 'target/server-error.log') -PassThru
$serverProcess.Id | Set-Content -LiteralPath $pidFile
Write-Output "MIG BOARD Oracle sandbox starting at http://127.0.0.1:$Port/etl/plans"
