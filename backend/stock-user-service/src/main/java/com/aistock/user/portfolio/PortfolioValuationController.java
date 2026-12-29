package com.aistock.user.portfolio;

import com.aistock.common.ApiResponse;
import com.aistock.common.BusinessException;
import com.aistock.common.TraceIds;
import com.aistock.user.session.Identity;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import java.time.LocalDate;
import java.util.HashSet;
import java.util.Set;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import static com.aistock.user.portfolio.PortfolioAnalyticsRecords.*;

/** 真实组合每日估值（21）与组合分析（22/23/24）：本人会话、严格字段、无 query。 */
@RestController
@RequestMapping("/api/v1/users/me")
public class PortfolioValuationController {
    private static final int MAX_BODY_BYTES=4096;
    private final PortfolioValuationService valuations;
    private final PortfolioAnalyticsService analytics;
    private final ObjectMapper json;

    public PortfolioValuationController(PortfolioValuationService valuations,PortfolioAnalyticsService analytics,ObjectMapper mapper){
        this.valuations=valuations;this.analytics=analytics;
        this.json=mapper.copy().enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION).enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
    }

    @GetMapping("/portfolio-valuations")
    public ApiResponse<ValuationList> list(Authentication auth,HttpServletRequest request){
        var who=owner(auth);noQuery(request);
        return ok(valuations.valuations(who.userId()),request);
    }

    @PostMapping("/portfolio-valuations")
    public ApiResponse<ValuationResult> save(Authentication auth,HttpServletRequest request){
        var who=owner(auth);noQuery(request);
        LocalDate date=parseDate(request);
        return ok(valuations.save(who.userId(),date),request);
    }

    @GetMapping("/portfolio-analytics")
    public ApiResponse<Analysis> analytics(Authentication auth,HttpServletRequest request){
        var who=owner(auth);noQuery(request);
        return ok(analytics.analyze(who.userId()),request);
    }

    private LocalDate parseDate(HttpServletRequest request){
        try{
            byte[] bytes=request.getInputStream().readNBytes(MAX_BODY_BYTES+1);
            if(bytes.length>MAX_BODY_BYTES)throw new BusinessException("PAYLOAD_TOO_LARGE","请求体超过大小限制",HttpStatus.PAYLOAD_TOO_LARGE);
            if(bytes.length==0)return null;
            JsonNode node=json.readTree(bytes);
            if(node==null||!node.isObject())throw malformed();
            var names=new HashSet<String>();
            node.fieldNames().forEachRemaining(names::add);
            if(!Set.of("date").containsAll(names))throw malformed();
            JsonNode date=node.get("date");
            if(date==null||date.isNull())return null;
            if(!date.isTextual()||!date.asText().matches("[0-9]{4}-[0-9]{2}-[0-9]{2}"))throw malformed();
            return LocalDate.parse(date.asText());
        }catch(BusinessException error){throw error;}
        catch(Exception error){throw malformed();}
    }
    private Identity owner(Authentication auth){
        if(auth==null||!auth.isAuthenticated()||!(auth.getPrincipal() instanceof Identity identity))
            throw new BusinessException("AUTH_REQUIRED","请先登录",HttpStatus.UNAUTHORIZED);
        return identity;
    }
    private static void noQuery(HttpServletRequest request){if(!request.getParameterMap().isEmpty())throw malformed();}
    private static BusinessException malformed(){return new BusinessException("VALIDATION_FAILED","估值请求格式不正确",HttpStatus.BAD_REQUEST);}
    private static <T> ApiResponse<T> ok(T data,HttpServletRequest request){return ApiResponse.success(data,TraceIds.normalize(request.getHeader("X-Trace-Id")));}
}
