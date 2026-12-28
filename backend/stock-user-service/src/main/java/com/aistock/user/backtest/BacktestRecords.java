package com.aistock.user.backtest;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** F 批 25–28 + P2-6 策略配置、回测结果与对比接口记录；金额均为整数分，费率均为整数 ppm（百万分之一）。 */
public final class BacktestRecords {
    private BacktestRecords(){}

    public static final String RULE_VERSION="next-open-lot100-t1-v1";
    public static final String RULE_VERSION_EXT="next-open-lot100-t1-ext-v2";
    public static final String COMPARE_RULE_VERSION="backtest-compare-v1";

    public record StrategyFees(int commissionPpm,int minCommissionFen,int stampPpm,int transferPpm,int slippagePpm){}
    public record StrategyParameters(
            Integer shortWindow,
            Integer longWindow,
            @JsonInclude(JsonInclude.Include.NON_NULL) Integer fastWindow,
            @JsonInclude(JsonInclude.Include.NON_NULL) Integer slowWindow,
            @JsonInclude(JsonInclude.Include.NON_NULL) Integer signalWindow,
            @JsonInclude(JsonInclude.Include.NON_NULL) Integer rsiPeriod,
            @JsonInclude(JsonInclude.Include.NON_NULL) Integer oversold,
            @JsonInclude(JsonInclude.Include.NON_NULL) Integer overbought,
            @JsonInclude(JsonInclude.Include.NON_NULL) Integer bollPeriod,
            @JsonInclude(JsonInclude.Include.NON_NULL) Integer bollK,
            @JsonInclude(JsonInclude.Include.NON_NULL) Integer stopLossPpm,
            @JsonInclude(JsonInclude.Include.NON_NULL) Integer takeProfitPpm,
            @JsonInclude(JsonInclude.Include.NON_NULL) Integer trailingStopPpm,
            @JsonInclude(JsonInclude.Include.NON_NULL) Integer positionRatioPpm,
            @JsonInclude(JsonInclude.Include.NON_NULL) String sourceStrategyId){
        public StrategyParameters(Integer shortWindow,Integer longWindow){
            this(shortWindow,longWindow,null,null,null,null,null,null,null,null,null,null,null,null,null);
        }
        public StrategyParameters(
                Integer shortWindow,Integer longWindow,Integer fastWindow,Integer slowWindow,Integer signalWindow,
                Integer rsiPeriod,Integer oversold,Integer overbought,Integer bollPeriod,Integer bollK,
                Integer stopLossPpm,Integer takeProfitPpm,Integer trailingStopPpm,Integer positionRatioPpm){
            this(shortWindow,longWindow,fastWindow,slowWindow,signalWindow,rsiPeriod,oversold,overbought,
                    bollPeriod,bollK,stopLossPpm,takeProfitPpm,trailingStopPpm,positionRatioPpm,null);
        }
        public boolean hasRiskControls(){
            return stopLossPpm!=null||takeProfitPpm!=null||trailingStopPpm!=null
                    ||(positionRatioPpm!=null&&positionRatioPpm!=1_000_000);
        }
        public boolean hasExtended(){
            return fastWindow!=null||slowWindow!=null||signalWindow!=null
                    ||rsiPeriod!=null||oversold!=null||overbought!=null
                    ||bollPeriod!=null||bollK!=null||sourceStrategyId!=null||hasRiskControls();
        }
    }
    public record StrategyInput(UUID strategyId,String name,String kind,String instrumentId,String startDate,String endDate,
                                long initialCapitalFen,StrategyFees fees,StrategyParameters parameters){}
    public record BacktestStrategy(UUID strategyId,String name,String kind,String instrumentId,String startDate,String endDate,
                                   long initialCapitalFen,StrategyFees fees,StrategyParameters parameters,Instant createdAt){}
    public record StrategyList(List<BacktestStrategy> items){}

    public record RunInput(UUID runId,UUID strategyId){}

