package com.aistock.user.backtest;

import static com.aistock.user.backtest.BacktestRecords.*;

import com.aistock.common.BusinessException;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;

/**
 * 纯函数历史回测引擎（25–27）：只用截至当前交易日的数据推进，收盘信号在下一正常交易日开盘成交。
 * 金额以整数分、费率以整数 ppm 计算，不使用浮点；不连接模拟账户或预测服务。
 */
public final class BacktestEngine {
    private static final BigDecimal ONE_MILLION=BigDecimal.valueOf(1_000_000L);
    private static final long LOT=100L;

    private BacktestEngine(){}

    public record Config(String kind,LocalDate startDate,LocalDate endDate,long initialCapitalFen,
                         StrategyFees fees,StrategyParameters parameters){}
    public record Bar(LocalDate date,long openFen,long closeFen){}
    public record Output(BacktestMetrics metrics,List<Trade> trades,List<EquityPoint> equityCurve,
                         List<Signal> signals,Recalculation recalculation,List<String> warnings){}

    private record FeeParts(long commissionFen,long stampFen,long transferFen,long totalFen){}
    private record Pending(LocalDate signalDate,String action,String reason){}
    private record Outcome(Trade trade,String skipReason,Long realizedPnlFen){}

    private static final class State {
        long cash;
        long position;
        long costBasis;
        long totalFees;
        LocalDate lastBuyDate;
        State(long cash){this.cash=cash;}
    }

