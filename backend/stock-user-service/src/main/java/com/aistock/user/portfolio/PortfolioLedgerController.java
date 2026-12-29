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
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import static com.aistock.user.portfolio.PortfolioLedgerRecords.*;

/** 真实组合账本与流水：本人会话、严格字段、无 query、不接受用户 ID。 */
@RestController
@RequestMapping("/api/v1/users/me")
public class PortfolioLedgerController {
    private static final int MAX_BODY_BYTES=16384;
    private static final Set<String> TX_FIELDS=Set.of("txId","type","instrumentId","tradeDate","quantity","price","fee","amount","note");
    private final PortfolioLedgerService service;
    private final ObjectMapper json;

    public PortfolioLedgerController(PortfolioLedgerService service,ObjectMapper mapper){
        this.service=service;
        this.json=mapper.copy().enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION).enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
    }

    @GetMapping("/portfolio-ledger")
    public ApiResponse<LedgerState> state(Authentication auth,HttpServletRequest request){
        var who=owner(auth);noQuery(request);
        return ok(service.state(who.userId()),request);
    }

    @GetMapping("/portfolio-ledger/transactions")
    public ApiResponse<TransactionList> transactions(Authentication auth,HttpServletRequest request){
        var who=owner(auth);noQuery(request);
        return ok(service.transactions(who.userId()),request);
    }

    @PostMapping("/portfolio-ledger/open")
    public ApiResponse<LedgerState> open(Authentication auth,HttpServletRequest request){
        var who=owner(auth);noQuery(request);
        JsonNode node=body(request,Set.of("startDate"));
        if(!node.path("startDate").isTextual())throw malformed();
        return ok(service.open(who.userId(),node.get("startDate").asText()),request);
    }

    @PostMapping("/portfolio-ledger/transactions")
    public ApiResponse<TransactionResult> append(Authentication auth,HttpServletRequest request){
        var who=owner(auth);noQuery(request);
        JsonNode node=body(request,TX_FIELDS);
        String txId=requiredText(node,"txId");
        String type=requiredText(node,"type");
        String tradeDate=requiredText(node,"tradeDate");
        String instrumentId=optionalText(node,"instrumentId");
        String price=optionalText(node,"price");
        String fee=optionalText(node,"fee");
        String amount=optionalText(node,"amount");
        String note=optionalText(node,"note");
        Long quantity=optionalLong(node,"quantity");
        return ok(service.append(who.userId(),new TransactionInput(txId,type,instrumentId,tradeDate,quantity,price,fee,amount,note)),request);
    }

    private JsonNode body(HttpServletRequest request,Set<String> allowed){
        try{
            byte[] bytes=request.getInputStream().readNBytes(MAX_BODY_BYTES+1);
            if(bytes.length>MAX_BODY_BYTES)throw new BusinessException("PAYLOAD_TOO_LARGE","请求体超过大小限制",HttpStatus.PAYLOAD_TOO_LARGE);
            JsonNode node=json.readTree(bytes);
            if(node==null||!node.isObject())throw malformed();
            var names=new HashSet<String>();
            node.fieldNames().forEachRemaining(names::add);
            if(!allowed.containsAll(names))throw malformed();
            return node;
        }catch(BusinessException error){throw error;}
        catch(Exception error){throw malformed();}
    }
    private static String requiredText(JsonNode node,String field){
        JsonNode value=node.get(field);
        if(value==null||!value.isTextual())throw malformed();
        return value.asText();
    }
    private static String optionalText(JsonNode node,String field){
        JsonNode value=node.get(field);
        if(value==null||value.isNull())return null;
        if(!value.isTextual())throw malformed();
        return value.asText();
    }
    private static Long optionalLong(JsonNode node,String field){
        JsonNode value=node.get(field);
        if(value==null||value.isNull())return null;
        if(!value.isIntegralNumber()||!value.canConvertToLong())throw malformed();
        return value.longValue();
    }
    private Identity owner(Authentication auth){
        if(auth==null||!auth.isAuthenticated()||!(auth.getPrincipal() instanceof Identity identity))
            throw new BusinessException("AUTH_REQUIRED","请先登录",HttpStatus.UNAUTHORIZED);
        return identity;
    }
    private static void noQuery(HttpServletRequest request){if(!request.getParameterMap().isEmpty())throw malformed();}
    private static BusinessException malformed(){return new BusinessException("VALIDATION_FAILED","组合账本请求格式不正确",HttpStatus.BAD_REQUEST);}
    private static <T> ApiResponse<T> ok(T data,HttpServletRequest request){return ApiResponse.success(data,TraceIds.normalize(request.getHeader("X-Trace-Id")));}
}
