#requires -Version 7.0
param(
    [Parameter(Mandatory)]
    [ValidatePattern('^\d{4}-\d{2}-\d{2}$')]
    [string]$TargetDate,
    [ValidatePattern('^(SH|SZ)[0-9]{6}$')]
    [ValidateCount(1,20)]
    [string[]]$InstrumentIds = @('SH600016','SH600030','SZ000002','SZ002216'),
    [switch]$IncludeTushare
)

$ErrorActionPreference = 'Stop'
$day = [DateOnly]::ParseExact($TargetDate, 'yyyy-MM-dd', [Globalization.CultureInfo]::InvariantCulture)
$localNow = [TimeZoneInfo]::ConvertTimeBySystemTimeZoneId([DateTimeOffset]::UtcNow, 'China Standard Time')
$cutoff = [DateOnly]::FromDateTime($localNow.DateTime).AddDays([int]($localNow.Hour -lt 20) * -1)
$ids = ($InstrumentIds | Sort-Object -Unique | ForEach-Object { "'$_'" }) -join ','
if ($day -gt $cutoff) {
    Write-Output "Target $TargetDate is ahead of the current scheduling cutoff ($($cutoff.ToString('yyyy-MM-dd')))."
}

$tushareCanary = ''
if ($IncludeTushare) {
    $configuredScope = docker exec aistock-sdd001-stock-market-service-1 printenv MARKET_TUSHARE_READ_CANARY
    if ($LASTEXITCODE -ne 0) { throw 'Unable to read the live Tushare canary scope.' }
    if (-not [string]::IsNullOrWhiteSpace($configuredScope)) {
        $scopedIds = $configuredScope.Split(',') | ForEach-Object { $_.Trim() } | Sort-Object -Unique
        if ($scopedIds | Where-Object { $_ -cnotmatch '^(SH|SZ)[0-9]{6}$' }) {
            throw 'The live Tushare canary scope contains an invalid instrument identifier.'
        }
        $scopeRows = ($scopedIds | ForEach-Object { "SELECT '$_' AS instrument_id" }) -join ' UNION ALL '
        $tushareCanary = @"
SELECT scope.instrument_id, i.display_name, h.revision AS head_revision,
       head_version.coverage_end AS head_date, receipt.head_revision AS published_revision,
       receipt.version_id AS published_version, prior.version_id AS previous_version,
       CASE
           WHEN receipt.state='AVAILABLE' AND new_bar.trade_date IS NOT NULL
               AND new_day.is_open=TRUE AND EXISTS(
                   SELECT 1 FROM stock_market.market_daily_bar old_bar WHERE old_bar.version_id=prior.version_id
               ) THEN 'AUTO_PUBLISHED_PREVIOUS_READABLE'
           WHEN receipt.state='AVAILABLE' THEN 'PUBLICATION_EVIDENCE_INCOMPLETE'
           WHEN receipt.state IS NOT NULL THEN receipt.state
           WHEN existing_bar.trade_date IS NOT NULL THEN 'ALREADY_COVERED_NO_AUTO_RECEIPT'
           WHEN s.state IS NULL THEN 'NO_STAGED_BATCH'
           WHEN s.state<>'STAGED' THEN s.state
           WHEN COALESCE(JSON_CONTAINS_PATH(s.candidate_json,'one',CONCAT('$.rows.',scope.instrument_id)),0)=0
               THEN 'MISSING_SOURCE_ROW'
           ELSE 'STAGED_AWAITING_PUBLICATION'
       END AS canary_acceptance_state
FROM ($scopeRows) scope
LEFT JOIN stock_market.instrument i ON i.instrument_id=scope.instrument_id
LEFT JOIN stock_market.tushare_close_stage s ON s.trade_date='$TargetDate'
LEFT JOIN stock_market.instrument_data_head h ON h.instrument_id=scope.instrument_id
     AND h.provider='tushare' AND h.price_basis='RAW'
LEFT JOIN stock_market.market_data_version head_version ON head_version.version_id=h.version_id
     AND head_version.status='AVAILABLE'
LEFT JOIN stock_market.market_daily_bar existing_bar ON existing_bar.version_id=head_version.version_id
     AND existing_bar.trade_date='$TargetDate'
LEFT JOIN stock_market.market_ingestion_operation receipt
     ON receipt.operation_id=CONCAT('tushare-close-','$TargetDate','-',scope.instrument_id)
     AND receipt.instrument_id=scope.instrument_id AND receipt.provider='tushare'
LEFT JOIN stock_market.market_data_version published ON published.version_id=receipt.version_id
     AND published.status='AVAILABLE' AND published.provider='tushare'
     AND published.instrument_id=scope.instrument_id AND published.coverage_end='$TargetDate'
LEFT JOIN stock_market.market_calendar_day new_day ON new_day.version_id=published.version_id
     AND new_day.calendar_date='$TargetDate'
LEFT JOIN stock_market.market_daily_bar new_bar ON new_bar.version_id=published.version_id
     AND new_bar.trade_date='$TargetDate'
LEFT JOIN stock_market.market_data_version prior ON prior.version_id=SUBSTRING_INDEX(published.source_version_id,'-base-',-1)
     AND prior.instrument_id=scope.instrument_id AND prior.provider='tushare'
     AND prior.status='AVAILABLE' AND prior.coverage_end<'$TargetDate'
ORDER BY scope.instrument_id;
"@
    }
}
$tushare = if ($IncludeTushare) {
@"
SELECT '$TargetDate' AS tushare_date, COALESCE(s.state,'NO_TASK') AS state,
       s.attempts,s.error_code,s.row_count,
       JSON_LENGTH(s.candidate_json,'$.rows') AS stored_rows,
       CASE WHEN s.state='RETRY_WAIT' THEN s.next_at END AS retry_at_utc,
       s.updated_at AS last_update_utc
FROM (SELECT CAST('$TargetDate' AS DATE) AS target) t
LEFT JOIN stock_market.tushare_close_stage s ON s.trade_date=t.target;
$tushareCanary
"@
} else { '' }

