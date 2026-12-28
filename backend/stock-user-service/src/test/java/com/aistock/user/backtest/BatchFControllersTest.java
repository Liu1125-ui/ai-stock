package com.aistock.user.backtest;

import static com.aistock.user.backtest.BacktestRecords.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.aistock.common.ApiExceptionHandler;
import com.aistock.common.BusinessException;
import com.aistock.user.session.Identity;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.core.MethodParameter;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.support.WebDataBinderFactory;
import org.springframework.web.context.request.NativeWebRequest;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.method.support.ModelAndViewContainer;

/** F 批控制器：本人会话、严格 JSON/嵌套字段、无 query、请求体上限与业务错误映射。 */
class BatchFControllersTest {
    private final ObjectMapper json=new ObjectMapper().findAndRegisterModules().disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
    private final Identity identity=new Identity(UUID.fromString("11111111-1111-1111-1111-111111111111"),"USER",false,1);
    private final UsernamePasswordAuthenticationToken token=new UsernamePasswordAuthenticationToken(identity,null,List.of());
    private BacktestService service;
    private MockMvc mvc;

    @BeforeEach void setup(){
        service=mock(BacktestService.class);
        mvc=MockMvcBuilders.standaloneSetup(new BacktestController(service,json))
                .setControllerAdvice(new ApiExceptionHandler())
                .setMessageConverters(new MappingJackson2HttpMessageConverter(json))
                .setCustomArgumentResolvers(new HandlerMethodArgumentResolver(){
                    @Override public boolean supportsParameter(MethodParameter parameter){return Authentication.class.isAssignableFrom(parameter.getParameterType());}
                    @Override public Object resolveArgument(MethodParameter parameter,ModelAndViewContainer container,NativeWebRequest request,WebDataBinderFactory binder){return request.getUserPrincipal();}
                }).build();
    }

    private static BacktestStrategy strategy(){
        return new BacktestStrategy(UUID.fromString("22222222-2222-2222-2222-222222222222"),"双均线","DUAL_MA","SH600030",
                "2026-01-05","2026-01-09",1_000_000L,new StrategyFees(100,500,1000,20,10),new StrategyParameters(2,3),
                Instant.parse("2026-09-30T00:00:00Z"));
    }
    private static BacktestCoverage coverage(){
        return new BacktestCoverage("SH600030","ACTIVE","SH","STOCK","2010-01-04",null,false,null,null,
                "v1","2024-01-02","2026-12-16",true,true,3,0,"2026-01-05","2026-01-07",
                "货币金融服务","J66","证监会行业分类","2026-12-14",false,5226,5223,371,5223,12944,5946,
                List.of("偏差披露：本次为单标的路径回测，存在幸存者偏差。"));
    }
    private static BacktestResult result(){
        BacktestMetrics metrics=new BacktestMetrics(1_000_000L,1_080_000L,0L,0L,0L,"8.0000","1.080000","16.0519",
                2080L,2L,1L,1L,0L,0L,"100.0000");
        return new BacktestResult(UUID.fromString("33333333-3333-3333-3333-333333333333"),strategy(),metrics,List.of(),
                List.of(new EquityPoint("2026-01-05",1_000_000L,0L,1100L,1_000_000L,"1.000000","0.0000")),List.of(),
                new Recalculation(0,true),List.of(),"v1","a".repeat(64),"next-open-lot100-t1-v1",coverage(),
                Instant.parse("2026-09-30T00:00:00Z"));
    }
    private static String strategyBody(String id,String kind,String params){
        return "{\"strategyId\":\""+id+"\",\"name\":\"双均线\",\"kind\":\""+kind+"\",\"instrumentId\":\"SH600030\","
                +"\"startDate\":\"2026-01-05\",\"endDate\":\"2026-01-09\",\"initialCapitalFen\":1000000,"
                +"\"fees\":{\"commissionPpm\":100,\"minCommissionFen\":500,\"stampPpm\":1000,\"transferPpm\":20,\"slippagePpm\":10},"
                +"\"parameters\":"+params+"}";
    }

