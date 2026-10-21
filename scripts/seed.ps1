param([switch]$TestDatabase)
. "$PSScriptRoot/common.ps1"
Import-ProjectEnv
if ($TestDatabase) { $env:DB_URL = 'jdbc:postgresql://127.0.0.1:55432/campus_test' }
$env:DB_USER = $env:DB_MIGRATION_USER
$env:DB_PASSWORD = $env:DB_MIGRATION_PASSWORD
Invoke-Checked "$env:JAVA_HOME/bin/java.exe" @('-jar',"$ProjectRoot/backend/m2-approval/target/m2-approval-0.1.0.jar",'--spring.profiles.active=dev,seed','--spring.main.web-application-type=none')
