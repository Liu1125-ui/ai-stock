package com.aistock.user.admin;
import com.aistock.common.TraceIds;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionSynchronizationManager;
public final class AuditRepository {
    private final JdbcTemplate jdbc;
    public AuditRepository(JdbcTemplate jdbc){this.jdbc=jdbc;}
    public void success(UUID operator,UUID target,String action,String trace,Instant now){
        if(!TransactionSynchronizationManager.isActualTransactionActive())throw new IllegalStateException("Audit requires transaction");
        jdbc.update("insert into user_audit(audit_id,operator_id,target_id,action,result,trace_id,occurred_at) values(?,?,?,?,'SUCCESS',?,?)",
                UUID.randomUUID().toString(),operator==null?null:operator.toString(),target.toString(),action,TraceIds.normalize(trace),Timestamp.from(now));
    }
    /**
     * Administrator read projection. Selects only whitelisted columns, orders
     * newest first and optionally applies an exact trace filter. No email,
     * credential, token or raw request/response column is touched.
     */
    public List<AuditView> list(String traceId,int limit){return list(traceId,null,limit);}

    /**
     * Administrator read projection. Selects only whitelisted columns, orders
     * newest first and optionally applies an exact trace filter and/or exact
     * target filter (for example an announcement id). No email, credential,
     * token or raw request/response column is touched.
     */
    public List<AuditView> list(String traceId,String targetId,int limit){
        var args=new ArrayList<Object>();
        var conditions=new ArrayList<String>();
        if(traceId!=null){conditions.add("trace_id=?");args.add(traceId);}
        if(targetId!=null){conditions.add("target_id=?");args.add(targetId);}
        String where=conditions.isEmpty()?"":" where "+String.join(" and ",conditions);
        args.add(limit);
        return List.copyOf(jdbc.query(
                "select audit_id,operator_id,target_id,action,result,trace_id,occurred_at from user_audit"+where+" order by occurred_at desc,audit_id desc limit ?",
                (r,n)->new AuditView(r.getString("audit_id"),r.getString("operator_id"),r.getString("target_id"),
                        r.getString("action"),r.getString("result"),r.getString("trace_id"),
                        r.getTimestamp("occurred_at").toInstant(),AuditView.SOURCE),
                args.toArray()));
    }
}
