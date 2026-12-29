package com.aistock.user.portfolio;

import com.aistock.common.ApiExceptionHandler;
import com.aistock.common.BusinessException;
import com.aistock.user.session.Identity;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import java.time.Instant;
import java.time.LocalDate;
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
import static com.aistock.user.portfolio.PortfolioAnalyticsRecords.*;
import static com.aistock.user.portfolio.PortfolioLedgerRecords.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** D 批控制器：本人会话、严格 JSON 字段、无 query、请求体上限与业务错误映射。 */
class BatchDControllersTest {
    private final ObjectMapper json=new ObjectMapper().findAndRegisterModules().disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
    private final Identity identity=new Identity(UUID.fromString("11111111-1111-1111-1111-111111111111"),"USER",false,1);
    private final UsernamePasswordAuthenticationToken token=new UsernamePasswordAuthenticationToken(identity,null,List.of());
    private PortfolioLedgerService ledger;
    private PortfolioValuationService valuations;
    private PortfolioAnalyticsService analytics;
    private MockMvc mvc;

    @BeforeEach void setup(){
        ledger=mock(PortfolioLedgerService.class);
        valuations=mock(PortfolioValuationService.class);
        analytics=mock(PortfolioAnalyticsService.class);
        mvc=MockMvcBuilders.standaloneSetup(
                        new PortfolioLedgerController(ledger,json),
                        new PortfolioValuationController(valuations,analytics,json))
                .setControllerAdvice(new ApiExceptionHandler())
                .setMessageConverters(new MappingJackson2HttpMessageConverter(json))
                .setCustomArgumentResolvers(new HandlerMethodArgumentResolver(){
                    @Override public boolean supportsParameter(MethodParameter parameter){return Authentication.class.isAssignableFrom(parameter.getParameterType());}
                    @Override public Object resolveArgument(MethodParameter parameter,ModelAndViewContainer container,NativeWebRequest request,WebDataBinderFactory binder){return request.getUserPrincipal();}
                }).build();
    }

    private LedgerState state(){
        return new LedgerState(true,"2026-09-01",2,435200L,
                List.of(new LedgerPosition("SH600030",100,"10.000000")),
                List.of(new LedgerPosition("SH600030",60,"10.000000")),2,Instant.parse("2026-09-01T02:00:00Z").toString());
    }
    private LedgerTransaction transaction(){
        return new LedgerTransaction(2,"22222222-2222-2222-2222-222222222222","DEPOSIT",null,"2026-09-02",null,null,0L,10000L,"",Instant.parse("2026-09-02T02:00:00Z").toString());
    }

