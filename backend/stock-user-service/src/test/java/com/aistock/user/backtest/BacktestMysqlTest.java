package com.aistock.user.backtest;

import static com.aistock.user.backtest.BacktestRecords.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.aistock.common.ApiResponse;
import com.aistock.common.BusinessException;
import com.aistock.user.support.AuthDatabaseFixture;
import com.aistock.user.watchlist.RawDailyClient;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.PlatformTransactionManager;

/** F 批隔离 MySQL（13316/stock_user_test）：策略配置、历史回测、分析与多策略对比。 */
@Tag("mysql")
class BacktestMysqlTest {
    private static final StrategyFees ZERO=new StrategyFees(0,0,0,0,0);
    private final AuthDatabaseFixture f=new AuthDatabaseFixture();
    private final ObjectMapper json=new ObjectMapper().findAndRegisterModules();
    private final PlatformTransactionManager tx=new DataSourceTransactionManager(f.jdbc().getDataSource());
    private final RawDailyClient raw=mock(RawDailyClient.class);
    private final BacktestCoverageClient coverage=mock(BacktestCoverageClient.class);
    private final BacktestService backtests=new BacktestService(f.jdbc(),tx,json,f.clock(),raw,coverage,"test-token");

    @BeforeEach void stubMarketCalls(){
        Mockito.reset(raw,coverage);
        doReturn(ApiResponse.success(coverageFixture(),"trace"))
                .when(coverage).coverage(anyString(),anyString(),anyString(),anyString(),anyString());
    }
    private static BacktestCoverage coverageFixture(){return coverageFixture("v-test-1");}
    private static BacktestCoverage coverageFixture(String version){
        return new BacktestCoverage("SH600030","ACTIVE","SH","STOCK","2010-01-04",null,false,null,null,
                version,"2024-01-02","2026-12-16",true,true,3,1,"2025-12-29","2026-01-09",
                "货币金融服务","J66","证监会行业分类","2026-12-14",false,5226,5223,371,5223,12944,5946,
                List.of("偏差披露：本次为单标的路径回测，存在幸存者偏差。"));
    }

    private UUID user(){
        UUID id=UUID.randomUUID();
        f.jdbc().update("INSERT INTO user_account(user_id,email,email_normalized,email_verified_at,password_hash,role_code,status,nickname,credential_version,created_at) VALUES (?,?,?,now(3),'fixture','USER','ENABLED','fixture',1,now(3))",
                id.toString(),id+"@example.com",id+"@example.com");
        return id;
    }
    private static BusinessException error(Runnable action,String code,int status){
        BusinessException error=assertThrows(BusinessException.class,action::run);
        assertEquals(code,error.code());
        assertEquals(status,error.status().value());
        return error;
    }
    private static StrategyInput buyHold(UUID id,String name,String instrument,String start,String end,long capital,StrategyFees fees){
        return new StrategyInput(id,name,"BUY_HOLD",instrument,start,end,capital,fees,new StrategyParameters(null,null));
    }
    private static StrategyInput dual(UUID id,String name,String instrument,String start,String end,long capital,StrategyFees fees,int shortWindow,int longWindow){
        return new StrategyInput(id,name,"DUAL_MA",instrument,start,end,capital,fees,new StrategyParameters(shortWindow,longWindow));
    }
    private static StrategyInput defaultBuyHold(UUID id){
        return buyHold(id,"买入持有","SH600030","2026-01-05","2026-01-09",1_000_000,ZERO);
    }
    private static StrategyInput defaultDual(UUID id){
        return dual(id,"双均线","SH600030","2026-01-05","2026-01-09",1_000_000,ZERO,2,3);
    }
    private static RawDailyClient.Bar bar(String date,String open,String close,int tradeStatus){
        return new RawDailyClient.Bar(date,open,open,open,close,tradeStatus);
    }
    private static List<RawDailyClient.Bar> normalBars(){
        return List.of(bar("2025-12-29","10.00","10.00",1),bar("2025-12-30","10.00","10.00",1),bar("2025-12-31","10.00","10.00",1),
                bar("2026-01-05","11.00","11.00",1),bar("2026-01-06","12.00","12.00",1),bar("2026-01-07","10.00","10.00",1),
                bar("2026-01-08","10.00","10.00",1),bar("2026-01-09","13.00","13.00",1));
    }
    private void rawReturns(String state,List<RawDailyClient.Bar> bars){
        doReturn(ApiResponse.success(new RawDailyClient.RawDaily("SH600030",state,"v-test-1",bars),"trace"))
                .when(raw).rawDaily(anyString(),anyString(),anyString(),anyString());
    }

