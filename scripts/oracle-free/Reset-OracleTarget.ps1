$ErrorActionPreference = 'Stop'
$workspace = (Resolve-Path (Join-Path $PSScriptRoot '../..')).Path
$privateDir = Join-Path $workspace 'data/oracle-free'
$credentials = Get-Content (Join-Path $privateDir 'credentials.json') -Raw | ConvertFrom-Json
$env:NLS_LANG = 'AMERICAN_AMERICA.AL32UTF8'
$sql = @('whenever oserror exit failure','whenever sqlerror exit sql.sqlcode','set echo off verify off',('connect MIG_TARGET/"'+$credentials.targetPassword+'"@//127.0.0.1:1521/FREEPDB1'),(Get-Content (Join-Path $workspace '문서/oracle-free/02_reset_target.sql') -Raw),'exit success') -join "`n"
$output = $sql | & 'C:\OracleFree26ai\dbhomeFree\bin\sqlplus.exe' -S /nolog 2>&1
if ($LASTEXITCODE -ne 0) { throw 'Target reset failed. The source schema was not modified.' }
Write-Output 'MIG_TARGET.MIG_ACCOUNT is now empty. Create a new sandbox plan to repeat the migration.'
