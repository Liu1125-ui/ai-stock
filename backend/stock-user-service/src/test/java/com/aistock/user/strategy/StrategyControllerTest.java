package com.aistock.user.strategy;

import static com.aistock.user.strategy.StrategyDomainRecords.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.aistock.common.ApiExceptionHandler;
import com.aistock.user.session.Identity;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.core.MethodParameter;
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

/** 策略控制器与内部调度接口测试：验证鉴权、估值能力受阻披露、AI 授权确认与内部令牌拦截。 */
class StrategyControllerTest {
    private static final UUID USER_ID = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final String SIGNAL_ID = "22222222-2222-2222-2222-222222222222";
    private final ObjectMapper json = new ObjectMapper().findAndRegisterModules().disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
    private final UsernamePasswordAuthenticationToken token =
            new UsernamePasswordAuthenticationToken(new Identity(USER_ID, "USER", false, 1), null, List.of());

    private StrategyService service;
    private StrategyEvaluationService eval;
    private MockMvc mvc;

    @BeforeEach
    void setup() {
        service = mock(StrategyService.class);
        eval = mock(StrategyEvaluationService.class);
        mvc = MockMvcBuilders.standaloneSetup(
                        new StrategyController(service, eval, json),
                        new InternalStrategyEvalController(eval, "secret-internal-token"))
                .setControllerAdvice(new ApiExceptionHandler())
                .setMessageConverters(new MappingJackson2HttpMessageConverter(json))
                .setCustomArgumentResolvers(new HandlerMethodArgumentResolver() {
                    @Override
                    public boolean supportsParameter(MethodParameter p) {
                        return Authentication.class.isAssignableFrom(p.getParameterType());
                    }

                    @Override
                    public Object resolveArgument(MethodParameter p, ModelAndViewContainer c,
                                                  NativeWebRequest r, WebDataBinderFactory b) {
                        return r.getUserPrincipal();
                    }
                }).build();
    }

    @Test
    void enforcesAuthAndServesCapabilitiesAndConsentGatedExplanation() throws Exception {
        mvc.perform(get("/api/v1/users/me/strategies")).andExpect(status().isUnauthorized());

        when(service.valuationCapability()).thenReturn(new ValuationCapabilityView(
                "BLOCKED_BY_DATA", "缺少历史估值分位序列", List.of("pe_ttm"), List.of("股息率")));
        mvc.perform(get("/api/v1/users/me/strategy-capabilities").principal(token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("BLOCKED_BY_DATA"));

        when(service.buildExplanationPreview(USER_ID, "SIGNAL", SIGNAL_ID, false)).thenReturn(
                new StrategyService.ExplanationPreview("SIGNAL", SIGNAL_ID, "摘要", false, true, "请先确认"));
        mvc.perform(post("/api/v1/users/me/strategy-explanations").principal(token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"targetType\":\"SIGNAL\",\"targetId\":\"" + SIGNAL_ID + "\",\"consent\":false}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.consentRequired").value(true));

        when(service.buildDraftFromSignal(USER_ID, SIGNAL_ID)).thenReturn(
                new StrategyService.DraftOrderSuggestion("SH600036", "BUY", 100, 3500L, SIGNAL_ID, 1, SIGNAL_ID, "草稿"));
        mvc.perform(post("/api/v1/users/me/strategy-signals/" + SIGNAL_ID + "/order-draft").principal(token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.suggestedQty").value(100));
    }

    @Test
    void internalEvalEndpointRejectsMissingOrWrongTokenAndRunsWithValidToken() throws Exception {
        mvc.perform(post("/internal/v1/strategies/eval-batch"))
                .andExpect(status().isUnauthorized());
        mvc.perform(post("/internal/v1/strategies/eval-batch").header("X-Service-Token", "wrong"))
                .andExpect(status().isUnauthorized());

        when(eval.runBatch("SCHEDULER_2100", LocalDate.of(2026, 12, 28), null)).thenReturn(
                new EvalBatchView("b1", "SCHEDULER_2100", LocalDate.of(2026, 12, 28), "DONE", 2, 1, 0, 0, 15, null,
                        Instant.now(), Instant.now()));
        mvc.perform(post("/internal/v1/strategies/eval-batch")
                        .header("X-Service-Token", "secret-internal-token")
                        .param("date", "2026-12-28"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.state").value("DONE"))
                .andExpect(jsonPath("$.data.triggeredCount").value(1));
    }

    @Test
    void validatesStrategyWriteRules() {
        var bad = new StrategyService.StrategyWriteInput(
                "测试", "INSTRUMENTS", List.of(), "CORE", "ACTIVE", "BALANCED",
                new EntryPlanConfig("TRANCHE", 100_000L, null, null, null, 2),
                new ExitPlanConfig(20, 100, List.of(), 0, 8, null, 8, null, false, false, null, false, false, 20, false),
                new RiskLimitsConfig(80, 20, 25, null, null, null, null, null, null, 0),
                new ConditionTree("ALL", List.of(new ConditionGroup("ALL", List.of(
                        new ConditionLeaf("rsi14", "LT", new BigDecimal("35"), "SCORE", 14))))),
                null, null
        );
        assertThrows(com.aistock.common.BusinessException.class, () -> StrategyService.validateWrite(bad));
    }
}
