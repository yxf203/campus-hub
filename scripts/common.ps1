$ErrorActionPreference = 'Stop'
$ProjectRoot = Split-Path $PSScriptRoot -Parent
Set-Location $ProjectRoot
$LocalDir = Join-Path $ProjectRoot '.local'
New-Item -ItemType Directory -Force $LocalDir | Out-Null
New-Item -ItemType Directory -Force (Join-Path $LocalDir 'tmp') | Out-Null
if ($env:JAVA_TOOL_OPTIONS -notmatch 'jdk.net.unixdomain.tmpdir') {
    $env:JAVA_TOOL_OPTIONS = ($env:JAVA_TOOL_OPTIONS + ' "-Djdk.net.unixdomain.tmpdir=' + $LocalDir + '/tmp"').Trim()
}
$env:JAVA_HOME = Join-Path $ProjectRoot '.tools/jdk-21.0.12.1+1'
$env:Path = "$ProjectRoot\.tools\node-v24.19.0-win-x64;$env:JAVA_HOME\bin;$env:Path"
$Node = Join-Path $ProjectRoot '.tools/node-v24.19.0-win-x64/node.exe'
$Npm = Join-Path $ProjectRoot '.tools/node-v24.19.0-win-x64/npm.cmd'
$Maven = Join-Path $ProjectRoot '.tools/apache-maven-3.9.11/bin/mvn.cmd'
$PgBin = Join-Path $ProjectRoot '.tools/pgsql/bin'
function Invoke-Checked {
    param([string]$File, [string[]]$Arguments)
    & $File @Arguments
    if ($LASTEXITCODE -ne 0) { throw "Command failed: $File (exit $LASTEXITCODE)" }
}
function Invoke-Maven {
    param([string[]]$Arguments)
    Invoke-Checked $Maven (@("-Dmaven.repo.local=$LocalDir/m2",'-B','-ntp','-f',"$ProjectRoot/backend/pom.xml") + $Arguments)
}
function Import-ProjectEnv {
    $file = Join-Path $ProjectRoot '.env'
    if (!(Test-Path $file)) { throw 'Missing .env. Run scripts/setup.ps1 first.' }
    foreach ($line in Get-Content $file) {
        if ($line -match '^([A-Z][A-Z0-9_]*)=(.*)$') {
            [Environment]::SetEnvironmentVariable($matches[1], $matches[2], 'Process')
        }
    }
}
function Wait-Http {
    param([string]$Url)
    for ($attempt=0; $attempt -lt 90; $attempt++) {
        try { $response = Invoke-WebRequest $Url -TimeoutSec 2; if ($response.StatusCode -eq 200) { return } } catch {}
        Start-Sleep -Milliseconds 500
    }
    throw "Service did not become ready: $Url. See .local/*.log"
}
function Wait-TcpPort {
    param([string]$HostName, [int]$Port)
    for ($attempt=0; $attempt -lt 90; $attempt++) {
        $client = [System.Net.Sockets.TcpClient]::new()
        try {
            $connect = $client.BeginConnect($HostName, $Port, $null, $null)
            if ($connect.AsyncWaitHandle.WaitOne(500) -and $client.Connected) {
                $client.EndConnect($connect)
                return
            }
        } catch {} finally { $client.Dispose() }
        Start-Sleep -Milliseconds 500
    }
    throw "Service did not listen on ${HostName}:${Port}. See .local/m1-backend*.log"
}