    public static Output run(Config config,List<Bar> supplied){
        if(config==null||config.startDate()==null||config.endDate()==null||config.endDate().isBefore(config.startDate()))
            throw dataInsufficient("回测区间无效");
        if(config.initialCapitalFen()<=0)throw calculationError("初始资金须为正数");
        if(!"BUY_HOLD".equals(config.kind())&&!"DUAL_MA".equals(config.kind()))throw calculationError("不支持的策略类型");
        List<Bar> bars=new ArrayList<>(supplied==null?List.of():supplied);
        bars.sort(Comparator.comparing(Bar::date));
        for(int i=0;i<bars.size();i++){
            Bar bar=bars.get(i);
            if(bar==null||bar.date()==null||bar.openFen()<=0||bar.closeFen()<=0)throw dataInsufficient("行情存在无效价格或日期");
            if(i>0&&bars.get(i-1).date().equals(bar.date()))throw dataInsufficient("行情日期存在重复");
        }
        List<Bar> rangeBars=new ArrayList<>();
        for(Bar bar:bars)if(!bar.date().isBefore(config.startDate())&&!bar.date().isAfter(config.endDate()))rangeBars.add(bar);
        if(rangeBars.isEmpty())throw dataInsufficient("所选区间内没有可用交易日行情，无法回测");
        boolean dual="DUAL_MA".equals(config.kind());
        int shortWindow=0,longWindow=0;
        if(dual){
            if(config.parameters()==null||config.parameters().shortWindow()==null||config.parameters().longWindow()==null)
                throw calculationError("双均线策略缺少窗口参数");
            shortWindow=config.parameters().shortWindow();longWindow=config.parameters().longWindow();
            if(shortWindow<2||longWindow<3||longWindow>250||shortWindow>=longWindow)throw calculationError("双均线窗口参数无效");
            if(bars.size()<longWindow)throw dataInsufficient("历史行情不足长期均线窗口（需 "+longWindow+" 个正常交易日，实际 "+bars.size()+" 个）");
        }
        Map<LocalDate,Integer> indexByDate=new HashMap<>();
        for(int i=0;i<bars.size();i++)indexByDate.put(bars.get(i).date(),i);
        List<String> warnings=new ArrayList<>();
        int firstRangeIndex=indexByDate.get(rangeBars.get(0).date());
        if(dual&&firstRangeIndex<longWindow-1)
            warnings.add("区间开始前历史日线不足长期均线窗口，均线信号将在积累满 "+longWindow+" 个正常交易日后开始。");

        State state=new State(config.initialCapitalFen());
        List<Trade> trades=new ArrayList<>();
        List<Signal> signals=new ArrayList<>();
        List<EquityPoint> curve=new ArrayList<>();
        Pending pending=null;
        int target=0;
        long peak=config.initialCapitalFen();
        BigDecimal maxDrawdown=BigDecimal.ZERO.setScale(4,RoundingMode.HALF_UP);
        BigDecimal initial=BigDecimal.valueOf(config.initialCapitalFen());

        for(int r=0;r<rangeBars.size();r++){
            Bar bar=rangeBars.get(r);
            if(!dual&&r==0){
                Outcome outcome=execute(config,state,bar,"BUY","买入持有：首个交易日开盘建仓");
                if(outcome.trade()!=null){
                    trades.add(outcome.trade());
                    signals.add(new Signal(bar.date().toString(),"BUY","买入持有：首个交易日开盘建仓",bar.date().toString(),"EXECUTED"));
                }else{
                    signals.add(new Signal(bar.date().toString(),"BUY","买入持有：首个交易日开盘建仓（"+outcome.skipReason()+"）",bar.date().toString(),"SKIPPED"));
                }
            }else if(pending!=null){
                Outcome outcome=execute(config,state,bar,pending.action(),pending.reason());
                if(outcome.trade()!=null){
                    trades.add(outcome.trade());
                    signals.add(new Signal(pending.signalDate().toString(),pending.action(),pending.reason(),bar.date().toString(),"EXECUTED"));
                }else{
                    signals.add(new Signal(pending.signalDate().toString(),pending.action(),pending.reason()+"（"+outcome.skipReason()+"）",bar.date().toString(),"SKIPPED"));
                }
                pending=null;
            }
            long equity=add(mul(state.position,bar.closeFen()),state.cash);
            String nav=BigDecimal.valueOf(equity).divide(initial,6,RoundingMode.HALF_UP).toPlainString();
            if(equity>peak)peak=equity;
            BigDecimal drawdown=BigDecimal.valueOf(peak-equity).multiply(BigDecimal.valueOf(100))
                    .divide(BigDecimal.valueOf(peak),4,RoundingMode.HALF_UP);
            if(drawdown.compareTo(maxDrawdown)>0)maxDrawdown=drawdown;
            curve.add(new EquityPoint(bar.date().toString(),state.cash,state.position,bar.closeFen(),equity,nav,drawdown.toPlainString()));

            if(dual){
                int index=indexByDate.get(bar.date());
                if(index>=longWindow-1){
                    BigInteger sumFast=BigInteger.ZERO,sumSlow=BigInteger.ZERO;
                    for(int k=index-shortWindow+1;k<=index;k++)sumFast=sumFast.add(BigInteger.valueOf(bars.get(k).closeFen()));
                    for(int k=index-longWindow+1;k<=index;k++)sumSlow=sumSlow.add(BigInteger.valueOf(bars.get(k).closeFen()));
                    int cmp=sumFast.multiply(BigInteger.valueOf(longWindow)).compareTo(sumSlow.multiply(BigInteger.valueOf(shortWindow)));
                    if(cmp!=0){
                        int desired=cmp>0?1:0;
                        if(desired!=target){
                            target=desired;
                            String action=desired==1?"BUY":"SELL";
                            String reason=desired==1?"双均线金叉：短期均线上穿长期均线":"双均线死叉：短期均线下穿长期均线";
                            if(r+1<rangeBars.size()){
                                pending=new Pending(bar.date(),action,reason);
                            }else{
                                signals.add(new Signal(bar.date().toString(),action,reason+"；区间结束，无下一交易日执行",null,"SKIPPED"));
                            }
                        }
                    }
                }
            }
        }

        Bar last=rangeBars.get(rangeBars.size()-1);
        long finalEquity=add(state.cash,mul(state.position,last.closeFen()));
        long finalPositionValue=mul(state.position,last.closeFen());
        long closed=0,wins=0,losses=0,flat=0;
        for(Trade trade:trades){
            if(!"SELL".equals(trade.side()))continue;
            closed++;
            long pnl=trade.realizedPnlFen()==null?0:trade.realizedPnlFen();
            if(pnl>0)wins++;else if(pnl<0)losses++;else flat++;
        }
        String winRate=closed==0?null:BigDecimal.valueOf(wins*100L).divide(BigDecimal.valueOf(closed),4,RoundingMode.HALF_UP).toPlainString();
        String totalReturn=BigDecimal.valueOf(finalEquity-config.initialCapitalFen()).multiply(BigDecimal.valueOf(100))
                .divide(initial,4,RoundingMode.HALF_UP).toPlainString();
        String finalNav=BigDecimal.valueOf(finalEquity).divide(initial,6,RoundingMode.HALF_UP).toPlainString();
        if(!dual&&trades.isEmpty())warnings.add("初始资金不足以按 100 股整手买入，未产生交易。");
        if(dual&&trades.isEmpty()&&signals.isEmpty())warnings.add("区间内未产生均线交叉信号。");

        Recalculation recalculation=recalculate(config,trades);
        if(!recalculation.passed())throw calculationError("回测逐笔复算不一致");
        BacktestMetrics metrics=new BacktestMetrics(config.initialCapitalFen(),finalEquity,state.cash,state.position,
                finalPositionValue,totalReturn,finalNav,maxDrawdown.toPlainString(),state.totalFees,trades.size(),closed,
                wins,losses,flat,winRate);
        return new Output(metrics,List.copyOf(trades),List.copyOf(curve),List.copyOf(signals),recalculation,List.copyOf(warnings));
    }