    @Test void rejectsUpperCaseAndMalformedRunIdentifiers() throws Exception {
        doReturn(result()).when(service).getRun(eq(identity.userId()),any());
        mvc.perform(get("/api/v1/users/me/backtests/33333333-3333-3333-3333-333333333333").principal(token))
                .andExpect(status().isOk());
        mvc.perform(get("/api/v1/users/me/backtests/33333333-3333-3333-3333-33333333333A").principal(token))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        mvc.perform(get("/api/v1/users/me/backtests/not-a-uuid").principal(token))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        mvc.perform(post("/api/v1/users/me/backtests/compare").principal(token).contentType(MediaType.APPLICATION_JSON)
                .content("{\"runIds\":[\"33333333-3333-3333-3333-333333333333\",\"44444444-4444-4444-4444-44444444444A\"]}"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        verify(service,times(1)).getRun(any(),any());
        verify(service,never()).compare(any(),any());
    }

    @Test void strategyEndpointsValidateStrictJsonAndMapServiceCalls() throws Exception {
        BacktestStrategy created=strategy();
        doReturn(new StrategyList(List.of(created))).when(service).listStrategies(identity.userId());
        doReturn(created).when(service).createStrategy(eq(identity.userId()),any());

        mvc.perform(get("/api/v1/users/me/backtest-strategies").principal(token).header("X-Trace-Id","trace-ffff"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.code").value("OK"))
                .andExpect(jsonPath("$.traceId").value("trace-ffff"))
                .andExpect(jsonPath("$.data.items[0].strategyId").value("22222222-2222-2222-2222-222222222222"))
                .andExpect(jsonPath("$.data.items[0].name").value("双均线"))
                .andExpect(jsonPath("$.data.items[0].fees.commissionPpm").value(100))
                .andExpect(jsonPath("$.data.items[0].parameters.shortWindow").value(2));
        mvc.perform(post("/api/v1/users/me/backtest-strategies").principal(token)
                        .contentType(MediaType.APPLICATION_JSON).content(strategyBody("44444444-4444-4444-4444-444444444444","DUAL_MA","{\"shortWindow\":2,\"longWindow\":3}")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.kind").value("DUAL_MA"));
        ArgumentCaptor<StrategyInput> captor=ArgumentCaptor.forClass(StrategyInput.class);
        verify(service).createStrategy(eq(identity.userId()),captor.capture());
        StrategyInput sent=captor.getValue();
        assertEquals(UUID.fromString("44444444-4444-4444-4444-444444444444"),sent.strategyId());
        assertEquals("双均线",sent.name());
        assertEquals("DUAL_MA",sent.kind());
        assertEquals("SH600030",sent.instrumentId());
        assertEquals("2026-01-05",sent.startDate());
        assertEquals("2026-01-09",sent.endDate());
        assertEquals(1_000_000L,sent.initialCapitalFen());
        assertEquals(new StrategyFees(100,500,1000,20,10),sent.fees());
        assertEquals(new StrategyParameters(2,3),sent.parameters());
        // 买入持有允许显式 null 窗口。
        mvc.perform(post("/api/v1/users/me/backtest-strategies").principal(token)
                        .contentType(MediaType.APPLICATION_JSON).content(strategyBody("55555555-5555-5555-5555-555555555555","BUY_HOLD","{\"shortWindow\":null,\"longWindow\":null}")))
                .andExpect(status().isOk());
        ArgumentCaptor<StrategyInput> holdCaptor=ArgumentCaptor.forClass(StrategyInput.class);
        verify(service,times(2)).createStrategy(eq(identity.userId()),holdCaptor.capture());
        assertEquals(new StrategyParameters(null,null),holdCaptor.getAllValues().get(1).parameters());

        // 认证、query、严格字段/类型/嵌套/重复键/尾随与大小上限。
        mvc.perform(get("/api/v1/users/me/backtest-strategies")).andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("AUTH_REQUIRED"));
        mvc.perform(post("/api/v1/users/me/backtest-strategies").contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/users/me/backtest-strategies").principal(token).queryParam("userId","forged"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        mvc.perform(post("/api/v1/users/me/backtest-strategies").principal(token).queryParam("x","1")
                        .contentType(MediaType.APPLICATION_JSON).content(strategyBody("44444444-4444-4444-4444-444444444444","DUAL_MA","{\"shortWindow\":2,\"longWindow\":3}")))
                .andExpect(status().isBadRequest());
        String valid=strategyBody("44444444-4444-4444-4444-444444444444","DUAL_MA","{\"shortWindow\":2,\"longWindow\":3}");
        for(String body:new String[]{
                "{}", "", "   ", "[]", "null",
                valid.replace("\"name\":\"双均线\",",""),
                valid.replace(",\"parameters\":{\"shortWindow\":2,\"longWindow\":3}",""),
                valid.replace("\"kind\":\"DUAL_MA\"","\"kind\":\"DUAL_MA\",\"extra\":1"),
                valid.replace("\"commissionPpm\":100","\"commissionPpm\":100,\"extra\":1"),
                valid.replace("\"shortWindow\":2","\"shortWindow\":2,\"extra\":1"),
                valid.replace("\"initialCapitalFen\":1000000","\"initialCapitalFen\":\"1000000\""),
                valid.replace("\"initialCapitalFen\":1000000","\"initialCapitalFen\":1000000.5"),
                valid.replace("\"commissionPpm\":100","\"commissionPpm\":\"100\""),
                valid.replace("\"shortWindow\":2","\"shortWindow\":2.5"),
                valid.replace("\"strategyId\":\"44444444-4444-4444-4444-444444444444\"","\"strategyId\":\"not-a-uuid\""),
                valid.replace("\"strategyId\":\"44444444-4444-4444-4444-444444444444\"","\"strategyId\":\"1-1-1-1-1\""),
                valid.replace("{\"strategyId\"","{\"strategyId\":\"44444444-4444-4444-4444-444444444444\",\"strategyId\""),
                valid.replace("\"name\":\"双均线\"","\"name\":\"双均线\",\"name\":\"双均线\""),
                valid.replace("\"shortWindow\":2","\"shortWindow\":2,\"shortWindow\":2"),
                valid+" trailing",
                valid.replace("\"fees\":{","\"fees\":{\"x\":1,"),
                valid.replace("\"parameters\":{\"shortWindow\":2,\"longWindow\":3}","\"parameters\":[]"),
                valid.replace("\"parameters\":{\"shortWindow\":2,\"longWindow\":3}","\"parameters\":null"),
                valid.replace("\"fees\":{\"commissionPpm\":100,\"minCommissionFen\":500,\"stampPpm\":1000,\"transferPpm\":20,\"slippagePpm\":10}","\"fees\":null")}){
            mvc.perform(post("/api/v1/users/me/backtest-strategies").principal(token)
                            .contentType(MediaType.APPLICATION_JSON).content(body))
                    .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        }
        mvc.perform(post("/api/v1/users/me/backtest-strategies").principal(token)
                        .contentType(MediaType.APPLICATION_JSON).content(valid.replace("\"双均线\"","\""+"x".repeat(4200)+"\"")))
                .andExpect(status().isPayloadTooLarge()).andExpect(jsonPath("$.code").value("PAYLOAD_TOO_LARGE"));
    }

    @Test void runListDetailCompareAndMapBusinessErrors() throws Exception {
        BacktestResult result=result();
        UUID runId=result.runId(),strategyId=result.strategy().strategyId();
        doReturn(result).when(service).run(identity.userId(),runId,strategyId);
        doReturn(result).when(service).getRun(identity.userId(),runId);
        doReturn(new BacktestList(List.of(new BacktestSummary(runId,strategyId,"双均线","DUAL_MA","SH600030",
                "2026-01-05","2026-01-09",1_000_000L,1_080_000L,"8.0000","16.0519",2080L,2L,"100.0000",
                Instant.parse("2026-09-30T00:00:00Z"))))).when(service).listRuns(identity.userId());
        Comparison comparison=new Comparison(true,List.of(),List.of(
                new CompareRow(1,runId,"双均线","DUAL_MA","SH600030","2026-01-05","2026-01-09",1_000_000L,1_080_000L,
                        "8.0000","16.0519",2080L,2L,"100.0000")),List.of(runId),"口径一致","backtest-compare-v1");
        doReturn(comparison).when(service).compare(eq(identity.userId()),anyList());

        mvc.perform(post("/api/v1/users/me/backtests").principal(token).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"runId\":\""+runId+"\",\"strategyId\":\""+strategyId+"\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.runId").value(runId.toString()))
                .andExpect(jsonPath("$.data.metrics.finalEquityFen").value(1080000))
                .andExpect(jsonPath("$.data.executionRuleVersion").value("next-open-lot100-t1-v1"));
        mvc.perform(get("/api/v1/users/me/backtests").principal(token))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.items[0].runId").value(runId.toString()))
                .andExpect(jsonPath("$.data.items[0].totalReturnPercent").value("8.0000"));
        mvc.perform(get("/api/v1/users/me/backtests/"+runId).principal(token))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.runId").value(runId.toString()))
                .andExpect(jsonPath("$.data.recalculation.passed").value(true))
                .andExpect(jsonPath("$.data.coverage.instrumentId").value("SH600030"))
                .andExpect(jsonPath("$.data.coverage.normalBarCount").value(3))
                .andExpect(jsonPath("$.data.coverage.historicalIndustryAvailable").value(false));
        mvc.perform(post("/api/v1/users/me/backtests/compare").principal(token).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"runIds\":[\""+runId+"\",\""+UUID.fromString("44444444-4444-4444-4444-444444444444")+"\"]}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.comparable").value(true))
                .andExpect(jsonPath("$.data.ranking[0]").value(runId.toString()))
                .andExpect(jsonPath("$.data.rows[0].rank").value(1));
        verify(service).run(identity.userId(),runId,strategyId);
        verify(service).compare(identity.userId(),List.of(runId,UUID.fromString("44444444-4444-4444-4444-444444444444")));
        @SuppressWarnings("unchecked") ArgumentCaptor<List<UUID>> ids=ArgumentCaptor.forClass((Class)List.class);
        verify(service).compare(eq(identity.userId()),ids.capture());
        assertEquals(2,ids.getValue().size());

        // 认证与 query。
        for(String call:new String[]{"GET /api/v1/users/me/backtests","GET /api/v1/users/me/backtests/"+runId,"POST /api/v1/users/me/backtests","POST /api/v1/users/me/backtests/compare"}){
            String method=call.substring(0,call.indexOf(' ')),path=call.substring(call.indexOf(' ')+1);
            var builder="GET".equals(method)?get(path):post(path);
            mvc.perform(builder.contentType(MediaType.APPLICATION_JSON).content("{}"))
                    .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("AUTH_REQUIRED"));
        }
        mvc.perform(get("/api/v1/users/me/backtests").principal(token).queryParam("x","1")).andExpect(status().isBadRequest());
        mvc.perform(get("/api/v1/users/me/backtests/"+runId).principal(token).queryParam("x","1")).andExpect(status().isBadRequest());
        mvc.perform(post("/api/v1/users/me/backtests").principal(token).queryParam("x","1")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"runId\":\""+runId+"\",\"strategyId\":\""+strategyId+"\"}"))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/api/v1/users/me/backtests/compare").principal(token).queryParam("x","1")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"runIds\":[]}"))
                .andExpect(status().isBadRequest());