    @Test void ledgerEndpointsReadAndOpenWithStrictJson() throws Exception {
        doReturn(state()).when(ledger).state(identity.userId());
        doReturn(new TransactionList(List.of(transaction()))).when(ledger).transactions(identity.userId());
        doReturn(state()).when(ledger).open(identity.userId(),"2026-09-01");

        mvc.perform(get("/api/v1/users/me/portfolio-ledger").principal(token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value("OK"))
                .andExpect(jsonPath("$.data.active").value(true))
                .andExpect(jsonPath("$.data.startDate").value("2026-09-01"))
                .andExpect(jsonPath("$.data.cashFen").value(435200))
                .andExpect(jsonPath("$.data.openingPositions[0].instrumentId").value("SH600030"))
                .andExpect(jsonPath("$.data.positions[0].averageCost").value("10.000000"))
                .andExpect(jsonPath("$.data.transactionCount").value(2));
        mvc.perform(get("/api/v1/users/me/portfolio-ledger/transactions").principal(token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].seq").value(2))
                .andExpect(jsonPath("$.data.items[0].type").value("DEPOSIT"))
                .andExpect(jsonPath("$.data.items[0].instrumentId").doesNotExist())
                .andExpect(jsonPath("$.data.items[0].amountFen").value(10000));
        mvc.perform(post("/api/v1/users/me/portfolio-ledger/open").principal(token)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"startDate\":\"2026-09-01\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.active").value(true));
        verify(ledger).open(identity.userId(),"2026-09-01");

        // 认证与 query/严格字段拒绝。
        for(String path:new String[]{"/api/v1/users/me/portfolio-ledger","/api/v1/users/me/portfolio-ledger/transactions"}){
            mvc.perform(get(path)).andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.code").value("AUTH_REQUIRED"));
            mvc.perform(get(path).principal(token).queryParam("userId","x"))
                    .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        }
        mvc.perform(post("/api/v1/users/me/portfolio-ledger/open").principal(token)
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/api/v1/users/me/portfolio-ledger/open").principal(token)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"startDate\":\"2026-09-01\",\"extra\":1}"))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/api/v1/users/me/portfolio-ledger/open").principal(token)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"startDate\":\"2026-09-01\",\"startDate\":\"2026-09-01\"}"))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/api/v1/users/me/portfolio-ledger/open").principal(token)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"startDate\":\"2026-09-01\"} trailing"))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/api/v1/users/me/portfolio-ledger/open").principal(token).queryParam("x","1")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"startDate\":\"2026-09-01\"}"))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/api/v1/users/me/portfolio-ledger/open").principal(token)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"startDate\":\""+"x".repeat(17000)+"\"}"))
                .andExpect(status().isPayloadTooLarge()).andExpect(jsonPath("$.code").value("PAYLOAD_TOO_LARGE"));
        mvc.perform(post("/api/v1/users/me/portfolio-ledger/open")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"startDate\":\"2026-09-01\"}"))
                .andExpect(status().isUnauthorized());
    }

    @Test void appendsTransactionWithStrictFieldsAndMapsBusinessErrors() throws Exception {
        TransactionResult result=new TransactionResult(transaction(),state());
        doReturn(result).when(ledger).append(eq(identity.userId()),any());
        String txId="22222222-2222-2222-2222-222222222222";
        String valid="{\"txId\":\""+txId+"\",\"type\":\"DEPOSIT\",\"tradeDate\":\"2026-09-02\",\"amount\":\"100.00\",\"note\":\" 入金 \"}";
        mvc.perform(post("/api/v1/users/me/portfolio-ledger/transactions").principal(token)
                        .contentType(MediaType.APPLICATION_JSON).content(valid))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.transaction.type").value("DEPOSIT"))
                .andExpect(jsonPath("$.data.ledger.cashFen").value(435200));
        var captor=ArgumentCaptor.forClass(TransactionInput.class);
        verify(ledger).append(eq(identity.userId()),captor.capture());
        assertEquals(new TransactionInput(txId,"DEPOSIT",null,"2026-09-02",null,null,null,"100.00"," 入金 "),captor.getValue());

        // 带数量的买卖流水整型校验。
        doReturn(result).when(ledger).append(eq(identity.userId()),any());
        mvc.perform(post("/api/v1/users/me/portfolio-ledger/transactions").principal(token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"txId\":\""+txId+"\",\"type\":\"BUY\",\"instrumentId\":\"SH600030\",\"tradeDate\":\"2026-09-02\",\"quantity\":100,\"price\":\"10.00\",\"fee\":\"1.00\"}"))
                .andExpect(status().isOk());
        ArgumentCaptor<TransactionInput> buyCaptor=ArgumentCaptor.forClass(TransactionInput.class);
        verify(ledger,times(2)).append(eq(identity.userId()),buyCaptor.capture());
        assertEquals(Long.valueOf(100),buyCaptor.getValue().quantity());
        assertEquals("SH600030",buyCaptor.getValue().instrumentId());

        // 未知/类型错误/重复/尾随字段/query → 400，不调用服务。
        for(String body:List.of(
                "{}",
                "{\"txId\":\""+txId+"\",\"type\":\"DEPOSIT\",\"tradeDate\":\"2026-09-02\",\"amount\":\"100.00\",\"extra\":1}",
                "{\"txId\":\""+txId+"\",\"type\":\"DEPOSIT\",\"tradeDate\":\"2026-09-02\",\"amount\":\"100.00\",\"amount\":\"100.00\"}",
                "{\"txId\":\""+txId+"\",\"type\":\"DEPOSIT\",\"tradeDate\":\"2026-09-02\",\"amount\":\"100.00\"} trailing",
                "{\"txId\":\""+txId+"\",\"type\":\"DEPOSIT\",\"tradeDate\":\"2026-09-02\",\"amount\":100}",
                "{\"txId\":\""+txId+"\",\"type\":\"BUY\",\"tradeDate\":\"2026-09-02\",\"quantity\":1.5,\"price\":\"10.00\"}",
                "{\"txId\":\""+txId+"\",\"type\":\"BUY\",\"tradeDate\":\"2026-09-02\",\"quantity\":\"1\",\"price\":\"10.00\"}",
                "[]")){
            mvc.perform(post("/api/v1/users/me/portfolio-ledger/transactions").principal(token)
                            .contentType(MediaType.APPLICATION_JSON).content(body))
                    .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        }
        mvc.perform(post("/api/v1/users/me/portfolio-ledger/transactions").principal(token).queryParam("userId","x")
                        .contentType(MediaType.APPLICATION_JSON).content(valid))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/api/v1/users/me/portfolio-ledger/transactions").principal(token)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"txId\":\""+txId+"\",\"type\":\"DEPOSIT\",\"tradeDate\":\"2026-09-02\",\"amount\":\""+"9".repeat(17000)+"\"}"))
                .andExpect(status().isPayloadTooLarge()).andExpect(jsonPath("$.code").value("PAYLOAD_TOO_LARGE"));
        mvc.perform(post("/api/v1/users/me/portfolio-ledger/transactions")
                        .contentType(MediaType.APPLICATION_JSON).content(valid))
                .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("AUTH_REQUIRED"));
        verify(ledger,times(2)).append(eq(identity.userId()),any());

        // 业务错误映射：422 余额不足、409 幂等冲突。
        doThrow(new BusinessException("PORTFOLIO_LEDGER_INVALID_BALANCE","现金余额不足",HttpStatus.UNPROCESSABLE_ENTITY))
                .when(ledger).append(eq(identity.userId()),any());
        mvc.perform(post("/api/v1/users/me/portfolio-ledger/transactions").principal(token)
                        .contentType(MediaType.APPLICATION_JSON).content(valid))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("PORTFOLIO_LEDGER_INVALID_BALANCE"));
        doThrow(new BusinessException("REQUEST_CONFLICT","请求编号已用于不同流水",HttpStatus.CONFLICT))
                .when(ledger).append(eq(identity.userId()),any());
        mvc.perform(post("/api/v1/users/me/portfolio-ledger/transactions").principal(token)
                        .contentType(MediaType.APPLICATION_JSON).content(valid))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("REQUEST_CONFLICT"));
    }

    @Test void valuationAndAnalyticsEndpointsAreStrictAndMethodScoped() throws Exception {
        Valuation valuation=new Valuation("2026-09-07","COMPLETE",299500L,315000L,614500L,
                List.of(new ValuationPosition("SH600030",100,1050L,105000L)),List.of(),Instant.parse("2026-09-07T10:00:00Z"));
        doReturn(new ValuationList(List.of(valuation))).when(valuations).valuations(identity.userId());
        doReturn(new ValuationResult(valuation,false)).when(valuations).save(eq(identity.userId()),isNull());
        doReturn(new ValuationResult(valuation,true)).when(valuations).save(identity.userId(),LocalDate.of(2026,9,7));
        doReturn(new Analysis(false,null,null,null,null)).when(analytics).analyze(identity.userId());

        mvc.perform(get("/api/v1/users/me/portfolio-valuations").principal(token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.points[0].valuationDate").value("2026-09-07"))
                .andExpect(jsonPath("$.data.points[0].state").value("COMPLETE"))
                .andExpect(jsonPath("$.data.points[0].equityFen").value(614500))
                .andExpect(jsonPath("$.data.points[0].positions[0].priceFen").value(1050));
        mvc.perform(post("/api/v1/users/me/portfolio-valuations").principal(token)
                        .contentType(MediaType.APPLICATION_JSON).content(""))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.reused").value(false));
        verify(valuations).save(eq(identity.userId()),isNull());
        mvc.perform(post("/api/v1/users/me/portfolio-valuations").principal(token)
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isOk());
        mvc.perform(post("/api/v1/users/me/portfolio-valuations").principal(token)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"date\":\"2026-09-07\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.reused").value(true));
        verify(valuations).save(identity.userId(),LocalDate.of(2026,9,7));
        mvc.perform(post("/api/v1/users/me/portfolio-valuations").principal(token)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"date\":null}"))
                .andExpect(status().isOk());

        for(String body:List.of(
                "{\"date\":\"2026-9-7\"}",
                "{\"date\":20260907}",
                "{\"date\":\"2026-09-07\",\"extra\":1}",
                "{\"date\":\"2026-09-07\",\"date\":\"2026-09-07\"}",
                "{\"date\":\"2026-09-07\"} trailing",
                "[]",
                "{\"date\":\""+"1".repeat(4200)+"\"}")){
            mvc.perform(post("/api/v1/users/me/portfolio-valuations").principal(token)
                            .contentType(MediaType.APPLICATION_JSON).content(body))
                    .andExpect(status().is4xxClientError());
        }
        mvc.perform(post("/api/v1/users/me/portfolio-valuations").principal(token)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"date\":\"2026-09-07\"}").queryParam("x","1"))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/api/v1/users/me/portfolio-valuations").principal(token)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"date\":\""+"1".repeat(5000)+"\"}"))
                .andExpect(status().isPayloadTooLarge()).andExpect(jsonPath("$.code").value("PAYLOAD_TOO_LARGE"));

        mvc.perform(get("/api/v1/users/me/portfolio-analytics").principal(token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.active").value(false))
                .andExpect(jsonPath("$.data.curve").doesNotExist());
        mvc.perform(get("/api/v1/users/me/portfolio-analytics").principal(token).queryParam("x","1"))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/api/v1/users/me/portfolio-analytics"))
                .andExpect(status().isUnauthorized());

        doThrow(new BusinessException("PORTFOLIO_VALUATION_DATE_INVALID","所选日期不是沪深交易日",HttpStatus.UNPROCESSABLE_ENTITY))
                .when(valuations).save(eq(identity.userId()),any());
        mvc.perform(post("/api/v1/users/me/portfolio-valuations").principal(token)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"date\":\"2026-09-12\"}"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("PORTFOLIO_VALUATION_DATE_INVALID"));
    }

    @Test void analyticsEndpointSerializesExtendedIndustryRiskAndKeepsOtherRiskFields() throws Exception {
        IndustryRisk industry=new IndustryRisk("AVAILABLE",null,"证监会行业分类","2026-12-14",
                List.of(new IndustryGroup("K70房地产业",1,140000L,44.4444),
                        new IndustryGroup("J66货币金融服务",1,105000L,33.3333)),
                1,70000L,77.7778);
        Risk risk=new Risk("2026-09-07","AVAILABLE",null,2.1794,21,
                new Correlation("AVAILABLE",null,0.4231,List.of(new CorrelationPair("SH600030","SZ000002",0.4231))),
                new Concentration("AVAILABLE",null,"SZ000002",75.8621,50.0,true),
                industry,0.8137,List.of("note"),List.of());
        doReturn(new Analysis(true,null,risk,null,null)).when(analytics).analyze(identity.userId());

        mvc.perform(get("/api/v1/users/me/portfolio-analytics").principal(token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.active").value(true))
                .andExpect(jsonPath("$.data.risk.industryRisk.state").value("AVAILABLE"))
                .andExpect(jsonPath("$.data.risk.industryRisk.reason").doesNotExist())
                .andExpect(jsonPath("$.data.risk.industryRisk.standard").value("证监会行业分类"))
                .andExpect(jsonPath("$.data.risk.industryRisk.snapshotDate").value("2026-12-14"))
                .andExpect(jsonPath("$.data.risk.industryRisk.groups.length()").value(2))
                .andExpect(jsonPath("$.data.risk.industryRisk.groups[0].industry").value("K70房地产业"))
                .andExpect(jsonPath("$.data.risk.industryRisk.groups[0].count").value(1))
                .andExpect(jsonPath("$.data.risk.industryRisk.groups[0].marketValueFen").value(140000))
                .andExpect(jsonPath("$.data.risk.industryRisk.groups[0].weightPercent").value(44.4444))
                .andExpect(jsonPath("$.data.risk.industryRisk.groups[1].industry").value("J66货币金融服务"))
                .andExpect(jsonPath("$.data.risk.industryRisk.groups[1].marketValueFen").value(105000))
                .andExpect(jsonPath("$.data.risk.industryRisk.unclassifiedCount").value(1))
                .andExpect(jsonPath("$.data.risk.industryRisk.unclassifiedValueFen").value(70000))
                .andExpect(jsonPath("$.data.risk.industryRisk.coveragePercent").value(77.7778))
                // 原 D 批风险字段保持兼容：波动、相关性、集中度、回撤与说明仍按原字段返回。
                .andExpect(jsonPath("$.data.risk.volatilityState").value("AVAILABLE"))
                .andExpect(jsonPath("$.data.risk.volatilityPercent").value(2.1794))
                .andExpect(jsonPath("$.data.risk.correlation.state").value("AVAILABLE"))
                .andExpect(jsonPath("$.data.risk.correlation.pairs[0].value").value(0.4231))
                .andExpect(jsonPath("$.data.risk.concentration.topInstrumentId").value("SZ000002"))
                .andExpect(jsonPath("$.data.risk.concentration.concentrationTriggered").value(true))
                .andExpect(jsonPath("$.data.risk.maxDrawdownPercent").value(0.8137))
                .andExpect(jsonPath("$.data.risk.notes[0]").value("note"));
    }
}
