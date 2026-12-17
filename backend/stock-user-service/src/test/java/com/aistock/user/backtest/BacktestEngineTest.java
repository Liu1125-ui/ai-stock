package com.aistock.user.backtest;

import static com.aistock.user.backtest.BacktestRecords.*;
import static org.junit.jupiter.api.Assertions.*;

import com.aistock.common.BusinessException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** F 批回测引擎纯函数：整手、费用滑点、次日开盘、双均线、复算、回撤与无未来数据。 */
class BacktestEngineTest {
    private static final StrategyFees ZERO=new StrategyFees(0,0,0,0,0);
    private static final StrategyParameters NONE=new StrategyParameters(null,null);

    private static BacktestEngine.Bar bar(String date,long open,long close){
        return new BacktestEngine.Bar(LocalDate.parse(date),open,close);
    }
    private static BacktestEngine.Config buyHold(long capital,StrategyFees fees){
        return new BacktestEngine.Config("BUY_HOLD",LocalDate.parse("2026-01-05"),LocalDate.parse("2026-01-07"),capital,fees,NONE);
    }
    private static BacktestEngine.Config dual(long capital,StrategyFees fees,int shortWindow,int longWindow){
        return new BacktestEngine.Config("DUAL_MA",LocalDate.parse("2026-01-05"),LocalDate.parse("2026-01-09"),capital,fees,
                new StrategyParameters(shortWindow,longWindow));
    }
    private static void error(String code,Runnable action){
        BusinessException error=assertThrows(BusinessException.class,action::run);
        assertEquals(code,error.code());
        assertEquals(422,error.status().value());
    }
    private static List<BacktestEngine.Bar> buyHoldBars(){
        return List.of(bar("2026-01-05",10000,10200),bar("2026-01-06",10100,10500),bar("2026-01-07",10300,11000));
    }
    private static List<BacktestEngine.Bar> dualBars(){
        return List.of(bar("2025-12-29",1000,1000),bar("2025-12-30",1000,1000),bar("2025-12-31",1000,1000),
                bar("2026-01-05",1100,1100),bar("2026-01-06",1200,1200),bar("2026-01-07",1000,1000),
                bar("2026-01-08",1000,1000),bar("2026-01-09",1300,1300));
    }

    @Test void buyHoldOpensFirstDayLotsAndReportsCurve(){
        var output=BacktestEngine.run(buyHold(1_000_000,ZERO),buyHoldBars());
        BacktestMetrics m=output.metrics();
        assertEquals(1_000_000,m.initialCapitalFen());
        assertEquals(1_100_000,m.finalEquityFen());
        assertEquals(0,m.finalCashFen());
        assertEquals(100,m.finalPositionQty());
        assertEquals(1_100_000,m.finalPositionValueFen());
        assertEquals("10.0000",m.totalReturnPercent());
        assertEquals("1.100000",m.finalNav());
        assertEquals("0.0000",m.maxDrawdownPercent());
        assertEquals(0,m.totalFeesFen());
        assertEquals(1,m.tradeCount());
        assertEquals(0,m.closedTradeCount());
        assertNull(m.winRatePercent());
        assertEquals(new Recalculation(1,true),output.recalculation());
        assertTrue(output.warnings().isEmpty());
        assertEquals(1,output.signals().size());
        Signal signal=output.signals().get(0);
        assertEquals("BUY",signal.action());
        assertEquals("2026-01-05",signal.date());
        assertEquals("2026-01-05",signal.executedDate());
        assertEquals("EXECUTED",signal.status());
        Trade buy=output.trades().get(0);
        assertEquals("BUY",buy.side());
        assertEquals(100,buy.quantity());
        assertEquals(10000,buy.priceFen());
        assertEquals(1_000_000,buy.amountFen());
        assertEquals(0,buy.cashAfterFen());
        assertEquals(100,buy.positionAfter());
        assertNull(buy.realizedPnlFen());
        assertEquals(List.of("2026-01-05","2026-01-06","2026-01-07"),
                output.equityCurve().stream().map(EquityPoint::date).toList());
        assertEquals("1.020000",output.equityCurve().get(0).nav());
        assertEquals("1.050000",output.equityCurve().get(1).nav());
        assertEquals("1.100000",output.equityCurve().get(2).nav());
        assertEquals("0.0000",output.equityCurve().get(2).drawdownPercent());
    }

