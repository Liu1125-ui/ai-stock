package com.aistock.user.learning;

import com.aistock.common.ApiResponse;
import com.aistock.common.BusinessException;
import com.aistock.common.TraceIds;
import com.aistock.user.session.Identity;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Set;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import static com.aistock.user.learning.LearningRecords.*;

/** 01 使用偏好接口：本人会话、严格 JSON、无 query。 */
@RestController
@RequestMapping("/api/v1/users/me/preferences")
public class PreferenceController {
    private static final int MAX_BODY_BYTES=2048;
    private final PreferenceService preferences;
    private final ObjectMapper json;

    public PreferenceController(PreferenceService preferences,ObjectMapper mapper){
        this.preferences=preferences;
        this.json=mapper.copy().enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION).enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
    }

    @GetMapping
    public ApiResponse<PreferenceView> view(Authentication auth,HttpServletRequest request){
        Identity who=owner(auth);noQuery(request);
        return ok(preferences.view(who.userId()),request);
    }

    @PutMapping
    public ApiResponse<PreferenceView> save(Authentication auth,HttpServletRequest request){
        Identity who=owner(auth);noQuery(request);
        JsonNode node=body(request,false);
        exactFields(node,Set.of("homeMode","explanationStyle","revision"));
        String homeMode=text(node,"homeMode");
        String explanationStyle=text(node,"explanationStyle");
        long revision=longValue(node,"revision");
        return ok(preferences.save(who.userId(),homeMode,explanationStyle,revision),request);
    }

    @PostMapping("/skip")
    public ApiResponse<PreferenceView> skip(Authentication auth,HttpServletRequest request){
        Identity who=owner(auth);noQuery(request);
        JsonNode node=body(request,true);
        if(node!=null)exactFields(node,Set.of());
        return ok(preferences.skip(who.userId()),request);
    }

    @PostMapping("/reset")
    public ApiResponse<PreferenceView> reset(Authentication auth,HttpServletRequest request){
        Identity who=owner(auth);noQuery(request);
        JsonNode node=body(request,false);
        exactFields(node,Set.of("revision"));
        long revision=longValue(node,"revision");
        return ok(preferences.reset(who.userId(),revision),request);
    }

    private JsonNode body(HttpServletRequest request,boolean allowEmpty){
        try{
            byte[] bytes=request.getInputStream().readNBytes(MAX_BODY_BYTES+1);
            if(bytes.length>MAX_BODY_BYTES)throw new BusinessException("PAYLOAD_TOO_LARGE","请求体超过大小限制",HttpStatus.PAYLOAD_TOO_LARGE);
            if(bytes.length==0||new String(bytes,StandardCharsets.UTF_8).trim().isEmpty()){
                if(allowEmpty)return null;
                throw malformed();
            }
            JsonNode node=json.readTree(bytes);
            if(node==null||!node.isObject())throw malformed();
            return node;
        }catch(BusinessException error){throw error;}
        catch(Exception error){throw malformed();}
    }
    private static void exactFields(JsonNode node,Set<String> allowed){
        var names=new HashSet<String>();
        node.fieldNames().forEachRemaining(names::add);
        if(names.size()!=node.size()||!allowed.equals(names))throw malformed();
    }
    private static String text(JsonNode node,String field){
        JsonNode value=node.get(field);
        if(value==null||!value.isTextual()||value.asText().isBlank()||value.asText().length()>24)throw malformed();
        return value.asText();
    }
    private static long longValue(JsonNode node,String field){
        JsonNode value=node.get(field);
        if(value==null||!value.isIntegralNumber()||!value.canConvertToLong())throw malformed();
        return value.longValue();
    }
    private static Identity owner(Authentication auth){
        if(auth==null||!auth.isAuthenticated()||!(auth.getPrincipal() instanceof Identity identity))
            throw new BusinessException("AUTH_REQUIRED","请先登录",HttpStatus.UNAUTHORIZED);
        return identity;
    }
    private static void noQuery(HttpServletRequest request){if(!request.getParameterMap().isEmpty())throw malformed();}
    private static BusinessException malformed(){return new BusinessException("VALIDATION_FAILED","偏好请求格式不正确",HttpStatus.BAD_REQUEST);}
    private static <T> ApiResponse<T> ok(T data,HttpServletRequest request){return ApiResponse.success(data,TraceIds.normalize(request.getHeader("X-Trace-Id")));}
}
