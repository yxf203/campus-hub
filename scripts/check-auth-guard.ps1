. "$PSScriptRoot/common.ps1"
Import-ProjectEnv
$env:TEST_DB_URL = 'jdbc:postgresql://127.0.0.1:55432/campus_test'
$sourceFile = Join-Path $ProjectRoot 'backend/m2-approval/src/main/java/edu/campus/identity/SecurityConfig.java'
$original = [IO.File]::ReadAllBytes($sourceFile)
$log = Join-Path $LocalDir 'auth-guard-check.log'
try {
    $source = [Text.Encoding]::UTF8.GetString($original)
    $needle = 'provider.setPasswordEncoder(encoder);'
    if (!$source.Contains($needle)) { throw 'Authentication implementation changed; review this check before running.' }
    $changed = $source.Replace($needle, 'provider.setPasswordEncoder(new BCryptPasswordEncoder(12) { @Override public boolean matches(CharSequence raw, String hash) { return true; } });')
    [IO.File]::WriteAllText($sourceFile,$changed)
    & $Maven "-Dmaven.repo.local=$LocalDir/m2" -B -ntp -f "$ProjectRoot/backend/pom.xml" -pl m2-approval '-Dtest=AuthenticationIntegrationTest#wrongUnknownAndDisabledHaveIdenticalErrors' test *> $log
    $result = $LASTEXITCODE
    $output = Get-Content $log -Raw
    if ($result -eq 0 -or $output -notmatch 'expected: <401> but was: <200>') {
        throw 'Did not observe the expected assertion failure; inspect .local/auth-guard-check.log.'
    }
    Write-Output 'Verified: accepting an incorrect password is detected by the integration test.'
} finally {
    [IO.File]::WriteAllBytes($sourceFile,$original)
}
# Restore compiled classes and confirm the same test passes with real password verification.
Invoke-Maven @('-pl','m2-approval','-Dtest=AuthenticationIntegrationTest#wrongUnknownAndDisabledHaveIdenticalErrors','test')
Write-Output 'Original authentication restored and verified.'
