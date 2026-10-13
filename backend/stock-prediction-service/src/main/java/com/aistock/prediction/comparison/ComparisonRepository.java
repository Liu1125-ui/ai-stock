package com.aistock.prediction.comparison;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import java.sql.Timestamp;
import java.time.*;
import java.util.*;
import static com.aistock.prediction.comparison.ComparisonRecords.*;

/** All transactions and records belong to MS03. Never holds a transaction over HTTP. */
public final class ComparisonRepository {
    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final TransactionTemplate tx;
    public record Claim(boolean execute,UUID generation,Operation operation,boolean created) {}
    public record Page(List<JsonNode> items,String upper,String nextBefore) {}
    public ComparisonRepository(JdbcTemplate jdbc,ObjectMapper mapper) {
        this.jdbc=jdbc;this.mapper=mapper;
        tx=new TransactionTemplate(new DataSourceTransactionManager(Objects.requireNonNull(jdbc.getDataSource())));
        tx.setTimeout(5);
    }
    public Operation replay(UUID owner,Input input,Instant now) {
        var rows=rows(owner,input.requestId(),false);
        if(rows.isEmpty())return null;
        fingerprint(rows.get(0),input);
        return receipt(rows.get(0),now);
    }
    public Claim claim(UUID owner,Input input,Instant now) {
        return tx.execute(status->{
            int inserted=jdbc.update("INSERT IGNORE INTO stock_comparison_operation(owner_id,request_id,fingerprint,input_json,state,created_at) VALUES(?,?,?,?,'RUNNING',?)",owner.toString(),input.requestId().toString(),input.fingerprint(),json(input),ts(now));
            var row=rows(owner,input.requestId(),true).get(0);
            fingerprint(row,input);
            var prior=receipt(row,now);
            if(inserted==0&&(!prior.state().equals("RUNNING")||!prior.expired()))return new Claim(false,null,prior,false);
            var generation=UUID.randomUUID();
            jdbc.update("UPDATE stock_comparison_operation SET lease_generation=?,lease_until=? WHERE owner_id=? AND request_id=?",generation.toString(),ts(now.plusSeconds(45)),owner.toString(),input.requestId().toString());
            return new Claim(true,generation,receipt(rows(owner,input.requestId(),false).get(0),now),inserted==1);
        });
    }
    public Operation complete(UUID owner,Input input,UUID generation,Calculation calculation,List<JsonNode> sources,Instant now) {
        return tx.execute(status->{
            var row=ownedLease(owner,input,generation,now);
            UUID id=UUID.randomUUID();
            ObjectNode result=mapper.valueToTree(calculation);
            result.put("comparisonId",id.toString()).put("createdAt",now.toString()).put("snapshotLabel","历史快照");
            var summary=result.deepCopy();
            summary.remove(List.of("sourceRefs","sourceHash"));
            summary.path("stocks").forEach(stock->((ObjectNode)stock).remove(List.of("chart","dataIssues")));
            jdbc.update("INSERT INTO stock_comparison_result(comparison_id,owner_id,result_json,summary_json,source_snapshots_json,source_hash,created_at) VALUES(?,?,?,?,?,?,?)",id.toString(),owner.toString(),json(result),json(summary),json(sources),calculation.sourceHash(),ts(now));
            int updated=jdbc.update("UPDATE stock_comparison_operation SET state='SUCCEEDED',result_id=?,lease_until=NULL,error_code=NULL WHERE owner_id=? AND request_id=? AND state='RUNNING' AND lease_generation=? AND lease_until>?",id.toString(),owner.toString(),input.requestId().toString(),generation.toString(),ts(now));
            if(updated!=1)throw ComparisonErrors.conflict();
            return receipt(rows(owner,input.requestId(),false).get(0),now);
        });
    }
    public Operation fail(UUID owner,Input input,UUID generation,String error,Instant now) {
        return tx.execute(status->{
            ownedLease(owner,input,generation,now);
            String safe=error!=null&&error.matches("[A-Z0-9_]{1,64}")?error:"COMPARISON_MARKET_UNAVAILABLE";
            int updated=jdbc.update("UPDATE stock_comparison_operation SET state='FAILED',error_code=?,lease_until=NULL WHERE owner_id=? AND request_id=? AND state='RUNNING' AND lease_generation=? AND lease_until>?",safe,owner.toString(),input.requestId().toString(),generation.toString(),ts(now));
            if(updated!=1)throw ComparisonErrors.conflict();
            return receipt(rows(owner,input.requestId(),false).get(0),now);
        });
    }
    private Map<String,Object> ownedLease(UUID owner,Input input,UUID generation,Instant now) {
        var found=rows(owner,input.requestId(),true);
        if(found.isEmpty())throw ComparisonErrors.conflict();
        var row=found.get(0);fingerprint(row,input);
        if(!"RUNNING".equals(row.get("state"))||generation==null||!generation.toString().equals(row.get("lease_generation"))||row.get("lease_until")==null||!now.isBefore(instant(row.get("lease_until"))))throw ComparisonErrors.conflict();
        return row;
    }
    public Operation operation(UUID owner,UUID requestId,Instant now) {
        var found=rows(owner,requestId,false);
        if(found.isEmpty())throw ComparisonErrors.missing();
        return receipt(found.get(0),now);
    }
    public JsonNode get(UUID owner,UUID id) {
        var found=jdbc.queryForList("SELECT result_json FROM stock_comparison_result WHERE owner_id=? AND comparison_id=?",String.class,owner.toString(),id.toString());
        if(found.isEmpty())throw ComparisonErrors.missing();
        return parse(found.get(0));
    }
    public Page list(UUID owner,String before,String upper) {
        if(before!=null&&upper==null)throw ComparisonErrors.invalid();
        Long b=number(before),u=number(upper);
        if(b!=null&&b>u)throw ComparisonErrors.invalid();
        if(u==null)u=jdbc.queryForObject("SELECT MAX(sequence_id) FROM stock_comparison_result WHERE owner_id=?",Long.class,owner.toString());
        if(u==null)return new Page(List.of(),null,null);
        var found=b==null?jdbc.queryForList("SELECT sequence_id,summary_json FROM stock_comparison_result WHERE owner_id=? AND sequence_id<=? ORDER BY sequence_id DESC LIMIT 11",owner.toString(),u):jdbc.queryForList("SELECT sequence_id,summary_json FROM stock_comparison_result WHERE owner_id=? AND sequence_id<=? AND sequence_id<? ORDER BY sequence_id DESC LIMIT 11",owner.toString(),u,b);
        var items=new ArrayList<JsonNode>();
        for(var row:found.subList(0,Math.min(10,found.size())))items.add(parse((String)row.get("summary_json")));
        String next=found.size()>10?found.get(9).get("sequence_id").toString():null;
        return new Page(List.copyOf(items),u.toString(),next);
    }
    private Long number(String value) {if(value==null)return null;try{if(!value.matches("[1-9][0-9]{0,18}"))throw ComparisonErrors.invalid();return Long.parseLong(value);}catch(NumberFormatException e){throw ComparisonErrors.invalid();}}
    private List<Map<String,Object>> rows(UUID owner,UUID id,boolean lock) {return jdbc.queryForList("SELECT * FROM stock_comparison_operation WHERE owner_id=? AND request_id=?"+(lock?" FOR UPDATE":""),owner.toString(),id.toString());}
    private void fingerprint(Map<String,Object> row,Input input){if(!input.fingerprint().equals(row.get("fingerprint")))throw ComparisonErrors.conflict();}
    private Operation receipt(Map<String,Object> row,Instant now) {
        var lease=row.get("lease_until")==null?null:instant(row.get("lease_until"));
        return new Operation(UUID.fromString(row.get("request_id").toString()),row.get("state").toString(),row.get("result_id")==null?null:UUID.fromString(row.get("result_id").toString()),(String)row.get("error_code"),lease,"RUNNING".equals(row.get("state"))&&(lease==null||!now.isBefore(lease)));
    }
    private JsonNode parse(String value){try{return mapper.readTree(value);}catch(Exception e){throw ComparisonErrors.unavailable();}}
    private String json(Object value){try{var bytes=mapper.writeValueAsBytes(value);if(bytes.length>2097152)throw ComparisonErrors.invalid();return new String(bytes,java.nio.charset.StandardCharsets.UTF_8);}catch(com.aistock.common.BusinessException e){throw e;}catch(Exception e){throw ComparisonErrors.invalid();}}
    private Timestamp ts(Instant instant){return Timestamp.from(instant);}
    private Instant instant(Object value){return value instanceof Timestamp t?t.toInstant():((LocalDateTime)value).toInstant(ZoneOffset.UTC);}
}

