#requires -Version 7.0
$ErrorActionPreference = 'Stop'
$projectRoot = (Resolve-Path (Join-Path $PSScriptRoot '..')).Path
$envFile = Join-Path $projectRoot '.env'
if (Test-Path -LiteralPath $envFile) { Write-Output '.env already exists; existing credentials preserved.'; exit 0 }
$keys = @('MYSQL_ROOT_PASSWORD','SERVICE_TOKEN','USER_DB_PASSWORD','MARKET_DB_PASSWORD','PREDICTION_DB_PASSWORD','SCHEDULER_DB_PASSWORD','NOTIFICATION_DB_PASSWORD')
$lines = foreach($key in $keys) {
    $bytes = New-Object byte[] 24
    [Security.Cryptography.RandomNumberGenerator]::Fill($bytes)
    $value = [Convert]::ToHexString($bytes)
    "$key=$value"
}
[IO.File]::WriteAllLines($envFile, $lines)
Write-Output 'Created ignored .env with random local credentials.'
