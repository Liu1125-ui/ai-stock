#requires -Version 7.0
$ErrorActionPreference = 'Stop'
$projectRoot = (Resolve-Path (Join-Path $PSScriptRoot '..')).Path
$secretPath = Join-Path $projectRoot 'runtime/auth-test-db-secret.txt'
if (-not (Test-Path -LiteralPath $secretPath)) { throw 'Run start-auth-test-db.ps1 first' }
$previousUrl = $env:AUTH_TEST_DB_URL
$previousPassword = $env:AUTH_TEST_DB_PASSWORD
Push-Location (Join-Path $projectRoot 'backend')
try {
    $env:AUTH_TEST_DB_URL = 'jdbc:mysql://127.0.0.1:13316/stock_user_test?serverTimezone=UTC'
    $env:AUTH_TEST_DB_PASSWORD = [IO.File]::ReadAllText($secretPath).Trim()
    & mvn -B -Pauth-integration clean verify
    if ($LASTEXITCODE -ne 0) { throw 'Auth Task1 tests failed; read Maven failure details' }
} finally {
    $env:AUTH_TEST_DB_URL = $previousUrl
    $env:AUTH_TEST_DB_PASSWORD = $previousPassword
    Pop-Location
}
