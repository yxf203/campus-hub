param([switch]$SkipBuild,[switch]$IncludeExistingFrontend,[switch]$ApprovalOnly,[switch]$WithM3,[ValidateRange(1024,65535)][int]$DatabasePort=55432)
# Dedicated synthetic database and ports, separate from the manual campus_e2e preview.
. "$PSScriptRoot/common.ps1"
Import-ProjectEnv
if ($ApprovalOnly -and ($WithM3 -or $IncludeExistingFrontend)) { throw 'Use -ApprovalOnly independently.' }
if ($WithM3 -and !$env:M3_DB_PASSWORD) { throw 'Configure a restricted campus_m3 role and M3_DB_PASSWORD for the disposable database.' }
$env:M2_M3_FAULT_EVENTS_URL=''
foreach($sourceToken in @('M1_M2_TOKEN','M1_M3_TOKEN')) {
 if([string]::IsNullOrWhiteSpace([Environment]::GetEnvironmentVariable($sourceToken))) { throw "$sourceToken must be configured locally before public-interface integration tests" }
}
$testDatabase='campus_notification_test'
$testBase='http://127.0.0.1:5273'
$testBackend='http://127.0.0.1:8180'
$testM1='http://127.0.0.1:8181'
$testRoom='NOTICE-E2E-'+([guid]::NewGuid().ToString('N').Substring(0,8))
if ($WithM3) { $testRoom='JA'+(Get-Random -Minimum 10000000 -Maximum 99999999) }
$testSeat=$testRoom+'-seat'
$processes=@()
$env:PGPASSWORD=$env:PG_ADMIN_PASSWORD
@'
SELECT 'CREATE DATABASE campus_notification_test OWNER campus_migrator'
WHERE NOT EXISTS(SELECT FROM pg_database WHERE datname='campus_notification_test')
\gexec
REVOKE ALL ON DATABASE campus_notification_test FROM PUBLIC;
GRANT CONNECT ON DATABASE campus_notification_test TO campus_identity,campus_m1;
'@ | & "$PgBin/psql.exe" -X -h 127.0.0.1 -p $DatabasePort -U campus_admin -d postgres -v ON_ERROR_STOP=1
if ($LASTEXITCODE -ne 0) { throw 'Isolated database bootstrap failed' }
if ($WithM3) {
 Invoke-Checked "$PgBin/psql.exe" @('-X','-h','127.0.0.1','-p',$DatabasePort,'-U','campus_admin','-d','postgres','-v','ON_ERROR_STOP=1','-c','GRANT CONNECT ON DATABASE campus_notification_test TO campus_m3')
}
Remove-Item Env:PGPASSWORD
$env:DB_URL="jdbc:postgresql://127.0.0.1:$DatabasePort/$testDatabase"
Invoke-Maven @('-N','-Pmigrate','flyway:migrate')
if ($WithM3) {
 $env:PGPASSWORD=$env:DB_MIGRATION_PASSWORD
 try {
  Invoke-Checked "$PgBin/psql.exe" @('-X','-h','127.0.0.1','-p',$DatabasePort,'-U','campus_migrator','-d',$testDatabase,'-v','ON_ERROR_STOP=1','-f',"$ProjectRoot/scripts/m3/grant-application.sql",'-c','GRANT SELECT ON campus_building TO campus_m3')
 } finally { Remove-Item Env:PGPASSWORD }
}
if (!$SkipBuild) { Invoke-Maven @('-pl','m1-reservation,m2-approval','package','-DskipTests') }
if ($WithM3 -and !$SkipBuild) {
 Invoke-Checked $Maven @("-Dmaven.repo.local=$LocalDir/m2",'-B','-ntp','-f',"$ProjectRoot/backend/m3-maintenance/pom.xml",'package','-DskipTests')
}
$env:DB_USER=$env:DB_MIGRATION_USER
$env:DB_PASSWORD=$env:DB_MIGRATION_PASSWORD
Invoke-Checked "$env:JAVA_HOME/bin/java.exe" @('-jar',"$ProjectRoot/backend/m2-approval/target/m2-approval-0.1.0.jar",'--spring.profiles.active=dev,seed','--spring.main.web-application-type=none')
Import-ProjectEnv
$env:DB_URL="jdbc:postgresql://127.0.0.1:$DatabasePort/$testDatabase"
$env:M1_DB_URL=$env:DB_URL
$env:IDENTITY_API_URL=$testBackend
$env:M1_PUBLIC_ORIGIN=$testBase
# Keep risk checks and the M1 bell on the isolated test services, even with a live dev server.
$env:M1_M2_RISK_URL="$testBackend/api/v1/internal/m2/booking-risks"
$env:M1_M2_RISK_TOKEN=[guid]::NewGuid().ToString('N')
$env:M2_M1_RISK_TOKEN=$env:M1_M2_RISK_TOKEN
$env:M1_D_NOTIFICATION_URL="$testBackend/api/v1/internal/notifications/M1"
$env:D_NOTIFICATION_M1_TOKEN=[guid]::NewGuid().ToString('N')
$env:M1_BELL_ENABLED='true'
$env:M1_BELL_DELAY_MS='1000'
$env:M1_BOOTSTRAP_ADMIN_USERNAME='member'
$env:IDENTITY_API_PROXY_TARGET=$testBackend
$env:M1_API_PROXY_TARGET=$testM1
# Explicit opt-in: submission's shared-view snapshot, NOT atomic timestamp priority.
$env:M2_OCCUPANCY_MODE=if ($ApprovalOnly) { 'DISABLED' } else { 'SUBMISSION_SNAPSHOT' }
$env:M2_OCCUPANCY_URL="$testM1/api/v1/m1/internal/occupancy-blocks/M2/{applicationId}"
# Never send the isolated test session to a developer's live M3 on port 8083.
# Without -WithM3, the reserved port intentionally exercises unavailable advisories.
$env:M3_API_PROXY_TARGET='http://127.0.0.1:8183'
$ports=@(8180,8181,5273,8183)
$env:M2_M3_FAULT_EVENTS_URL=''
$env:M2_TEST_REAL_M3=''
if ($WithM3) {
 $env:M3_SERVER_PORT='8183'
 $env:M3_DB_URL=$env:DB_URL
 $env:M3_DB_USER='campus_m3'
 $env:M3_PUBLIC_ORIGIN=$testBase
 $env:M3_M1_URL=$testM1
 $env:M3_CSRF_SECRET=[guid]::NewGuid().ToString('N')
 $env:M3_NOTIFY_M2_TOKEN=[guid]::NewGuid().ToString('N')
 $env:M3_SMTP_ENABLED='false'
 $env:M2_M3_FAULT_EVENTS_URL="$env:M3_API_PROXY_TARGET/api/v1/m3/internal/fault-report-events"
 $env:M2_FAULTS_POLLMS='1000'
 $env:M2_TEST_REAL_M3='true'
}
foreach($port in $ports) {
 $probe=[System.Net.Sockets.TcpClient]::new()
 try { if($probe.ConnectAsync('127.0.0.1',$port).Wait(300) -and $probe.Connected) { throw "Test port $port is already occupied" } }
 catch [System.AggregateException] {} finally { $probe.Dispose() }
}
try {
 $processes+=Start-Process -FilePath "$env:JAVA_HOME/bin/java.exe" -ArgumentList @('-jar',('"'+$ProjectRoot+'/backend/m2-approval/target/m2-approval-0.1.0.jar"'),'--spring.profiles.active=dev','--server.port=8180') -WindowStyle Hidden -PassThru -RedirectStandardOutput "$LocalDir/notification-test-backend.log" -RedirectStandardError "$LocalDir/notification-test-backend-error.log"
 $processes+=Start-Process -FilePath "$env:JAVA_HOME/bin/java.exe" -ArgumentList @('-jar',('"'+$ProjectRoot+'/backend/m1-reservation/target/m1-reservation-0.1.0.jar"'),'--server.port=8181') -WindowStyle Hidden -PassThru -RedirectStandardOutput "$LocalDir/notification-test-m1.log" -RedirectStandardError "$LocalDir/notification-test-m1-error.log"
 $processes+=Start-Process -FilePath $Node -ArgumentList @(('"'+$ProjectRoot+'/frontend/node_modules/vite/bin/vite.js"'),'--host','127.0.0.1','--port','5273','--strictPort') -WorkingDirectory "$ProjectRoot/frontend" -WindowStyle Hidden -PassThru -RedirectStandardOutput "$LocalDir/notification-test-frontend.log" -RedirectStandardError "$LocalDir/notification-test-frontend-error.log"
 Wait-Http "$testBackend/api/v1/system/health"
 if ($WithM3) {
  $processes+=Start-Process -FilePath "$env:JAVA_HOME/bin/java.exe" -ArgumentList @('-jar',('"'+$ProjectRoot+'/backend/m3-maintenance/target/m3-maintenance-0.1.0.jar"'),'--server.port=8183') -WindowStyle Hidden -PassThru -RedirectStandardOutput "$LocalDir/notification-test-m3.log" -RedirectStandardError "$LocalDir/notification-test-m3-error.log"
  Wait-Http "$env:M3_API_PROXY_TARGET/api/v1/m3/health"
 }
 Wait-TcpPort '127.0.0.1' 8181
 Wait-Http $testBase
 $csrf=Invoke-RestMethod "$testBase/api/v1/auth/csrf" -SessionVariable testSession
 $null=Invoke-WebRequest "$testBase/api/v1/auth/login" -Method Post -WebSession $testSession -Headers @{'X-CSRF-TOKEN'=$csrf.token} -Body @{username='member';password=$env:APP_DEMO_PASSWORD}
 $null=Invoke-RestMethod "$testBase/api/v1/m1/me" -WebSession $testSession
 $csrf=Invoke-RestMethod "$testBase/api/v1/m1/csrf" -WebSession $testSession
 $headers=@{'X-M1-CSRF'=$csrf.token;'Origin'=$testBase}
 $rooms=Invoke-RestMethod "$testBase/api/v1/m1/admin/rooms" -WebSession $testSession
 if (!($rooms | Where-Object roomCode -eq $testRoom)) {
  $body=@{roomCode=$testRoom;name='通知与资源接口合成测试教室';active=$true;allowedDepartmentCode=$null;openingWindows=@(1..7 | ForEach-Object { @{dayOfWeek=$_;opensAt='07:00';closesAt='22:00'} })} | ConvertTo-Json -Depth 5
  $null=Invoke-RestMethod "$testBase/api/v1/m1/admin/rooms" -Method Post -WebSession $testSession -Headers $headers -ContentType 'application/json' -Body $body
 }
 $body=@{roomCode=($testRoom+'-closed');name='未配置教室政策合成测试';active=$true;allowedDepartmentCode=$null;openingWindows=@(1..7 | ForEach-Object { @{dayOfWeek=$_;opensAt='07:00';closesAt='22:00'} })} | ConvertTo-Json -Depth 5
 $null=Invoke-RestMethod "$testBase/api/v1/m1/admin/rooms" -Method Post -WebSession $testSession -Headers $headers -ContentType 'application/json' -Body $body
 $seats=Invoke-RestMethod "$testBase/api/v1/m1/admin/seats?roomCode=$testRoom" -WebSession $testSession
 if (!($seats | Where-Object seatCode -eq $testSeat)) {
  $body=@{roomCode=$testRoom;seatCode=$testSeat;outletType='NONE';active=$true} | ConvertTo-Json
  $null=Invoke-RestMethod "$testBase/api/v1/m1/admin/seats" -Method Post -WebSession $testSession -Headers $headers -ContentType 'application/json' -Body $body
 }
 $env:PGPASSWORD=$env:DB_MIGRATION_PASSWORD
 @'
INSERT INTO m2_user_permission(user_id,permission_code,assigned_by)
SELECT u.id,p.code,'isolated-notification-test' FROM iam_user u CROSS JOIN
(VALUES ('m2:classroom:read'),('m2:application:create'),('m2:application:self:read')) p(code)
WHERE u.username='member' ON CONFLICT DO NOTHING;
INSERT INTO m2_room_policy(room_code,enabled,max_attendees,verification_source,verified_by,verified_at)
VALUES (:'room',true,30,'Synthetic isolated notification test','automated-test',now()) ON CONFLICT DO NOTHING;
'@ | & "$PgBin/psql.exe" -X -h 127.0.0.1 -p $DatabasePort -U campus_migrator -d $testDatabase -v ON_ERROR_STOP=1 -v "room=$testRoom"
 if ($LASTEXITCODE -ne 0) { throw 'M2 isolated fixture failed' }
 Remove-Item Env:PGPASSWORD
 & "$PSScriptRoot/seed-approval-demo.ps1" -Development -Database campus_notification_test -RoomCode $testRoom -DatabasePort $DatabasePort
 Import-ProjectEnv
 $reviewers=Get-Content -Raw "$LocalDir/approval-demo-accounts.json" | ConvertFrom-Json
 $env:APPROVAL_B_PASSWORD=$reviewers.m2_reviewer_b
 $env:APPROVAL_C_PASSWORD=$reviewers.m2_reviewer_c
 $env:E2E_BASE_URL=$testBase
 $env:NOTIFICATION_E2E_ROOM=$testRoom
 $env:NOTIFICATION_E2E_SEAT=$testSeat
 $env:PSQL="$PgBin/psql.exe"
 $env:NOTIFICATION_TEST_DB=$testDatabase
 $env:NOTIFICATION_TEST_PORT=$DatabasePort.ToString()
 if ($ApprovalOnly) {
  $env:APPROVAL_E2E_ROOM=$testRoom
  Invoke-Checked $Node @('frontend/node_modules/@playwright/test/cli.js','test','m2-approval.spec.ts','--config','frontend/playwright.config.ts')
 } elseif ($IncludeExistingFrontend) {
  $env:M2_E2E_ROOM=$testRoom
  Invoke-Checked $Node @('frontend/node_modules/@playwright/test/cli.js','test','--config','frontend/playwright.config.ts')
 } else {
  Invoke-Checked $Node @('frontend/node_modules/@playwright/test/cli.js','test','m2-notifications.spec.ts','--config','frontend/playwright.config.ts')
 }
} finally {
 foreach($testProcess in $processes) { if(!$testProcess.HasExited) { Stop-Process -Id $testProcess.Id -ErrorAction SilentlyContinue } }
}