    @Test void buyHoldAppliesSlippageMinimumCommissionTransferAndPeakInitialCapital(){
        StrategyFees fees=new StrategyFees(100,500,1000,20,1000);
        var output=BacktestEngine.run(buyHold(2_000_000,fees),
                List.of(bar("2026-01-05",10000,10000),bar("2026-01-06",10000,10000),bar("2026-01-07",10000,10000)));
        Trade buy=output.trades().get(0);
        assertEquals(10010,buy.priceFen());
        assertEquals(100,buy.quantity());
        assertEquals(1_001_000,buy.amountFen());
        assertEquals(500,buy.commissionFen());
        assertEquals(0,buy.stampFen());
        assertEquals(20,buy.transferFen());
        assertEquals(520,buy.feeFen());
        assertEquals(998_480,buy.cashAfterFen());
        BacktestMetrics m=output.metrics();
        assertEquals(1_998_480,m.finalEquityFen());
        assertEquals("-0.0760",m.totalReturnPercent());
        assertEquals("0.999240",m.finalNav());
        assertEquals("0.0760",m.maxDrawdownPercent());
        assertEquals(520,m.totalFeesFen());
        assertEquals("0.0760",output.equityCurve().get(0).drawdownPercent());
        assertEquals(1,output.recalculation().checkedTrades());
        assertTrue(output.recalculation().passed());
    }

    @Test void insufficientCashSkipsBuyHoldWithoutNegativeCash(){
        var output=BacktestEngine.run(buyHold(100_000,ZERO),buyHoldBars());
        assertTrue(output.trades().isEmpty());
        assertEquals(1,output.signals().size());
        assertEquals("SKIPPED",output.signals().get(0).status());
        assertTrue(output.signals().get(0).reason().contains("100 股"));
        assertEquals(100_000,output.metrics().finalEquityFen());
        assertEquals("0.0000",output.metrics().totalReturnPercent());
        assertEquals(0,output.metrics().tradeCount());
        assertTrue(output.warnings().stream().anyMatch(warning->warning.contains("整手")));
        assertEquals(new Recalculation(0,true),output.recalculation());
    }

    @Test void dualMaExecutesGoldenCrossNextOpenAndDeathCrossWithFees(){
        StrategyFees fees=new StrategyFees(100,500,1000,20,0);
        var output=BacktestEngine.run(dual(1_000_000,fees,2,3),dualBars());
        assertEquals(2,output.trades().size());
        Trade buy=output.trades().get(0);
        assertEquals("2026-01-06",buy.executedDate());
        assertEquals("BUY",buy.side());
        assertEquals(800,buy.quantity());
        assertEquals(1200,buy.priceFen());
        assertEquals(960_000,buy.amountFen());
        assertEquals(500,buy.commissionFen());
        assertEquals(0,buy.stampFen());
        assertEquals(19,buy.transferFen());
        assertEquals(519,buy.feeFen());
        assertEquals(39_481,buy.cashAfterFen());
        assertEquals(800,buy.positionAfter());
        assertNull(buy.realizedPnlFen());
        Trade sell=output.trades().get(1);
        assertEquals("2026-01-09",sell.executedDate());
        assertEquals("SELL",sell.side());
        assertEquals(800,sell.quantity());
        assertEquals(1300,sell.priceFen());
        assertEquals(1_040_000,sell.amountFen());
        assertEquals(500,sell.commissionFen());
        assertEquals(1040,sell.stampFen());
        assertEquals(21,sell.transferFen());
        assertEquals(1561,sell.feeFen());
        assertEquals(1_077_920,sell.cashAfterFen());
        assertEquals(0,sell.positionAfter());
        assertEquals(77_920,sell.realizedPnlFen());
        BacktestMetrics m=output.metrics();
        assertEquals(1_077_920,m.finalEquityFen());
        assertEquals("7.7920",m.totalReturnPercent());
        assertEquals("1.077920",m.finalNav());
        assertEquals(2080,m.totalFeesFen());
        assertEquals(2,m.tradeCount());
        assertEquals(1,m.closedTradeCount());
        assertEquals(1,m.winCount());
        assertEquals(0,m.lossCount());
        assertEquals(0,m.flatCount());
        assertEquals("100.0000",m.winRatePercent());
        assertEquals("16.0519",m.maxDrawdownPercent());
        assertEquals("0.999481",output.equityCurve().get(1).nav());
        assertEquals("0.0519",output.equityCurve().get(1).drawdownPercent());
        assertEquals("0.839481",output.equityCurve().get(2).nav());
        assertEquals("16.0519",output.equityCurve().get(2).drawdownPercent());
        assertEquals("0.0000",output.equityCurve().get(4).drawdownPercent());
        assertEquals(3,output.signals().size());
        Signal golden=output.signals().get(0);
        assertEquals("2026-01-05",golden.date());
        assertEquals("2026-01-06",golden.executedDate());
        assertEquals("EXECUTED",golden.status());
        assertTrue(golden.reason().contains("金叉"));
        Signal death=output.signals().get(1);
        assertEquals("2026-01-08",death.date());
        assertEquals("2026-01-09",death.executedDate());
        assertEquals("EXECUTED",death.status());
        assertTrue(death.reason().contains("死叉"));
        Signal lastBarGolden=output.signals().get(2);
        assertEquals("2026-01-09",lastBarGolden.date());
        assertEquals("BUY",lastBarGolden.action());
        assertEquals("SKIPPED",lastBarGolden.status());
        assertNull(lastBarGolden.executedDate());
        assertTrue(lastBarGolden.reason().contains("区间结束"));
        assertTrue(output.warnings().isEmpty());
        assertEquals(new Recalculation(2,true),output.recalculation());
    }

