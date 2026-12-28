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

    @Test void changingFutureBarsKeepsEarlierCurveSignalsAndTrades(){
        List<BacktestEngine.Bar> bars=dualBars();
        BacktestEngine.Config config=dual(1_000_000,ZERO,2,3);
        var baseline=BacktestEngine.run(config,bars);
        // 修改 2026-01-08 起的未来行情；该日之前已生成的信号、成交与净值必须完全不变。
        List<BacktestEngine.Bar> changed=new ArrayList<>(bars);
        changed.set(6,bar("2026-01-08",500,500));
        changed.set(7,bar("2026-01-09",600,700));
        var alternative=BacktestEngine.run(config,changed);
        String cut="2026-01-08";
        assertEquals(baseline.equityCurve().stream().filter(p->p.date().compareTo(cut)<0).toList(),
                alternative.equityCurve().stream().filter(p->p.date().compareTo(cut)<0).toList());
        assertEquals(baseline.signals().stream().filter(s->s.date().compareTo(cut)<0).toList(),
                alternative.signals().stream().filter(s->s.date().compareTo(cut)<0).toList());
        assertEquals(baseline.trades().stream().filter(t->t.executedDate().compareTo(cut)<0).toList(),
                alternative.trades().stream().filter(t->t.executedDate().compareTo(cut)<0).toList());
        // 修改日前确有金叉信号与次日开盘买入，避免空区间断言；修改日后的曲线与成交确实变化。
        assertTrue(baseline.signals().stream().anyMatch(s->s.date().equals("2026-01-05")&&s.action().equals("BUY")));
        assertTrue(baseline.trades().stream().anyMatch(t->t.executedDate().equals("2026-01-06")));
        assertNotEquals(baseline.equityCurve().stream().filter(p->p.date().equals(cut)).findFirst().orElseThrow(),
                alternative.equityCurve().stream().filter(p->p.date().equals(cut)).findFirst().orElseThrow());
    }

    @Test void endingOpenPositionIsValuedAtLastCloseAndUsesPeakEquityDrawdown(){
        List<BacktestEngine.Bar> bars=List.of(bar("2025-12-29",1000,1000),bar("2025-12-30",1000,1000),
                bar("2025-12-31",1000,1000),bar("2026-01-05",1100,1100),bar("2026-01-06",1200,1300),
                bar("2026-01-07",1100,1100));
        BacktestEngine.Config config=new BacktestEngine.Config("DUAL_MA",LocalDate.parse("2026-01-05"),
                LocalDate.parse("2026-01-07"),1_000_000,ZERO,new StrategyParameters(2,3));
        var output=BacktestEngine.run(config,bars);
        // 01-05 金叉、01-06 开盘 12.00 买入 800 股；期末未平仓按最后收盘 11.00 估值。
        assertEquals(1,output.trades().size());
        Trade buy=output.trades().get(0);
        assertEquals("2026-01-06",buy.executedDate());
        assertEquals(1200,buy.priceFen());
        assertEquals(800,buy.quantity());
        assertEquals(960_000,buy.amountFen());
        assertEquals(40_000,buy.cashAfterFen());
        assertNull(buy.realizedPnlFen());
        BacktestMetrics m=output.metrics();
        assertEquals(40_000,m.finalCashFen());
        assertEquals(800,m.finalPositionQty());
        assertEquals(880_000,m.finalPositionValueFen());
        assertEquals(920_000,m.finalEquityFen());
        assertEquals("-8.0000",m.totalReturnPercent());
        assertEquals("0.920000",m.finalNav());
        assertEquals("14.8148",m.maxDrawdownPercent());
        assertEquals(1,m.tradeCount());
        assertEquals(0,m.closedTradeCount());
        assertEquals(0,m.winCount());
        assertEquals(0,m.lossCount());
        assertEquals(0,m.flatCount());
        assertNull(m.winRatePercent());
        assertEquals("1.080000",output.equityCurve().get(1).nav());
        assertEquals("0.0000",output.equityCurve().get(1).drawdownPercent());
        assertEquals("0.920000",output.equityCurve().get(2).nav());
        assertEquals("14.8148",output.equityCurve().get(2).drawdownPercent());
        assertEquals(new Recalculation(1,true),output.recalculation());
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

    @Test void macdRsiBollAndRiskControlsPassRecalculation(){
        List<BacktestEngine.Bar> wave=new ArrayList<>();
        LocalDate start=LocalDate.of(2026,1,5);
        for(int i=0;i<90;i++){
            long price=1000L+Math.round(Math.sin(i/4.0)*220.0)+i*2L;
            wave.add(new BacktestEngine.Bar(start.plusDays(i),price,price,price+20,price-20));
        }
        LocalDate end=start.plusDays(89);
        StrategyParameters macdParams=new StrategyParameters(null,null,12,26,9,null,null,null,null,null,null,null,null,500_000);
        var macd=BacktestEngine.run(new BacktestEngine.Config("MACD_CROSS",start,end,10_000_000,ZERO,macdParams,"SH600030",true),wave);
        assertTrue(macd.recalculation().passed());
        assertNotNull(macd.metrics().feeDragPercent());
        assertTrue(macd.warnings().stream().anyMatch(w->w.contains("CURRENT_NAME_ESTIMATE")));

        StrategyParameters rsiParams=new StrategyParameters(null,null,null,null,null,14,35,65,null,null,null,null,null,null);
        var rsi=BacktestEngine.run(new BacktestEngine.Config("RSI_REVERSION",start,end,10_000_000,ZERO,rsiParams,"SH600030",false),wave);
        assertTrue(rsi.recalculation().passed());

        StrategyParameters bollParams=new StrategyParameters(null,null,null,null,null,null,null,null,20,2,null,null,null,null);
        var boll=BacktestEngine.run(new BacktestEngine.Config("BOLL_BREAK",start,end,10_000_000,ZERO,bollParams,"SH600030",false),wave);
        assertTrue(boll.recalculation().passed());
    }

    @Test void stopLossRespectsTPlusOneAndLimitDownDefersSell(){
        LocalDate d1=LocalDate.of(2026,1,5),d2=LocalDate.of(2026,1,6),d3=LocalDate.of(2026,1,7);
        List<BacktestEngine.Bar> bars=List.of(
                new BacktestEngine.Bar(d1,1000L,900L,1000L,900L),
                // One-word limit-down on d2 (prevClose 900 -> limitDown 810) defers sell!
                new BacktestEngine.Bar(d2,810L,810L,810L,810L),
                // Opens normally on d3 so deferred sell executes here.
                new BacktestEngine.Bar(d3,820L,830L,840L,810L));
        StrategyParameters sl=new StrategyParameters(null,null,null,null,null,null,null,null,null,null,80_000,null,null,null);
        var out=BacktestEngine.run(new BacktestEngine.Config("BUY_HOLD",d1,d3,1_000_000,ZERO,sl,"SH600030",true),bars);
        assertTrue(out.recalculation().passed());
        assertEquals(2,out.trades().size());
        assertEquals("BUY",out.trades().get(0).side());
        assertEquals(d1.toString(),out.trades().get(0).executedDate());
        assertEquals("SELL",out.trades().get(1).side());
        assertEquals(d3.toString(),out.trades().get(1).executedDate());
        assertTrue(out.signals().stream().anyMatch(s->s.reason().contains("一字跌停")));
    }
}