    private static Outcome execute(Config config,State state,Bar bar,String action,String reason){
        try{
            if("BUY".equals(action)){
                if(state.position>0)return new Outcome(null,"已有持仓",null);
                long price=slipped(bar.openFen(),config.fees().slippagePpm(),1);
                long perLot=mul(price,LOT);
                long quantity=state.cash/perLot*LOT;
                FeeParts fee=null;
                while(quantity>0){
                    long amount=mul(quantity,price);
                    fee=fees(config.fees(),amount,false);
                    if(add(amount,fee.totalFen())<=state.cash)break;
                    quantity-=LOT;
                }
                if(quantity<=0)return new Outcome(null,"可用资金不足 100 股",null);
                long amount=mul(quantity,price);
                fee=fees(config.fees(),amount,false);
                long total=add(amount,fee.totalFen());
                state.cash=sub(state.cash,total);
                state.position=add(state.position,quantity);
                state.costBasis=add(state.costBasis,total);
                state.lastBuyDate=bar.date();
                state.totalFees=add(state.totalFees,fee.totalFen());
                return new Outcome(new Trade(bar.date().toString(),"BUY",quantity,price,amount,fee.commissionFen(),fee.stampFen(),
                        fee.transferFen(),fee.totalFen(),state.cash,state.position,null,reason),null,null);
            }
            if(!"SELL".equals(action))throw calculationError("不支持的交易方向");
            if(state.position<=0)return new Outcome(null,"无可卖持仓",null);
            if(state.lastBuyDate!=null&&!bar.date().isAfter(state.lastBuyDate))return new Outcome(null,"T+1 限制",null);
            long quantity=state.position;
            long price=slipped(bar.openFen(),config.fees().slippagePpm(),-1);
            long amount=mul(quantity,price);
            FeeParts fee=fees(config.fees(),amount,true);
            long net=sub(amount,fee.totalFen());
            long realized=sub(net,state.costBasis);
            state.cash=add(state.cash,net);
            state.position=0;
            state.costBasis=0;
            state.lastBuyDate=null;
            state.totalFees=add(state.totalFees,fee.totalFen());
            return new Outcome(new Trade(bar.date().toString(),"SELL",quantity,price,amount,fee.commissionFen(),fee.stampFen(),
                    fee.transferFen(),fee.totalFen(),state.cash,state.position,realized,reason),null,realized);
        }catch(ArithmeticException error){
            throw calculationError("成交金额或费用超出计算范围");
        }
    }

