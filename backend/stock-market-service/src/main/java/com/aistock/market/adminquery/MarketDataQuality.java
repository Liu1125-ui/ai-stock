package com.aistock.market.adminquery;

import static com.aistock.market.adminquery.AdminMarketRecords.*;
import com.aistock.common.adminmarket.AdminMarketQuery;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.*;

/**
 * 38 数据质量纯函数：给定某市场某日的"期望证券 + 每只最新可用版本 + 该日 bar"证据，计算覆盖率、原因计数与缺失明细。
 *
 * 口径（与 docs/superpowers/specs/2026-12-16-batch-g.md 38 节一致）：
 *  - 期望集合由调用方按 instrument.demo_only=false 且 LEFT(instrument_id,2)=market 取出；
 *  - 每只取当前最新 AVAILABLE 版本（market_data_version.status='AVAILABLE'，按 published_at desc, version_id desc），
 *    不依赖 instrument_data_head，也不按 provider 做优先；
 *  - 该日 market_daily_bar：无可用版本 NO_AVAILABLE_VERSION；无 bar NO_BAR；trade_status=0 SUSPENDED；
 *    trade_status=1 且 OHLC 有效（四个价格均为正，high>=max(open,close,low) 且 low<=min(open,close,high)）记覆盖；
 *    其余（trade_status=1 但 OHLC 无效，或出现 0/1 之外的异常状态）记 INVALID_BAR。
 *
 * 对账不变量：covered+missing=expected；sum(reasons.count)=missing；missing 为按证券代码升序的前 detailLimit 条，
 * detailTruncated 标记是否截断；reasons[].samples 每原因最多 SAMPLE_LIMIT 个且只从 missing 明细中取，
 * 因此每条样本都能在明细中以相同原因找到（"sum(reason samples) 与明细一致"）。
 */
public final class MarketDataQuality {
    public static final String DEFINITION="admin-market-quality-v1";
    public static final int DETAIL_LIMIT=500, SAMPLE_LIMIT=10;
    public static final String NO_AVAILABLE_VERSION="NO_AVAILABLE_VERSION", NO_BAR="NO_BAR", SUSPENDED="SUSPENDED", INVALID_BAR="INVALID_BAR";
    public static final List<String> REASON_ORDER=List.of(NO_AVAILABLE_VERSION,NO_BAR,SUSPENDED,INVALID_BAR);
    public static final String FAILED_TASK_TYPE="MARKET_REFRESH", FAILED_TASK_STATE="FAILED", TASKS_PATH="/admin/tasks";
    private MarketDataQuality() {}

    /** 单只证券的读取证据：versionId 为空表示没有 AVAILABLE 版本；tradeStatus 为空表示该日没有 bar 行。 */
    public record Row(String instrumentId,String versionId,BigDecimal open,BigDecimal high,BigDecimal low,BigDecimal close,Integer tradeStatus,String securityType) {
        public Row(String instrumentId,String versionId,BigDecimal open,BigDecimal high,BigDecimal low,BigDecimal close,Integer tradeStatus) {
            this(instrumentId,versionId,open,high,low,close,tradeStatus,"UNKNOWN");
        }
    }
    /** 按证券类型拆分的覆盖（STOCK/ETF/INDEX/HK_STOCK/DEMO/OTHER/UNKNOWN），与总口径独立但对账。 */
    public record TypeCoverage(String securityType,int expectedCount,int coveredCount,int missingCount,BigDecimal coveragePercent) {}
    public record Outcome(int expectedCount,int coveredCount,int missingCount,BigDecimal coveragePercent,List<QualityReason> reasons,List<QualityMissing> missing,boolean detailTruncated,List<TypeCoverage> bySecurityType) {
        public Outcome(int expectedCount,int coveredCount,int missingCount,BigDecimal coveragePercent,List<QualityReason> reasons,List<QualityMissing> missing,boolean detailTruncated) {
            this(expectedCount,coveredCount,missingCount,coveragePercent,reasons,missing,detailTruncated,List.of());
        }
    }