        // 严格 JSON 与路径校验。
        for(String body:new String[]{
                "{}","{\"runId\":\""+runId+"\"}","{\"runId\":\""+runId+"\",\"strategyId\":\""+strategyId+"\",\"extra\":1}",
                "{\"runId\":\"bad\",\"strategyId\":\""+strategyId+"\"}","{\"runId\":\""+runId+"\",\"strategyId\":1}",
                "{\"runId\":\""+runId+"\",\"strategyId\":\""+strategyId+"\"} trailing",
                "{\"runId\":\""+runId+"\",\"runId\":\""+runId+"\",\"strategyId\":\""+strategyId+"\"}"}){
            mvc.perform(post("/api/v1/users/me/backtests").principal(token).contentType(MediaType.APPLICATION_JSON).content(body))
                    .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        }
        for(String body:new String[]{
                "{}","{\"runIds\":\""+runId+"\"}","{\"runIds\":[1]}","{\"runIds\":[\"bad\"]}","{\"runIds\":[],\"extra\":1}",
                "{\"runIds\":[]} trailing","{\"runIds\":[],\"runIds\":[]}","{\"runIds\":[null]}"}){
            mvc.perform(post("/api/v1/users/me/backtests/compare").principal(token).contentType(MediaType.APPLICATION_JSON).content(body))
                    .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        }
        mvc.perform(get("/api/v1/users/me/backtests/not-a-uuid").principal(token))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        mvc.perform(post("/api/v1/users/me/backtests").principal(token).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"runId\":\""+runId+"\",\"strategyId\":\""+strategyId+"\"}"+" ".repeat(1100)))
                .andExpect(status().isPayloadTooLarge()).andExpect(jsonPath("$.code").value("PAYLOAD_TOO_LARGE"));
        mvc.perform(post("/api/v1/users/me/backtests/compare").principal(token).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"runIds\":[\""+runId+"\",\""+runId+"\"]}"+" ".repeat(2100)))
                .andExpect(status().isPayloadTooLarge()).andExpect(jsonPath("$.code").value("PAYLOAD_TOO_LARGE"));

        // 业务错误映射。
        doThrow(new BusinessException("BACKTEST_STRATEGY_NOT_FOUND","回测策略不存在或不属于当前账号",HttpStatus.NOT_FOUND))
                .when(service).run(identity.userId(),runId,UUID.fromString("44444444-4444-4444-4444-444444444444"));
        mvc.perform(post("/api/v1/users/me/backtests").principal(token).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"runId\":\""+runId+"\",\"strategyId\":\"44444444-4444-4444-4444-444444444444\"}"))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("BACKTEST_STRATEGY_NOT_FOUND"));
        doThrow(new BusinessException("MARKET_SERVICE_UNAVAILABLE","行情服务暂不可用，本次未保存回测记录，请稍后重试",HttpStatus.SERVICE_UNAVAILABLE))
                .when(service).run(identity.userId(),runId,strategyId);
        mvc.perform(post("/api/v1/users/me/backtests").principal(token).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"runId\":\""+runId+"\",\"strategyId\":\""+strategyId+"\"}"))
                .andExpect(status().isServiceUnavailable()).andExpect(jsonPath("$.code").value("MARKET_SERVICE_UNAVAILABLE"));
        doThrow(new BusinessException("BACKTEST_RUN_NOT_FOUND","回测记录不存在或不属于当前账号",HttpStatus.NOT_FOUND))
                .when(service).getRun(identity.userId(),runId);
        mvc.perform(get("/api/v1/users/me/backtests/"+runId).principal(token))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("BACKTEST_RUN_NOT_FOUND"));
        doThrow(new BusinessException("REQUEST_CONFLICT","回测编号已用于不同请求，请生成新编号后重试",HttpStatus.CONFLICT))
                .when(service).run(identity.userId(),runId,strategyId);
        mvc.perform(post("/api/v1/users/me/backtests").principal(token).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"runId\":\""+runId+"\",\"strategyId\":\""+strategyId+"\"}"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("REQUEST_CONFLICT"));
        doThrow(new BusinessException("BACKTEST_COMPARE_INVALID","请选择 2 至 4 条互不重复的本人回测记录进行对比",HttpStatus.UNPROCESSABLE_ENTITY))
                .when(service).compare(eq(identity.userId()),anyList());
        mvc.perform(post("/api/v1/users/me/backtests/compare").principal(token).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"runIds\":[\""+runId+"\",\""+runId+"\"]}"))
                .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.code").value("BACKTEST_COMPARE_INVALID"));
        doThrow(new BusinessException("BACKTEST_DATA_INSUFFICIENT","所选区间内没有正常交易日行情，无法回测",HttpStatus.UNPROCESSABLE_ENTITY))
                .when(service).run(identity.userId(),runId,strategyId);
        mvc.perform(post("/api/v1/users/me/backtests").principal(token).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"runId\":\""+runId+"\",\"strategyId\":\""+strategyId+"\"}"))
                .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.code").value("BACKTEST_DATA_INSUFFICIENT"));
        doThrow(new BusinessException("BACKTEST_STRATEGY_INVALID","策略名称须为 1 至 40 个字符",HttpStatus.UNPROCESSABLE_ENTITY))
                .when(service).createStrategy(eq(identity.userId()),any());
        mvc.perform(post("/api/v1/users/me/backtest-strategies").principal(token).contentType(MediaType.APPLICATION_JSON)
                        .content(strategyBody("44444444-4444-4444-4444-444444444444","DUAL_MA","{\"shortWindow\":2,\"longWindow\":3}")))
                .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.code").value("BACKTEST_STRATEGY_INVALID"));
        doThrow(new BusinessException("BACKTEST_STRATEGY_LIMIT","最多保存 30 个回测策略，请复用已有策略",HttpStatus.UNPROCESSABLE_ENTITY))
                .when(service).createStrategy(eq(identity.userId()),any());
        mvc.perform(post("/api/v1/users/me/backtest-strategies").principal(token).contentType(MediaType.APPLICATION_JSON)
                        .content(strategyBody("44444444-4444-4444-4444-444444444444","DUAL_MA","{\"shortWindow\":2,\"longWindow\":3}")))
                .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.code").value("BACKTEST_STRATEGY_LIMIT"));
    }
}
