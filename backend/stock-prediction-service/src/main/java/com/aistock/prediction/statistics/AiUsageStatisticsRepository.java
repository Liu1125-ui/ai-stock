package com.aistock.prediction.statistics;
import static com.aistock.common.statistics.StatisticsNumbers.*;
import static com.aistock.prediction.aiusage.AiUsageRecords.*;
import static com.aistock.prediction.statistics.AiUsageStatisticsRecords.*;
import com.aistock.common.BusinessException;
import com.aistock.common.statistics.StatisticsMeta;
import com.aistock.common.statistics.StatisticsRecords.CountByKey;
import com.aistock.common.statistics.StatisticsWindow;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.*;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionException;
import org.springframework.transaction.support.TransactionTemplate;

/** Read-only aggregate over ai_usage_event; every window is [from, to) in UTC built from Shanghai dates. */
@Repository public class AiUsageStatisticsRepository {
    private static final String BUSY_SCOPE = "GLOBAL_PAID_MAAS_OPERATIONS";
    private final JdbcTemplate jdbc;private final TransactionTemplate read;
    public AiUsageStatisticsRepository(JdbcTemplate jdbc){this.jdbc=jdbc;read=new TransactionTemplate(new DataSourceTransactionManager(Objects.requireNonNull(jdbc.getDataSource())));read.setReadOnly(true);read.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);read.setTimeout(5);}
    public AiUsageSummary summary(StatisticsWindow w,Instant now){try{return read.execute(s->aggregate(w,now));}catch(DataAccessException|TransactionException e){throw new BusinessException("STATISTICS_UNAVAILABLE","AI用量统计暂不可用，请稍后重试",HttpStatus.SERVICE_UNAVAILABLE);}}
    private AiUsageSummary aggregate(StatisticsWindow w,Instant now){
        var from=Timestamp.from(w.startInclusive());var to=Timestamp.from(w.endExclusive());
        var totals=jdbc.queryForMap("select count(*) as events, coalesce(sum(outcome='SUCCESS'),0) as success, coalesce(sum(outcome='FAILED'),0) as failed, coalesce(sum(outcome='CACHE_HIT'),0) as cache_hits, coalesce(sum(external_request=1),0) as external_requests, coalesce(sum(prompt_tokens is null and completion_tokens is null and total_tokens is null),0) as unknown_tokens, coalesce(sum(prompt_tokens is not null or completion_tokens is not null or total_tokens is not null),0) as known_tokens, sum(prompt_tokens) as prompt_sum, sum(completion_tokens) as completion_sum, sum(total_tokens) as total_sum, coalesce(sum(error_code='AI_BUSY'),0) as busy_rejects from ai_usage_event where occurred_at>=? and occurred_at<?",from,to);
        long events=asLong(totals.get("events"));long success=asLong(totals.get("success"));long failed=asLong(totals.get("failed"));long cacheHits=asLong(totals.get("cache_hits"));long externalRequests=asLong(totals.get("external_requests"));long unknownTokens=asLong(totals.get("unknown_tokens"));long knownTokens=asLong(totals.get("known_tokens"));long busyRejects=asLong(totals.get("busy_rejects"));
        if(success+failed+cacheHits!=events||knownTokens+unknownTokens!=events||externalRequests<success||cacheHits+externalRequests>events)throw new BusinessException("STATISTICS_UNAVAILABLE","AI用量统计暂不可用，请稍后重试",HttpStatus.SERVICE_UNAVAILABLE);
        long limit=asLong(jdbc.queryForObject("select count(*) from prediction_explanation_slot where slot_id=1",Long.class));
        var counts=new LinkedHashMap<String,Long>();for(var kind:KINDS)counts.put(kind,0L);
        jdbc.query("select kind,count(*) as n from ai_usage_event where occurred_at>=? and occurred_at<? group by kind",rs->{var kind=rs.getString("kind");if(counts.containsKey(kind))counts.put(kind,rs.getLong("n"));},from,to);
        var kinds=new ArrayList<CountByKey>();counts.forEach((kind,n)->kinds.add(new CountByKey(kind,count(n))));
        var errorCodes=new ArrayList<CountByKey>();
        jdbc.query("select error_code,count(*) as n from ai_usage_event where occurred_at>=? and occurred_at<? and error_code is not null group by error_code order by n desc,error_code asc",rs->{errorCodes.add(new CountByKey(rs.getString("error_code"),count(rs.getLong("n"))));},from,to);
        var tokens=new TokenUsageSummary(count(knownTokens),count(unknownTokens),tokenSum(totals.get("prompt_sum")),tokenSum(totals.get("completion_sum")),tokenSum(totals.get("total_sum")),unknownTokens>0);
        var concurrency=new Concurrency(count(limit),count(busyRejects),AI_BUSY,BUSY_SCOPE,"prediction_explanation_slot 单槽租约（MaasOperationGate，slot_id=1，租约 50 秒）");
        var unknown=new UnknownNotes("只有外部模型返回 usage 时才记录 token；缺失的 prompt/completion/total 记为 null，不写 0 冒充；已知合计只累加非空值。","token 三项全空的事件数；缓存命中、AI_BUSY 忙拒与 AI_NOT_CONFIGURED 等未调用模型的事件也计入。","cacheHits / events × 100，保留两位小数；窗口内无事件时为 null。","实际发起外部模型调用的事件数（含成功与失败）；CACHE_HIT 与未调用模型的失败不计入。","并发上限来自预测库 prediction_explanation_slot 单槽（MaasOperationGate，slot_id=1）；busyRejects 为窗口内 error_code=AI_BUSY 的失败事件数。","只记录调用元数据；不记录 API key、问题正文、回答正文、邮箱或用户口令。","窗口内无事件时各计数为 0，token 合计与 cacheHitRate 为 null，kinds 各项为 0，errorCodes 为空。");
        return new AiUsageSummary(StatisticsMeta.of(w,now),count(events),count(success),count(failed),count(cacheHits),count(externalRequests),ratio(cacheHits,events),count(unknownTokens),tokens,kinds,errorCodes,concurrency,unknown);
    }
    private static long asLong(Object value){return value==null?0L:((Number)value).longValue();}
    private static String tokenSum(Object value){return value==null?null:count(((Number)value).longValue());}
}
