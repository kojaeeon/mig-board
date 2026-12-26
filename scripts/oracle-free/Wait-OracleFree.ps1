param([int]$TimeoutSeconds=900)
$ErrorActionPreference = 'Stop'
$workspace = (Resolve-Path (Join-Path $PSScriptRoot '../..')).Path
$privateDir = Join-Path $workspace 'data/oracle-free'
$credentials = Get-Content (Join-Path $privateDir 'credentials.json') -Raw | ConvertFrom-Json
$sqlplus = 'C:\OracleFree26ai\dbhomeFree\bin\sqlplus.exe'
$deadline = (Get-Date).AddSeconds($TimeoutSeconds)
'CREATING_DATABASE' | Set-Content (Join-Path $privateDir 'install-status.txt')
while ((Get-Date) -lt $deadline) {
    $service = Get-Service -Name OracleServiceFREE -ErrorAction SilentlyContinue
    if ($service -and $service.Status -eq 'Running' -and (Test-Path -LiteralPath $sqlplus)) {
        $probe = @('whenever sqlerror exit failure',('connect sys/"'+$credentials.adminPassword+'"@//127.0.0.1:1521/FREEPDB1 as sysdba'),'select 1 from dual;','exit success') -join "`n"
        $oldPreference = $ErrorActionPreference
        $ErrorActionPreference = 'Continue'
        $null = $probe | & $sqlplus -L -S /nolog 2>&1
        $probeExit = $LASTEXITCODE
        $ErrorActionPreference = $oldPreference
        if ($probeExit -eq 0) {
            'INSTALLED' | Set-Content (Join-Path $privateDir 'install-status.txt')
            Write-Output 'Oracle FREEPDB1 is ready.'
            exit 0
        }
    }
    Start-Sleep -Seconds 5
}
'TIMED_OUT_WAITING_FOR_FREEPDB1' | Set-Content (Join-Path $privateDir 'install-status.txt')
throw 'Oracle FREEPDB1 did not become ready. Check C:\OracleFree26ai\cfgtoollogs\dbca\FREE.'
