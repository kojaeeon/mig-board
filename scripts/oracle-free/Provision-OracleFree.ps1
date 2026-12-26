$ErrorActionPreference = 'Stop'
$workspace = (Resolve-Path (Join-Path $PSScriptRoot '../..')).Path
$privateDir = Join-Path $workspace 'data/oracle-free'
$credentials = Get-Content (Join-Path $privateDir 'credentials.json') -Raw | ConvertFrom-Json
$marker = Join-Path $privateDir 'provisioned.txt'
if (Test-Path -LiteralPath $marker) { Write-Output 'Sandbox schemas have already been provisioned. Existing data was preserved.'; exit }
$sqlplus = 'C:\OracleFree26ai\dbhomeFree\bin\sqlplus.exe'
if (!(Test-Path -LiteralPath $sqlplus)) { throw 'Oracle Free must be installed first.' }
$env:NLS_LANG = 'AMERICAN_AMERICA.AL32UTF8'
$OutputEncoding = New-Object System.Text.UTF8Encoding($false)
$sqlFile = Join-Path $workspace '문서/oracle-free/01_create_schemas.sql'
$bootstrap = @('whenever oserror exit failure','whenever sqlerror exit sql.sqlcode','set echo off verify off',('connect sys/"'+$credentials.adminPassword+'"@//127.0.0.1:1521/FREEPDB1 as sysdba'),('define source_password = '+$credentials.sourcePassword),('define target_password = '+$credentials.targetPassword),(Get-Content -LiteralPath $sqlFile -Raw -Encoding UTF8),(Get-Content -LiteralPath (Join-Path $workspace '문서/oracle-free/03_comments.sql') -Raw -Encoding UTF8),'exit success') -join "`n"
$output = $bootstrap | & $sqlplus -S /nolog 2>&1
$output | Set-Content (Join-Path $privateDir 'provision.log') -Encoding UTF8
if ($LASTEXITCODE -ne 0) { throw 'Schema provisioning failed. See data/oracle-free/provision.log; existing schemas were not dropped.' }
'Provisioned '+(Get-Date -Format o) | Set-Content -LiteralPath $marker
Write-Output 'Created MIG_SOURCE and MIG_TARGET. Source: 12 sample rows. Target: empty.'
