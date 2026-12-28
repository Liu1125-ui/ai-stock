package com.aistock.user.portfolio;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

/** 真实组合每日估值（21）与分析（22/23/24）接口记录。 */
public final class PortfolioAnalyticsRecords {
    private PortfolioAnalyticsRecords(){}

    public record ValuationPosition(String instrumentId,long quantity,Long priceFen,Long marketValueFen) {}
    public record MissingQuote(String instrumentId,String reason) {}
    public record Valuation(String valuationDate,String state,long cashFen,Long marketValueFen,Long equityFen,
                            List<ValuationPosition> positions,List<MissingQuote> missing,Instant computedAt) {}
    public record ValuationList(List<Valuation> points) {}
    public record ValuationResult(Valuation valuation,boolean reused) {}

    public record CurvePoint(String date,long cashFen,long marketValueFen,long equityFen,Double twrIndex,Double returnPercent) {}
    public record Curve(String state,String reason,List<CurvePoint> points,String startDate,String endDate,
                        Double twrPercent,Double maxDrawdownPercent,Long netExternalFlowFen,
                        List<String> staleDates,List<String> incompleteDates) {}

    public record CorrelationPair(String a,String b,Double value) {}
    public record Correlation(String state,String reason,Double average,List<CorrelationPair> pairs) {}
    public record Concentration(String state,String reason,String topInstrumentId,Double topWeightPercent,
                                Double thresholdPercent,Boolean concentrationTriggered) {}
    public record IndustryGroup(String industry,int count,long marketValueFen,double weightPercent) {}
    public record IndustryRisk(String state,String reason,String standard,String snapshotDate,
                               List<IndustryGroup> groups,int unclassifiedCount,long unclassifiedValueFen,
                               Double coveragePercent) {}
    public record Risk(String asOfDate,String volatilityState,String volatilityReason,Double volatilityPercent,
                       int windowDays,Correlation correlation,Concentration concentration,IndustryRisk industryRisk,
                       Double maxDrawdownPercent,List<String> notes,List<String> missing) {}

    public record Attribution(String state,String reason,String fromDate,String toDate,Long equityStartFen,Long equityEndFen,
                              Long netCashFlowFen,Long netGainFen,Long priceImpactFen,Long tradeImpactFen,Long dividendImpactFen,
                              Long feeImpactFen,Long correctionImpactFen,Long externalFlowFen,Long actualChangeFen,
                              Long differenceFen,Boolean reconciled) {}

    public record BenchmarkPoint(String date,Double portfolioIndex,String indexClose) {}
    public record Benchmark(String state,String reason,String indexId,String indexName,String indexType,String fromDate,String toDate,
                            Integer commonDates,Double portfolioReturnPercent,Double benchmarkReturnPercent,Double excessPercent,
                            List<BenchmarkPoint> points) {}

    public record Analysis(boolean active,Curve curve,Risk risk,Attribution attribution,Benchmark benchmark) {}
}