    @Test void strategyValidationRejectsInvalidValuesAndDoesNotWrite(){
        UUID owner=user();
        UUID id=UUID.randomUUID();
        List<StrategyInput> invalid=new ArrayList<>();
        invalid.add(buyHold(null,"A","SH600030","2026-01-05","2026-01-09",1_000_000,ZERO));
        invalid.add(buyHold(id,"   ","SH600030","2026-01-05","2026-01-09",1_000_000,ZERO));
        invalid.add(buyHold(id,"x".repeat(41),"SH600030","2026-01-05","2026-01-09",1_000_000,ZERO));
        invalid.add(new StrategyInput(id,"A","GRID","SH600030","2026-01-05","2026-01-09",1_000_000,ZERO,new StrategyParameters(null,null)));
        invalid.add(buyHold(id,"A","HK00700","2026-01-05","2026-01-09",1_000_000,ZERO));
        invalid.add(buyHold(id,"A","sh600030","2026-01-05","2026-01-09",1_000_000,ZERO));
        invalid.add(buyHold(id,"A","SH600030","2026/01/05","2026-01-09",1_000_000,ZERO));
        invalid.add(buyHold(id,"A","SH600030","2026-02-30","2026-03-01",1_000_000,ZERO));
        invalid.add(buyHold(id,"A","SH600030","2009-12-31","2010-01-05",1_000_000,ZERO));
        invalid.add(buyHold(id,"A","SH600030","2026-01-09","2026-01-05",1_000_000,ZERO));
        invalid.add(buyHold(id,"A","SH600030","2026-01-05","2026-10-01",1_000_000,ZERO));
        invalid.add(buyHold(id,"A","SH600030","2023-09-29","2026-09-30",1_000_000,ZERO));
        invalid.add(buyHold(id,"A","SH600030","2026-01-05","2026-01-09",99_999,ZERO));
        invalid.add(buyHold(id,"A","SH600030","2026-01-05","2026-01-09",10_000_000_001L,ZERO));
        invalid.add(buyHold(id,"A","SH600030","2026-01-05","2026-01-09",1_000_000,new StrategyFees(-1,0,0,0,0)));
        invalid.add(buyHold(id,"A","SH600030","2026-01-05","2026-01-09",1_000_000,new StrategyFees(10001,0,0,0,0)));
        invalid.add(buyHold(id,"A","SH600030","2026-01-05","2026-01-09",1_000_000,new StrategyFees(0,100001,0,0,0)));
        invalid.add(buyHold(id,"A","SH600030","2026-01-05","2026-01-09",1_000_000,new StrategyFees(0,0,10001,0,0)));
        invalid.add(buyHold(id,"A","SH600030","2026-01-05","2026-01-09",1_000_000,new StrategyFees(0,0,0,10001,0)));
        invalid.add(buyHold(id,"A","SH600030","2026-01-05","2026-01-09",1_000_000,new StrategyFees(0,0,0,0,10001)));
        invalid.add(buyHold(id,"A","SH600030","2026-01-05","2026-01-09",1_000_000,null));
        invalid.add(new StrategyInput(id,"A","BUY_HOLD","SH600030","2026-01-05","2026-01-09",1_000_000,ZERO,new StrategyParameters(2,5)));
        invalid.add(new StrategyInput(id,"A","BUY_HOLD","SH600030","2026-01-05","2026-01-09",1_000_000,ZERO,null));
        invalid.add(new StrategyInput(id,"A","DUAL_MA","SH600030","2026-01-05","2026-01-09",1_000_000,ZERO,null));
        invalid.add(dual(id,"A","SH600030","2026-01-05","2026-01-09",1_000_000,ZERO,1,3));
        invalid.add(dual(id,"A","SH600030","2026-01-05","2026-01-09",1_000_000,ZERO,2,251));
        invalid.add(dual(id,"A","SH600030","2026-01-05","2026-01-09",1_000_000,ZERO,5,5));
        for(StrategyInput input:invalid){
            error(()->backtests.createStrategy(owner,input),"BACKTEST_STRATEGY_INVALID",422);
        }
        assertEquals(0,f.jdbc().queryForObject("select count(*) from backtest_strategy where user_id=?",Integer.class,owner.toString()));
        // 缺失账号在事务内先校验登录。
        error(()->backtests.createStrategy(UUID.randomUUID(),defaultBuyHold(UUID.randomUUID())),"AUTH_REQUIRED",401);
    }

