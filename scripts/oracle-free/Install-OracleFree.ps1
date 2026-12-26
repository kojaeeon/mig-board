param([switch]$Elevated)
$ErrorActionPreference = 'Stop'
$workspace = (Resolve-Path (Join-Path $PSScriptRoot '../..')).Path
$privateDir = Join-Path $workspace 'data/oracle-free'
$mediaDir = Join-Path $workspace 'data/install/oracle-free'
$zip = Join-Path $mediaDir 'oracle-free.zip'
$expected = '7088ad2ef6c34c85c697f20babefea8a5f5cc3369b5b83b5165b981335ce29a7'
if (!(Test-Path -LiteralPath $zip)) { throw 'Download the official Oracle Free Windows package to data/install/oracle-free/oracle-free.zip first.' }
if ((Get-FileHash -LiteralPath $zip -Algorithm SHA256).Hash.ToLowerInvariant() -ne $expected) { throw 'Oracle installer SHA256 mismatch.' }
$admin = ([Security.Principal.WindowsPrincipal][Security.Principal.WindowsIdentity]::GetCurrent()).IsInRole([Security.Principal.WindowsBuiltInRole]::Administrator)
if (!$admin) {
    if ($Elevated) { throw 'Administrator privileges are required.' }
    Start-Process -FilePath 'powershell.exe' -Verb RunAs -WindowStyle Hidden -ArgumentList @('-NoProfile','-ExecutionPolicy','Bypass','-File',('"'+$PSCommandPath+'"'),'-Elevated')
    Write-Output 'Requested Windows administrator approval. Installation runs in the background.'
    exit
}
New-Item -ItemType Directory -Force -Path $privateDir | Out-Null
$account = [Security.Principal.WindowsIdentity]::GetCurrent().Name
& icacls.exe $privateDir /inheritance:r /grant:r "${account}:(OI)(CI)F" '*S-1-5-18:(OI)(CI)F' '*S-1-5-32-544:(OI)(CI)F' | Out-Null
$credentialsPath = Join-Path $privateDir 'credentials.json'
if (Get-Service -Name OracleServiceFREE -ErrorAction SilentlyContinue) { throw 'OracleServiceFREE already exists. Existing installation was preserved.' }
try {
    'EXTRACTING' | Set-Content (Join-Path $privateDir 'install-status.txt')
    $extract = Join-Path $mediaDir 'extracted'
    if (!(Test-Path (Join-Path $extract 'setup.exe'))) { Expand-Archive -LiteralPath $zip -DestinationPath $extract -Force }
    if (!(Test-Path $credentialsPath)) {
        $rng = [Security.Cryptography.RandomNumberGenerator]::Create()
        function New-SandboxPassword {
            $bytes = New-Object byte[] 16
            $rng.GetBytes($bytes)
            return 'Mi9'+([BitConverter]::ToString($bytes).Replace('-',''))
        }
        [ordered]@{url='jdbc:oracle:thin:@//127.0.0.1:1521/FREEPDB1';adminPassword=(New-SandboxPassword);sourcePassword=(New-SandboxPassword);targetPassword=(New-SandboxPassword)} | ConvertTo-Json | Set-Content -LiteralPath $credentialsPath -Encoding UTF8
        $rng.Dispose()
    }
    $credentials = Get-Content -LiteralPath $credentialsPath -Raw | ConvertFrom-Json
    $rsp = Join-Path $privateDir 'FREEInstall.rsp'
    @("INSTALLDIR=C:\OracleFree26ai","PASSWORD=$($credentials.adminPassword)",'LISTENER_PORT=1521','CHAR_SET=AL32UTF8','DB_DOMAIN=','SOFTWARE_ONLY=FALSE','MODIFY_DIRECTORY_PERMISSIONS=FALSE') | Set-Content -LiteralPath $rsp -Encoding ASCII
    'INSTALLING' | Set-Content (Join-Path $privateDir 'install-status.txt')
    $installerLog = Join-Path $privateDir 'setup.log'
    $arguments = '/s /v"RSP_FILE='+$rsp+'" /v"/L*v '+$installerLog+'" /v"/qn"'
    $installer = Start-Process -FilePath (Join-Path $extract 'setup.exe') -ArgumentList $arguments -WindowStyle Hidden -Wait -PassThru
    # InstallShield can return after installing its prerequisite without launching the DB MSI.
    if ($installer.ExitCode -in @(0,3010) -and !(Test-Path -LiteralPath $installerLog) -and !(Get-Service -Name OracleServiceFREE -ErrorAction SilentlyContinue)) {
        'INSTALLING_AFTER_PREREQUISITE' | Set-Content (Join-Path $privateDir 'install-status.txt')
        $installer = Start-Process -FilePath (Join-Path $extract 'setup.exe') -ArgumentList $arguments -WindowStyle Hidden -Wait -PassThru
    }
    if ($installer.ExitCode -notin @(0,3010)) { throw "Oracle installer exit code $($installer.ExitCode). Review the private setup log." }
    # DBCA may continue after setup.exe returns. Wait for an actual FREEPDB1 connection.
    & (Join-Path $PSScriptRoot 'Wait-OracleFree.ps1')

} catch {
    'FAILED: '+$_.Exception.Message | Set-Content (Join-Path $privateDir 'install-status.txt')
    throw
}
