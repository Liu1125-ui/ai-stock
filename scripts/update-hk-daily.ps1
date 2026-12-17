$ErrorActionPreference = 'Stop'
$root = Split-Path $PSScriptRoot -Parent
$previousPath = $env:PYTHONPATH
$previousToken = $env:AISTOCK_MARKET_LIVE_PILOT_TOKEN
try {
    $env:PYTHONPATH = Join-Path $root 'runtime/futu-live-sdk'
    if (!$previousToken) {
        $env:AISTOCK_MARKET_LIVE_PILOT_TOKEN = docker exec aistock-sdd001-stock-market-service-1 printenv AISTOCK_MARKET_LIVE_PILOT_TOKEN
        if ($LASTEXITCODE -or !$env:AISTOCK_MARKET_LIVE_PILOT_TOKEN) {throw 'Missing local market token'}
    }
    py -3.12 "$PSScriptRoot/futu_hk_daily.py"
    $result = $LASTEXITCODE
} finally {
    $env:PYTHONPATH = $previousPath
    $env:AISTOCK_MARKET_LIVE_PILOT_TOKEN = $previousToken
}
exit $result
