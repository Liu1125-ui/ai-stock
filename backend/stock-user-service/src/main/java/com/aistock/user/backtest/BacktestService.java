package com.aistock.user.backtest;

import static com.aistock.user.backtest.BacktestRecords.*;

import com.aistock.common.BusinessException;
import com.aistock.user.watchlist.RawDailyClient;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import feign.FeignException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.function.Function;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * F 批 25–28：策略配置、历史回测执行、结果保存与多策略对比。
 * 只使用本人会话与 user 库；行情只经内部只读 raw-daily 读取，不写模拟账本/预测库。
 */
@Service
public class BacktestService {
    static final int MAX_STRATEGIES=30;
    static final int MAX_RUNS=100;
    static final long MIN_CAPITAL_FEN=100_000L;
    static final long MAX_CAPITAL_FEN=10_000_000_000L;
    static final int MAX_FEE_PPM=10_000;
    static final int MAX_MIN_COMMISSION_FEN=100_000;
    private static final LocalDate MIN_START=LocalDate.of(2010,1,1);
    private static final ZoneId SHANGHAI=ZoneId.of("Asia/Shanghai");
    private static final String SELECT_STRATEGY="SELECT strategy_id,name,kind,instrument_id,start_date,end_date,initial_capital_fen,"
            +"commission_ppm,min_commission_fen,stamp_ppm,transfer_ppm,slippage_ppm,short_window,long_window,params_ext_json,created_at FROM backtest_strategy";
    private static final String INSERT_STRATEGY="INSERT INTO backtest_strategy(user_id,strategy_id,name,kind,instrument_id,start_date,end_date,"
            +"initial_capital_fen,commission_ppm,min_commission_fen,stamp_ppm,transfer_ppm,slippage_ppm,short_window,long_window,params_ext_json,created_at) "
            +"VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)";

    private final JdbcTemplate db;
    private final TransactionTemplate tx;
    private final ObjectMapper json;
    private final Clock clock;
    private final RawDailyClient raw;
    private final BacktestCoverageClient marketCoverage;
    private final String token;
    private BacktestIndexClient indexClient;
    private com.aistock.user.strategy.StrategyService strategyService;
    private com.aistock.user.strategy.StrategySnapshotClient snapshotClient;

    @Autowired(required=false)
    public void setIndexClient(BacktestIndexClient indexClient){this.indexClient=indexClient;}

    @Autowired(required=false)
    public void setStrategyDeps(com.aistock.user.strategy.StrategyService strategyService,
                                com.aistock.user.strategy.StrategySnapshotClient snapshotClient){
        this.strategyService=strategyService;
        this.snapshotClient=snapshotClient;
    }

    @Autowired
    public BacktestService(JdbcTemplate db,PlatformTransactionManager manager,ObjectMapper mapper,Clock clock,
                           RawDailyClient raw,BacktestCoverageClient marketCoverage,
                           @Value("${aistock.internal.token:}")String token){
        this.db=db;this.tx=new TransactionTemplate(manager);
        this.json=mapper.copy().disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
        this.clock=clock;this.raw=raw;this.marketCoverage=marketCoverage;this.token=token;
    }

    private record StoredRun(String requestHash,BacktestResult result){}
    private record MarketData(List<BacktestEngine.Bar> bars,List<BigDecimal> amountsYuan,String versionId,String hash){}
    private record CompareField(String key,String label,Function<BacktestResult,String> value){}

    // ---------- 25 策略配置 ----------

    public StrategyList listStrategies(UUID owner){
        List<BacktestStrategy> items=db.query(SELECT_STRATEGY+" WHERE user_id=? ORDER BY created_at DESC,strategy_id ASC",
                (rs,n)->strategy(rs),owner.toString());
        return new StrategyList(items);
    }