    @Test void strategyCreateIsIdempotentConflictsLimitedAndAccountScoped(){
        UUID owner=user(),other=user();
        StrategyInput input=buyHold(UUID.randomUUID(),"  我的策略  ","SH600030","2026-01-05","2026-01-09",1_000_000,
                new StrategyFees(100,500,1000,20,10));
        BacktestStrategy created=backtests.createStrategy(owner,input);
        assertEquals("我的策略",created.name());
        assertEquals("BUY_HOLD",created.kind());
        assertEquals("2026-01-05",created.startDate());
        assertEquals("2026-01-09",created.endDate());
        assertEquals(1_000_000,created.initialCapitalFen());
        assertEquals(new StrategyFees(100,500,1000,20,10),created.fees());
        assertEquals(new StrategyParameters(null,null),created.parameters());
        assertNotNull(created.createdAt());
        // 同编号同配置幂等返回原记录（不更新 createdAt）。
        f.clock().advance(Duration.ofSeconds(5));
        BacktestStrategy replay=backtests.createStrategy(owner,input);
        assertEquals(created,replay);
        assertEquals(1,f.jdbc().queryForObject("select count(*) from backtest_strategy where user_id=?",Integer.class,owner.toString()));
        // 同编号不同配置冲突。
        StrategyInput changed=buyHold(input.strategyId(),"另一个名称","SH600030","2026-01-05","2026-01-09",1_000_000,input.fees());
        error(()->backtests.createStrategy(owner,changed),"REQUEST_CONFLICT",409);
        // 账号隔离：其他账号同编号独立，列表互不相见。
        StrategyInput otherInput=dual(input.strategyId(),"双均线","SZ000002","2026-02-02","2026-02-06",2_000_000,ZERO,5,20);
        BacktestStrategy otherCreated=backtests.createStrategy(other,otherInput);
        assertEquals(input.strategyId(),otherCreated.strategyId());
        assertEquals(List.of(otherCreated),backtests.listStrategies(other).items());
        assertEquals(List.of(created),backtests.listStrategies(owner).items());
        // 上限 30。
        for(int i=0;i<29;i++){
            backtests.createStrategy(owner,buyHold(UUID.randomUUID(),"策略"+i,"SH600030","2026-01-05","2026-01-09",1_000_000,ZERO));
        }
        assertEquals(30,backtests.listStrategies(owner).items().size());
        error(()->backtests.createStrategy(owner,buyHold(UUID.randomUUID(),"超限","SH600030","2026-01-05","2026-01-09",1_000_000,ZERO)),
                "BACKTEST_STRATEGY_LIMIT",422);
        assertEquals(30,backtests.listStrategies(owner).items().size());
    }

