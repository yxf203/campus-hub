# Official portable runtimes; no system PATH changes or Windows services.
$ErrorActionPreference = 'Stop'
$taskRoot = Split-Path $PSScriptRoot -Parent
Set-Location $taskRoot
New-Item -ItemType Directory -Force '.tools','.local' | Out-Null
function New-Secret { return [Convert]::ToHexString([Security.Cryptography.RandomNumberGenerator]::GetBytes(18)) }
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
    $settings = @(
        'DB_URL=jdbc:postgresql://127.0.0.1:55432/campus',
        'DB_USER=campus_identity',
        "DB_PASSWORD=$(New-Secret)",
        'DB_MIGRATION_USER=campus_migrator',
        "DB_MIGRATION_PASSWORD=$(New-Secret)",
        'M1_DB_URL=jdbc:postgresql://127.0.0.1:55432/campus',
        'M1_DB_USER=campus_m1',
        "M1_DB_PASSWORD=$(New-Secret)",
        'M1_BOOTSTRAP_ADMIN_USERNAME=',
        "M1_CSRF_SECRET=$(New-Secret)",
        "M1_CHECKIN_HMAC_SECRET=$(New-Secret)",
        'M1_M2_TOKEN=',
        'M1_M3_TOKEN=',
        'M1_M2_RISK_URL=http://127.0.0.1:8080/api/v1/internal/m2/booking-risks',
        'M1_D_NOTIFICATION_URL=http://127.0.0.1:8080/api/v1/internal/notifications/M1',
        "D_NOTIFICATION_M1_TOKEN=$(New-Secret)",
        'M1_M3_FAULT_EVENTS_URL=http://127.0.0.1:8083/api/v1/m3/internal/fault-report-events',
        "M3_NOTIFY_M1_TOKEN=$(New-Secret)",
        "PG_ADMIN_PASSWORD=$(New-Secret)",
        "APP_DEMO_PASSWORD=$(New-Secret)",
        'SERVER_ADDRESS=127.0.0.1',
        'SERVER_PORT=8080',
        'COOKIE_SECURE=false'
    )
    [IO.File]::WriteAllLines((Join-Path $taskRoot '.env'), $settings)
} else {
    $m1Settings = @(
        @{ Name='M1_DB_URL'; Value='jdbc:postgresql://127.0.0.1:55432/campus' },
        @{ Name='M1_DB_USER'; Value='campus_m1' },
        @{ Name='M1_DB_PASSWORD'; Value=(New-Secret) },
        @{ Name='M1_BOOTSTRAP_ADMIN_USERNAME'; Value='' },
        @{ Name='M1_CSRF_SECRET'; Value=(New-Secret) },
        @{ Name='M1_CHECKIN_HMAC_SECRET'; Value=(New-Secret) },
        @{ Name='M1_M2_TOKEN'; Value='' },
        @{ Name='M1_M3_TOKEN'; Value='' },
        @{ Name='M1_M2_RISK_URL'; Value='http://127.0.0.1:8080/api/v1/internal/m2/booking-risks' },
        @{ Name='M1_D_NOTIFICATION_URL'; Value='http://127.0.0.1:8080/api/v1/internal/notifications/M1' },
        @{ Name='D_NOTIFICATION_M1_TOKEN'; Value=(New-Secret) },
        @{ Name='M1_M3_FAULT_EVENTS_URL'; Value='http://127.0.0.1:8083/api/v1/m3/internal/fault-report-events' },
        @{ Name='M3_NOTIFY_M1_TOKEN'; Value=(New-Secret) }
    )
    $addedSettings = @()
    foreach ($setting in $m1Settings) {
        $pattern = '^{0}=' -f [Regex]::Escape($setting.Name)
        if (!(Select-String -LiteralPath '.env' -Pattern $pattern -Quiet)) {
            Add-Content -LiteralPath '.env' -Value ("{0}={1}" -f $setting.Name, $setting.Value)
            $addedSettings += $setting.Name
        }
    }
    if ($addedSettings.Count -gt 0) {
        Write-Output ("Added missing M1 settings to the existing local .env: {0}. Existing values were preserved." -f ($addedSettings -join ', '))
    }
}
# M1 and M2 authenticate the same read-only risk endpoint with one shared secret.
# Preserve an existing nonempty value on either side and fill only missing/empty entries.
$envLines = [Collections.Generic.List[string]]::new()
$envLines.AddRange([string[]](Get-Content -LiteralPath '.env'))
$riskNames = @('M1_M2_RISK_TOKEN', 'M2_M1_RISK_TOKEN')
$riskValues = @{}
foreach ($name in $riskNames) {
    $matchesForName = @($envLines | Where-Object { $_ -match "^$name=" })
    if ($matchesForName.Count -gt 1) { throw "Duplicate $name in .env" }
    if ($matchesForName.Count -eq 1) {
        $riskValues[$name] = ($matchesForName[0] -split '=', 2)[1].Trim().Trim('"').Trim("'")
    }
}
$configuredRiskValues = @($riskValues.Values | Where-Object { ![string]::IsNullOrWhiteSpace($_) } | Select-Object -Unique)
if ($configuredRiskValues.Count -gt 1) { throw 'M1 and M2 risk tokens differ in .env; align them before setup.' }
$m1RiskToken = if ($configuredRiskValues.Count -eq 1) { $configuredRiskValues[0] } else { New-Secret }
$riskChanged = $false
foreach ($name in $riskNames) {
    if ([string]::IsNullOrWhiteSpace($riskValues[$name])) {
        $index = $envLines.FindIndex([Predicate[string]]{ param($line) $line -match "^$name=" })
        if ($index -ge 0) { $envLines[$index] = "$name=$m1RiskToken" }
        else { $envLines.Add("$name=$m1RiskToken") }
        $riskChanged = $true
    }
}
if ($riskChanged) { [IO.File]::WriteAllLines((Join-Path $taskRoot '.env'), $envLines) }
. "$PSScriptRoot/common.ps1"
Import-ProjectEnv
Invoke-Checked $Npm @('ci','--prefix','frontend','--no-fund','--no-audit')
Write-Output 'Setup complete. Local credentials are in .env (do not upload).'