    public BacktestStrategy createStrategy(UUID owner,StrategyInput input){
        BacktestStrategy validated=validateStrategy(input);
        Instant now=clock.instant().truncatedTo(ChronoUnit.MILLIS);
        BacktestStrategy candidate=new BacktestStrategy(validated.strategyId(),validated.name(),validated.kind(),validated.instrumentId(),
                validated.startDate(),validated.endDate(),validated.initialCapitalFen(),validated.fees(),validated.parameters(),now);
        return tx.execute(status->{
            lockAccount(owner);
            BacktestStrategy existing=findStrategy(owner,candidate.strategyId());
            if(existing!=null){
                if(sameConfig(existing,candidate))return existing;
                throw conflict("策略编号已用于不同配置，请更换编号或核对内容");
            }
            Integer count=db.queryForObject("SELECT COUNT(*) FROM backtest_strategy WHERE user_id=?",Integer.class,owner.toString());
            if(count!=null&&count>=MAX_STRATEGIES)
                throw new BusinessException("BACKTEST_STRATEGY_LIMIT","最多保存 "+MAX_STRATEGIES+" 个回测策略，请复用已有策略",HttpStatus.UNPROCESSABLE_ENTITY);
            StrategyFees f=candidate.fees();
            StrategyParameters p=candidate.parameters();
            String extJson=p.hasExtended()?jsonWrite(p):null;
            db.update(INSERT_STRATEGY,owner.toString(),candidate.strategyId().toString(),candidate.name(),candidate.kind(),candidate.instrumentId(),
                    java.sql.Date.valueOf(candidate.startDate()),java.sql.Date.valueOf(candidate.endDate()),candidate.initialCapitalFen(),
                    f.commissionPpm(),f.minCommissionFen(),f.stampPpm(),f.transferPpm(),f.slippagePpm(),p.shortWindow(),p.longWindow(),
                    extJson,java.sql.Timestamp.from(now));
            return candidate;
        });
    }

    // ---------- 26 历史回测 ----------

    public BacktestResult run(UUID owner,UUID runId,UUID strategyId){
        BacktestStrategy strategy=findStrategy(owner,strategyId);
        if(strategy==null)throw strategyNotFound();
        String requestHash=hashStrategy(strategy);
        StoredRun stored=findRunRecord(owner,runId);
        if(stored!=null){
            if(stored.requestHash().equals(requestHash))return stored.result();
            throw conflict("回测编号已用于不同请求，请生成新编号后重试");
        }
        MarketData market=loadBars(strategy);
        LocalDate start=LocalDate.parse(strategy.startDate()),end=LocalDate.parse(strategy.endDate());
        boolean useExt=!"BUY_HOLD".equals(strategy.kind())&&!"DUAL_MA".equals(strategy.kind())||strategy.parameters().hasRiskControls();
        String ruleVersion=useExt?RULE_VERSION_EXT:RULE_VERSION;
        com.aistock.user.strategy.StrategyDomainRecords.ConditionTree customTree=null;
        com.aistock.user.strategy.StrategyDomainRecords.ExitPlanConfig customExit=null;
        if ("CUSTOM_STRATEGY".equals(strategy.kind())){
            if(strategyService==null||strategy.parameters().sourceStrategyId()==null)
                throw strategyInvalid("未找到关联的自定义投资策略");
            var src=strategyService.getStrategy(owner,strategy.parameters().sourceStrategyId());
            customTree=src.conditionTree();
            customExit=src.exitPlan();
            requestHash=sha256(requestHash+"|v"+src.currentVersion()+"|"+jsonWrite(customTree)+"|"+jsonWrite(customExit));
            stored=findRunRecord(owner,runId);
            if(stored!=null){
                if(stored.requestHash().equals(requestHash))return stored.result();
                throw conflict("回测编号已用于不同请求，请生成新编号后重试");
            }
        }
        final String effectiveRequestHash=requestHash;
        BacktestEngine.Config config=new BacktestEngine.Config(strategy.kind(),start,end,strategy.initialCapitalFen(),
                strategy.fees(),strategy.parameters(),strategy.instrumentId(),useExt,customTree,customExit,market.amountsYuan());
        BacktestEngine.Output output=BacktestEngine.run(config,market.bars());
        BacktestCoverage coverage=loadCoverage(strategy,market.versionId());
        var benchmark=loadBenchmark(strategy,output.equityCurve(),output.metrics().totalReturnPercent());
        Instant now=clock.instant().truncatedTo(ChronoUnit.MILLIS);
        BacktestResult result=new BacktestResult(runId,strategy,output.metrics(),output.trades(),output.equityCurve(),
                output.signals(),output.recalculation(),output.warnings(),market.versionId(),market.hash(),ruleVersion,
                coverage,now,benchmark.points(),benchmark.returnPct(),benchmark.excessPct(),benchmark.indexId());
        BacktestResult created=tx.execute(status->{
            lockAccount(owner);
            StoredRun raced=findRunRecord(owner,runId);
            if(raced!=null){
                if(raced.requestHash().equals(effectiveRequestHash))return raced.result();
                throw conflict("回测编号已用于不同请求，请生成新编号后重试");
            }
            try{
                db.update("INSERT INTO backtest_run(user_id,run_id,strategy_id,request_hash,strategy_json,result_json,created_at) VALUES (?,?,?,?,?,?,?)",
                        owner.toString(),runId.toString(),strategyId.toString(),effectiveRequestHash,jsonWrite(strategy),jsonWrite(result),
                        java.sql.Timestamp.from(now));
            }catch(org.springframework.dao.DuplicateKeyException error){
                throw conflict("回测编号已用于不同请求，请生成新编号后重试");
            }
            return result;
        });
        return created==null?result:created;
    }

