package com.aistock.user.strategy;

import static com.aistock.user.strategy.InvestmentPreferenceRecords.*;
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
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.core.MethodParameter;
import org.springframework.http.MediaType;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionStatus;
import org.springframework.web.bind.support.WebDataBinderFactory;
import org.springframework.web.context.request.NativeWebRequest;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.method.support.ModelAndViewContainer;

/** 第一阶段（01—05）投资偏好与模板测试：验证模板完整性、预算上限、邮箱校验、并发冲突与严格 JSON。 */
class InvestmentPreferenceTest {
    private static final UUID USER_ID = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final Instant NOW = Instant.parse("2026-12-28T05:00:00Z");

    private final ObjectMapper json = new ObjectMapper()
            .findAndRegisterModules()
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
    private final Identity identity = new Identity(USER_ID, "USER", false, 1);
    private final UsernamePasswordAuthenticationToken token =
            new UsernamePasswordAuthenticationToken(identity, null, List.of());

    private JdbcTemplate db;
    private PlatformTransactionManager txManager;
    private InvestmentPreferenceService service;
    private MockMvc mvc;

    @BeforeEach
    void setup() {
        db = mock(JdbcTemplate.class);
        txManager = mock(PlatformTransactionManager.class);
        when(txManager.getTransaction(any())).thenReturn(mock(TransactionStatus.class));
        service = new InvestmentPreferenceService(db, txManager, Clock.fixed(NOW, ZoneOffset.UTC), json);
        mvc = MockMvcBuilders.standaloneSetup(new InvestmentPreferenceController(service, json))
                .setControllerAdvice(new ApiExceptionHandler())
                .setMessageConverters(new MappingJackson2HttpMessageConverter(json))
                .setCustomArgumentResolvers(new HandlerMethodArgumentResolver() {
                    @Override
                    public boolean supportsParameter(MethodParameter parameter) {
                        return Authentication.class.isAssignableFrom(parameter.getParameterType());
                    }

                    @Override
                    public Object resolveArgument(MethodParameter parameter, ModelAndViewContainer container,
                                                  NativeWebRequest request, WebDataBinderFactory binder) {
                        return request.getUserPrincipal();
                    }
                }).build();
    }

    private static InvestmentPreferenceInput sampleInput(
            String style, String bias, int left, int right,
            List<String> indicators, boolean notifyEmail, long revision) {
        return new InvestmentPreferenceInput(
                style, "SWING", 20, 10, bias, left, right, 25, indicators,
                true, notifyEmail, true, false, 22, 8, "DAILY",
                new BuyDefaults(List.of(40, 30, 20, 10), 3, true, true, true),
                new SellDefaults(20, 8, 8, 20, true),
                revision
        );
    }

    @Test
    void templatesIncludeAllFiveStylesAndValidDefaults() {
        assertEquals(5, InvestmentStrategyTemplates.TEMPLATES.size());
        assertEquals(
                List.of("CONSERVATIVE", "BALANCED", "AGGRESSIVE", "LONG_TERM", "CUSTOM"),
                InvestmentStrategyTemplates.TEMPLATES.stream().map(StyleTemplate::code).toList()
        );
        for (StyleTemplate t : InvestmentStrategyTemplates.TEMPLATES) {
            PreferenceDefaults d = t.defaults();
            var input = new InvestmentPreferenceInput(
                    d.styleTemplate(), d.horizon(), d.customHoldDays(), d.reviewCycleDays(),
                    d.entryBias(), d.leftBudgetPct(), d.rightBudgetPct(), d.maxSingleStockPct(),
                    d.indicators(), d.notifyInApp(), d.notifyEmail(), d.dailyDigest(),
                    d.quietHoursEnabled(), d.quietStartHour(), d.quietEndHour(), d.notifyFrequency(),
                    d.defaultBuyRules(), d.defaultSellRules(), 0L
            );
            assertDoesNotThrow(() -> InvestmentPreferenceService.validate(input), t.code());
        }
        assertTrue(InvestmentStrategyTemplates.INDICATORS.stream().anyMatch(i -> "PREDICTION_5D".equals(i.code())));
    }