    @Test void dualMaSlippageRoundsBuyUpAndSellDownWithoutFees(){
        var output=BacktestEngine.run(dual(1_000_000,new StrategyFees(0,0,0,0,1000),2,3),dualBars());
        Trade buy=output.trades().get(0),sell=output.trades().get(1);
        assertEquals(1201,buy.priceFen());
        assertEquals(800,buy.quantity());
        assertEquals(960_800,buy.amountFen());
        assertEquals(39_200,buy.cashAfterFen());
        assertEquals(1299,sell.priceFen());
        assertEquals(1_039_200,sell.amountFen());
        assertEquals(78_400,sell.realizedPnlFen());
        assertEquals(1_078_400,output.metrics().finalEquityFen());
        assertEquals("7.8400",output.metrics().totalReturnPercent());
    }

    @Test void equalAveragesKeepPositionAndDoNotUseFutureBars(){
        List<BacktestEngine.Bar> bars=dualBars();
        BacktestEngine.Config config=dual(1_000_000,ZERO,2,3);
        var baseline=BacktestEngine.run(config,bars);
        // 修改最后一根行情不改变此前交易日曲线与买卖价。
        List<BacktestEngine.Bar> changed=new ArrayList<>(bars);
        changed.set(changed.size()-1,bar("2026-01-09",9999,8888));
        var alternative=BacktestEngine.run(config,changed);
        assertEquals(baseline.equityCurve().subList(0,4),alternative.equityCurve().subList(0,4));
        assertEquals(baseline.trades().get(0),alternative.trades().get(0));
        assertEquals(baseline.signals().get(0),alternative.signals().get(0));
        // 第 5 个交易日（2026-01-07）短均线等于长均线时维持持仓，不产生额外信号；末日金叉因无下一交易日跳过。
        assertEquals(3,baseline.signals().size());
        assertEquals("SKIPPED",baseline.signals().get(2).status());
        assertEquals(1000,baseline.equityCurve().get(2).closeFen());
        assertEquals("0.840000",baseline.equityCurve().get(2).nav());
    }

    @Test void crossOnLastBarIsSkippedSignalForNextOpenRule(){
        List<BacktestEngine.Bar> bars=List.of(bar("2025-12-29",1000,1000),bar("2025-12-30",1000,1000),bar("2025-12-31",1000,1000),
                bar("2026-01-05",1000,1000),bar("2026-01-06",1200,1200));
        BacktestEngine.Config config=new BacktestEngine.Config("DUAL_MA",LocalDate.parse("2026-01-05"),LocalDate.parse("2026-01-06"),1_000_000,ZERO,new StrategyParameters(2,3));
        var output=BacktestEngine.run(config,bars);
        assertTrue(output.trades().isEmpty());
        assertEquals(1,output.signals().size());
        Signal skipped=output.signals().get(0);
        assertEquals("BUY",skipped.action());
        assertEquals("SKIPPED",skipped.status());
        assertNull(skipped.executedDate());
        assertTrue(skipped.reason().contains("区间结束"));
        assertEquals(1_000_000,output.metrics().finalEquityFen());
        assertNull(output.metrics().winRatePercent());
    }

    @Test void dualMaWarnsWhenHistoryBeforeRangeIsShort(){
        List<BacktestEngine.Bar> bars=List.of(bar("2026-01-05",1100,1100),bar("2026-01-06",1200,1200),
                bar("2026-01-07",1000,1000),bar("2026-01-08",1000,1000),bar("2026-01-09",1300,1300));
        BacktestEngine.Config config=new BacktestEngine.Config("DUAL_MA",LocalDate.parse("2026-01-05"),LocalDate.parse("2026-01-09"),1_000_000,ZERO,
                new StrategyParameters(2,3));
        var output=BacktestEngine.run(config,bars);
        assertTrue(output.warnings().stream().anyMatch(warning->warning.contains("不足长期均线窗口")));
        // 前两根（2026-01-05/06）不足 3 个样本无均线信号；2026-01-07 起才可能产生信号。
        assertEquals(1,output.signals().size());
        assertEquals("2026-01-09",output.signals().get(0).date());
        assertEquals("SKIPPED",output.signals().get(0).status());
        assertTrue(output.trades().isEmpty());
    }