    @Test void runPersistsIdempotentResultAndListsNewestFirstLimit100(){
        UUID owner=user();
        BacktestStrategy strategy=backtests.createStrategy(owner,defaultBuyHold(UUID.randomUUID()));
        rawReturns("AVAILABLE",normalBars());
        UUID runId=UUID.randomUUID();
        BacktestResult result=backtests.run(owner,runId,strategy.strategyId());
        assertEquals(runId,result.runId());
        assertEquals(strategy,result.strategy());
        assertEquals("next-open-lot100-t1-v1",result.executionRuleVersion());
        assertEquals("v-test-1",result.dataVersionId());
        assertEquals(64,result.dataHash().length());
        assertEquals(1_180_000,result.metrics().finalEquityFen());
        assertEquals("18.0000",result.metrics().totalReturnPercent());
        assertEquals(1,result.trades().size());
        assertEquals(900,result.trades().get(0).quantity());
        assertTrue(result.recalculation().passed());
        verify(raw).rawDaily(eq("SH600030"),eq("2024-05-15"),eq("2026-01-09"),eq("test-token"));
        // 同 runId 同策略幂等返回原结果。
        f.clock().advance(Duration.ofSeconds(2));
        BacktestResult replay=backtests.run(owner,runId,strategy.strategyId());
        assertEquals(result,replay);
        assertEquals(1,f.jdbc().queryForObject("select count(*) from backtest_run where user_id=?",Integer.class,owner.toString()));
        // 同 runId 不同策略冲突。
        BacktestStrategy second=backtests.createStrategy(owner,defaultDual(UUID.randomUUID()));
        error(()->backtests.run(owner,runId,second.strategyId()),"REQUEST_CONFLICT",409);
        // 双均线结果与详情。
        UUID dualRun=UUID.randomUUID();
        BacktestResult dual=backtests.run(owner,dualRun,second.strategyId());
        assertEquals(1_080_000,dual.metrics().finalEquityFen());
        assertEquals(2,dual.trades().size());
        assertEquals(dual,backtests.getRun(owner,dualRun));
        error(()->backtests.getRun(user(),dualRun),"BACKTEST_RUN_NOT_FOUND",404);
        error(()->backtests.getRun(owner,UUID.randomUUID()),"BACKTEST_RUN_NOT_FOUND",404);
        // 最近 100 条倒序。
        for(int i=0;i<100;i++){
            f.clock().advance(Duration.ofMillis(5));
            BacktestResult more=backtests.run(owner,UUID.randomUUID(),strategy.strategyId());
            assertEquals(1_180_000,more.metrics().finalEquityFen());
        }
        BacktestList list=backtests.listRuns(owner);
        assertEquals(100,list.items().size());
        assertEquals(102,f.jdbc().queryForObject("select count(*) from backtest_run where user_id=?",Integer.class,owner.toString()));
        List<BacktestSummary> items=list.items();
        for(int i=1;i<items.size();i++)assertFalse(items.get(i).createdAt().isAfter(items.get(i-1).createdAt()));
        BacktestSummary newest=items.get(0);
        assertEquals(strategy.strategyId(),newest.strategyId());
        assertEquals(strategy.name(),newest.name());
        assertEquals("BUY_HOLD",newest.kind());
        assertEquals("SH600030",newest.instrumentId());
        assertEquals("2026-01-05",newest.startDate());
        assertEquals("2026-01-09",newest.endDate());
        assertEquals(1_000_000,newest.initialCapitalFen());
        assertEquals(1_180_000,newest.finalEquityFen());
        assertEquals("18.0000",newest.totalReturnPercent());
        assertEquals("16.5138",newest.maxDrawdownPercent());
        assertEquals(0,newest.totalFeesFen());
        assertEquals(1,newest.tradeCount());
        assertNull(newest.winRatePercent());
        assertEquals(List.of(),backtests.listRuns(user()).items());
        error(()->backtests.run(owner,UUID.randomUUID(),UUID.randomUUID()),"BACKTEST_STRATEGY_NOT_FOUND",404);
        error(()->backtests.run(otherOrNewUser(),UUID.randomUUID(),strategy.strategyId()),"BACKTEST_STRATEGY_NOT_FOUND",404);
    }
    private UUID otherOrNewUser(){return user();}

