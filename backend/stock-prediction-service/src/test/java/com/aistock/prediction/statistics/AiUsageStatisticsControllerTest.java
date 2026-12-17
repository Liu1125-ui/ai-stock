package com.aistock.prediction.statistics;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.aistock.common.*;
import com.aistock.common.statistics.*;
import com.aistock.prediction.aiusage.AiUsageRecords;
import com.aistock.prediction.security.*;
import com.fasterxml.jackson.databind.*;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.*;
import org.springframework.mock.web.MockCookie;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;
import org.springframework.test.context.web.WebAppConfiguration;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

@WebAppConfiguration @SpringJUnitConfig(AiUsageStatisticsControllerTest.Config.class)
class AiUsageStatisticsControllerTest {
    static final Clock CLOCK = Clock.fixed(Instant.parse("2026-12-16T04:00:00Z"), ZoneOffset.UTC);
    static final String PATH = "/api/v1/admin/statistics/ai-usage";
    static final List<String> DATA_FIELDS = List.of("meta", "events", "success", "failed", "cacheHits", "externalRequests",
            "cacheHitRate", "unknownTokenUsageEvents", "tokenUsage", "kinds", "errorCodes", "concurrency", "unknown");
    static final List<String> SENSITIVE_KEYS = List.of("question", "answer", "apiKey", "api_key", "email", "password", "secret", "promptText", "answerText");

    @Configuration @EnableWebSecurity @org.springframework.web.servlet.config.annotation.EnableWebMvc
    @Import({PredictionSecurityConfiguration.class, AiUsageStatisticsController.class, ApiExceptionHandler.class})
    static class Config {
        @Bean AiUsageStatisticsRepository repository() { return mock(AiUsageStatisticsRepository.class); }
        @Bean Clock clock() { return CLOCK; }
        @Bean SessionIdentityClient identity() { return (input, token) -> {
            if (input.token().equals("broken")) throw new IllegalStateException("private endpoint");
            if (input.token().equals("malformed")) return ApiResponse.success(new SessionIdentityClient.Identity(null, "ADMIN", false, -1), "test");
            return ApiResponse.success(new SessionIdentityClient.Identity(UUID.nameUUIDFromBytes(input.token().getBytes()),
                    input.token().equals("admin") ? "ADMIN" : "USER", false, 0), "test");
        }; }
        @Bean static org.springframework.context.support.PropertySourcesPlaceholderConfigurer properties() {
            var p = new org.springframework.context.support.PropertySourcesPlaceholderConfigurer();
            var v = new Properties();
            v.put("aistock.internal.token", "test-only");
            p.setProperties(v);
            return p;
        }
    }

    @Autowired WebApplicationContext context;
    @Autowired AiUsageStatisticsRepository repository;
    private static final ObjectMapper JSON = new ObjectMapper().findAndRegisterModules();

    private static AiUsageStatisticsRecords.AiUsageSummary empty(StatisticsWindow w, Instant now) {
        var kinds = new ArrayList<StatisticsRecords.CountByKey>();
        for (String kind : AiUsageRecords.KINDS) kinds.add(new StatisticsRecords.CountByKey(kind, "0"));
        return new AiUsageStatisticsRecords.AiUsageSummary(StatisticsMeta.of(w, now), "0", "0", "0", "0", "0", null, "0",
                new AiUsageStatisticsRecords.TokenUsageSummary("0", "0", null, null, null, false), kinds, List.of(),
                new AiUsageStatisticsRecords.Concurrency("1", "0", "AI_BUSY", "GLOBAL_PAID_MAAS_OPERATIONS", "prediction_explanation_slot 单槽租约"),
                new AiUsageStatisticsRecords.UnknownNotes("token 缺失记 null", "token 三项全空的事件数", "cacheHits / events × 100",
                        "实际发起外部模型调用的事件数", "并发上限来自单槽", "只记录调用元数据；不记录 API key、问题正文、回答正文、邮箱或用户口令。", "无事件时各计数为 0"));
    }