    public BacktestList listRuns(UUID owner){
        List<BacktestResult> results=db.query("SELECT result_json FROM backtest_run WHERE user_id=? ORDER BY created_at DESC,run_id DESC LIMIT ?",
                (rs,n)->readResult(rs.getString("result_json")),owner.toString(),MAX_RUNS);
        List<BacktestSummary> items=new ArrayList<>();
        for(BacktestResult result:results)items.add(summary(result));
        return new BacktestList(items);
    }

    public BacktestResult getRun(UUID owner,UUID runId){
        StoredRun stored=findRunRecord(owner,runId);
        if(stored==null)throw runNotFound();
        return stored.result();
    }

    // ---------- 28 多策略对比 ----------

    public Comparison compare(UUID owner,List<UUID> runIds){
        if(runIds==null||runIds.size()<2||runIds.size()>4||new HashSet<>(runIds).size()!=runIds.size())
            throw new BusinessException("BACKTEST_COMPARE_INVALID","请选择 2 至 4 条互不重复的本人回测记录进行对比",HttpStatus.UNPROCESSABLE_ENTITY);
        List<BacktestResult> results=new ArrayList<>();
        for(UUID id:runIds){
            if(id==null)throw new BusinessException("BACKTEST_COMPARE_INVALID","回测编号不能为空",HttpStatus.UNPROCESSABLE_ENTITY);
            StoredRun stored=findRunRecord(owner,id);
            if(stored==null)throw runNotFound();
            results.add(stored.result());
        }
        List<CompareField> fields=List.of(
                new CompareField("startDate","区间开始",r->r.strategy().startDate()),
                new CompareField("endDate","区间结束",r->r.strategy().endDate()),
                new CompareField("instrumentId","标的",r->r.strategy().instrumentId()),
                new CompareField("initialCapitalFen","初始资金（分）",r->Long.toString(r.strategy().initialCapitalFen())),
                new CompareField("commissionPpm","佣金（ppm）",r->Integer.toString(r.strategy().fees().commissionPpm())),
                new CompareField("minCommissionFen","最低佣金（分）",r->Integer.toString(r.strategy().fees().minCommissionFen())),
                new CompareField("stampPpm","印花税（ppm）",r->Integer.toString(r.strategy().fees().stampPpm())),
                new CompareField("transferPpm","过户费（ppm）",r->Integer.toString(r.strategy().fees().transferPpm())),
                new CompareField("slippagePpm","滑点（ppm）",r->Integer.toString(r.strategy().fees().slippagePpm())),
                new CompareField("positionRatioPpm","仓位比例（ppm）",r->r.strategy().parameters().positionRatioPpm()==null?"1000000":Integer.toString(r.strategy().parameters().positionRatioPpm())),
                new CompareField("benchmarkIndexId","基准指数",r->r.benchmarkIndexId()==null?"NONE":r.benchmarkIndexId()),
                new CompareField("dataVersionId","行情快照版本",r->r.dataVersionId()==null?"UNKNOWN":r.dataVersionId()),
                new CompareField("executionRuleVersion","成交规则版本",BacktestResult::executionRuleVersion));
        List<CompareDifference> differences=new ArrayList<>();
        for(CompareField field:fields){
            Map<String,String> values=new LinkedHashMap<>();
            Set<String> distinct=new HashSet<>();
            for(BacktestResult result:results){
                String value=field.value().apply(result);
                values.put(result.runId().toString(),value);
                distinct.add(value);
            }
            if(distinct.size()>1)differences.add(new CompareDifference(field.key(),field.label(),values));
        }
        boolean comparable=differences.isEmpty();
        List<BacktestResult> ordered=new ArrayList<>(results);
        if(comparable){
            // 期末权益降序；并列按 runId 文本升序，保证同一组记录每次返回顺序稳定。
            ordered.sort((a,b)->{
                int byEquity=Long.compare(b.metrics().finalEquityFen(),a.metrics().finalEquityFen());
                return byEquity!=0?byEquity:a.runId().toString().compareTo(b.runId().toString());
            });
        }
        Map<String,Integer> ranks=new LinkedHashMap<>();
        if(comparable)for(int i=0;i<ordered.size();i++)ranks.put(ordered.get(i).runId().toString(),i+1);
        List<CompareRow> rows=new ArrayList<>();
        for(BacktestResult result:results)rows.add(row(result,ranks.get(result.runId().toString())));
        List<UUID> ranking=comparable?ordered.stream().map(BacktestResult::runId).toList():null;
        String notice=comparable
                ?"口径一致（同区间、同费用、同成交规则、同标的与初始资金），按期末权益从高到低排列；历史回测不代表未来表现。"
                :"口径不一致，不进行排名；请查看差异项后再比较。";
        return new Comparison(comparable,differences,rows,ranking,notice,COMPARE_RULE_VERSION);
    }

