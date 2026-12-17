package com.aistock.prediction.modelcatalog;

import com.aistock.common.BusinessException;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Set;
import org.springframework.http.HttpStatus;
import org.springframework.util.MultiValueMap;

/**
 * Exact query contract for {@code GET /api/v1/admin/model-audits}: only
 * {@code traceId} (optional, at most 64 characters, no control characters) and
 * {@code limit} (1-50, default 20) are accepted. {@code traceId} is matched
 * against {@code operation_id} by the repository.
 */
public record ModelAuditQuery(String traceId,int limit) {
    public static final int DEFAULT_LIMIT=20;
    public static final int MAX_LIMIT=50;

    public static ModelAuditQuery parse(MultiValueMap<String,String> query,HttpServletRequest request){
        if(query==null)throw invalid();
        for(var entry:query.entrySet()){
            if(!Set.of("traceId","limit").contains(entry.getKey())||entry.getValue()==null
                    ||entry.getValue().size()!=1||entry.getValue().get(0)==null)throw invalid();
        }
        String traceId=normalizeTrace(query.get("traceId")==null?null:query.getFirst("traceId"));
        int limit=DEFAULT_LIMIT;
        if(query.containsKey("limit")){
            String raw=query.getFirst("limit");
            if(raw==null||!raw.matches("[1-9][0-9]?"))throw invalid();
            limit=Integer.parseInt(raw);
            if(limit>MAX_LIMIT)throw invalid();
        }
        try{
            if(request!=null&&request.getInputStream().read()!=-1)throw invalid();
        }catch(java.io.IOException error){throw invalid();}
        return new ModelAuditQuery(traceId,limit);
    }

    /** Normalizes an optional operation/trace filter; blank means "no filter". */
    public static String normalizeTrace(String raw){
        if(raw==null)return null;
        if(raw.length()>64||raw.chars().anyMatch(Character::isISOControl))throw invalid();
        String value=raw.strip();
        return value.isEmpty()?null:value;
    }

    public static BusinessException invalid(){
        return new BusinessException("VALIDATION_FAILED",
                "模型审计查询参数不正确：traceId 最多64个字符且不能包含控制字符，limit 取1—50",
                HttpStatus.BAD_REQUEST);
    }
}