    private static AiUsageStatisticsRecords.AiUsageSummary populated(StatisticsWindow w, Instant now) {
        var kinds = new ArrayList<StatisticsRecords.CountByKey>();
        Map<String, String> counts = Map.of(AiUsageRecords.STOCK_ANALYSIS, "2", AiUsageRecords.PREDICTION_EXPLANATION, "1",
                AiUsageRecords.COMPARISON_EXPLANATION, "2", AiUsageRecords.STOCK_QUESTION, "1",
                AiUsageRecords.PORTFOLIO_QUESTION, "1", AiUsageRecords.QUICK_COMPARISON, "1");
        for (String kind : AiUsageRecords.KINDS) kinds.add(new StatisticsRecords.CountByKey(kind, counts.get(kind)));
        return new AiUsageStatisticsRecords.AiUsageSummary(StatisticsMeta.of(w, now), "8", "5", "2", "1", "7", "12.50", "3",
                new AiUsageStatisticsRecords.TokenUsageSummary("5", "3", "120", "80", "200", true), kinds,
                List.of(new StatisticsRecords.CountByKey("AI_BUSY", "1"), new StatisticsRecords.CountByKey("AI_UNAVAILABLE", "1")),
                new AiUsageStatisticsRecords.Concurrency("1", "1", "AI_BUSY", "GLOBAL_PAID_MAAS_OPERATIONS", "prediction_explanation_slot 单槽租约"),
                new AiUsageStatisticsRecords.UnknownNotes("token 缺失记 null", "token 三项全空的事件数", "cacheHits / events × 100",
                        "实际发起外部模型调用的事件数", "并发上限来自单槽", "只记录调用元数据；不记录 API key、问题正文、回答正文、邮箱或用户口令。", "无事件时各计数为 0"));
    }

    @BeforeEach void stub() {
        reset(repository);
        when(repository.summary(any(StatisticsWindow.class), any(Instant.class)))
                .thenAnswer(inv -> populated(inv.getArgument(0), inv.getArgument(1)));
    }

    private org.springframework.test.web.servlet.MockMvc mvc() {
        return MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    }

    @Test void rejectsNonAdminAndBrokenIdentityWithoutReturningData() throws Exception {
        var mvc = mvc();
        mvc.perform(get(PATH).header("X-Role", "ADMIN")).andExpect(status().isUnauthorized()).andExpect(header().string("Cache-Control", "no-store"));
        mvc.perform(get(PATH).cookie(new MockCookie("AISTOCK_SESSION", "user"))).andExpect(status().isForbidden());
        mvc.perform(get(PATH).cookie(new MockCookie("AISTOCK_SESSION", "admin"), new MockCookie("AISTOCK_SESSION", "admin"))).andExpect(status().isUnauthorized());
        mvc.perform(get(PATH).cookie(new MockCookie("AISTOCK_SESSION", "malformed"))).andExpect(status().isServiceUnavailable()).andExpect(jsonPath("$.data").isEmpty());
        mvc.perform(get(PATH).cookie(new MockCookie("AISTOCK_SESSION", "broken"))).andExpect(status().isServiceUnavailable());
        verify(repository, never()).summary(any(), any());
        mvc.perform(get(PATH).cookie(new MockCookie("AISTOCK_SESSION", "admin"))).andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"));
    }

    @Test void defaultsToLast30ShanghaiDaysAndForwardsExplicitWindow() throws Exception {
        var mvc = mvc();
        var admin = new MockCookie("AISTOCK_SESSION", "admin");
        mvc.perform(get(PATH).cookie(admin)).andExpect(status().isOk());
        var captor = ArgumentCaptor.forClass(StatisticsWindow.class);
        verify(repository, times(1)).summary(captor.capture(), eq(CLOCK.instant()));
        var defaults = captor.getValue();
        assertEquals(LocalDate.parse("2026-11-17"), defaults.from());
        assertEquals(LocalDate.parse("2026-12-16"), defaults.to());
        assertEquals(Instant.parse("2026-11-16T16:00:00Z"), defaults.startInclusive());
        assertEquals(Instant.parse("2026-12-16T16:00:00Z"), defaults.endExclusive());

        reset(repository);
        when(repository.summary(any(StatisticsWindow.class), any(Instant.class))).thenAnswer(inv -> populated(inv.getArgument(0), inv.getArgument(1)));
        mvc.perform(get(PATH).cookie(admin).param("from", "2026-12-01").param("to", "2026-12-10")).andExpect(status().isOk());
        var explicit = ArgumentCaptor.forClass(StatisticsWindow.class);
        verify(repository).summary(explicit.capture(), any());
        assertEquals(LocalDate.parse("2026-12-01"), explicit.getValue().from());
        assertEquals(LocalDate.parse("2026-12-10"), explicit.getValue().to());
    }