    // ---------- 持久化与解析辅助 ----------

    private void lockAccount(UUID owner){
        List<String> rows=db.query("SELECT user_id FROM user_account WHERE user_id=? FOR UPDATE",(rs,n)->rs.getString(1),owner.toString());
        if(rows.isEmpty())throw new BusinessException("AUTH_REQUIRED","请先登录",HttpStatus.UNAUTHORIZED);
    }

    private BacktestStrategy validateStrategy(StrategyInput input){
        if(input==null||input.strategyId()==null)throw strategyInvalid("策略编号无效");
        String name=input.name()==null?null:input.name().strip();
        if(name==null||name.isEmpty()||name.length()>40)throw strategyInvalid("策略名称须为 1 至 40 个字符");
        String kind=input.kind();
        if(!Set.of("BUY_HOLD","DUAL_MA","MACD_CROSS","RSI_REVERSION","BOLL_BREAK","CUSTOM_STRATEGY").contains(kind))
            throw strategyInvalid("策略类型仅支持买入持有、双均线、MACD、RSI、BOLL 或自定义策略回放");
        if(input.instrumentId()==null||!input.instrumentId().matches("(SH|SZ)[0-9]{6}"))throw strategyInvalid("标的须为沪深股票代码（如 SH600030）");
        LocalDate start=parseDate(input.startDate(),"开始日期");
        LocalDate end=parseDate(input.endDate(),"结束日期");
        LocalDate today=clock.instant().atZone(SHANGHAI).toLocalDate();
        if(start.isBefore(MIN_START))throw strategyInvalid("回测开始日期不得早于 2010-01-01");
        if(end.isBefore(start))throw strategyInvalid("回测结束日期不得早于开始日期");
        if(end.isAfter(today))throw strategyInvalid("回测结束日期不得晚于今日");
        if(end.isAfter(start.plusYears(3)))throw strategyInvalid("回测区间最长 3 年");
        long capital=input.initialCapitalFen();
        if(capital<MIN_CAPITAL_FEN||capital>MAX_CAPITAL_FEN)throw strategyInvalid("初始资金须在 1,000 元至 1 亿元之间");
        StrategyFees fees=input.fees();
        if(fees==null)throw strategyInvalid("费用参数缺失");
        if(fees.commissionPpm()<0||fees.commissionPpm()>MAX_FEE_PPM)throw strategyInvalid("佣金费率须在 0 至 10000 ppm 之间");
        if(fees.minCommissionFen()<0||fees.minCommissionFen()>MAX_MIN_COMMISSION_FEN)throw strategyInvalid("最低佣金须在 0 至 1000 元之间");
        if(fees.stampPpm()<0||fees.stampPpm()>MAX_FEE_PPM)throw strategyInvalid("印花税率须在 0 至 10000 ppm 之间");
        if(fees.transferPpm()<0||fees.transferPpm()>MAX_FEE_PPM)throw strategyInvalid("过户费率须在 0 至 10000 ppm 之间");
        if(fees.slippagePpm()<0||fees.slippagePpm()>MAX_FEE_PPM)throw strategyInvalid("滑点须在 0 至 10000 ppm 之间");
        StrategyParameters params=input.parameters();
        if(params==null)throw strategyInvalid("策略参数缺失");
        StrategyParameters normalized;
        Integer stopLoss=params.stopLossPpm(),takeProfit=params.takeProfitPpm(),trailing=params.trailingStopPpm(),posRatio=params.positionRatioPpm();
        if(stopLoss!=null&&(stopLoss<=0||stopLoss>900_000))throw strategyInvalid("固定止损须在 0% 至 90% 之间");
        if(takeProfit!=null&&(takeProfit<=0||takeProfit>5_000_000))throw strategyInvalid("固定止盈须在 0% 至 500% 之间");
        if(trailing!=null&&(trailing<=0||trailing>900_000))throw strategyInvalid("移动止损须在 0% 至 90% 之间");
        if(posRatio!=null&&(posRatio<100_000||posRatio>1_000_000))throw strategyInvalid("目标仓位比例须在 10% 至 100% 之间");
        if("BUY_HOLD".equals(kind)){
            if(params.shortWindow()!=null||params.longWindow()!=null)throw strategyInvalid("买入持有策略不需要均线窗口参数");
            normalized=new StrategyParameters(null,null,null,null,null,null,null,null,null,null,stopLoss,takeProfit,trailing,posRatio);
        }else if("DUAL_MA".equals(kind)){
            if(params.shortWindow()==null||params.longWindow()==null)throw strategyInvalid("双均线策略须填写短期与长期窗口");
            int shortWindow=params.shortWindow(),longWindow=params.longWindow();
            if(shortWindow<2||shortWindow>120)throw strategyInvalid("短期均线窗口须在 2 至 120 个交易日之间");
            if(longWindow<3||longWindow>250)throw strategyInvalid("长期均线窗口须在 3 至 250 个交易日之间");
            if(shortWindow>=longWindow)throw strategyInvalid("短期均线窗口须小于长期均线窗口");
            normalized=new StrategyParameters(shortWindow,longWindow,null,null,null,null,null,null,null,null,stopLoss,takeProfit,trailing,posRatio);
        }else if("MACD_CROSS".equals(kind)){
            int fast=params.fastWindow()==null?12:params.fastWindow();
            int slow=params.slowWindow()==null?26:params.slowWindow();
            int sig=params.signalWindow()==null?9:params.signalWindow();
            if(fast<2||slow<=fast||slow>120||sig<2||sig>60)throw strategyInvalid("MACD 参数须满足 2 ≤ 快线 < 慢线 ≤ 120，信号线 2 至 60");
            normalized=new StrategyParameters(null,null,fast,slow,sig,null,null,null,null,null,stopLoss,takeProfit,trailing,posRatio);
        }else if("RSI_REVERSION".equals(kind)){
            int period=params.rsiPeriod()==null?14:params.rsiPeriod();
            int os=params.oversold()==null?30:params.oversold();
            int ob=params.overbought()==null?70:params.overbought();
            if(period<2||period>60||os<5||ob>95||os>=ob)throw strategyInvalid("RSI 参数须满足周期 2–60，5 ≤ 超卖 < 超买 ≤ 95");
            normalized=new StrategyParameters(null,null,null,null,null,period,os,ob,null,null,stopLoss,takeProfit,trailing,posRatio);
        }else if("CUSTOM_STRATEGY".equals(kind)){
            if(params.sourceStrategyId()==null||params.sourceStrategyId().isBlank())
                throw strategyInvalid("自定义策略回放须指定 sourceStrategyId");
            normalized=new StrategyParameters(null,null,null,null,null,null,null,null,null,null,stopLoss,takeProfit,trailing,posRatio,params.sourceStrategyId());
        }else{
            int period=params.bollPeriod()==null?20:params.bollPeriod();
            int k=params.bollK()==null?2:params.bollK();
            if(period<5||period>120||k<1||k>5)throw strategyInvalid("BOLL 参数须满足周期 5–120，倍数 1–5");
            normalized=new StrategyParameters(null,null,null,null,null,null,null,null,period,k,stopLoss,takeProfit,trailing,posRatio);
        }
        return new BacktestStrategy(input.strategyId(),name,kind,input.instrumentId(),start.toString(),end.toString(),capital,
                new StrategyFees(fees.commissionPpm(),fees.minCommissionFen(),fees.stampPpm(),fees.transferPpm(),fees.slippagePpm()),
                normalized,Instant.EPOCH);
    }

