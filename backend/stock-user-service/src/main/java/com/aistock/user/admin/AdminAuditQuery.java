package com.aistock.user.admin;

import com.aistock.common.BusinessException;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Set;
import org.springframework.http.HttpStatus;
import org.springframework.util.MultiValueMap;

/**
 * Exact query contract for {@code GET /api/v1/admin/audits}: only
 * {@code traceId} / {@code targetId} (optional, at most 64 characters, no
 * control characters) and {@code limit} (1-50, default 20) are accepted.
 * {@code targetId} filters user audits by their target (for example an
 * announcement id); model audits are queried by operation id on their own
 * endpoint. Unknown, duplicated or empty-bodied-invalid requests are rejected
 * without touching the repository.
 */
public record AdminAuditQuery(String traceId,String targetId,int limit) {
    public static final int DEFAULT_LIMIT=20;
    public static final int MAX_LIMIT=50;
    public AdminAuditQuery(String traceId,int limit){this(traceId,null,limit);}

    public static AdminAuditQuery parse(MultiValueMap<String,String> query,HttpServletRequest request){
        if(query==null)throw invalid();
        for(var entry:query.entrySet()){
            if(!Set.of("traceId","targetId","limit").contains(entry.getKey())||entry.getValue()==null
                    ||entry.getValue().size()!=1||entry.getValue().get(0)==null)throw invalid();
        }
        String traceId=normalizeTrace(query.get("traceId")==null?null:query.getFirst("traceId"));
        String targetId=normalizeTarget(query.get("targetId")==null?null:query.getFirst("targetId"));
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
        return new AdminAuditQuery(traceId,targetId,limit);
    }

    /** Normalizes an optional trace filter; blank means "no trace filter". */
    public static String normalizeTrace(String raw){
        if(raw==null)return null;
        if(raw.length()>64||raw.chars().anyMatch(Character::isISOControl))throw invalid();
        String value=raw.strip();
        return value.isEmpty()?null:value;
    }

    /** Normalizes an optional target filter; blank means "no target filter". */
    public static String normalizeTarget(String raw){
        if(raw==null)return null;
        if(raw.length()>64||raw.chars().anyMatch(Character::isISOControl))throw invalid();
        String value=raw.strip();
        return value.isEmpty()?null:value;
    }

    public static void validate(String traceId,int limit){
        validate(traceId,null,limit);
    }

    public static void validate(String traceId,String targetId,int limit){
        if(limit<1||limit>MAX_LIMIT||traceId!=null
                &&(traceId.length()>64||traceId.chars().anyMatch(Character::isISOControl))
                ||targetId!=null&&(targetId.length()>64||targetId.chars().anyMatch(Character::isISOControl)))throw invalid();
    }

    public static BusinessException invalid(){
        return new BusinessException("VALIDATION_FAILED",
                "审计查询参数不正确：traceId/targetId 最多64个字符且不能包含控制字符，limit 取1—50",
                HttpStatus.BAD_REQUEST);
    }
}
