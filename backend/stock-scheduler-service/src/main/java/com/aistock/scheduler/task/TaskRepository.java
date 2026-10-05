package com.aistock.scheduler.task;
import com.aistock.common.BusinessException;
import java.time.*;
import java.sql.*;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.support.TransactionTemplate;
@Repository public class TaskRepository {
    private final JdbcTemplate jdbc;private final TransactionTemplate tx;
    private static final Set<String> RETRYABLE=Set.of("SOURCE_TIMEOUT","SOURCE_BUSY","SOURCE_UNAVAILABLE","MARKET_REVISION_CONFLICT","ATTEMPT_EXPIRED","REFRESH_RUNNING","VERIFICATION_SOURCE_UNAVAILABLE","VERIFICATION_BUDGET_EXCEEDED","REALIZATION_RAW_UNAVAILABLE");
    public TaskRepository(JdbcTemplate jdbc){this.jdbc=jdbc;this.tx=new TransactionTemplate(new DataSourceTransactionManager(Objects.requireNonNull(jdbc.getDataSource())));}
    public Task create(String instrument,LocalDate target,String key,Instant now) {
        if(instrument==null || !instrument.matches("(SH|SZ)[0-9]{6}") || target==null || target.isBefore(LocalDate.of(1990,1,1)) || target.isAfter(now.atZone(ZoneId.of("Asia/Shanghai")).toLocalDate()) || key==null || !key.matches("[A-Za-z0-9_-]{1,128}"))throw error("TASK_REQUEST_INVALID",HttpStatus.BAD_REQUEST);
        return tx.execute(status->{
            var id=UUID.randomUUID().toString();
            jdbc.update("INSERT INTO scheduled_task(task_id,task_type,instrument_id,target_date,idempotency_key,state,attempt_count,next_at,created_at,updated_at) VALUES (?,'MARKET_REFRESH',?,?,?,'QUEUED',0,?,?,?) ON DUPLICATE KEY UPDATE task_id=task_id",id,instrument,target,key,ts(now),ts(now),ts(now));
            var result=jdbc.queryForObject("SELECT * FROM scheduled_task WHERE idempotency_key=? FOR UPDATE",this::map,key);
            if(!"MARKET_REFRESH".equals(result.taskType())||!instrument.equals(result.instrumentId())||!target.equals(result.targetDate()))throw error("TASK_KEY_CONFLICT",HttpStatus.CONFLICT);
            return result;
        });
    }
    public Task createVerification(String prediction,String instrument,LocalDate target,String rule,String key,Instant now) {
        var local=now.atZone(ZoneId.of("Asia/Shanghai"));var cutoff=local.toLocalDate().minusDays(local.getHour()<20?1:0);
        if(!validVersion(prediction)||instrument==null||!instrument.matches("(SH|SZ)[0-9]{6}")||target==null||target.isBefore(LocalDate.of(1990,1,1))||target.isAfter(cutoff)||!"origin-share-close-v1".equals(rule)||key==null||!key.matches("[A-Za-z0-9_-]{1,128}"))throw error("TASK_REQUEST_INVALID",HttpStatus.BAD_REQUEST);
        return tx.execute(status->{jdbc.update("insert into scheduled_task(task_id,task_type,prediction_id,rule_version,instrument_id,target_date,idempotency_key,state,attempt_count,next_at,created_at,updated_at) values(?,'PREDICTION_VERIFY',?,?,?,?,?,'QUEUED',0,?,?,?) on duplicate key update task_id=task_id",UUID.randomUUID().toString(),prediction,rule,instrument,target,key,ts(now),ts(now),ts(now));var t=jdbc.queryForObject("select * from scheduled_task where idempotency_key=? for update",this::map,key);if(!"PREDICTION_VERIFY".equals(t.taskType())||!prediction.equals(t.predictionId())||!rule.equals(t.ruleVersion())||!instrument.equals(t.instrumentId())||!target.equals(t.targetDate()))throw error("TASK_KEY_CONFLICT",HttpStatus.CONFLICT);return t;});
    }
    public Task createRecheck(String prediction,String instrument,LocalDate target,UUID request,Instant now){if(request==null)throw error("TASK_REQUEST_INVALID",HttpStatus.BAD_REQUEST);return createVerification(prediction,instrument,target,"origin-share-close-v1","recheck-"+prediction+"-"+request+"-origin-share-close-v1",now);}
    public static String verificationKey(PredictionTaskClient.Item item){return "verify-"+item.predictionId()+"-"+item.dueThrough()+"-"+item.ruleVersion();}
    public Claim claim(Instant now) {
        return tx.execute(status->{
            var expired=jdbc.query("SELECT * FROM scheduled_task WHERE state='RUNNING' AND lease_until<=? ORDER BY lease_until LIMIT 100 FOR UPDATE SKIP LOCKED",this::map,ts(now));
            for(var t:expired){
                jdbc.update("UPDATE task_attempt SET state='UNKNOWN',error_code='RESULT_UNKNOWN' WHERE attempt_id=? AND state='RUNNING'",t.currentAttempt());
                jdbc.update("UPDATE scheduled_task SET state='RECONCILING',error_code='RESULT_UNKNOWN',updated_at=? WHERE task_id=?",ts(now),t.taskId());
            }
            var queued=jdbc.query("SELECT * FROM scheduled_task WHERE state IN ('QUEUED','RETRY_WAIT') AND next_at<=? ORDER BY next_at,created_at,task_id LIMIT 1 FOR UPDATE SKIP LOCKED",this::map,ts(now));
            if(queued.isEmpty())return null;
            var t=queued.get(0);var token=UUID.randomUUID().toString();var until=now.plusSeconds("PREDICTION_VERIFY".equals(t.taskType())?120:90).truncatedTo(java.time.temporal.ChronoUnit.MILLIS);
            jdbc.update("UPDATE scheduled_task SET state='RUNNING',attempt_count=attempt_count+1,current_attempt=?,lease_until=?,updated_at=? WHERE task_id=?",token,ts(until),ts(now),t.taskId());
            int ordinal=Objects.requireNonNull(jdbc.queryForObject("SELECT count(*) FROM task_attempt WHERE task_id=?",Integer.class,t.taskId()))+1;
            jdbc.update("INSERT INTO task_attempt(attempt_id,task_id,ordinal,state,started_at,lease_until) VALUES (?,?,?,'RUNNING',?,?)",token,t.taskId(),ordinal,ts(now),ts(until));
            return new Claim(t.taskId(),token,t.instrumentId(),t.targetDate(),until,t.taskType(),t.predictionId(),t.ruleVersion());
        });
    }
    public boolean finish(Claim claim,MarketRefreshClient.Result result,Instant now) {
        return finish(claim,result,now,false);
    }
    public boolean reconcile(Claim claim,MarketRefreshClient.Result result,Instant now) {
        if(result==null || !claim.attemptId().equals(result.operationId()) || "RUNNING".equals(result.state()))return false;
        return finish(claim,result,now,true);
    }
    private boolean finish(Claim claim,MarketRefreshClient.Result result,Instant now,boolean confirmedReceipt) {
        return Boolean.TRUE.equals(tx.execute(status->{
            var t=locked(claim.taskId());
            if(!Set.of("RUNNING","RECONCILING").contains(t.state())||!claim.attemptId().equals(t.currentAttempt())||(!confirmedReceipt && !now.isBefore(t.leaseUntil())))return false;
            String state,error=null,version=null;
            if(result!=null && claim.attemptId().equals(result.operationId()) && "AVAILABLE".equals(result.state()) && validVersion(result.versionId()) && result.errorCode()==null){state="SUCCEEDED";version=result.versionId();}
            else if("MARKET_REFRESH".equals(claim.taskType()) && result!=null && claim.attemptId().equals(result.operationId()) && "LEGITIMATE_EMPTY".equals(result.state()) && validVersion(result.versionId()) && result.errorCode()==null){state="EMPTY";version=result.versionId();}
            else if("PREDICTION_VERIFY".equals(claim.taskType()) && result!=null && claim.attemptId().equals(result.operationId()) && "SKIPPED_NOT_DUE".equals(result.state()) && result.versionId()==null && result.errorCode()==null){state="SKIPPED";}
            else {
                state="FAILED";
                error=result!=null && claim.attemptId().equals(result.operationId()) && "FAILED".equals(result.state()) && result.errorCode()!=null && result.errorCode().matches("[A-Z0-9_]{1,64}")?result.errorCode():"SOURCE_INVALID";
            }
            jdbc.update("UPDATE task_attempt SET state=?,version_id=?,error_code=?,finished_at=? WHERE attempt_id=? AND state IN ('RUNNING','UNKNOWN')",state,version,error,ts(now),claim.attemptId());
            if(error!=null && RETRYABLE.contains(error))transitionFailure(t,error,now);
            else jdbc.update("UPDATE scheduled_task SET state=?,version_id=?,error_code=?,current_attempt=NULL,lease_until=NULL,updated_at=? WHERE task_id=?",state,version,error,ts(now),t.taskId());
            return true;
        }));
    }
    private void transitionFailure(Task t,String code,Instant now) {
        boolean retry=t.attemptCount()<3;
        jdbc.update("UPDATE scheduled_task SET state=?,error_code=?,current_attempt=NULL,lease_until=NULL,next_at=?,updated_at=? WHERE task_id=?",retry?"RETRY_WAIT":"FAILED",code,ts(now.plusSeconds(t.attemptCount()==1?60:120)),ts(now),t.taskId());
    }
    public Task retry(String id,Instant now) {
        return tx.execute(status->{var t=locked(id);if(!"FAILED".equals(t.state()))throw error("TASK_STATE_CONFLICT",HttpStatus.CONFLICT);
            jdbc.update("UPDATE scheduled_task SET state='QUEUED',attempt_count=0,error_code=NULL,version_id=NULL,next_at=?,updated_at=? WHERE task_id=?",ts(now),ts(now),id);return get(id);});
    }
    public Task cancel(String id,Instant now) {
        return tx.execute(status->{var t=locked(id);if(!Set.of("QUEUED","RETRY_WAIT").contains(t.state()))throw error("TASK_STATE_CONFLICT",HttpStatus.CONFLICT);
            jdbc.update("UPDATE scheduled_task SET state='CANCELLED',updated_at=? WHERE task_id=?",ts(now),id);return get(id);});
    }
    public void enqueueDaily(List<String> instruments,Instant now) {
        var local=now.atZone(ZoneId.of("Asia/Shanghai"));var due=local.getHour()<20?local.toLocalDate().minusDays(1):local.toLocalDate();
        for(var id:instruments){
            if(!id.matches("(SH|SZ)[0-9]{6}"))throw error("TASK_REQUEST_INVALID",HttpStatus.BAD_REQUEST);
            tx.executeWithoutResult(status->{
                jdbc.update("INSERT INTO market_update_plan(instrument_id,enabled) VALUES (?,true) ON DUPLICATE KEY UPDATE enabled=true",id);
                var last=jdbc.query("SELECT last_target FROM market_update_plan WHERE instrument_id=? FOR UPDATE",(rs,n)->rs.getDate(1)==null?null:rs.getDate(1).toLocalDate(),id).get(0);
                if(last==null||last.isBefore(due)){
                    create(id,due,"daily-"+id+"-"+due,now);
                    jdbc.update("UPDATE market_update_plan SET last_target=? WHERE instrument_id=?",due,id);
                }
            });
        }
    }
    public Task get(String id){validateId(id);var rows=jdbc.query("SELECT * FROM scheduled_task WHERE task_id=?",this::map,id);if(rows.isEmpty())throw error("TASK_NOT_FOUND",HttpStatus.NOT_FOUND);return rows.get(0);}
    private Task locked(String id){validateId(id);var rows=jdbc.query("SELECT * FROM scheduled_task WHERE task_id=? FOR UPDATE",this::map,id);if(rows.isEmpty())throw error("TASK_NOT_FOUND",HttpStatus.NOT_FOUND);return rows.get(0);}
    public List<Claim> pendingReceipts(){
        return jdbc.query("SELECT * FROM scheduled_task WHERE state IN ('RUNNING','RECONCILING') ORDER BY updated_at LIMIT 20", (rs,n)->new Claim(rs.getString("task_id"),rs.getString("current_attempt"),rs.getString("instrument_id"),rs.getDate("target_date").toLocalDate(),rs.getTimestamp("lease_until").toInstant(),rs.getString("task_type"),rs.getString("prediction_id"),rs.getString("rule_version")));
    }
    public List<Task> list(){return jdbc.query("SELECT * FROM scheduled_task ORDER BY created_at DESC,task_id LIMIT 100",this::map);}
    public List<Map<String,Object>> attempts(String id){get(id);return jdbc.queryForList("SELECT attempt_id,ordinal,state,started_at,lease_until,finished_at,version_id,error_code FROM task_attempt WHERE task_id=? ORDER BY ordinal LIMIT 100",id);}
    private Task map(ResultSet r,int n)throws SQLException {
        return new Task(r.getString("task_id"),r.getString("instrument_id"),r.getDate("target_date").toLocalDate(),r.getString("state"),r.getInt("attempt_count"),r.getString("current_attempt"),instant(r,"lease_until"),r.getString("version_id"),r.getString("error_code"),instant(r,"next_at"),instant(r,"created_at"),instant(r,"updated_at"),r.getString("task_type"),r.getString("prediction_id"),r.getString("rule_version"));
    }
    private Instant instant(ResultSet r,String name)throws SQLException{var t=r.getTimestamp(name);return t==null?null:t.toInstant();}
    private Timestamp ts(Instant value){return Timestamp.from(value.truncatedTo(java.time.temporal.ChronoUnit.MILLIS));}
    private boolean validVersion(String id){return id!=null&&id.matches("[a-f0-9]{8}(-[a-f0-9]{4}){3}-[a-f0-9]{12}");}
    private void validateId(String id){if(!validVersion(id))throw error("TASK_REQUEST_INVALID",HttpStatus.BAD_REQUEST);}
    private BusinessException error(String code,HttpStatus status){return new BusinessException(code,"任务请求或状态不符合当前操作条件",status);}
    public record Task(String taskId,String instrumentId,LocalDate targetDate,String state,int attemptCount,String currentAttempt,Instant leaseUntil,String versionId,String errorCode,Instant nextAt,Instant createdAt,Instant updatedAt,String taskType,String predictionId,String ruleVersion){}
    public record Claim(String taskId,String attemptId,String instrumentId,LocalDate targetDate,Instant leaseUntil,String taskType,String predictionId,String ruleVersion){}
}