    @Test void marketFailuresDoNotPersistRuns(){
        UUID owner=user();
        BacktestStrategy strategy=backtests.createStrategy(owner,defaultBuyHold(UUID.randomUUID()));
        String countSql="select count(*) from backtest_run where user_id=?";
        // 未配置服务令牌。
        BacktestService noToken=new BacktestService(f.jdbc(),tx,json,f.clock(),raw,coverage,"");
        error(()->noToken.run(owner,UUID.randomUUID(),strategy.strategyId()),"MARKET_SERVICE_UNAVAILABLE",503);
        assertEquals(0,f.jdbc().queryForObject(countSql,Integer.class,owner.toString()));
        // 上游异常。
        doThrow(new RuntimeException("socket down")).when(raw).rawDaily(anyString(),anyString(),anyString(),anyString());
        error(()->backtests.run(owner,UUID.randomUUID(),strategy.strategyId()),"MARKET_SERVICE_UNAVAILABLE",503);
        // 非 OK 响应或缺失数据。
        doReturn(new ApiResponse<RawDailyClient.RawDaily>("MARKET_ERROR","private upstream detail",null,"trace"))
                .when(raw).rawDaily(anyString(),anyString(),anyString(),anyString());
        error(()->backtests.run(owner,UUID.randomUUID(),strategy.strategyId()),"MARKET_SERVICE_UNAVAILABLE",503);
        doReturn(ApiResponse.success(null,"trace")).when(raw).rawDaily(anyString(),anyString(),anyString(),anyString());
        error(()->backtests.run(owner,UUID.randomUUID(),strategy.strategyId()),"MARKET_SERVICE_UNAVAILABLE",503);
        doReturn(ApiResponse.success(new RawDailyClient.RawDaily("SH600030","STALE","v",normalBars()),"trace"))
                .when(raw).rawDaily(anyString(),anyString(),anyString(),anyString());
        error(()->backtests.run(owner,UUID.randomUUID(),strategy.strategyId()),"MARKET_SERVICE_UNAVAILABLE",503);
        assertEquals(0,f.jdbc().queryForObject(countSql,Integer.class,owner.toString()));
        // 无数据/空列表/全停牌/缺价/日期格式异常 → 422 且不落库。
        for(String state:List.of("NO_DATA","EMPTY")){
            rawReturns(state,normalBars());
            error(()->backtests.run(owner,UUID.randomUUID(),strategy.strategyId()),"BACKTEST_DATA_INSUFFICIENT",422);
        }
        rawReturns("AVAILABLE",List.of());
        error(()->backtests.run(owner,UUID.randomUUID(),strategy.strategyId()),"BACKTEST_DATA_INSUFFICIENT",422);
        rawReturns("AVAILABLE",null);
        error(()->backtests.run(owner,UUID.randomUUID(),strategy.strategyId()),"BACKTEST_DATA_INSUFFICIENT",422);
        rawReturns("AVAILABLE",List.of(bar("2026-01-05","11.00","11.00",0),bar("2026-01-06","11.00","11.00",0)));
        error(()->backtests.run(owner,UUID.randomUUID(),strategy.strategyId()),"BACKTEST_DATA_INSUFFICIENT",422);
        rawReturns("AVAILABLE",List.of(bar("2026-01-05","","11.00",1)));
        error(()->backtests.run(owner,UUID.randomUUID(),strategy.strategyId()),"BACKTEST_DATA_INSUFFICIENT",422);
        rawReturns("AVAILABLE",List.of(bar("2026-01-05","11.00","-1",1)));
        error(()->backtests.run(owner,UUID.randomUUID(),strategy.strategyId()),"BACKTEST_DATA_INSUFFICIENT",422);
        rawReturns("AVAILABLE",List.of(bar("not-a-date","11.00","11.00",1)));
        error(()->backtests.run(owner,UUID.randomUUID(),strategy.strategyId()),"BACKTEST_DATA_INSUFFICIENT",422);
        assertEquals(0,f.jdbc().queryForObject(countSql,Integer.class,owner.toString()));
    }