    private static LocalDate parseDate(String value,String label){
        if(value==null||!value.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}"))throw strategyInvalid(label+"须为 YYYY-MM-DD");
        try{return LocalDate.parse(value);}catch(RuntimeException error){throw strategyInvalid(label+"不是有效日期");}
    }

    private static boolean sameConfig(BacktestStrategy a,BacktestStrategy b){
        return a.strategyId().equals(b.strategyId())&&a.name().equals(b.name())&&a.kind().equals(b.kind())
                &&a.instrumentId().equals(b.instrumentId())&&a.startDate().equals(b.startDate())&&a.endDate().equals(b.endDate())
                &&a.initialCapitalFen()==b.initialCapitalFen()&&a.fees().equals(b.fees())&&a.parameters().equals(b.parameters());
    }

    private BacktestStrategy strategy(java.sql.ResultSet rs)throws java.sql.SQLException{
        Integer shortWindow=(Integer)rs.getObject("short_window",Integer.class);
        Integer longWindow=(Integer)rs.getObject("long_window",Integer.class);
        StrategyParameters params=new StrategyParameters(shortWindow,longWindow);
        String ext=rs.getString("params_ext_json");
        if(ext!=null&&!ext.isBlank()){
            try{params=json.readValue(ext,StrategyParameters.class);}
            catch(Exception invalid){throw new IllegalStateException("回测策略扩展参数损坏",invalid);}
        }
        return new BacktestStrategy(UUID.fromString(rs.getString("strategy_id")),rs.getString("name"),rs.getString("kind"),
                rs.getString("instrument_id"),rs.getDate("start_date").toLocalDate().toString(),
                rs.getDate("end_date").toLocalDate().toString(),rs.getLong("initial_capital_fen"),
                new StrategyFees(rs.getInt("commission_ppm"),rs.getInt("min_commission_fen"),rs.getInt("stamp_ppm"),
                        rs.getInt("transfer_ppm"),rs.getInt("slippage_ppm")),
                params,rs.getTimestamp("created_at").toInstant());
    }