    /** 逐笔复算：从初始资金与空仓按成交流水独立重放，核对金额、费用、现金与持仓。 */
    public static Recalculation recalculate(Config config,List<Trade> trades){
        long cash=config.initialCapitalFen(),position=0;
        int checked=0;
        try{
            for(Trade trade:trades){
                if(trade==null||trade.quantity()<=0||trade.priceFen()<=0||trade.amountFen()<=0)return new Recalculation(checked,false);
                boolean sell="SELL".equals(trade.side());
                if(!sell&&!"BUY".equals(trade.side()))return new Recalculation(checked,false);
                long amount=mul(trade.quantity(),trade.priceFen());
                if(amount!=trade.amountFen())return new Recalculation(checked,false);
                FeeParts fee=fees(config.fees(),amount,sell);
                if(fee.commissionFen()!=trade.commissionFen()||fee.stampFen()!=trade.stampFen()
                        ||fee.transferFen()!=trade.transferFen()||fee.totalFen()!=trade.feeFen())
                    return new Recalculation(checked,false);
                if(sell){
                    if(position!=trade.quantity())return new Recalculation(checked,false);
                    cash=add(cash,sub(amount,fee.totalFen()));
                    position=0;
                }else{
                    if(position!=0||trade.quantity()%LOT!=0)return new Recalculation(checked,false);
                    cash=sub(cash,add(amount,fee.totalFen()));
                    position=add(position,trade.quantity());
                }
                if(cash!=trade.cashAfterFen()||position!=trade.positionAfter())return new Recalculation(checked,false);
                if(cash<0)return new Recalculation(checked,false);
                checked++;
            }
        }catch(ArithmeticException error){
            return new Recalculation(checked,false);
        }
        return new Recalculation(checked,true);
    }

    private static FeeParts fees(StrategyFees fees,long amountFen,boolean sell){
        long commission=Math.max(roundPpm(amountFen,fees.commissionPpm()),fees.minCommissionFen());
        long stamp=sell?roundPpm(amountFen,fees.stampPpm()):0;
        long transfer=roundPpm(amountFen,fees.transferPpm());
        return new FeeParts(commission,stamp,transfer,add(add(commission,stamp),transfer));
    }

    private static long roundPpm(long amountFen,int ppm){
        if(ppm==0)return 0;
        return BigDecimal.valueOf(amountFen).multiply(BigDecimal.valueOf(ppm))
                .divide(ONE_MILLION,0,RoundingMode.HALF_UP).longValueExact();
    }

    private static long slipped(long openFen,int slippagePpm,int direction){
        long factor=1_000_000L+(long)direction*slippagePpm;
        long value=BigDecimal.valueOf(openFen).multiply(BigDecimal.valueOf(factor))
                .divide(ONE_MILLION,0,RoundingMode.HALF_UP).longValueExact();
        if(value<=0)throw calculationError("滑点调整后成交价无效");
        return value;
    }

    private static long add(long a,long b){return Math.addExact(a,b);}
    private static long sub(long a,long b){return Math.subtractExact(a,b);}
    private static long mul(long a,long b){return Math.multiplyExact(a,b);}

    private static BusinessException dataInsufficient(String message){
        return new BusinessException("BACKTEST_DATA_INSUFFICIENT",message,HttpStatus.UNPROCESSABLE_ENTITY);
    }
    private static BusinessException calculationError(String message){
        return new BusinessException("BACKTEST_CALCULATION_ERROR",message,HttpStatus.UNPROCESSABLE_ENTITY);
    }
}
