. "$PSScriptRoot/common.ps1"
foreach ($service in @('frontend','backend')) {
    $pidFile = Join-Path $LocalDir "$service.pid"
    if (Test-Path $pidFile) {
        $servicePid = [int](Get-Content $pidFile)
        $process = Get-CimInstance Win32_Process -Filter "ProcessId=$servicePid"
        $expected = if ($service -eq 'frontend') { "$ProjectRoot/frontend/node_modules/vite/bin/vite.js" } else { "$ProjectRoot/backend/m2-approval/target/m2-approval-0.1.0.jar" }
        if ($process -and $process.CommandLine.Contains($expected)) { Stop-Process -Id $servicePid }
        elseif ($process) { throw "PID belongs to a different process; refusing to stop $servicePid" }
        Remove-Item -LiteralPath $pidFile
    }
}
$pgData = Join-Path $LocalDir 'postgres-data'
& "$PgBin/pg_ctl.exe" status -D $pgData 2>$null | Out-Null
if ($LASTEXITCODE -eq 0) { Invoke-Checked "$PgBin/pg_ctl.exe" @('stop','-D',$pgData,'-m','fast','-w') }
Write-Output 'Local services stopped. Data is preserved.'
