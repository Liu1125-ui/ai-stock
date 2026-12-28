package com.aistock.prediction.statistics;
import com.aistock.common.statistics.StatisticsMeta;
import com.aistock.common.statistics.StatisticsRecords.CountByKey;
import java.util.List;

/** Admin AI usage summary. Counters are decimal strings (same convention as other admin statistics). */
public final class AiUsageStatisticsRecords {
    private AiUsageStatisticsRecords() {}

    public record TokenUsageSummary(String knownEvents, String unknownEvents, String promptTokens,
                                    String completionTokens, String totalTokens, boolean partial) {}

    public record Concurrency(String limit, String busyRejects, String busyErrorCode, String scope, String basis) {}

    public record UnknownNotes(String tokenUsage, String unknownTokenUsageEvents, String cacheHitRate,
                               String externalRequests, String concurrency, String privacy, String empty) {}

    public record AiUsageSummary(StatisticsMeta meta, String events, String success, String failed, String cacheHits,
                                 String externalRequests, String cacheHitRate, String unknownTokenUsageEvents,
                                 TokenUsageSummary tokenUsage, List<CountByKey> kinds, List<CountByKey> errorCodes,
                                 Concurrency concurrency, UnknownNotes unknown) {
        public AiUsageSummary {
            kinds = List.copyOf(kinds);
            errorCodes = List.copyOf(errorCodes);
        }
    }
}