    @Test void suspendedBarsAreSkippedCoveragePersistedAndCoverageFailureDoesNotWrite(){
        UUID owner=user();
        BacktestStrategy strategy=backtests.createStrategy(owner,defaultDual(UUID.randomUUID()));
        List<RawDailyClient.Bar> bars=List.of(
                bar("2025-12-29","10.00","10.00",1),bar("2025-12-30","10.00","10.00",1),bar("2025-12-31","10.00","10.00",1),
                bar("2026-01-05","11.00","11.00",1),bar("2026-01-06","12.00","12.00",0),bar("2026-01-07","13.00","13.00",1),
                bar("2026-01-08","13.00","13.00",1),bar("2026-01-09","13.00","13.00",1));
        rawReturns("AVAILABLE",bars);
        UUID runId=UUID.randomUUID();
        BacktestResult result=backtests.run(owner,runId,strategy.strategyId());
        // 01-05 金叉信号，01-06 停牌被剔除，最早下一正常交易日 01-07 开盘 13.00 成交 700 股。
        assertEquals(1,result.trades().size());
        Trade trade=result.trades().get(0);
        assertEquals("2026-01-07",trade.executedDate());
        assertEquals(1300,trade.priceFen());
        assertEquals(700,trade.quantity());
        assertEquals(1,result.signals().size());
        assertEquals("2026-01-05",result.signals().get(0).date());
        assertEquals("2026-01-07",result.signals().get(0).executedDate());
        assertEquals(List.of("2026-01-05","2026-01-07","2026-01-08","2026-01-09"),
                result.equityCurve().stream().map(EquityPoint::date).toList());
        assertEquals(coverageFixture(),result.coverage());
        assertTrue(result.coverage().disclosures().stream().anyMatch(text->text.contains("幸存者偏差")));
        verify(coverage).coverage(eq("SH600030"),eq("2026-01-05"),eq("2026-01-09"),eq("v-test-1"),eq("test-token"));
        // 覆盖披露随结果持久化，读取一致。
        assertEquals(result,backtests.getRun(owner,runId));

        // 覆盖披露查询失败/非 OK/空数据时不保存结果，返回 503。
        String countSql="select count(*) from backtest_run where user_id=?";
        int before=f.jdbc().queryForObject(countSql,Integer.class,owner.toString());
        doReturn(ApiResponse.success(coverageFixture("v-test-new"),"trace"))
                .when(coverage).coverage(anyString(),anyString(),anyString(),anyString(),anyString());
        error(()->backtests.run(owner,UUID.randomUUID(),strategy.strategyId()),"MARKET_SERVICE_UNAVAILABLE",503);
        doThrow(new RuntimeException("coverage down"))
                .when(coverage).coverage(anyString(),anyString(),anyString(),anyString(),anyString());
        error(()->backtests.run(owner,UUID.randomUUID(),strategy.strategyId()),"MARKET_SERVICE_UNAVAILABLE",503);
        doReturn(new ApiResponse<BacktestCoverage>("MARKET_ERROR","private upstream detail",null,"trace"))
                .when(coverage).coverage(anyString(),anyString(),anyString(),anyString(),anyString());
        error(()->backtests.run(owner,UUID.randomUUID(),strategy.strategyId()),"MARKET_SERVICE_UNAVAILABLE",503);
        doReturn(ApiResponse.success(null,"trace"))
                .when(coverage).coverage(anyString(),anyString(),anyString(),anyString(),anyString());
        error(()->backtests.run(owner,UUID.randomUUID(),strategy.strategyId()),"MARKET_SERVICE_UNAVAILABLE",503);
        assertEquals(before,f.jdbc().queryForObject(countSql,Integer.class,owner.toString()));
    }

