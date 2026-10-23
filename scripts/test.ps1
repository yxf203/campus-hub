. "$PSScriptRoot/common.ps1"
Import-ProjectEnv
$browserTestAdmin = [string]$env:M1_BOOTSTRAP_ADMIN_USERNAME
if ($browserTestAdmin.Trim() -ne 'member') {
    throw 'The full suite includes browser E2E fixtures that create a room and require member to have the global M1_ADMIN role. On a personal disposable database only, set M1_BOOTSTRAP_ADMIN_USERNAME=member before the first M1 request and restart the services. If another account already completed bootstrap, changing this variable will not transfer admin; prepare a separate disposable test environment. Never do this on a shared or production database.'
}
& "$PSScriptRoot/database.ps1" -TestDatabase
Invoke-Maven @('package','-DskipTests')
& "$PSScriptRoot/seed.ps1" -TestDatabase
Import-ProjectEnv
$env:TEST_DB_URL = 'jdbc:postgresql://127.0.0.1:55432/campus_test'
$env:M1_TEST_DB_DISPOSABLE = 'true'
Invoke-Maven @('verify')
Invoke-Checked $Npm @('--prefix','frontend','run','typecheck')
Invoke-Checked $Npm @('--prefix','frontend','run','build')
Invoke-Checked $Npm @('--prefix','frontend','run','test')
# Browser tests use the running dev stack and synthetic member account.
Wait-TcpPort '127.0.0.1' 8080
Wait-TcpPort '127.0.0.1' 8081
Wait-Http 'http://127.0.0.1:5173'
Invoke-Checked $Node @('frontend/node_modules/@playwright/test/cli.js','install','chromium')
Invoke-Checked $Npm @('--prefix','frontend','run','test:e2e')
Write-Output 'Backend, unit and browser tests passed.'