    @Test void insufficientDataAndInvalidInputsAreRejected(){
        error("BACKTEST_DATA_INSUFFICIENT",()->BacktestEngine.run(buyHold(1_000_000,ZERO),List.of()));
        error("BACKTEST_DATA_INSUFFICIENT",()->BacktestEngine.run(buyHold(1_000_000,ZERO),
                List.of(bar("2026-01-01",100,100),bar("2026-01-02",100,100))));
        error("BACKTEST_DATA_INSUFFICIENT",()->BacktestEngine.run(buyHold(1_000_000,ZERO),
                List.of(bar("2026-01-05",100,100),bar("2026-01-05",100,100))));
        error("BACKTEST_DATA_INSUFFICIENT",()->BacktestEngine.run(buyHold(1_000_000,ZERO),
                List.of(bar("2026-01-05",0,100))));
        error("BACKTEST_DATA_INSUFFICIENT",()->BacktestEngine.run(dual(1_000_000,ZERO,2,9),dualBars()));
        error("BACKTEST_CALCULATION_ERROR",()->BacktestEngine.run(new BacktestEngine.Config("BAD",LocalDate.parse("2026-01-05"),
                LocalDate.parse("2026-01-07"),1_000_000,ZERO,NONE),buyHoldBars()));
        error("BACKTEST_CALCULATION_ERROR",()->BacktestEngine.run(new BacktestEngine.Config("DUAL_MA",LocalDate.parse("2026-01-05"),
                LocalDate.parse("2026-01-09"),1_000_000,ZERO,new StrategyParameters(5,5)),dualBars()));
        error("BACKTEST_CALCULATION_ERROR",()->BacktestEngine.run(new BacktestEngine.Config("DUAL_MA",LocalDate.parse("2026-01-05"),
                LocalDate.parse("2026-01-09"),1_000_000,ZERO,NONE),dualBars()));
        error("BACKTEST_CALCULATION_ERROR",()->BacktestEngine.run(new BacktestEngine.Config("BUY_HOLD",LocalDate.parse("2026-01-05"),
                LocalDate.parse("2026-01-07"),0,ZERO,NONE),buyHoldBars()));
        error("BACKTEST_DATA_INSUFFICIENT",()->BacktestEngine.run(new BacktestEngine.Config("BUY_HOLD",LocalDate.parse("2026-01-07"),
                LocalDate.parse("2026-01-05"),1_000_000,ZERO,NONE),buyHoldBars()));
    }

    @Test void recalculationDetectsTamperedTrades(){
        BacktestEngine.Config config=dual(1_000_000,new StrategyFees(100,500,1000,20,0),2,3);
        var output=BacktestEngine.run(config,dualBars());
        Trade valid=output.trades().get(0);
        List<Trade> tamperedFee=new ArrayList<>(output.trades());
        tamperedFee.set(0,new Trade(valid.executedDate(),valid.side(),valid.quantity(),valid.priceFen(),valid.amountFen(),
                valid.commissionFen()+1,valid.stampFen(),valid.transferFen(),valid.feeFen(),valid.cashAfterFen(),
                valid.positionAfter(),valid.realizedPnlFen(),valid.reason()));
        var feeCheck=BacktestEngine.recalculate(config,tamperedFee);
        assertFalse(feeCheck.passed());
        assertEquals(0,feeCheck.checkedTrades());
        List<Trade> oddLot=new ArrayList<>(output.trades());
        oddLot.set(0,new Trade(valid.executedDate(),valid.side(),150,valid.priceFen(),180_000,
                valid.commissionFen(),valid.stampFen(),valid.transferFen(),valid.feeFen(),valid.cashAfterFen(),
                valid.positionAfter(),valid.realizedPnlFen(),valid.reason()));
        assertFalse(BacktestEngine.recalculate(config,oddLot).passed());
        List<Trade> tamperedCash=new ArrayList<>(output.trades());
        tamperedCash.set(0,new Trade(valid.executedDate(),valid.side(),valid.quantity(),valid.priceFen(),valid.amountFen(),
                valid.commissionFen(),valid.stampFen(),valid.transferFen(),valid.feeFen(),valid.cashAfterFen()+1,
                valid.positionAfter(),valid.realizedPnlFen(),valid.reason()));
        assertFalse(BacktestEngine.recalculate(config,tamperedCash).passed());
        assertEquals(new Recalculation(1,true),BacktestEngine.recalculate(config,List.of(valid)));
        assertTrue(BacktestEngine.recalculate(config,List.of()).passed());
    }
}
