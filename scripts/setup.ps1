# Official portable runtimes; no system PATH changes or Windows services.
$ErrorActionPreference = 'Stop'
$taskRoot = Split-Path $PSScriptRoot -Parent
Set-Location $taskRoot
New-Item -ItemType Directory -Force '.tools','.local' | Out-Null
if (Test-Path '.local/frontend.pid') {
    $runningPid = [int](Get-Content '.local/frontend.pid')
    if (Get-Process -Id $runningPid -ErrorAction SilentlyContinue) {
        throw 'Stop the dev services with scripts/stop.ps1 before reinstalling dependencies.'
    }
}
$packages = @(
    @{ Archive='jdk.zip'; Directory='jdk-21.0.12.1+1'; Url='https://github.com/adoptium/temurin21-binaries/releases/download/jdk-21.0.12.1%2B1/OpenJDK21U-jdk_x64_windows_hotspot_21.0.12.1_1.zip'; Hash='f9d6e191ab098c0d416e7d588a24420a8621cd2f4720dab2459b8b7b2d2d8b4e' },
    @{ Archive='maven.zip'; Directory='apache-maven-3.9.11'; Url='https://repo.maven.apache.org/maven2/org/apache/maven/apache-maven/3.9.11/apache-maven-3.9.11-bin.zip' },
    @{ Archive='node.zip'; Directory='node-v24.19.0-win-x64'; Url='https://nodejs.org/dist/v24.19.0/node-v24.19.0-win-x64.zip' },
    @{ Archive='postgres.zip'; Directory='pgsql'; Url='https://get.enterprisedb.com/postgresql/postgresql-18.3-1-windows-x64-binaries.zip' }
)
foreach ($package in $packages) {
    $archive = Join-Path '.tools' $package.Archive
    if (!(Test-Path (Join-Path '.tools' $package.Directory))) {
        if (!(Test-Path $archive) -or (Get-Item $archive).Length -eq 0) { Invoke-WebRequest $package.Url -OutFile $archive -TimeoutSec 1800 }
        if ($package.Hash -and (Get-FileHash $archive -Algorithm SHA256).Hash -ne $package.Hash) { throw "Checksum mismatch: $archive" }
        Expand-Archive $archive '.tools' -Force
    }
}
if (!(Test-Path '.env')) {
    function New-Secret { return [Convert]::ToHexString([Security.Cryptography.RandomNumberGenerator]::GetBytes(18)) }
    $settings = @(
        'DB_URL=jdbc:postgresql://127.0.0.1:55432/campus',
        'DB_USER=campus_identity',
        "DB_PASSWORD=$(New-Secret)",
        'DB_MIGRATION_USER=campus_migrator',
        "DB_MIGRATION_PASSWORD=$(New-Secret)",
        "PG_ADMIN_PASSWORD=$(New-Secret)",
        "APP_DEMO_PASSWORD=$(New-Secret)",
        'SERVER_ADDRESS=127.0.0.1',
        'SERVER_PORT=8080',
        'COOKIE_SECURE=false'
    )
    [IO.File]::WriteAllLines((Join-Path $taskRoot '.env'), $settings)
}
. "$PSScriptRoot/common.ps1"
Import-ProjectEnv
Invoke-Checked $Npm @('ci','--prefix','frontend','--no-fund','--no-audit')
Write-Output 'Setup complete. Local credentials are in .env (do not upload).'
