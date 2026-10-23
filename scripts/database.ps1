param([switch]$TestDatabase)
. "$PSScriptRoot/common.ps1"
Import-ProjectEnv
$pgData = Join-Path $LocalDir 'postgres-data'
if (!(Test-Path "$pgData/PG_VERSION")) {
    $passwordFile = Join-Path $LocalDir 'pg-init-password'
    [IO.File]::WriteAllText($passwordFile, $env:PG_ADMIN_PASSWORD)
    try {
        Invoke-Checked "$PgBin/initdb.exe" @('-D',$pgData,'-U','campus_admin','--encoding=UTF8','--locale=C','--auth=scram-sha-256',"--pwfile=$passwordFile")
    } finally { Remove-Item -LiteralPath $passwordFile -ErrorAction SilentlyContinue }
}
& "$PgBin/pg_ctl.exe" status -D $pgData 2>$null | Out-Null
if ($LASTEXITCODE -ne 0) {
    Invoke-Checked "$PgBin/pg_ctl.exe" @('start','-D',$pgData,'-l',"$LocalDir/postgres.log",'-o','-h 127.0.0.1 -p 55432','-w')
}
$env:PGPASSWORD = $env:PG_ADMIN_PASSWORD
try {
    # Generated identifiers and secrets have fixed safe character sets; never interpolate arbitrary input.
    foreach ($value in @($env:DB_PASSWORD,$env:DB_MIGRATION_PASSWORD,$env:M1_DB_PASSWORD,$env:PG_ADMIN_PASSWORD)) {
        if ($value -notmatch '^[A-Fa-f0-9]{36}$') { throw 'Local DB secrets must be 36 hex characters. Preserve setup-generated values.' }
    }
    $bootstrap = @"
SELECT 'CREATE ROLE campus_migrator LOGIN PASSWORD ''$env:DB_MIGRATION_PASSWORD'''
WHERE NOT EXISTS (SELECT FROM pg_roles WHERE rolname='campus_migrator') \gexec
SELECT 'CREATE ROLE campus_identity LOGIN PASSWORD ''$env:DB_PASSWORD'''
WHERE NOT EXISTS (SELECT FROM pg_roles WHERE rolname='campus_identity') \gexec
SELECT 'CREATE ROLE campus_m1 LOGIN PASSWORD ''$env:M1_DB_PASSWORD'''
WHERE NOT EXISTS (SELECT FROM pg_roles WHERE rolname='campus_m1') \gexec
SELECT 'CREATE DATABASE campus OWNER campus_migrator'
WHERE NOT EXISTS (SELECT FROM pg_database WHERE datname='campus') \gexec
SELECT 'CREATE DATABASE campus_test OWNER campus_migrator'
WHERE NOT EXISTS (SELECT FROM pg_database WHERE datname='campus_test') \gexec
REVOKE ALL ON DATABASE campus FROM PUBLIC;
GRANT CONNECT ON DATABASE campus TO campus_identity, campus_m1;
REVOKE ALL ON DATABASE campus_test FROM PUBLIC;
GRANT CONNECT ON DATABASE campus_test TO campus_identity, campus_m1;
"@
    $bootstrapFile = Join-Path $LocalDir 'bootstrap.sql'
    [IO.File]::WriteAllText($bootstrapFile,$bootstrap)
    try { Invoke-Checked "$PgBin/psql.exe" @('-h','127.0.0.1','-p','55432','-U','campus_admin','-d','postgres','-v','ON_ERROR_STOP=1','-f',$bootstrapFile) }
    finally { Remove-Item -LiteralPath $bootstrapFile -ErrorAction SilentlyContinue }
} finally { Remove-Item Env:PGPASSWORD -ErrorAction SilentlyContinue }
if ($TestDatabase) { $env:DB_URL = 'jdbc:postgresql://127.0.0.1:55432/campus_test' }
Invoke-Maven @('-N','-Pmigrate','flyway:migrate')
Write-Output 'Database ready. One migration history per environment/database.'