    public static Outcome calculate(String market,LocalDate date,List<Row> rows) {
        if(market==null||!AdminMarketQuery.QUALITY_MARKETS.contains(market)||date==null||rows==null)throw new IllegalArgumentException("Uninterpretable quality scope or evidence");
        var ordered=new TreeMap<String,Row>();
        for(var row:rows) {
            if(row==null||row.instrumentId()==null||row.instrumentId().isBlank())throw new IllegalArgumentException("Undated or unidentified quality evidence");
            if(ordered.putIfAbsent(row.instrumentId(),row)!=null)throw new IllegalArgumentException("Duplicate quality evidence");
        }
        int covered=0;
        var byType=new TreeMap<String,int[]>();
        var allMissing=new ArrayList<QualityMissing>();
        for(var row:ordered.values()) {
            String reason=reason(row);
            var type=row.securityType()==null||row.securityType().isBlank()?"UNKNOWN":row.securityType();
            var counts=byType.computeIfAbsent(type,key->new int[2]);
            counts[0]++;
            if(reason==null){covered++;counts[1]++;} else allMissing.add(new QualityMissing(row.instrumentId(),reason));
        }
        int expected=ordered.size(), missing=allMissing.size();
        var detail=allMissing.stream().limit(DETAIL_LIMIT).toList();
        var reasons=new ArrayList<QualityReason>();
        for(var code:REASON_ORDER) {
            int count=0;
            for(var item:allMissing)if(code.equals(item.reason()))count++;
            if(count==0)continue;
            var samples=detail.stream().filter(item->code.equals(item.reason())).map(QualityMissing::instrumentId).limit(SAMPLE_LIMIT).toList();
            reasons.add(new QualityReason(code,count,samples));
        }
        BigDecimal coverage=expected==0?null:BigDecimal.valueOf(covered).multiply(BigDecimal.valueOf(100)).divide(BigDecimal.valueOf(expected),2,RoundingMode.HALF_UP);
        var typeOrder=List.of("STOCK","ETF","INDEX","HK_STOCK","DEMO","OTHER","UNKNOWN");
        var typeCoverage=new ArrayList<TypeCoverage>();
        for(var type:typeOrder) {
            var counts=byType.remove(type);
            if(counts!=null)typeCoverage.add(typeCoverage(type,counts[0],counts[1]));
        }
        for(var entry:byType.entrySet())typeCoverage.add(typeCoverage(entry.getKey(),entry.getValue()[0],entry.getValue()[1]));
        return new Outcome(expected,covered,missing,coverage,List.copyOf(reasons),detail,missing>DETAIL_LIMIT,List.copyOf(typeCoverage));
    }
    private static TypeCoverage typeCoverage(String type,int expected,int covered) {
        BigDecimal percent=expected==0?null:BigDecimal.valueOf(covered).multiply(BigDecimal.valueOf(100)).divide(BigDecimal.valueOf(expected),2,RoundingMode.HALF_UP);
        return new TypeCoverage(type,expected,covered,expected-covered,percent);
    }

    /** 失败任务跳转：与 /admin/tasks 的筛选参数一致；本服务不跨库查询调度任务，只提供跳转查询。 */
    public static FailedTaskQuery failedTasks(LocalDate date) {
        if(date==null)throw new IllegalArgumentException("Date is required");
        String from=date.toString();
        String query="type="+FAILED_TASK_TYPE+"&state="+FAILED_TASK_STATE+"&createdFrom="+from+"&createdTo="+from;
        return new FailedTaskQuery(FAILED_TASK_TYPE,FAILED_TASK_STATE,date,date,TASKS_PATH,query,TASKS_PATH+"?"+query);
    }

    private static String reason(Row row) {
        if(row.versionId()==null)return NO_AVAILABLE_VERSION;
        if(row.tradeStatus()==null)return NO_BAR;
        if(row.tradeStatus()==0)return SUSPENDED;
        return row.tradeStatus()==1&&validOhlc(row)?null:INVALID_BAR;
    }
    private static boolean validOhlc(Row row) {
        var open=row.open();var high=row.high();var low=row.low();var close=row.close();
        if(!positive(open)||!positive(high)||!positive(low)||!positive(close))return false;
        if(high.compareTo(open)<0||high.compareTo(close)<0||high.compareTo(low)<0)return false;
        return low.compareTo(open)<=0&&low.compareTo(close)<=0;
    }
    private static boolean positive(BigDecimal value) {return value!=null&&value.signum()>0;}
}