    @Test void compareRanksOnlyWhenRulesAlignedAndReportsDifferences(){
        UUID owner=user();
        rawReturns("AVAILABLE",normalBars());
        BacktestStrategy hold=backtests.createStrategy(owner,buyHold(UUID.randomUUID(),"买入持有","SH600030","2026-01-05","2026-01-09",1_000_000,ZERO));
        BacktestStrategy dual=backtests.createStrategy(owner,defaultDual(UUID.randomUUID()));
        BacktestStrategy bigger=backtests.createStrategy(owner,buyHold(UUID.randomUUID(),"大资金买入","SH600030","2026-01-05","2026-01-09",2_000_000,ZERO));
        BacktestStrategy fee=backtests.createStrategy(owner,buyHold(UUID.randomUUID(),"含印花税","SH600030","2026-01-05","2026-01-09",1_000_000,new StrategyFees(100,500,1000,20,0)));
        UUID runHold=UUID.randomUUID(),runDual=UUID.randomUUID(),runBigger=UUID.randomUUID(),runFee=UUID.randomUUID();
        BacktestResult holdResult=backtests.run(owner,runHold,hold.strategyId());
        BacktestResult dualResult=backtests.run(owner,runDual,dual.strategyId());
        BacktestResult biggerResult=backtests.run(owner,runBigger,bigger.strategyId());
        BacktestResult feeResult=backtests.run(owner,runFee,fee.strategyId());
        assertEquals(1_180_000,holdResult.metrics().finalEquityFen());
        assertEquals(1_080_000,dualResult.metrics().finalEquityFen());
        // 口径一致：按期末权益降序排名。
        Comparison aligned=backtests.compare(owner,List.of(runDual,runHold));
        assertTrue(aligned.comparable());
        assertTrue(aligned.differences().isEmpty());
        assertEquals(List.of(runHold,runDual),aligned.ranking());
        assertEquals("backtest-compare-v1",aligned.ruleVersion());
        assertTrue(aligned.notice().contains("口径一致"));
        assertEquals(2,aligned.rows().size());
        CompareRow first=aligned.rows().get(0),second=aligned.rows().get(1);
        assertEquals(runDual,first.runId());
        assertEquals(2,first.rank());
        assertEquals("双均线",first.name());
        assertEquals("DUAL_MA",first.kind());
        assertEquals(1_080_000,first.finalEquityFen());
        assertEquals("8.0000",first.totalReturnPercent());
        assertEquals("100.0000",first.winRatePercent());
        assertEquals(2,first.tradeCount());
        assertEquals(runHold,second.runId());
        assertEquals(1,second.rank());
        assertEquals(1_180_000,second.finalEquityFen());
        assertNull(second.winRatePercent());
        // 期末权益相同的并列按 runId 文本升序（与库内 ascii_bin 排序、响应 JSON 一致）。
        UUID extraDual=UUID.randomUUID();
        backtests.run(owner,extraDual,dual.strategyId());
        Comparison tie=backtests.compare(owner,List.of(runDual,extraDual));
        assertTrue(tie.comparable());
        UUID low=runDual.toString().compareTo(extraDual.toString())<0?runDual:extraDual,high=low.equals(runDual)?extraDual:runDual;
        assertEquals(List.of(low,high),tie.ranking());
        assertEquals(1,tie.rows().get(runDual.toString().equals(low.toString())?0:1).rank());
        assertEquals(2,tie.rows().get(runDual.toString().equals(low.toString())?1:0).rank());
        // 口径不一致：列出差异、不排名、不作优劣判断。
        Comparison mismatched=backtests.compare(owner,List.of(runHold,runBigger));
        assertFalse(mismatched.comparable());
        assertNull(mismatched.ranking());
        assertEquals(1,mismatched.differences().size());
        CompareDifference capital=mismatched.differences().get(0);
        assertEquals("initialCapitalFen",capital.field());
        assertEquals("初始资金（分）",capital.label());
        assertEquals("1000000",capital.values().get(runHold.toString()));
        assertEquals("2000000",capital.values().get(runBigger.toString()));
        assertTrue(mismatched.notice().contains("口径不一致"));
        assertTrue(mismatched.rows().stream().allMatch(row->row.rank()==null));
        assertEquals(2,mismatched.rows().size());
        assertEquals(2_360_000,mismatched.rows().get(1).finalEquityFen());
        assertTrue(biggerResult.metrics().finalEquityFen()>holdResult.metrics().finalEquityFen());
        // 费用不同也列出差异。
        Comparison feeMismatch=backtests.compare(owner,List.of(runHold,runFee));
        assertFalse(feeMismatch.comparable());
        assertNull(feeMismatch.ranking());
        assertTrue(feeMismatch.differences().stream().anyMatch(diff->diff.field().equals("commissionPpm")));
        assertTrue(feeMismatch.differences().stream().anyMatch(diff->diff.field().equals("minCommissionFen")));
        assertTrue(feeMismatch.differences().stream().anyMatch(diff->diff.field().equals("stampPpm")));
        assertTrue(feeMismatch.differences().stream().anyMatch(diff->diff.field().equals("transferPpm")));
        assertTrue(feeResult.metrics().totalFeesFen()>0);
        // 参数校验与不存在/跨账号。
        error(()->backtests.compare(owner,null),"BACKTEST_COMPARE_INVALID",422);
        error(()->backtests.compare(owner,List.of(runHold)),"BACKTEST_COMPARE_INVALID",422);
        error(()->backtests.compare(owner,List.of(runHold,runDual,runBigger,runFee,UUID.randomUUID())),"BACKTEST_COMPARE_INVALID",422);
        error(()->backtests.compare(owner,List.of(runHold,runHold)),"BACKTEST_COMPARE_INVALID",422);
        error(()->backtests.compare(owner,java.util.Arrays.asList(runHold,null)),"BACKTEST_COMPARE_INVALID",422);
        error(()->backtests.compare(owner,List.of(runHold,UUID.randomUUID())),"BACKTEST_RUN_NOT_FOUND",404);
        error(()->backtests.compare(user(),List.of(runHold,runDual)),"BACKTEST_RUN_NOT_FOUND",404);
    }
}
