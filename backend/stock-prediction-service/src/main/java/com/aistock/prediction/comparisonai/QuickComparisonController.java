package com.aistock.prediction.comparisonai;

import com.aistock.common.*;
import com.aistock.prediction.aiusage.AiUsageRecorder;
import com.aistock.prediction.aiusage.AiUsageRecords;
import com.aistock.prediction.explanation.MaasClient;
import com.aistock.prediction.maas.MaasOperationGate;
import com.aistock.prediction.modelcatalog.ModelRecords.Actor;
import com.fasterxml.jackson.databind.*;
import java.time.*;
import java.util.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

@RestController
public class QuickComparisonController {
    private final JdbcTemplate db;
    private final ObjectMapper json;
    private final MaasClient ai;
    private final boolean enabled;
    private final AiUsageRecorder usage;
    private final MaasOperationGate gate;
    public QuickComparisonController(JdbcTemplate db,ObjectMapper json,MaasClient ai,boolean enabled){
        this(db,json,ai,enabled,AiUsageRecorder.noop(),null);
    }
    @Autowired
    public QuickComparisonController(JdbcTemplate db,ObjectMapper json,MaasClient ai,
            @Value("${aistock.comparison-ai.enabled:false}") boolean enabled,AiUsageRecorder usage){
        this(db,json,ai,enabled,usage,db!=null&&db.getDataSource()!=null?new MaasOperationGate(db):null);
    }
    QuickComparisonController(JdbcTemplate db,ObjectMapper json,MaasClient ai,boolean enabled,AiUsageRecorder usage,MaasOperationGate gate){
        this.db=db; this.json=json; this.ai=ai; this.enabled=enabled; this.usage=usage; this.gate=gate;
    }
    public record Series(String id,String provider,String version,List<Double> prices){}
    public record Snapshot(UUID ticket,String period,List<LocalDate> days,List<Series> stocks){}
    public record Explain(UUID ticket){}
    private String owner(Authentication auth){
        if(auth==null||!auth.isAuthenticated()||!(auth.getPrincipal() instanceof Actor actor))
            throw new BusinessException("AUTH_REQUIRED","请先登录",HttpStatus.UNAUTHORIZED);
        return actor.userId().toString();
    }
    private static void require(boolean ok){
        if(!ok)throw ComparisonAiFacts.invalid();
    }
    static void validate(Snapshot s){
        require(s!=null&&s.ticket()!=null&&s.period()!=null&&Set.of("3M","6M","1Y").contains(s.period()));
        require(s.days()!=null&&s.days().size()>=2&&s.days().size()<=300);
        LocalDate previous=null;
        for(var day:s.days()){
            require(day!=null&&day.getDayOfWeek().getValue()<=5&&(previous==null||day.isAfter(previous)));
            previous=day;
        }
        require(!previous.isAfter(LocalDate.now(ZoneId.of("Asia/Shanghai")))&&!s.days().get(0).isBefore(previous.minusYears(1)));
        require(s.stocks()!=null&&s.stocks().size()>=2&&s.stocks().size()<=3);
        var ids=new HashSet<String>();
        for(var row:s.stocks()){
            require(row!=null&&row.id()!=null&&row.id().matches("(SH|SZ)[0-9]{6}|HK00700|HK09988")&&ids.add(row.id()));
            require(row.provider()!=null&&row.provider().matches("[a-zA-Z0-9_.-]{1,64}")&&row.version()!=null&&row.version().matches("[a-zA-Z0-9_.:-]{1,128}"));
            require(row.prices()!=null&&row.prices().size()==s.days().size());
            for(var v:row.prices())require(v!=null&&v>=0.000001&&v<=100000000);
        }
    }
    private ApiResponse<?> ok(Object data,String trace){return ApiResponse.success(data,TraceIds.normalize(trace));}
    public ApiResponse<?> save(Authentication auth,Snapshot snapshot){return save(auth,snapshot,null);}
    @PostMapping("/api/v1/comparisons/quick")
    public ApiResponse<?> save(Authentication auth,@RequestBody Snapshot snapshot,@RequestHeader(value="X-Trace-Id",required=false) String trace){
        String user=owner(auth);
        validate(snapshot);
        String ticket=snapshot.ticket().toString();
        db.update("INSERT INTO quick_comparison(owner_id,ticket,snapshot) VALUES(?,?,?) ON DUPLICATE KEY UPDATE ticket=ticket",
                user,ticket,json.valueToTree(snapshot).toString());
        require(snapshot.equals(read(user,ticket)));
        return ok(ticket,trace);
    }
    private Snapshot read(String user,String ticket){
        var list=db.queryForList("SELECT snapshot FROM quick_comparison WHERE owner_id=? AND ticket=?",String.class,user,ticket);
        require(list.size()==1);
        try{return json.readValue(list.get(0),Snapshot.class);}
        catch(Exception e){throw ComparisonAiFacts.invalid();}
    }
    public ApiResponse<?> history(Authentication auth){return history(auth,null);}
    @GetMapping("/api/v1/comparisons/quick")
    public ApiResponse<?> history(Authentication auth,@RequestHeader(value="X-Trace-Id",required=false) String trace){
        var rows=db.query("""
            SELECT created_at,snapshot,ai_state,explanation,model,
              IFNULL(ai_started<CURRENT_TIMESTAMP(3)-INTERVAL 10 MINUTE,0)
            FROM quick_comparison WHERE owner_id=? ORDER BY created_at DESC,ticket DESC LIMIT 30
            """,(rs,n)->{
                var row=json.createObjectNode();
                row.put("created",rs.getTimestamp(1).toInstant().toString());
                String state=rs.getString(3);
                row.put("state","RUNNING".equals(state)&&rs.getBoolean(6)?"UNKNOWN":state);
                row.put("model",rs.getString(5));
                try{
                    row.set("snapshot",json.readTree(rs.getString(2)));
                    if(rs.getString(4)!=null)row.set("answer",json.readTree(rs.getString(4)));
                }catch(java.io.IOException e){throw ComparisonAiFacts.invalid();}
                return row;
            },owner(auth));
        return ok(Map.of("items",rows,"enabled",enabled&&ai.enabled()),trace);
    }
    static Map<String,String> facts(Snapshot s){
        var facts=new LinkedHashMap<String,String>();
        facts.put("STOCKS","股票："+String.join("、",s.stocks().stream().map(Series::id).toList()));
        facts.put("REQUEST_RANGE","所选周期："+s.period());
        facts.put("ACTUAL_RANGE","共同交易日："+s.days().get(0)+" 至 "+s.days().get(s.days().size()-1)+"，共 "+s.days().size()+" 天");
        var returns=new ArrayList<String>();var draws=new ArrayList<String>();
        for(var r:s.stocks()){
            double peak=0, draw=0;
            for(double p:r.prices()){peak=Math.max(peak,p);draw=Math.max(draw,1-p/peak);}
            returns.add(String.format(Locale.ROOT,"%s %+.2f%%",r.id(),100*(r.prices().get(r.prices().size()-1)/r.prices().get(0)-1)));
            draws.add(String.format(Locale.ROOT,"%s %.2f%%",r.id(),100*draw));
        }
        facts.put("RETURN_RELATIONS","区间价格涨跌幅："+String.join("，",returns));
        facts.put("DRAWDOWN_RELATIONS","共同交易日最大回撤幅度："+String.join("，",draws));
        facts.put("VOL_RELATIONS","最大回撤反映从此前高点到随后低点的跌幅，不等于年化波动率");
        facts.put("BASIS_LIMIT","采用本币未复权收盘价，未调整分红、拆股与汇率");
        facts.put("VOLUME_RELATIONS","该快照未保留成交量，不能比较量能");
        facts.put("DATA_LIMIT","只统计共同交易日，可能遗漏其他日期的波动");
        facts.put("HISTORY_LIMIT","依据用户端提交并保存的快速对比快照，未向行情服务二次核验，且不随行情更新");
        facts.put("FRESHNESS_LIMIT","历史表现不代表未来收益");
        return facts;
    }
    public ApiResponse<?> explain(Authentication auth,Explain input){return explain(auth,input,null);}
    @PostMapping("/api/v1/comparison-explanations/quick")
    public ApiResponse<?> explain(Authentication auth,@RequestBody(required=false) Explain input,@RequestHeader(value="X-Trace-Id",required=false) String trace){
        try(var attempt=usage.attempt(AiUsageRecords.QUICK_COMPARISON)){
            try{
                String user=owner(auth);
                require(input!=null&&input.ticket()!=null);
                String ticket=input.ticket().toString();
                var saved=read(user,ticket);
                validate(saved);
                if(!enabled||!ai.enabled()){attempt.failure(AiUsageRecords.AI_NOT_CONFIGURED);throw ComparisonAiFacts.invalid();}
                String model=ai.model();
                if(model!=null&&model.length()>160)model=model.substring(0,160);
                // Enforce global single-slot paid MaaS concurrency gate before taking RUNNING state.
                boolean acquired=false;
                if(gate!=null){
                    gate.lockAndAcquire("QUICK_COMPARISON",input.ticket(),Instant.now());
                    acquired=true;
                }
                try{
                    int claimed=db.update("""
                        UPDATE quick_comparison
                        SET ai_state='RUNNING',ai_started=CURRENT_TIMESTAMP(3),model=?
                        WHERE owner_id=? AND ticket=? AND (ai_state IN ('NONE','FAILED') OR (ai_state='RUNNING' AND ai_started<CURRENT_TIMESTAMP(3)-INTERVAL 10 MINUTE))
                        """,model,user,ticket);
                    if(claimed!=1){
                        if(isDone(user,ticket))attempt.cacheHit();
                        return ok(ticket,trace);
                    }
                    try{
                        var values=facts(saved);
                        var answer=ComparisonAiTemplate.render(ai.generateComparison(values),new ComparisonAiFacts.Facts(values,null,null),json);
                        db.update("UPDATE quick_comparison SET ai_state='DONE',explanation=? WHERE owner_id=? AND ticket=?",answer.toString(),user,ticket);
                    }catch(RuntimeException e){
                        db.update("UPDATE quick_comparison SET ai_state='FAILED' WHERE owner_id=? AND ticket=? AND ai_state='RUNNING'",user,ticket);
                        throw e;
                    }
                    return ok(ticket,trace);
                }finally{
                    if(acquired)gate.release("QUICK_COMPARISON",input.ticket());
                }
            }catch(BusinessException e){attempt.failure(e.code());throw e;}
            catch(RuntimeException e){attempt.failure(AiUsageRecords.AI_UNAVAILABLE);throw e;}
        }
    }
    /** Cache-hit check after losing the state transition; a read failure must not change the business response. */
    private boolean isDone(String user,String ticket){
        try{return "DONE".equals(db.queryForObject("SELECT ai_state FROM quick_comparison WHERE owner_id=? AND ticket=?",String.class,user,ticket));}
        catch(RuntimeException e){return false;}
    }
}
