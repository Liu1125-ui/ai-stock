package com.aistock.user.backtest;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** F 批 25–28 策略配置、回测结果与对比接口记录；金额均为整数分，费率均为整数 ppm（百万分之一）。 */
public final class BacktestRecords {
    private BacktestRecords(){}

    public static final String RULE_VERSION="next-open-lot100-t1-v1";
    public static final String COMPARE_RULE_VERSION="backtest-compare-v1";

    public record StrategyFees(int commissionPpm,int minCommissionFen,int stampPpm,int transferPpm,int slippagePpm){}
    public record StrategyParameters(Integer shortWindow,Integer longWindow){}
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
    public record Recalculation(int checkedTrades,boolean passed){}
    public record BacktestMetrics(long initialCapitalFen,long finalEquityFen,long finalCashFen,long finalPositionQty,
                                  long finalPositionValueFen,String totalReturnPercent,String finalNav,
                                  String maxDrawdownPercent,long totalFeesFen,long tradeCount,long closedTradeCount,
                                  long winCount,long lossCount,long flatCount,String winRatePercent){}
    public record BacktestResult(UUID runId,BacktestStrategy strategy,BacktestMetrics metrics,List<Trade> trades,
                                 List<EquityPoint> equityCurve,List<Signal> signals,Recalculation recalculation,
                                 List<String> warnings,String dataVersionId,String dataHash,String executionRuleVersion,
                                 Instant createdAt){}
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