$query = @"
START TRANSACTION READ ONLY;

SELECT SUBSTRING(i.instrument_id,1,2) market, COUNT(*) directory_total,
       SUM(v.version_id IS NOT NULL AND EXISTS(
           SELECT 1 FROM stock_market.market_daily_bar b WHERE b.version_id=v.version_id
       )) published
FROM stock_market.instrument i
LEFT JOIN stock_market.instrument_data_head h ON h.instrument_id=i.instrument_id
     AND h.provider='baostock' AND h.price_basis='RAW'
LEFT JOIN stock_market.market_data_version v ON v.version_id=h.version_id AND v.status='AVAILABLE'
WHERE i.demo_only=FALSE AND i.instrument_id REGEXP '^(SH|SZ)[0-9]{6}$'
GROUP BY SUBSTRING(i.instrument_id,1,2);

SELECT COALESCE(t.state,'NO_TASK') state, COALESCE(t.error_code,'-') reason, COUNT(*) tasks
FROM stock_scheduler.scheduled_task t
WHERE t.task_type='MARKET_REFRESH' AND t.target_date='$TargetDate'
  AND t.idempotency_key=CONCAT('daily-',t.instrument_id,'-',t.target_date)
GROUP BY t.state,t.error_code ORDER BY t.state,t.error_code;

SELECT i.instrument_id, i.display_name, COALESCE(t.state,'NO_TASK') task_state, t.attempt_count,
       t.error_code, CASE WHEN t.state='RETRY_WAIT' THEN t.next_at END AS retry_at_utc,
       latest.coverage_end latest_bar, latest.calendar_end latest_calendar,
       previous.coverage_end previous_bar,
       CASE
           WHEN t.state IS NULL THEN 'WAITING_FOR_REGISTRATION'
           WHEN t.state <> 'SUCCEEDED' THEN t.state
           WHEN published.version_id IS NULL OR c.is_open IS NULL THEN 'EVIDENCE_MISSING'
           WHEN c.is_open AND b.trade_date IS NULL THEN 'EXPECTED_BAR_MISSING'
           WHEN c.is_open THEN 'PUBLISHED_TRADE_DAY'
           ELSE 'CONFIRMED_MARKET_CLOSED'
       END acceptance_state,
       CASE WHEN previous.version_id IS NOT NULL THEN EXISTS(
           SELECT 1 FROM stock_market.market_daily_bar old WHERE old.version_id=previous.version_id
       ) END previous_bars_present
FROM stock_market.instrument i
LEFT JOIN stock_scheduler.scheduled_task t ON t.idempotency_key=CONCAT('daily-',i.instrument_id,'-','$TargetDate')
LEFT JOIN stock_market.instrument_data_head h ON h.instrument_id=i.instrument_id
     AND h.provider='baostock' AND h.price_basis='RAW'
LEFT JOIN stock_market.market_data_version latest ON latest.version_id=h.version_id AND latest.status='AVAILABLE'
LEFT JOIN stock_market.market_data_version published ON published.version_id=t.version_id
     AND published.instrument_id=i.instrument_id AND published.status='AVAILABLE'
LEFT JOIN stock_market.market_calendar_day c ON c.version_id=published.version_id AND c.calendar_date='$TargetDate'
LEFT JOIN stock_market.market_daily_bar b ON b.version_id=published.version_id AND b.trade_date='$TargetDate'
LEFT JOIN stock_market.market_data_version previous ON previous.version_id=(
    SELECT old.version_id FROM stock_market.market_data_version old
    WHERE old.instrument_id=i.instrument_id AND old.provider='baostock'
      AND old.price_basis='RAW' AND old.status='AVAILABLE'
      AND old.published_at<t.created_at AND old.coverage_end<'$TargetDate'
    ORDER BY old.published_at DESC, old.version_id DESC LIMIT 1
)
WHERE i.demo_only=FALSE AND i.instrument_id IN ($ids)
ORDER BY i.instrument_id;

$tushare
COMMIT;
"@

$query | docker exec -i aistock-sdd001-mysql-1 sh -c 'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" exec mysql -uroot --batch --default-character-set=utf8mb4'
if ($LASTEXITCODE -ne 0) { throw 'Unable to read local daily-market acceptance evidence.' }