    private BacktestStrategy findStrategy(UUID owner,UUID strategyId){
        List<BacktestStrategy> rows=db.query(SELECT_STRATEGY+" WHERE user_id=? AND strategy_id=?",(rs,n)->strategy(rs),
                owner.toString(),strategyId.toString());
        return rows.isEmpty()?null:rows.get(0);
    }

    private StoredRun findRunRecord(UUID owner,UUID runId){
        List<StoredRun> rows=db.query("SELECT request_hash,result_json FROM backtest_run WHERE user_id=? AND run_id=?",
                (rs,n)->new StoredRun(rs.getString("request_hash"),readResult(rs.getString("result_json"))),
                owner.toString(),runId.toString());
        return rows.isEmpty()?null:rows.get(0);
    }

    private MarketData loadBars(BacktestStrategy strategy){
        if(token==null||token.isBlank())throw marketUnavailable();
        LocalDate start=LocalDate.parse(strategy.startDate()),end=LocalDate.parse(strategy.endDate());
        LocalDate from=start.minusDays(600);
        if(from.isBefore(LocalDate.of(1990,1,1)))from=LocalDate.of(1990,1,1);
        if("CUSTOM_STRATEGY".equals(strategy.kind())&&snapshotClient!=null){
            try{
                var reply=snapshotClient.series(strategy.instrumentId(),from.toString(),end.toString(),token);
                if(reply!=null&&"OK".equals(reply.code())&&reply.data()!=null&&"AVAILABLE".equals(reply.data().state())&&reply.data().bars()!=null){
                    var bars=new ArrayList<BacktestEngine.Bar>();
                    var amts=new ArrayList<BigDecimal>();
                    for(var sb:reply.data().bars()){
                        if(sb==null||sb.date()==null||sb.tradeStatus()!=1)continue;
                        Long open=priceFen(sb.open()),close=priceFen(sb.close());
                        if(open==null||close==null)continue;
                        bars.add(new BacktestEngine.Bar(LocalDate.parse(sb.date()),open,close,priceFen(sb.high()),priceFen(sb.low())));
                        BigDecimal amt=null;
                        try{if(sb.amountYuan()!=null&&!sb.amountYuan().isBlank())amt=new BigDecimal(sb.amountYuan().trim());}catch(NumberFormatException ignored){}
                        amts.add(amt);
                    }
                    if(!bars.isEmpty())return new MarketData(List.copyOf(bars),List.copyOf(amts),reply.data().versionId(),hashBars(bars));
                }
            }catch(RuntimeException ignored){/* Fallback to raw-daily below */}
        }
        RawDailyClient.RawDaily data;
        try{
            var reply=raw.rawDaily(strategy.instrumentId(),from.toString(),end.toString(),token);
            if(reply==null||!"OK".equals(reply.code())||reply.data()==null)throw marketUnavailable();
            data=reply.data();
        }catch(BusinessException error){throw error;}
        catch(FeignException error){throw marketUnavailable();}
        catch(RuntimeException error){throw marketUnavailable();}
        if("NO_DATA".equals(data.state())||"EMPTY".equals(data.state())||data.bars()==null||data.bars().isEmpty())
            throw dataInsufficient("所选区间暂无可用日线行情，无法回测");
        if(!"AVAILABLE".equals(data.state()))throw marketUnavailable();
        TreeMap<LocalDate,BacktestEngine.Bar> normalized=new TreeMap<>();
        for(RawDailyClient.Bar bar:data.bars()){
            if(bar==null||bar.date()==null)throw dataInsufficient("行情数据缺少日期，无法回测");
            LocalDate date;
            try{date=LocalDate.parse(bar.date());}catch(RuntimeException error){throw dataInsufficient("行情日期格式无效，无法回测");}
            if(bar.tradeStatus()!=1)continue;
            Long open=priceFen(bar.open()),close=priceFen(bar.close());
            if(open==null||close==null)throw dataInsufficient("行情缺少有效开盘价或收盘价，无法回测");
            normalized.put(date,new BacktestEngine.Bar(date,open,close,priceFen(bar.high()),priceFen(bar.low())));
        }
        if(normalized.isEmpty())throw dataInsufficient("所选区间内没有正常交易日行情，无法回测");
        List<BacktestEngine.Bar> bars=List.copyOf(normalized.values());
        return new MarketData(bars,null,data.versionId(),hashBars(bars));
    }

