param([switch]$Elevated)
$ErrorActionPreference = 'Stop'
$admin = ([Security.Principal.WindowsPrincipal][Security.Principal.WindowsIdentity]::GetCurrent()).IsInRole([Security.Principal.WindowsBuiltInRole]::Administrator)
if (!$admin) {
    if ($Elevated) { throw 'Administrator privileges are required.' }
    Start-Process -FilePath 'powershell.exe' -Verb RunAs -WindowStyle Hidden -ArgumentList @('-NoProfile','-ExecutionPolicy','Bypass','-File',('"'+$PSCommandPath+'"'),'-Elevated')
    Write-Output 'Started Oracle DBCA using the secured response file.'
    exit
}
$workspace = (Resolve-Path (Join-Path $PSScriptRoot '../..')).Path
$privateDir = Join-Path $workspace 'data/oracle-free'
$oracleHome = 'C:\OracleFree26ai\dbhomeFree'
$credentials = Get-Content (Join-Path $privateDir 'credentials.json') -Raw | ConvertFrom-Json
try {
    if (Get-Service -Name OracleServiceFREE -ErrorAction SilentlyContinue) { throw 'OracleServiceFREE already exists. No database was replaced.' }
    $existingData = Get-ChildItem 'C:\OracleFree26ai\oradata\FREE' -Recurse -File -ErrorAction SilentlyContinue
    if ($existingData) { throw 'Existing FREE database files found. No database was replaced.' }
    $template = Get-Content (Join-Path $oracleHome 'assistants/dbca/dbca.rsp') -Raw
    $settings = [ordered]@{
        gdbName='FREE';sid='FREE';databaseConfigType='SI';createAsContainerDatabase='true';numberOfPDBs='1';pdbName='FREEPDB1';
        useLocalUndoForPDBs='true';pdbAdminPassword=$credentials.adminPassword;
        templateName=(Join-Path $oracleHome 'assistants/dbca/templates/FREE_Database.dbc');
        sysPassword=$credentials.adminPassword;systemPassword=$credentials.adminPassword;emConfiguration='NONE';
        storageType='FS';datafileDestination='C:\OracleFree26ai\oradata';characterSet='AL32UTF8';nationalCharacterSet='AL16UTF16';
        listeners='LISTENER';initParams='sga_target=1536M,pga_aggregate_target=512M';sampleSchema='false';databaseType='MULTIPURPOSE';
        automaticMemoryManagement='false';totalMemory='2048'
    }
    foreach ($entry in $settings.GetEnumerator()) {
        $pattern = '(?m)^'+[regex]::Escape($entry.Key)+'=.*$'
        $replacement = $entry.Key+'='+$entry.Value
        $template = [regex]::Replace($template,$pattern,[System.Text.RegularExpressions.MatchEvaluator]{param($match) $replacement})
    }
    $response = Join-Path $privateDir 'dbca.rsp'
    $template | Set-Content -LiteralPath $response -Encoding ASCII
    $env:NLS_LANG='AMERICAN_AMERICA.AL32UTF8'
    $env:ORACLE_HOME=$oracleHome
    $env:ORACLE_SID='FREE'
    'CREATING_DATABASE_WITH_RESPONSE_FILE' | Set-Content (Join-Path $privateDir 'install-status.txt')
    $ErrorActionPreference='Continue'
    & (Join-Path $oracleHome 'bin/dbca.bat') -silent -createDatabase -responseFile $response -skipDatapatch true -ignorePrereqs -customScripts (Join-Path $oracleHome 'assistants/dbca/postdb_creation.sql') -oui_internal > (Join-Path $privateDir 'dbca-create.log') 2>&1
    $result=$LASTEXITCODE
    $ErrorActionPreference='Stop'
    if ($result -ne 0) { throw "DBCA exited with code $result. Inspect data/oracle-free/dbca-create.log." }
    & (Join-Path $PSScriptRoot 'Wait-OracleFree.ps1')
} catch {
    'FAILED: '+$_.Exception.Message | Set-Content (Join-Path $privateDir 'install-status.txt')
    throw
}
