param([Parameter(Mandatory)][switch]$Development,
    [Parameter(Mandatory)][ValidateSet('campus_e2e','campus_approval_test','campus_notification_test')][string]$Database,
    [Parameter(Mandatory)][ValidatePattern('^[A-Za-z0-9_-]{1,64}$')][string]$RoomCode,
    [ValidateRange(1024,65535)][int]$DatabasePort=55432)
. "$PSScriptRoot/common.ps1"
Import-ProjectEnv
if (!$Development) { throw 'Explicit -Development required; synthetic isolated databases only' }
$file=Join-Path $LocalDir 'approval-demo-accounts.json'
if (Test-Path $file) { $passwords=Get-Content -Raw $file | ConvertFrom-Json }
else {
    $passwords=@{m2_reviewer_b=[Convert]::ToHexString([Security.Cryptography.RandomNumberGenerator]::GetBytes(18));m2_reviewer_c=[Convert]::ToHexString([Security.Cryptography.RandomNumberGenerator]::GetBytes(18))}
    $passwords | ConvertTo-Json | Set-Content -Encoding utf8 $file
}
$crypto=Get-ChildItem "$LocalDir/m2/org/springframework/security/spring-security-crypto/*/*.jar" | Sort-Object FullName | Select-Object -Last 1
$logging=Get-ChildItem "$LocalDir/m2/org/springframework/spring-jcl/*/*.jar" | Sort-Object FullName | Select-Object -Last 1
if (!$crypto -or !$logging) { throw 'Build backend first' }
try {
    foreach ($suffix in @('b','c')) {
        $env:APPROVAL_DEMO_PASSWORD=$passwords."m2_reviewer_$suffix"
        $hash=& "$env:JAVA_HOME/bin/java.exe" --class-path ($crypto.FullName+[IO.Path]::PathSeparator+$logging.FullName) "$PSScriptRoot/java/ApprovalDemoPassword.java"
        if ($LASTEXITCODE -ne 0) { throw 'Hashing failed' }
        [Environment]::SetEnvironmentVariable("APPROVAL_HASH_$($suffix.ToUpper())",$hash,'Process')
    }
    $env:APPROVAL_DEMO_ROOM=$RoomCode
    $env:PGPASSWORD=$env:DB_MIGRATION_PASSWORD
    Invoke-Checked "$PgBin/psql.exe" @('-X','-h','127.0.0.1','-p',"$DatabasePort",'-U','campus_migrator','-d',$Database,'-v','ON_ERROR_STOP=1','-f',"$ProjectRoot/database/seeds/demo/approval-demo.sql")
    Write-Output "Approval demo seeded (existing passwords/policy preserved). Private credentials: $file"
} finally { Remove-Item Env:APPROVAL_DEMO_PASSWORD,Env:APPROVAL_HASH_B,Env:APPROVAL_HASH_C,Env:APPROVAL_DEMO_ROOM,Env:PGPASSWORD -ErrorAction SilentlyContinue }