    private BacktestCoverage loadCoverage(BacktestStrategy strategy,String dataVersionId){
        if(token==null||token.isBlank()||dataVersionId==null||dataVersionId.isBlank())throw marketUnavailable();
        try{
            var reply=marketCoverage.coverage(strategy.instrumentId(),strategy.startDate(),strategy.endDate(),dataVersionId,token);
            if(reply==null||!"OK".equals(reply.code())||reply.data()==null
                    ||!dataVersionId.equals(reply.data().dataVersionId()))throw marketUnavailable();
            return reply.data();
        }catch(BusinessException error){throw error;}
        catch(FeignException error){throw marketUnavailable();}
        catch(RuntimeException error){throw marketUnavailable();}
    }

    private static Long priceFen(String close){
        if(close==null||close.isBlank())return null;
        try{
            BigDecimal value=new BigDecimal(close.strip());
            if(value.signum()<=0)return null;
            long fen=value.movePointRight(2).setScale(0,RoundingMode.HALF_UP).longValueExact();
            return fen>0?fen:null;
        }catch(RuntimeException error){return null;}
    }

    private record BenchmarkData(List<BenchmarkPoint> points,String returnPct,String excessPct,String indexId){}
    private BenchmarkData loadBenchmark(BacktestStrategy strategy,List<EquityPoint> curve,String strategyReturnPct){
        if(indexClient==null||token==null||token.isBlank()||curve.isEmpty())return new BenchmarkData(null,null,null,null);
        try{
            var reply=indexClient.indexDaily("CSI_300",strategy.startDate(),strategy.endDate(),token);
            if(reply==null||!"OK".equals(reply.code())||reply.data()==null||reply.data().points()==null||reply.data().points().isEmpty())
                return new BenchmarkData(null,null,null,null);
            Map<String,BigDecimal> byDate=new LinkedHashMap<>();
            for(var p:reply.data().points()){
                if(p==null||p.date()==null||p.close()==null)continue;
                try{BigDecimal v=new BigDecimal(p.close());if(v.signum()>0)byDate.put(p.date(),v);}catch(RuntimeException ignored){}
            }
            if(byDate.isEmpty())return new BenchmarkData(null,null,null,null);
            BigDecimal base=null;
            List<BenchmarkPoint> points=new ArrayList<>();
            BigDecimal lastNav=null;
            for(var ep:curve){
                BigDecimal c=byDate.get(ep.date());
                if(c==null)continue;
                if(base==null)base=c;
                lastNav=c.divide(base,6,RoundingMode.HALF_UP);
                points.add(new BenchmarkPoint(ep.date(),c.toPlainString(),lastNav.toPlainString()));
            }
            if(points.size()<2||lastNav==null)return new BenchmarkData(null,null,null,null);
            BigDecimal benchRet=lastNav.subtract(BigDecimal.ONE).multiply(BigDecimal.valueOf(100)).setScale(4,RoundingMode.HALF_UP);
            BigDecimal excess=new BigDecimal(strategyReturnPct).subtract(benchRet).setScale(4,RoundingMode.HALF_UP);
            return new BenchmarkData(List.copyOf(points),benchRet.toPlainString(),excess.toPlainString(),"CSI_300");
        }catch(RuntimeException ignored){
            return new BenchmarkData(null,null,null,null);
        }
    }

