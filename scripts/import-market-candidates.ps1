param([string]$CandidateDirectory="runtime/sdd003/candidates",[string]$MarketUrl="http://127.0.0.1:18082")
$ErrorActionPreference='Stop'
$root=Split-Path $PSScriptRoot -Parent
$dir=(Resolve-Path (Join-Path $root $CandidateDirectory)).Path
$secretLine=Get-Content (Join-Path $root '.env') -Encoding UTF8 | Where-Object {$_ -match '^SERVICE_TOKEN='} | Select-Object -First 1
if(-not $secretLine){throw 'Service credential missing in ignored .env'}
$credential=$secretLine.Substring('SERVICE_TOKEN='.Length).Trim('"')
if([string]::IsNullOrWhiteSpace($credential)){throw 'Service credential empty'}
foreach($code in @('SH600030','SH600276','SZ000002')){
 $file=Join-Path $dir "$code.json"
 $json=Get-Content -LiteralPath $file -Raw -Encoding UTF8
 if([System.Text.Encoding]::UTF8.GetByteCount($json) -gt 2097152){throw "Candidate too large: $code"}
 $candidate=$json | ConvertFrom-Json
 if($candidate.instrumentId -ne $code -or $candidate.priceBasis -ne 'RAW'){throw "Invalid candidate identity: $code"}
 $response=Invoke-RestMethod -Uri "$MarketUrl/internal/v1/market/versions" -Method Post -Headers @{'X-Service-Token'=$credential} -ContentType 'application/json' -Body ([System.Text.Encoding]::UTF8.GetBytes($json)) -TimeoutSec 30
 if($response.code -ne 'OK'){throw "Candidate rejected: $code"}
 Write-Output "$code version $($response.data.versionId) replayed=$($response.data.replayed)"
}
