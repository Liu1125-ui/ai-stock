package com.aistock.user.backtest;

import static com.aistock.user.backtest.BacktestRecords.*;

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
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

/** F 批 25–28 回测接口：本人会话、严格 JSON、无 query、不接受用户 ID。 */
@RestController
@RequestMapping("/api/v1/users/me")
public class BacktestController {
    private static final int MAX_STRATEGY_BYTES=4096,MAX_RUN_BYTES=1024,MAX_COMPARE_BYTES=2048;
    private static final Set<String> STRATEGY_FIELDS=Set.of("strategyId","name","kind","instrumentId","startDate","endDate",
            "initialCapitalFen","fees","parameters");
    private static final Set<String> FEE_FIELDS=Set.of("commissionPpm","minCommissionFen","stampPpm","transferPpm","slippagePpm");
    private static final Set<String> PARAM_FIELDS=Set.of(
            "shortWindow","longWindow",
            "fastWindow","slowWindow","signalWindow",
            "rsiPeriod","oversold","overbought",
            "bollPeriod","bollK",
            "stopLossPpm","takeProfitPpm","trailingStopPpm","positionRatioPpm","sourceStrategyId");
    private final BacktestService backtests;
    private final ObjectMapper json;

    public BacktestController(BacktestService backtests,ObjectMapper mapper){
        this.backtests=backtests;
        this.json=mapper.copy().enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION).enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
    }

    @GetMapping("/backtest-strategies")
    public ApiResponse<StrategyList> strategies(Authentication auth,HttpServletRequest request){
        Identity who=owner(auth);noQuery(request);
        return ok(backtests.listStrategies(who.userId()),request);
    }

    @PostMapping("/backtest-strategies")
    public ApiResponse<BacktestStrategy> createStrategy(Authentication auth,HttpServletRequest request){
        Identity who=owner(auth);noQuery(request);
        JsonNode node=body(request,MAX_STRATEGY_BYTES);
        exactFields(node,STRATEGY_FIELDS);
        UUID strategyId=uuid(node,"strategyId");
        String name=text(node,"name");
        String kind=text(node,"kind");
        String instrumentId=text(node,"instrumentId");
        String startDate=text(node,"startDate");
        String endDate=text(node,"endDate");
        long initialCapitalFen=longValue(node,"initialCapitalFen");
        JsonNode feesNode=node.get("fees");
        if(feesNode==null||!feesNode.isObject())throw malformed();
        exactFields(feesNode,FEE_FIELDS);
        StrategyFees fees=new StrategyFees(intValue(feesNode,"commissionPpm"),intValue(feesNode,"minCommissionFen"),
                intValue(feesNode,"stampPpm"),intValue(feesNode,"transferPpm"),intValue(feesNode,"slippagePpm"));
        JsonNode paramsNode=node.get("parameters");
        if(paramsNode==null||!paramsNode.isObject())throw malformed();
        allowedFields(paramsNode,PARAM_FIELDS);
        if(!paramsNode.has("shortWindow")||!paramsNode.has("longWindow"))throw malformed();
        StrategyParameters parameters=new StrategyParameters(
                nullableInt(paramsNode,"shortWindow"),nullableInt(paramsNode,"longWindow"),
                nullableInt(paramsNode,"fastWindow"),nullableInt(paramsNode,"slowWindow"),nullableInt(paramsNode,"signalWindow"),
                nullableInt(paramsNode,"rsiPeriod"),nullableInt(paramsNode,"oversold"),nullableInt(paramsNode,"overbought"),
                nullableInt(paramsNode,"bollPeriod"),nullableInt(paramsNode,"bollK"),
                nullableInt(paramsNode,"stopLossPpm"),nullableInt(paramsNode,"takeProfitPpm"),
                nullableInt(paramsNode,"trailingStopPpm"),nullableInt(paramsNode,"positionRatioPpm"),
                paramsNode.has("sourceStrategyId")&&!paramsNode.get("sourceStrategyId").isNull()?uuid(paramsNode,"sourceStrategyId").toString():null);
        return ok(backtests.createStrategy(who.userId(),new StrategyInput(strategyId,name,kind,instrumentId,startDate,endDate,
                initialCapitalFen,fees,parameters)),request);
    }

    @PostMapping("/backtests")
    public ApiResponse<BacktestResult> run(Authentication auth,HttpServletRequest request){
        Identity who=owner(auth);noQuery(request);
        JsonNode node=body(request,MAX_RUN_BYTES);
        exactFields(node,Set.of("runId","strategyId"));
        UUID runId=uuid(node,"runId");
        UUID strategyId=uuid(node,"strategyId");
        return ok(backtests.run(who.userId(),runId,strategyId),request);
    }

    @GetMapping("/backtests")
    public ApiResponse<BacktestList> runs(Authentication auth,HttpServletRequest request){
        Identity who=owner(auth);noQuery(request);
        return ok(backtests.listRuns(who.userId()),request);
    }

    @GetMapping("/backtests/{runId}")
    public ApiResponse<BacktestResult> runDetail(Authentication auth,@PathVariable String runId,HttpServletRequest request){
        Identity who=owner(auth);noQuery(request);
        UUID id=parseUuid(runId);
        return ok(backtests.getRun(who.userId(),id),request);
    }

    @PostMapping("/backtests/compare")
    public ApiResponse<Comparison> compare(Authentication auth,HttpServletRequest request){
        Identity who=owner(auth);noQuery(request);
        JsonNode node=body(request,MAX_COMPARE_BYTES);
        exactFields(node,Set.of("runIds"));
        JsonNode array=node.get("runIds");
        if(array==null||!array.isArray())throw malformed();
        List<UUID> runIds=new ArrayList<>();
        for(JsonNode item:array){
            if(item==null||!item.isTextual())throw malformed();
            runIds.add(parseUuid(item.asText()));
        }
        return ok(backtests.compare(who.userId(),runIds),request);
    }

    private JsonNode body(HttpServletRequest request,int maxBytes){
        try{
            byte[] bytes=request.getInputStream().readNBytes(maxBytes+1);
            if(bytes.length>maxBytes)throw new BusinessException("PAYLOAD_TOO_LARGE","请求体超过大小限制",HttpStatus.PAYLOAD_TOO_LARGE);
            if(bytes.length==0||new String(bytes,StandardCharsets.UTF_8).trim().isEmpty())throw malformed();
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
    private static void allowedFields(JsonNode node,Set<String> allowed){
        var names=new HashSet<String>();
        node.fieldNames().forEachRemaining(names::add);
        if(names.size()!=node.size()||!allowed.containsAll(names))throw malformed();
    }
    private static String text(JsonNode node,String field){
        JsonNode value=node.get(field);
        if(value==null||!value.isTextual())throw malformed();
        return value.asText();
    }
    private static UUID uuid(JsonNode node,String field){return parseUuid(text(node,field));}
    private static UUID parseUuid(String value){
        try{
            UUID id=UUID.fromString(value);
            // 只接受规范小写 UUID：库内 run_id 为 ascii_bin 比较，大写等变体一律拒绝。
            if(!id.toString().equals(value))throw malformed();
            return id;
        }catch(BusinessException error){throw error;}
        catch(RuntimeException error){throw malformed();}
    }
    private static long longValue(JsonNode node,String field){
        JsonNode value=node.get(field);
        if(value==null||!value.isIntegralNumber()||!value.canConvertToLong())throw malformed();
        return value.longValue();
    }
    private static int intValue(JsonNode node,String field){
        JsonNode value=node.get(field);
        if(value==null||!value.isIntegralNumber()||!value.canConvertToInt())throw malformed();
        return value.intValue();
    }
    private static Integer nullableInt(JsonNode node,String field){
        JsonNode value=node.get(field);
        if(value==null||value.isNull())return null;
        if(!value.isIntegralNumber()||!value.canConvertToInt())throw malformed();
        return value.intValue();
    }
    private static Identity owner(Authentication auth){
        if(auth==null||!auth.isAuthenticated()||!(auth.getPrincipal() instanceof Identity identity))
            throw new BusinessException("AUTH_REQUIRED","请先登录",HttpStatus.UNAUTHORIZED);
        return identity;
    }
    private static void noQuery(HttpServletRequest request){if(!request.getParameterMap().isEmpty())throw malformed();}
    private static BusinessException malformed(){return new BusinessException("VALIDATION_FAILED","回测请求格式不正确",HttpStatus.BAD_REQUEST);}
    private static <T> ApiResponse<T> ok(T data,HttpServletRequest request){return ApiResponse.success(data,TraceIds.normalize(request.getHeader("X-Trace-Id")));}
}