    private static String hashStrategy(BacktestStrategy s){
        StrategyFees f=s.fees();StrategyParameters p=s.parameters();
        StringBuilder canonical=new StringBuilder();
        canonical.append(s.strategyId()).append('|').append(s.name()).append('|').append(s.kind()).append('|').append(s.instrumentId())
                .append('|').append(s.startDate()).append('|').append(s.endDate()).append('|').append(s.initialCapitalFen())
                .append('|').append(f.commissionPpm()).append('|').append(f.minCommissionFen()).append('|').append(f.stampPpm())
                .append('|').append(f.transferPpm()).append('|').append(f.slippagePpm())
                .append('|').append(p.shortWindow()).append('|').append(p.longWindow());
        if(p.hasExtended()){
            canonical.append('|').append(p.fastWindow()).append('|').append(p.slowWindow()).append('|').append(p.signalWindow())
                    .append('|').append(p.rsiPeriod()).append('|').append(p.oversold()).append('|').append(p.overbought())
                    .append('|').append(p.bollPeriod()).append('|').append(p.bollK())
                    .append('|').append(p.stopLossPpm()).append('|').append(p.takeProfitPpm())
                    .append('|').append(p.trailingStopPpm()).append('|').append(p.positionRatioPpm());
            if(p.sourceStrategyId()!=null&&!p.sourceStrategyId().isBlank()){
                canonical.append('|').append(p.sourceStrategyId());
            }
        }
        return sha256(canonical.toString());
    }

    private static String hashBars(List<BacktestEngine.Bar> bars){
        StringBuilder text=new StringBuilder();
        for(BacktestEngine.Bar bar:bars)text.append(bar.date()).append('|').append(bar.openFen()).append('|')
                .append(bar.highFen()==null?"":bar.highFen()).append('|').append(bar.lowFen()==null?"":bar.lowFen()).append('|')
                .append(bar.closeFen()).append('\n');
        return sha256(text.toString());
    }

    private static String sha256(String text){
        try{
            return java.util.HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
        }catch(Exception error){throw new IllegalStateException("SHA-256 unavailable",error);}
    }

    private BacktestSummary summary(BacktestResult result){
        BacktestStrategy s=result.strategy();BacktestMetrics m=result.metrics();
        return new BacktestSummary(result.runId(),s.strategyId(),s.name(),s.kind(),s.instrumentId(),s.startDate(),s.endDate(),
                s.initialCapitalFen(),m.finalEquityFen(),m.totalReturnPercent(),m.maxDrawdownPercent(),m.totalFeesFen(),
                m.tradeCount(),m.winRatePercent(),result.createdAt());
    }

    private static CompareRow row(BacktestResult result,Integer rank){
        BacktestStrategy s=result.strategy();BacktestMetrics m=result.metrics();
        return new CompareRow(rank,result.runId(),s.name(),s.kind(),s.instrumentId(),s.startDate(),s.endDate(),
                s.initialCapitalFen(),m.finalEquityFen(),m.totalReturnPercent(),m.maxDrawdownPercent(),m.totalFeesFen(),
                m.tradeCount(),m.winRatePercent());
    }

    private BacktestResult readResult(String text){
        try{
            BacktestResult result=json.readValue(text,BacktestResult.class);
            if(result==null||result.runId()==null||result.strategy()==null||result.metrics()==null)
                throw new IllegalStateException("Stored backtest result is incomplete");
            return result;
        }catch(RuntimeException error){throw error;}
        catch(Exception error){throw new IllegalStateException("Stored backtest result is unreadable",error);}
    }

    private String jsonWrite(Object value){
        try{return json.writeValueAsString(value);}
        catch(Exception error){throw new IllegalStateException("Backtest JSON serialization failed",error);}
    }

    private static BusinessException strategyInvalid(String message){
        return new BusinessException("BACKTEST_STRATEGY_INVALID",message,HttpStatus.UNPROCESSABLE_ENTITY);
    }
    private static BusinessException strategyNotFound(){
        return new BusinessException("BACKTEST_STRATEGY_NOT_FOUND","回测策略不存在或不属于当前账号",HttpStatus.NOT_FOUND);
    }
    private static BusinessException runNotFound(){
        return new BusinessException("BACKTEST_RUN_NOT_FOUND","回测记录不存在或不属于当前账号",HttpStatus.NOT_FOUND);
    }
    private static BusinessException conflict(String message){
        return new BusinessException("REQUEST_CONFLICT",message,HttpStatus.CONFLICT);
    }
    private static BusinessException marketUnavailable(){
        return new BusinessException("MARKET_SERVICE_UNAVAILABLE","行情服务暂不可用，本次未保存回测记录，请稍后重试",HttpStatus.SERVICE_UNAVAILABLE);
    }
    private static BusinessException dataInsufficient(String message){
        return new BusinessException("BACKTEST_DATA_INSUFFICIENT",message,HttpStatus.UNPROCESSABLE_ENTITY);
    }
}
