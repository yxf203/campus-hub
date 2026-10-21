. "$PSScriptRoot/common.ps1"
Import-ProjectEnv
& "$PSScriptRoot/database.ps1" -TestDatabase
Invoke-Maven @('package','-DskipTests')
& "$PSScriptRoot/seed.ps1" -TestDatabase
Import-ProjectEnv
$env:TEST_DB_URL = 'jdbc:postgresql://127.0.0.1:55432/campus_test'
Invoke-Maven @('verify')
Invoke-Checked $Npm @('--prefix','frontend','run','typecheck')
Invoke-Checked $Npm @('--prefix','frontend','run','build')
Invoke-Checked $Npm @('--prefix','frontend','run','test')
# Browser tests use the running dev stack and synthetic member account.
Wait-Http 'http://127.0.0.1:5173'
Invoke-Checked $Node @('frontend/node_modules/@playwright/test/cli.js','install','chromium')
Invoke-Checked $Npm @('--prefix','frontend','run','test:e2e')
Write-Output 'Backend, unit and browser tests passed.'
