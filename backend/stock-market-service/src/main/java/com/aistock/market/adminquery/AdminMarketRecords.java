package com.aistock.market.adminquery;

import com.aistock.common.adminmarket.AdminMarketQuery.ListFilter;
import java.time.*;
import java.math.BigDecimal;
import java.util.List;

public final class AdminMarketRecords {
    public static final String DEFINITION="admin-market-readonly-v1";
    private AdminMarketRecords() {}
    public record HeadPage(Instant queriedAt,String definitionVersion,ListFilter query,List<HeadRow> items,boolean hasMore) {}
    public record HeadRow(String instrumentId,String ticker,String displayName,boolean nameVerified,String listingStatus,String provider,String priceBasis,boolean headPresent,String headState,String headVersionId,String headRevision,String versionStatus,String quality,LocalDate coverageStart,LocalDate coverageEnd,Instant checkedAt,Instant fetchedAt,Instant publishedAt,String lastErrorCode) {}
    public record VersionSummary(String versionId,String provider,String priceBasis,String status,String quality,LocalDate coverageStart,LocalDate coverageEnd,Instant fetchedAt,Instant publishedAt,boolean isCurrent) {}
    public record VersionPage(Instant queriedAt,String definitionVersion,String instrumentId,String provider,List<VersionSummary> items,String nextCursor,List<IngestionSummary> recentIngestions,List<RefreshSummary> recentRefreshes,boolean ingestionsTruncated,boolean refreshesTruncated) {}
    public record IngestionSummary(String operationId,String state,String versionId,String errorCode,Instant createdAt,Instant finishedAt) {}
    public record RefreshSummary(String operationId,String state,LocalDate targetDate,String versionId,String errorCode,Instant createdAt,Instant finishedAt) {}
    public record VersionMetadata(String versionId,String provider,String priceBasis,String status,String quality,LocalDate coverageStart,LocalDate coverageEnd,Instant fetchedAt,Instant publishedAt,boolean isCurrent,String contentHash,String sourcePayloadHash,String headRevision) {}
    public record Window(LocalDate from,LocalDate to,String timeZone) {}
    public record VersionDetail(Instant queriedAt,String definitionVersion,String instrumentId,VersionMetadata version,Window window,Diagnostics diagnostics) {}
    public record VersionBounds(LocalDate from,LocalDate to) {}
    public record DiagnosticBar(LocalDate date,BigDecimal open,BigDecimal high,BigDecimal low,BigDecimal close,BigDecimal volumeShares,BigDecimal amountYuan,int tradeStatus) {}
    public record CalendarDay(LocalDate date,boolean open) {}
    public record DateFinding(String count,List<LocalDate> sampleDates,boolean truncated) {}
    public record Diagnostics(String state,String calendarEvidence,LocalDate effectiveFrom,LocalDate effectiveTo,String outsideCoverageDays,String barDays,String tradedRowDays,String suspendedRowDays,String knownOpenDays,String unknownCalendarDays,DateFinding suspectedMissingOpenDays,DateFinding barsOnClosedDays,DateFinding invalidRowDays) {}
    /** 38 数据质量：某个缺失原因的计数与样本（samples 为缺失明细中的证券代码，每原因最多 10 个）。 */
    public record QualityReason(String code,int count,List<String> samples) {}
    /** 38 数据质量：单只缺失证券及原因。 */
    public record QualityMissing(String instrumentId,String reason) {}
    /** 失败任务跳转查询：不在本服务跨库查询调度库，只给出 /admin/tasks 的精确筛选 query 与链接。 */
    public record FailedTaskQuery(String type,String state,LocalDate createdFrom,LocalDate createdTo,String path,String query,String link) {}
    /**
     * 38 数据质量只读报告。coveragePercent 在 expectedCount=0 时为 null（不把空市场伪装成 100%）；
     * missing 按 instrument_id 升序且最多 detailLimit 条；covered+missing=expected 且 sum(reasons.count)=missing。
     */
    public record QualityReport(Instant queriedAt,String definitionVersion,String market,LocalDate date,int expectedCount,int coveredCount,int missingCount,BigDecimal coveragePercent,List<QualityReason> reasons,List<QualityMissing> missing,int detailLimit,boolean detailTruncated,FailedTaskQuery failedTasks,List<MarketDataQuality.TypeCoverage> bySecurityType, LocalDate lastOpenDate) {
        public QualityReport(Instant queriedAt,String definitionVersion,String market,LocalDate date,int expectedCount,int coveredCount,int missingCount,BigDecimal coveragePercent,List<QualityReason> reasons,List<QualityMissing> missing,int detailLimit,boolean detailTruncated,FailedTaskQuery failedTasks) {
            this(queriedAt,definitionVersion,market,date,expectedCount,coveredCount,missingCount,coveragePercent,reasons,missing,detailLimit,detailTruncated,failedTasks,List.of(),null);
        }
    }
}