    public record Trade(String executedDate,String side,long quantity,long priceFen,long amountFen,long commissionFen,
                        long stampFen,long transferFen,long feeFen,long cashAfterFen,long positionAfter,
                        Long realizedPnlFen,String reason){}
    public record Signal(String date,String action,String reason,String executedDate,String status){}
    public record EquityPoint(String date,long cashFen,long positionQty,long closeFen,long equityFen,String nav,String drawdownPercent){}
    public record BenchmarkPoint(String date,String close,String nav){}
    public record Recalculation(int checkedTrades,boolean passed){}
    public record BacktestMetrics(long initialCapitalFen,long finalEquityFen,long finalCashFen,long finalPositionQty,
                                  long finalPositionValueFen,String totalReturnPercent,String finalNav,
                                  String maxDrawdownPercent,long totalFeesFen,long tradeCount,long closedTradeCount,
                                  long winCount,long lossCount,long flatCount,String winRatePercent,
                                  @JsonInclude(JsonInclude.Include.NON_NULL) String annualizedReturnPercent,
                                  @JsonInclude(JsonInclude.Include.NON_NULL) String sharpeRatio,
                                  @JsonInclude(JsonInclude.Include.NON_NULL) String profitLossRatio,
                                  @JsonInclude(JsonInclude.Include.NON_NULL) Integer maxDrawdownDurationDays,
                                  @JsonInclude(JsonInclude.Include.NON_NULL) String feeDragPercent){
        public BacktestMetrics(long initialCapitalFen,long finalEquityFen,long finalCashFen,long finalPositionQty,
                               long finalPositionValueFen,String totalReturnPercent,String finalNav,
                               String maxDrawdownPercent,long totalFeesFen,long tradeCount,long closedTradeCount,
                               long winCount,long lossCount,long flatCount,String winRatePercent){
            this(initialCapitalFen,finalEquityFen,finalCashFen,finalPositionQty,finalPositionValueFen,totalReturnPercent,
                    finalNav,maxDrawdownPercent,totalFeesFen,tradeCount,closedTradeCount,winCount,lossCount,flatCount,
                    winRatePercent,null,null,null,null,null);
        }
    }
    public record BacktestCoverage(String instrumentId,String listingStatus,String market,String securityType,
                                   String ipoDate,String outDate,boolean inDelistedCatalog,String catalogListDate,
                                   String catalogDelistDate,String dataVersionId,String versionCoverageStart,
                                   String versionCoverageEnd,boolean versionCoversRequestedStart,
                                   boolean versionCoversRequestedEnd,int normalBarCount,int suspendedBarCount,
                                   String firstBarDate,String lastBarDate,String industryName,String industryCode,
                                   String industryStandard,String industrySnapshotDate,boolean historicalIndustryAvailable,
                                   int marketStockCount,int ipoDateCoveredCount,int delistedCatalogCount,
                                   int industryCurrentMemberCount,int industryHistoryRowCount,
                                   int industryHistorySymbolCount,List<String> disclosures){}
    public record BacktestResult(UUID runId,BacktestStrategy strategy,BacktestMetrics metrics,List<Trade> trades,
                                 List<EquityPoint> equityCurve,List<Signal> signals,Recalculation recalculation,
                                 List<String> warnings,String dataVersionId,String dataHash,String executionRuleVersion,
                                 BacktestCoverage coverage,Instant createdAt,
                                 @JsonInclude(JsonInclude.Include.NON_NULL) List<BenchmarkPoint> benchmarkCurve,
                                 @JsonInclude(JsonInclude.Include.NON_NULL) String benchmarkReturnPercent,
                                 @JsonInclude(JsonInclude.Include.NON_NULL) String excessReturnPercent,
                                 @JsonInclude(JsonInclude.Include.NON_NULL) String benchmarkIndexId){
        public BacktestResult(UUID runId,BacktestStrategy strategy,BacktestMetrics metrics,List<Trade> trades,
                              List<EquityPoint> equityCurve,List<Signal> signals,Recalculation recalculation,
                              List<String> warnings,String dataVersionId,String dataHash,String executionRuleVersion,
                              BacktestCoverage coverage,Instant createdAt){
            this(runId,strategy,metrics,trades,equityCurve,signals,recalculation,warnings,dataVersionId,dataHash,
                    executionRuleVersion,coverage,createdAt,null,null,null,null);
        }
    }
    public record BacktestSummary(UUID runId,UUID strategyId,String name,String kind,String instrumentId,
                                  String startDate,String endDate,long initialCapitalFen,long finalEquityFen,
                                  String totalReturnPercent,String maxDrawdownPercent,long totalFeesFen,long tradeCount,
                                  String winRatePercent,Instant createdAt){}
    public record BacktestList(List<BacktestSummary> items){}

    public record CompareInput(List<UUID> runIds){}
    public record CompareDifference(String field,String label,Map<String,String> values){}
    public record CompareRow(Integer rank,UUID runId,String name,String kind,String instrumentId,String startDate,
                             String endDate,long initialCapitalFen,long finalEquityFen,String totalReturnPercent,
                             String maxDrawdownPercent,long totalFeesFen,long tradeCount,String winRatePercent){}
    public record Comparison(boolean comparable,List<CompareDifference> differences,List<CompareRow> rows,
                             List<UUID> ranking,String notice,String ruleVersion){}
}