    @Test void invalidWindowsReturnStatisticsQueryInvalid() throws Exception {
        var mvc = mvc();
        var admin = new MockCookie("AISTOCK_SESSION", "admin");
        for (String[] params : List.of(
                new String[]{"from", "2026-12-16", "to", "2026-12-01"},
                new String[]{"from", "2026-12-01"},
                new String[]{"to", "2026-12-10"},
                new String[]{"from", "2026-99-99", "to", "2026-12-10"},
                new String[]{"from", "2026-12-01", "to", "2026-12-17"},
                new String[]{"from", "2026-12-01", "to", "2026-12-10", "secret", "x"},
                new String[]{"secret", "x"},
                new String[]{"from", "2026-01-01", "to", "2026-12-10"})) {
            var request = get(PATH).cookie(admin);
            for (int i = 0; i < params.length; i += 2) request.param(params[i], params[i + 1]);
            mvc.perform(request).andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("STATISTICS_QUERY_INVALID"))
                    .andExpect(jsonPath("$.data").isEmpty());
        }
        verify(repository, never()).summary(any(), any());
    }

    @Test void responseIsWhitelistedMetadataOnly() throws Exception {
        var response = mvc().perform(get(PATH).cookie(new MockCookie("AISTOCK_SESSION", "admin"))).andExpect(status().isOk()).andReturn();
        String body = new String(response.getResponse().getContentAsByteArray(), java.nio.charset.StandardCharsets.UTF_8);
        var root = JSON.readTree(body);
        var data = root.path("data");
        assertTrue(data.isObject());
        var fields = new ArrayList<String>();
        data.fieldNames().forEachRemaining(fields::add);
        assertEquals(DATA_FIELDS, fields);
        for (String sensitive : SENSITIVE_KEYS) assertFalse(data.has(sensitive), "unexpected field " + sensitive);
        assertFalse(body.contains("SENTINEL"));
        assertEquals("8", data.path("events").asText());
        assertEquals("5", data.path("success").asText());
        assertEquals("2", data.path("failed").asText());
        assertEquals("1", data.path("cacheHits").asText());
        assertEquals("7", data.path("externalRequests").asText());
        assertEquals("12.50", data.path("cacheHitRate").asText());
        assertEquals("3", data.path("unknownTokenUsageEvents").asText());
        assertTrue(data.path("unknown").isObject());
        assertTrue(data.path("unknown").path("privacy").asText().contains("不记录"));
        assertEquals("1", data.path("concurrency").path("limit").asText());
        assertEquals("1", data.path("concurrency").path("busyRejects").asText());
        assertEquals("AI_BUSY", data.path("concurrency").path("busyErrorCode").asText());
        assertEquals(AiUsageRecords.KINDS.size(), data.path("kinds").size());
        assertTrue(data.path("tokenUsage").path("partial").asBoolean());
    }

    @Test void emptyWindowReturnsZeroCountsNullRateAndNoErrorCodes() throws Exception {
        reset(repository);
        when(repository.summary(any(StatisticsWindow.class), any(Instant.class)))
                .thenAnswer(inv -> empty(inv.getArgument(0), inv.getArgument(1)));
        var response = mvc().perform(get(PATH).cookie(new MockCookie("AISTOCK_SESSION", "admin"))).andExpect(status().isOk()).andReturn();
        var data = JSON.readTree(new String(response.getResponse().getContentAsByteArray(), java.nio.charset.StandardCharsets.UTF_8)).path("data");
        assertEquals("0", data.path("events").asText());
        assertEquals("0", data.path("success").asText());
        assertEquals("0", data.path("failed").asText());
        assertEquals("0", data.path("cacheHits").asText());
        assertEquals("0", data.path("externalRequests").asText());
        assertTrue(data.path("cacheHitRate").isNull());
        assertTrue(data.path("tokenUsage").path("promptTokens").isNull());
        assertTrue(data.path("tokenUsage").path("totalTokens").isNull());
        assertFalse(data.path("tokenUsage").path("partial").asBoolean());
        assertTrue(data.path("errorCodes").isEmpty());
        data.path("kinds").forEach(k -> assertEquals("0", k.path("count").asText()));
    }

    @Test void repositoryFailureReturnsUnavailableWithoutPartialData() throws Exception {
        reset(repository);
        when(repository.summary(any(StatisticsWindow.class), any(Instant.class)))
                .thenThrow(new BusinessException("STATISTICS_UNAVAILABLE", "AI用量统计暂不可用，请稍后重试", org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE));
        mvc().perform(get(PATH).cookie(new MockCookie("AISTOCK_SESSION", "admin"))).andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("STATISTICS_UNAVAILABLE")).andExpect(jsonPath("$.data").isEmpty());
    }
}
