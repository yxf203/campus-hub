param([switch]$SkipBuild)
. "$PSScriptRoot/common.ps1"
Import-ProjectEnv
& "$PSScriptRoot/database.ps1"
if (!$SkipBuild) {
    Invoke-Maven @('package','-DskipTests')
    Invoke-Checked $Npm @('--prefix','frontend','run','build')
}
& "$PSScriptRoot/seed.ps1"
# Seeding uses migration credentials only in its child script scope; reload application credentials.
Import-ProjectEnv
if (!(Test-Path "$LocalDir/backend.pid")) {
    $process = Start-Process -FilePath "$env:JAVA_HOME/bin/java.exe" -ArgumentList @('-jar',('"' + $ProjectRoot + '/backend/m2-approval/target/m2-approval-0.1.0.jar"'),'--spring.profiles.active=dev') -WindowStyle Hidden -PassThru -RedirectStandardOutput "$LocalDir/backend.log" -RedirectStandardError "$LocalDir/backend-error.log"
    $process.Id | Set-Content "$LocalDir/backend.pid"
}
Wait-Http 'http://127.0.0.1:8080/api/v1/system/health'
if (!(Test-Path "$LocalDir/m1-backend.pid")) {
    $process = Start-Process -FilePath "$env:JAVA_HOME/bin/java.exe" -ArgumentList @('-jar',('"' + $ProjectRoot + '/backend/m1-reservation/target/m1-reservation-0.1.0.jar"'),'--spring.profiles.active=dev') -WindowStyle Hidden -PassThru -RedirectStandardOutput "$LocalDir/m1-backend.log" -RedirectStandardError "$LocalDir/m1-backend-error.log"
    $process.Id | Set-Content "$LocalDir/m1-backend.pid"
}
Wait-TcpPort '127.0.0.1' 8081
if (!(Test-Path "$LocalDir/frontend.pid")) {
    $process = Start-Process -FilePath $Node -ArgumentList @(('"' + $ProjectRoot + '/frontend/node_modules/vite/bin/vite.js"'),'--host','127.0.0.1','--port','5173','--strictPort') -WorkingDirectory "$ProjectRoot/frontend" -WindowStyle Hidden -PassThru -RedirectStandardOutput "$LocalDir/frontend.log" -RedirectStandardError "$LocalDir/frontend-error.log"
    $process.Id | Set-Content "$LocalDir/frontend.pid"
}
Wait-Http 'http://127.0.0.1:5173'
Write-Output 'Ready: http://127.0.0.1:5173  |  Account: member  |  Password: APP_DEMO_PASSWORD in .env'