    @Test
    void rejectsInvalidHybridBudgetsIndicatorsAndTranches() {
        var overBudget = sampleInput("BALANCED", "HYBRID", 60, 50, List.of("MA"), false, 0);
        assertEquals("INVESTMENT_PREFERENCE_INVALID",
                assertThrows(BusinessException.class, () -> InvestmentPreferenceService.validate(overBudget)).code());

        var leftMismatch = sampleInput("LONG_TERM", "LEFT", 80, 20, List.of("MA"), false, 0);
        assertThrows(BusinessException.class, () -> InvestmentPreferenceService.validate(leftMismatch));

        var duplicateIndicator = sampleInput("BALANCED", "RIGHT", 0, 100, List.of("MA", "MA"), false, 0);
        assertThrows(BusinessException.class, () -> InvestmentPreferenceService.validate(duplicateIndicator));

        var emptyIndicators = sampleInput("BALANCED", "RIGHT", 0, 100, List.of(), false, 0);
        assertThrows(BusinessException.class, () -> InvestmentPreferenceService.validate(emptyIndicators));

        var badTranche = new InvestmentPreferenceInput(
                "BALANCED", "SWING", 20, 10, "RIGHT", 0, 100, 25, List.of("MA"),
                true, false, true, false, 22, 8, "DAILY",
                new BuyDefaults(List.of(40, 40), 3, true, false, true),
                new SellDefaults(20, 8, 8, 20, true), 0L
        );
        assertThrows(BusinessException.class, () -> InvestmentPreferenceService.validate(badTranche));
    }

    @Test
    @SuppressWarnings("unchecked")
    void returnsDefaultsWhenUnsetAndRejectsEmailEnableWhenUnverified() {
        when(db.query(contains("FROM user_account"), any(RowMapper.class), eq(USER_ID.toString())))
                .thenReturn(List.of(invokeAccountRow(false)));
        when(db.query(contains("FROM user_investment_preference"), any(RowMapper.class), eq(USER_ID.toString())))
                .thenReturn(List.of());

        var view = service.view(USER_ID);
        assertEquals("BALANCED", view.styleTemplate());
        assertEquals("PENDING", view.onboardingState());
        assertFalse(view.emailVerified());
        assertEquals(0L, view.revision());
        assertEquals(5, view.templates().size());

        var enableEmail = sampleInput("BALANCED", "HYBRID", 40, 60, List.of("MA", "MACD"), true, 0);
        BusinessException emailError = assertThrows(BusinessException.class, () -> service.save(USER_ID, enableEmail));
        assertEquals("EMAIL_NOT_VERIFIED", emailError.code());
        assertEquals(422, emailError.status().value());
    }

    @Test
    @SuppressWarnings("unchecked")
    void enforcesOptimisticRevisionConflictAndAllowsResetAndIdempotentSkip() {
        when(db.query(contains("FROM user_account"), any(RowMapper.class), eq(USER_ID.toString())))
                .thenReturn(List.of(invokeAccountRow(true)));
        when(db.query(contains("FROM user_investment_preference"), any(RowMapper.class), eq(USER_ID.toString())))
                .thenAnswer(inv -> {
                    var rs = mock(java.sql.ResultSet.class);
                    when(rs.getString(1)).thenReturn("LONG_TERM");
                    when(rs.getString(2)).thenReturn(InvestmentStrategyTemplates.TEMPLATE_VERSION);
                    when(rs.getString(3)).thenReturn("LONG");
                    when(rs.getInt(4)).thenReturn(120);
                    when(rs.getInt(5)).thenReturn(30);
                    when(rs.getString(6)).thenReturn("LEFT");
                    when(rs.getInt(7)).thenReturn(100);
                    when(rs.getInt(8)).thenReturn(0);
                    when(rs.getInt(9)).thenReturn(20);
                    when(rs.getString(10)).thenReturn("[\"MA\",\"VOLUME\"]");
                    when(rs.getBoolean(11)).thenReturn(true);
                    when(rs.getBoolean(12)).thenReturn(false);
                    when(rs.getBoolean(13)).thenReturn(true);
                    when(rs.getBoolean(14)).thenReturn(false);
                    when(rs.getInt(15)).thenReturn(22);
                    when(rs.getInt(16)).thenReturn(8);
                    when(rs.getString(17)).thenReturn("DIGEST_ONLY");
                    when(rs.getString(18)).thenReturn("{\"tranchePcts\":[25,25,25,25],\"minIntervalDays\":10,\"useTrendConfirm\":false,\"usePullback\":true,\"predictionOptional\":true}");
                    when(rs.getString(19)).thenReturn("{\"takeProfitPct\":35,\"trailingDrawdownPct\":15,\"stopLossPct\":15,\"maxHoldDays\":120,\"techSellEnabled\":false}");
                    when(rs.getString(20)).thenReturn("SAVED");
                    when(rs.getLong(21)).thenReturn(3L);
                    when(rs.getTimestamp(22)).thenReturn(Timestamp.from(NOW));
                    RowMapper<Object> mapper = inv.getArgument(1);
                    return List.of(mapper.mapRow(rs, 0));
                });

        var stale = sampleInput("BALANCED", "HYBRID", 40, 60, List.of("MA"), true, 2L);
        BusinessException conflict = assertThrows(BusinessException.class, () -> service.save(USER_ID, stale));
        assertEquals("REVISION_CONFLICT", conflict.code());
        assertEquals(409, conflict.status().value());

        // Already SAVED -> skip returns existing row without writing
        var skipped = service.skip(USER_ID);
        assertEquals("SAVED", skipped.onboardingState());
        assertEquals(3L, skipped.revision());
        verify(db, never()).update(anyString(), any(Object[].class));

        // Reset with matching revision writes template defaults and increments revision
        when(db.update(startsWith("UPDATE user_investment_preference"), any(Object[].class))).thenReturn(1);
        var reset = service.reset(USER_ID, "CONSERVATIVE", 3L);
        assertEquals("CONSERVATIVE", reset.styleTemplate());
        assertEquals(4L, reset.revision());
        assertEquals("RIGHT", reset.entryBias());
    }

