package com.aistock.user.position;

import com.aistock.common.ApiResponse;
import com.aistock.common.BusinessException;
import com.aistock.common.TraceIds;
import com.aistock.user.session.Identity;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import static com.aistock.user.position.PositionImportRecords.*;

@RestController
@RequestMapping("/api/v1/users/me/positions/imports")
public class PositionImportController {
    private static final int MAX_BODY_BYTES=131072;
    private final PositionImportService service;
    private final ObjectMapper json;

    public PositionImportController(PositionImportService service,ObjectMapper mapper){
        this.service=service;this.json=mapper.copy().enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION).enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
    }

    @PostMapping("/preflight")
    public ApiResponse<Preview> preflight(Authentication auth,HttpServletRequest req){
        var who=owner(auth);query(req);var node=body(req,Set.of("csv"));
        return ok(service.preflight(who,text(node,"csv")),req);
    }

    @PostMapping
    public ApiResponse<Receipt> apply(Authentication auth,HttpServletRequest req){
        var who=owner(auth);query(req);var node=body(req,Set.of("requestId","expectedBookRevision","csv"));
        return ok(service.apply(who,uuid(text(node,"requestId")),revision(text(node,"expectedBookRevision")),text(node,"csv")),req);
    }

    @GetMapping("/operations/{requestId}")
    public ApiResponse<Receipt> operation(Authentication auth,@PathVariable String requestId,HttpServletRequest req){
        var who=owner(auth);query(req);
        return ok(service.operation(who,uuid(requestId)),req);
    }

    private JsonNode body(HttpServletRequest req,Set<String> fields){
        try{
            var bytes=req.getInputStream().readNBytes(MAX_BODY_BYTES+1);
            if(bytes.length>MAX_BODY_BYTES)throw PositionRepository.error("POSITION_IMPORT_TOO_LARGE","导入请求超过大小限制",413);
            var node=json.readTree(bytes);
            if(node==null||!node.isObject())throw malformed();
            var names=new HashSet<String>();
            node.fieldNames().forEachRemaining(names::add);
            if(!names.equals(fields))throw malformed();
            for(String field:fields)text(node,field);
            return node;
        }catch(BusinessException error){throw error;}
        catch(Exception error){throw malformed();}
    }
    private String text(JsonNode node,String field){
        if(!node.path(field).isTextual())throw malformed();
        return node.get(field).asText();
    }
    private UUID uuid(String value){
        if(value==null||!value.matches("[a-fA-F0-9]{8}-[a-fA-F0-9]{4}-[a-fA-F0-9]{4}-[a-fA-F0-9]{4}-[a-fA-F0-9]{12}"))throw malformed();
        return UUID.fromString(value);
    }
    private long revision(String value){
        if(value==null||!value.matches("0|[1-9][0-9]{0,18}"))throw malformed();
        try{return Long.parseLong(value);}catch(NumberFormatException error){throw malformed();}
    }
    private void query(HttpServletRequest req){if(!req.getParameterMap().isEmpty())throw malformed();}
    private Identity owner(Authentication auth){
        if(auth==null||!auth.isAuthenticated()||!(auth.getPrincipal() instanceof Identity identity))
            throw PositionRepository.error("AUTH_REQUIRED","请先登录",401);
        return identity;
    }
    private BusinessException malformed(){return PositionRepository.error("VALIDATION_FAILED","导入请求格式不正确",400);}
    private ApiResponse<Preview> ok(Preview result,HttpServletRequest req){return ApiResponse.success(result,TraceIds.normalize(req.getHeader("X-Trace-Id")));}
    private ApiResponse<Receipt> ok(Receipt result,HttpServletRequest req){return ApiResponse.success(result,TraceIds.normalize(req.getHeader("X-Trace-Id")));}
}