    @Test
    @SuppressWarnings("unchecked")
    void controllerEnforcesAuthNoQueryStrictJsonAndSizeLimit() throws Exception {
        mvc.perform(get("/api/v1/users/me/investment-preferences"))
                .andExpect(status().isUnauthorized());

        mvc.perform(get("/api/v1/users/me/investment-preferences").param("userId", "other").principal(token))
                .andExpect(status().isBadRequest());

        var validBody = json.writeValueAsString(sampleInput(
                "BALANCED", "HYBRID", 40, 60, List.of("MA", "MACD", "RSI", "VOLUME", "PREDICTION_5D"), false, 0));
        when(db.query(contains("FROM user_account"), any(RowMapper.class), eq(USER_ID.toString())))
                .thenReturn(List.of(invokeAccountRow(true)));
        when(db.query(contains("FROM user_investment_preference"), any(RowMapper.class), eq(USER_ID.toString())))
                .thenReturn(List.of());
        when(db.update(startsWith("UPDATE user_investment_preference"), any(Object[].class))).thenReturn(0);
        when(db.update(startsWith("INSERT INTO user_investment_preference"), any(Object[].class))).thenReturn(1);

        mvc.perform(put("/api/v1/users/me/investment-preferences").principal(token)
                        .contentType(MediaType.APPLICATION_JSON).content(validBody))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value("OK"))
                .andExpect(jsonPath("$.data.styleTemplate").value("BALANCED"))
                .andExpect(jsonPath("$.data.onboardingState").value("SAVED"))
                .andExpect(jsonPath("$.data.revision").value(1));

        // Unknown field rejected
        mvc.perform(put("/api/v1/users/me/investment-preferences").principal(token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(validBody.substring(0, validBody.length() - 1) + ",\"extra\":1}"))
                .andExpect(status().isBadRequest());

        // Duplicate field rejected
        mvc.perform(put("/api/v1/users/me/investment-preferences").principal(token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"revision\":0,\"revision\":1}"))
                .andExpect(status().isBadRequest());

        // Trailing token rejected
        mvc.perform(put("/api/v1/users/me/investment-preferences").principal(token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(validBody + " {}"))
                .andExpect(status().isBadRequest());

        // Oversized payload rejected
        mvc.perform(put("/api/v1/users/me/investment-preferences").principal(token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"pad\":\"" + "a".repeat(9000) + "\"}"))
                .andExpect(status().isPayloadTooLarge());

        // Reset with invalid extra key rejected
        mvc.perform(post("/api/v1/users/me/investment-preferences/reset").principal(token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"revision\":0,\"extra\":true}"))
                .andExpect(status().isBadRequest());
    }

    private Object invokeAccountRow(boolean verified) {
        try {
            var accountClass = Class.forName("com.aistock.user.strategy.InvestmentPreferenceService$AccountState");
            var ctor = accountClass.getDeclaredConstructor(String.class, boolean.class);
            ctor.setAccessible(true);
            return ctor.newInstance(USER_ID.toString(), verified);
        } catch (Exception error) {
            throw new RuntimeException(error);
        }
    }
}
