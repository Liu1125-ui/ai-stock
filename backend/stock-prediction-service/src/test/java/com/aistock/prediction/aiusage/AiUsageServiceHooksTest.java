package com.aistock.prediction.aiusage;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.aistock.common.BusinessException;
import com.aistock.prediction.analysis.*;
import com.aistock.prediction.comparison.ComparisonRepository;
import com.aistock.prediction.comparisonai.*;
import com.aistock.prediction.explanation.*;
import com.aistock.prediction.forecast.ForecastRecords;
import com.aistock.prediction.forecast.ForecastRepository;
import com.aistock.prediction.modelcatalog.ModelRecords.Actor;
import com.aistock.prediction.portfolioanalysis.PortfolioRepository;
import com.aistock.prediction.portfolioquestion.*;
import static com.aistock.prediction.portfolioquestion.PortfolioQuestionRecords.Request;
import com.aistock.prediction.question.*;
import com.aistock.prediction.verification.VerificationQueryRepository;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.time.*;
import java.util.*;
import java.util.function.*;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;

class AiUsageServiceHooksTest {
    private final ObjectMapper m = new ObjectMapper().findAndRegisterModules().disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
    private final Clock clock = Clock.fixed(Instant.parse("2026-12-16T04:00:00Z"), ZoneOffset.UTC);
    private final AiUsageRepository repository = mock(AiUsageRepository.class);
    private final AiUsageRecorder recorder = new AiUsageRecorder(repository, clock);

    static final class FakeClient implements MaasClient {
        boolean enabled = true;
        String model = "model-safe";
        TokenUsage usage = TokenUsage.UNKNOWN;
        RuntimeException error;
        int calls;
        Function<Map<String, String>, JsonNode> generateFn;
        Function<Map<String, String>, JsonNode> analysisFn;
        Function<Map<String, String>, JsonNode> comparisonFn;
        BiFunction<String, Map<String, String>, JsonNode> questionFn;
        BiFunction<String, Map<String, String>, JsonNode> portfolioFn;

        public boolean enabled() { return enabled; }
        public String model() { return model; }
        public TokenUsage lastTokenUsage() { return usage; }

        private JsonNode run(Supplier<JsonNode> call) {
            calls++;
            if (error != null) throw error;
            return call.get();
        }

        public JsonNode generate(Map<String, String> facts) { return run(() -> generateFn.apply(facts)); }
        public JsonNode generateAnalysis(Map<String, String> facts) { return run(() -> analysisFn.apply(facts)); }
        public JsonNode generateComparison(Map<String, String> facts) { return run(() -> comparisonFn.apply(facts)); }
        public JsonNode generateQuestion(String question, Map<String, String> facts) { return run(() -> questionFn.apply(question, facts)); }
        public JsonNode generatePortfolioQuestion(String question, Map<String, String> facts) { return run(() -> portfolioFn.apply(question, facts)); }
    }

    private AiUsageRecords.Event event(int expected) {
        var captor = ArgumentCaptor.forClass(AiUsageRecords.Event.class);
        verify(repository, times(expected)).insert(captor.capture());
        return captor.getAllValues().get(expected - 1);
    }

    private static JsonNode json(ObjectMapper m, String text) {
        try {
            return m.readTree(text);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    // ---------- AnalysisService ----------

    private JsonNode analysisEvidence() {
        return json(m, """
            {"instrumentId":"SH600030","versionId":"11111111-1111-4111-8111-111111111111","provider":"baostock","priceBasis":"RAW","state":"AVAILABLE","formulaVersion":"tech-v1","freshness":"UNKNOWN","requestedRange":{"from":"2026-07-07","to":"2026-10-07"},"actualRange":{"from":"2026-09-29","to":"2026-09-30"},"bars":[{"date":"2026-09-29","close":"25.5","tradeStatus":1},{"date":"2026-09-30","close":"25.86","tradeStatus":1,"ma5":"25.9","ma10":null,"ma20":"25.0","dif":"0.2","dea":"0.1","macd":"0.2","rsi14":null}]}
            """);
    }

    private JsonNode analysisRaw(boolean invalid) {
        String readout = invalid ? "{{MA5_STATE}}，已经形成金叉。" : "{{MA5_STATE}}。";
        return json(m, "{\"paragraphs\":[{\"kind\":\"overview\",\"template\":\"{{STOCK}}截至{{AS_OF}}。\",\"refs\":[\"STOCK\",\"AS_OF\"]},"
                + "{\"kind\":\"readout\",\"template\":\"" + readout + "\",\"refs\":[\"MA5_STATE\"]},"
                + "{\"kind\":\"risk\",\"template\":\"{{BASIS_LIMIT}}。{{FRESHNESS_LIMIT}}。\",\"refs\":[\"BASIS_LIMIT\",\"FRESHNESS_LIMIT\"]}]}");
    }

    private AnalysisInput analysisInput() {
        return new AnalysisInput(UUID.randomUUID(), "SH600030", LocalDate.parse("2026-07-07"), LocalDate.parse("2026-10-07"),
                UUID.fromString("11111111-1111-4111-8111-111111111111"));
    }

    private AnalysisService analysisService(AnalysisRepository repo, AnalysisMarketClient market, MaasClient client) {
        return new AnalysisService(repo, market, client, m, clock, null, null, recorder);
    }

    @Test void analysisRecordsSuccessCacheHitBusyAndPostProcessingFailure() {
        var repo = mock(AnalysisRepository.class);
        var market = mock(AnalysisMarketClient.class);
        var fake = new FakeClient();
        fake.usage = new MaasClient.TokenUsage(12, 8, 20);
        fake.analysisFn = facts -> analysisRaw(false);
        var client = new AiUsageMaasClient(fake, recorder);
        var input = analysisInput();
        when(market.evidence(anyString(), any(), any(), any())).thenReturn(analysisEvidence());
        when(repo.begin(any(), any(), any())).thenReturn(new AnalysisRepository.Claim(true, m.createObjectNode().put("state", "RUNNING"), 1));
        when(repo.bindFacts(any(), anyLong(), any(), any())).thenReturn(new AnalysisRepository.Claim(true, m.createObjectNode(), 1));
        when(repo.complete(any(), anyLong(), any(), any(), any())).thenReturn(m.createObjectNode().put("state", "SUCCEEDED"));
        analysisService(repo, market, client).generate(UUID.randomUUID(), input);
        var success = event(1);
        assertEquals(AiUsageRecords.STOCK_ANALYSIS, success.kind());
        assertEquals(AiUsageRecords.SUCCESS, success.outcome());
        assertTrue(success.externalRequest());
        assertEquals(12, success.promptTokens());
        assertEquals(20, success.totalTokens());
        assertEquals("model-safe", success.model());

        reset(repository);
        when(repo.replay(any(), any(), any())).thenReturn(m.createObjectNode().put("state", "SUCCEEDED"));
        int before = fake.calls;
        analysisService(repo, market, client).generate(UUID.randomUUID(), input);
        var cache = event(1);
        assertEquals(AiUsageRecords.CACHE_HIT, cache.outcome());
        assertFalse(cache.externalRequest());
        assertEquals(before, fake.calls);

        reset(repository, repo);
        when(repo.begin(any(), any(), any())).thenReturn(new AnalysisRepository.Claim(true, m.createObjectNode(), 1));
        when(repo.bindFacts(any(), anyLong(), any(), any())).thenThrow(new BusinessException("AI_BUSY", "AI正在处理其他请求", HttpStatus.SERVICE_UNAVAILABLE));
        assertThrows(BusinessException.class, () -> analysisService(repo, market, client).generate(UUID.randomUUID(), input));
        var busy = event(1);
        assertEquals(AiUsageRecords.FAILED, busy.outcome());
        assertFalse(busy.externalRequest());
        assertEquals(AiUsageRecords.AI_BUSY, busy.errorCode());

        reset(repository, repo);
        when(repo.begin(any(), any(), any())).thenReturn(new AnalysisRepository.Claim(true, m.createObjectNode(), 1));
        when(repo.bindFacts(any(), anyLong(), any(), any())).thenReturn(new AnalysisRepository.Claim(true, m.createObjectNode(), 1));
        fake.analysisFn = facts -> analysisRaw(true);
        analysisService(repo, market, client).generate(UUID.randomUUID(), input);
        var invalid = event(1);
        assertEquals(AiUsageRecords.FAILED, invalid.outcome());
        assertTrue(invalid.externalRequest());
        assertEquals("AI_OUTPUT_INVALID", invalid.errorCode());
        assertEquals(12, invalid.promptTokens());
        assertEquals(20, invalid.totalTokens());
    }

    // ---------- ExplanationService ----------

    private JsonNode explanationSnapshot() {
        return json(m, """
            {"input":{"originRawClose":"25.86","originDate":"2026-09-30"},"prediction":{"publicationRevision":1,"points":[{"step":1,"targetDate":"2026-10-08","referencePrice":"25.8"},{"step":2,"targetDate":"2026-10-09","referencePrice":"25.9"},{"step":3,"targetDate":"2026-10-12","referencePrice":"26.0"},{"step":4,"targetDate":"2026-10-13","referencePrice":"26.1"},{"step":5,"targetDate":"2026-10-14","referencePrice":"26.2"}]}}
            """);
    }

    private JsonNode explanationModel() {
        return json(m, "{\"artifactId\":\"artifact-a\",\"manifest\":{\"trainingCutoff\":\"2023-12-31\"},\"manifestHash\":\"a\",\"checkpointHash\":\"b\"}");
    }

    private JsonNode explanationRaw() {
        return json(m, "{\"paragraphs\":[{\"kind\":\"overview\",\"template\":\"趋势为{{TREND}}。\",\"refs\":[\"TREND\"]},{\"kind\":\"readout\",\"template\":\"参考{{P1}}。\",\"refs\":[\"P1\"]},{\"kind\":\"risk\",\"template\":\"{{LIMIT}}。\",\"refs\":[\"LIMIT\"]}]}");
    }

    @Test void explanationRecordsSuccessCacheBusyAndExternalFailure() {
        UUID user = UUID.randomUUID(), prediction = UUID.randomUUID(), operation = UUID.randomUUID();
        var forecasts = mock(ForecastRepository.class);
        var verifications = mock(VerificationQueryRepository.class);
        var repo = mock(ExplanationRepository.class);
        var fake = new FakeClient();
        fake.usage = new MaasClient.TokenUsage(7, 5, 12);
        fake.generateFn = facts -> explanationRaw();
        var client = new AiUsageMaasClient(fake, recorder);
        when(forecasts.get(user, prediction)).thenReturn(new ForecastRecords.Record(prediction, UUID.randomUUID(), UUID.randomUUID(),
                "SH600030", 5, "SUCCEEDED", null, explanationModel(), explanationSnapshot(), false, clock.instant(), clock.instant()));
        when(verifications.list(user, prediction, 1)).thenReturn(m.createObjectNode().putNull("current"));
        when(repo.claim(eq(user), eq(prediction), eq(operation), any(), any())).thenReturn(new ExplanationRepository.Claim(true, m.createObjectNode().put("state", "RUNNING")));
        when(repo.complete(eq(operation), any(), any(), any())).thenReturn(m.createObjectNode().put("state", "SUCCEEDED"));
        var service = new ExplanationService(forecasts, verifications, repo, client, m, clock, recorder);
        service.generate(user, prediction, operation);
        var success = event(1);
        assertEquals(AiUsageRecords.PREDICTION_EXPLANATION, success.kind());
        assertEquals(AiUsageRecords.SUCCESS, success.outcome());
        assertTrue(success.externalRequest());
        assertEquals(7, success.promptTokens());
        assertEquals(12, success.totalTokens());

        reset(repository, repo);
        when(repo.claim(eq(user), eq(prediction), eq(operation), any(), any())).thenReturn(new ExplanationRepository.Claim(false, m.createObjectNode().put("state", "SUCCEEDED")));
        int before = fake.calls;
        service.generate(user, prediction, operation);
        var cache = event(1);
        assertEquals(AiUsageRecords.CACHE_HIT, cache.outcome());
        assertFalse(cache.externalRequest());
        assertEquals(before, fake.calls);

        reset(repository, repo);
        when(repo.claim(eq(user), eq(prediction), eq(operation), any(), any())).thenThrow(new BusinessException("AI_BUSY", "AI正在处理其他请求", HttpStatus.SERVICE_UNAVAILABLE));
        assertThrows(BusinessException.class, () -> service.generate(user, prediction, operation));
        var busy = event(1);
        assertEquals(AiUsageRecords.FAILED, busy.outcome());
        assertFalse(busy.externalRequest());
        assertEquals(AiUsageRecords.AI_BUSY, busy.errorCode());

        reset(repository, repo);
        when(repo.claim(eq(user), eq(prediction), eq(operation), any(), any())).thenReturn(new ExplanationRepository.Claim(true, m.createObjectNode().put("state", "RUNNING")));
        when(repo.complete(eq(operation), any(), any(), any())).thenReturn(m.createObjectNode().put("state", "FAILED").put("errorCode", "AI_AUTH_DENIED"));
        fake.error = new BusinessException("AI_AUTH_DENIED", "fixture denied", HttpStatus.SERVICE_UNAVAILABLE);
        service.generate(user, prediction, operation);
        var failed = event(1);
        assertEquals(AiUsageRecords.FAILED, failed.outcome());
        assertTrue(failed.externalRequest());
        assertEquals("AI_AUTH_DENIED", failed.errorCode());
    }

    // ---------- ComparisonAiService ----------

    @Test void comparisonAiRecordsCacheHitAndPostProcessingFailure() {
        UUID owner = UUID.randomUUID();
        var input = new ComparisonAiInput(UUID.randomUUID(), ComparisonAiSamples.ID);
        var records = mock(ComparisonAiRepository.class);
        var source = mock(ComparisonRepository.class);
        var fake = new FakeClient();
        fake.comparisonFn = facts -> {
            var root = ComparisonAiSamples.M.createObjectNode();
            var parts = root.putArray("paragraphs");
            for (String kind : List.of("overview", "readout", "risk")) {
                var keys = ComparisonAiTemplate.required(kind, facts);
                var p = parts.addObject().put("kind", kind).put("template", String.join("。", keys.stream().map(k -> "{{" + k + "}}").toList()));
                p.set("refs", ComparisonAiSamples.M.valueToTree(keys));
            }
            return root;
        };
        var client = new AiUsageMaasClient(fake, recorder);
        var service = new ComparisonAiService(records, source, client, ComparisonAiSamples.M, clock, true, recorder);

        when(records.replay(eq(owner), eq(input), any())).thenReturn(m.createObjectNode().put("state", "SUCCEEDED"));
        assertTrue(service.generate(owner, input).replayed());
        var cache = event(1);
        assertEquals(AiUsageRecords.CACHE_HIT, cache.outcome());
        assertFalse(cache.externalRequest());

        reset(repository, records);
        when(source.get(owner, ComparisonAiSamples.ID)).thenReturn(ComparisonAiSamples.saved());
        when(records.claim(eq(owner), eq(input), any(), any())).thenReturn(new ComparisonAiRepository.Claim(true, m.createObjectNode().put("state", "RUNNING"), false, false));
        when(records.complete(eq(owner), eq(input.operationId()), any(), any(), any())).thenReturn(m.createObjectNode().put("state", "SUCCEEDED"));
        service.generate(owner, input);
        var success = event(1);
        assertEquals(AiUsageRecords.COMPARISON_EXPLANATION, success.kind());
        assertEquals(AiUsageRecords.SUCCESS, success.outcome());
        assertTrue(success.externalRequest());

        reset(repository, records);
        fake.comparisonFn = facts -> m.createObjectNode().put("bad", "unverified");
        when(records.claim(eq(owner), eq(input), any(), any())).thenReturn(new ComparisonAiRepository.Claim(true, m.createObjectNode().put("state", "RUNNING"), false, false));
        when(records.complete(eq(owner), eq(input.operationId()), any(), any(), any())).thenReturn(m.createObjectNode().put("state", "FAILED"));
        service.generate(owner, input);
        var post = event(1);
        assertEquals(AiUsageRecords.FAILED, post.outcome());
        assertTrue(post.externalRequest());
        assertEquals("AI_OUTPUT_INVALID", post.errorCode());
    }

    // ---------- QuestionService ----------

    @Test void questionRecordsCacheHitBusyAndExternalFailure() {
        var repo = mock(QuestionRepository.class);
        var analysis = mock(AnalysisRepository.class);
        var fake = new FakeClient();
        fake.usage = new MaasClient.TokenUsage(4, 6, 10);
        fake.questionFn = (q, facts) -> QuestionSamples.raw("RISK", "{{BASIS_LIMIT}}。", "BASIS_LIMIT");
        var client = new AiUsageMaasClient(fake, recorder);
        var service = new QuestionService(repo, analysis, client, QuestionSamples.M, clock, recorder);
        UUID user = UUID.randomUUID();
        var input = new QuestionInput(UUID.randomUUID(), UUID.fromString("11111111-1111-4111-8111-111111111111"), "有哪些风险？");
        when(repo.replay(eq(user), any(), any())).thenReturn(m.createObjectNode().put("state", "SUCCEEDED"));
        service.generate(user, input);
        var cache = event(1);
        assertEquals(AiUsageRecords.STOCK_QUESTION, cache.kind());
        assertEquals(AiUsageRecords.CACHE_HIT, cache.outcome());

        reset(repository, repo);
        when(repo.replay(eq(user), any(), any())).thenReturn(null);
        when(analysis.get(eq(user), eq(input.analysisId()))).thenReturn(QuestionSamples.analysis(false));
        when(repo.claim(eq(user), any(), any(), any())).thenReturn(new QuestionRepository.Claim(true, m.createObjectNode().put("state", "RUNNING")));
        when(repo.complete(any(), any(), any(), any())).thenReturn(m.createObjectNode().put("state", "SUCCEEDED"));
        service.generate(user, input);
        var success = event(1);
        assertEquals(AiUsageRecords.SUCCESS, success.outcome());
        assertTrue(success.externalRequest());
        assertEquals(4, success.promptTokens());
        assertEquals(10, success.totalTokens());

        reset(repository, repo);
        when(repo.claim(eq(user), any(), any(), any())).thenThrow(new BusinessException("AI_BUSY", "AI正在处理其他请求", HttpStatus.SERVICE_UNAVAILABLE));
        assertThrows(BusinessException.class, () -> service.generate(user, input));
        var busy = event(1);
        assertEquals(AiUsageRecords.FAILED, busy.outcome());
        assertFalse(busy.externalRequest());
        assertEquals(AiUsageRecords.AI_BUSY, busy.errorCode());

        reset(repository, repo);
        when(repo.claim(eq(user), any(), any(), any())).thenReturn(new QuestionRepository.Claim(true, m.createObjectNode()));
        when(repo.complete(any(), any(), any(), any())).thenReturn(m.createObjectNode().put("state", "FAILED"));
        fake.error = new BusinessException("AI_UNAVAILABLE", "fixture", HttpStatus.SERVICE_UNAVAILABLE);
        service.generate(user, input);
        var failed = event(1);
        assertEquals(AiUsageRecords.FAILED, failed.outcome());
        assertTrue(failed.externalRequest());
        assertEquals(AiUsageRecords.AI_UNAVAILABLE, failed.errorCode());
    }

    // ---------- PortfolioQuestionService ----------

    private Request portfolioRequest(boolean consent) {
        return new Request(UUID.randomUUID(), UUID.fromString("22222222-2222-4222-8222-222222222222"), "解释盈亏", consent);
    }

    private PortfolioQuestionService portfolioService(PortfolioQuestionRepository repo, PortfolioRepository source, MaasClient client, boolean enabled) {
        return new PortfolioQuestionService(repo, source, client, m, clock, enabled, 1800, 98304, 65536, recorder);
    }

    @Test void portfolioRecordsCacheHitNotConfiguredAndNeverRecordsPreconditions() {
        UUID owner = UUID.randomUUID();
        var repo = mock(PortfolioQuestionRepository.class);
        var source = mock(PortfolioRepository.class);
        var fake = new FakeClient();
        var client = new AiUsageMaasClient(fake, recorder);
        var request = portfolioRequest(true);
        var receipt = new PortfolioQuestionRecords.Receipt(request.operationId(), request.analysisId(), request.question(), "SUCCEEDED", UUID.randomUUID(), null, clock.instant().plusSeconds(45));
        when(repo.replay(owner, request, clock)).thenReturn(receipt);
        assertEquals(receipt, portfolioService(repo, source, client, true).generate(owner, request));
        var cache = event(1);
        assertEquals(AiUsageRecords.PORTFOLIO_QUESTION, cache.kind());
        assertEquals(AiUsageRecords.CACHE_HIT, cache.outcome());
        assertFalse(cache.externalRequest());

        reset(repository, repo);
        when(repo.replay(owner, request, clock)).thenReturn(null);
        when(source.get(owner, request.analysisId())).thenReturn(m.createObjectNode());
        var error = assertThrows(BusinessException.class, () -> portfolioService(repo, source, client, false).generate(owner, request));
        assertEquals("AI_NOT_CONFIGURED", error.code());
        var notConfigured = event(1);
        assertEquals(AiUsageRecords.FAILED, notConfigured.outcome());
        assertFalse(notConfigured.externalRequest());
        assertEquals(AiUsageRecords.AI_NOT_CONFIGURED, notConfigured.errorCode());

        reset(repository, repo);
        var noConsent = portfolioRequest(false);
        when(repo.replay(owner, noConsent, clock)).thenReturn(null);
        when(source.get(owner, noConsent.analysisId())).thenReturn(m.createObjectNode());
        assertEquals("AI_DISCLOSURE_REQUIRED", assertThrows(BusinessException.class, () -> portfolioService(repo, source, client, true).generate(owner, noConsent)).code());
        verifyNoInteractions(repository);
    }

    // ---------- QuickComparisonController ----------

    private JsonNode quickRaw(Map<String, String> facts) {
        var root = m.createObjectNode();
        var parts = root.putArray("paragraphs");
        for (String kind : List.of("overview", "readout", "risk")) {
            var keys = ComparisonAiTemplate.required(kind, facts);
            var p = parts.addObject().put("kind", kind).put("template", String.join("。", keys.stream().map(k -> "{{" + k + "}}").toList()));
            p.set("refs", m.valueToTree(keys));
        }
        return root;
    }

    private Map<String, String> quickFacts() {
        Map<String, String> facts = new LinkedHashMap<>();
        facts.put("STOCKS", "股票：HK00700、SH600030");
        facts.put("REQUEST_RANGE", "所选周期：3M");
        facts.put("ACTUAL_RANGE", "共同交易日：2025-12-01 至 2025-12-02，共 2 天");
        facts.put("RETURN_RELATIONS", "区间价格涨跌幅：HK00700 +10.00%，SH600030 -10.00%");
        facts.put("DRAWDOWN_RELATIONS", "共同交易日最大回撤幅度：HK00700 0.00%，SH600030 10.00%");
        facts.put("VOL_RELATIONS", "最大回撤反映从此前高点到随后低点的跌幅，不等于年化波动率");
        facts.put("BASIS_LIMIT", "采用本币未复权收盘价，未调整分红、拆股与汇率");
        facts.put("VOLUME_RELATIONS", "该快照未保留成交量，不能比较量能");
        facts.put("DATA_LIMIT", "只统计共同交易日，可能遗漏其他日期的波动");
        facts.put("HISTORY_LIMIT", "依据用户保存的快速对比快照，不随行情更新");
        facts.put("FRESHNESS_LIMIT", "历史表现不代表未来收益");
        return facts;
    }

    @Test void quickComparisonRecordsExternalSuccessAndCacheHit() throws Exception {
        UUID owner = UUID.randomUUID();
        var ticket = UUID.randomUUID();
        var snapshot = new QuickComparisonController.Snapshot(ticket, "3M", List.of(LocalDate.parse("2025-12-01"), LocalDate.parse("2025-12-02")),
                List.of(new QuickComparisonController.Series("HK00700", "futu-opend", "v1", List.of(10., 11.)),
                        new QuickComparisonController.Series("SH600030", "baostock", "v2", List.of(20., 18.))));
        String snapshotJson = m.writeValueAsString(snapshot);
        var db = mock(JdbcTemplate.class);
        when(db.queryForList(anyString(), eq(String.class), any(), any())).thenReturn(List.of(snapshotJson));
        var fake = new FakeClient();
        fake.usage = new MaasClient.TokenUsage(30, 20, 50);
        fake.comparisonFn = facts -> quickRaw(facts);
        var client = new AiUsageMaasClient(fake, recorder);
        var api = new QuickComparisonController(db, m, client, true, recorder);
        var auth = new UsernamePasswordAuthenticationToken(new Actor(owner, "USER"), null, List.of());

        when(db.update(anyString(), any(), any(), any())).thenReturn(1);
        api.explain(auth, new QuickComparisonController.Explain(ticket));
        var success = event(1);
        assertEquals(AiUsageRecords.QUICK_COMPARISON, success.kind());
        assertEquals(AiUsageRecords.SUCCESS, success.outcome());
        assertTrue(success.externalRequest());
        assertEquals(30, success.promptTokens());
        assertEquals(50, success.totalTokens());

        reset(repository, db);
        when(db.queryForList(anyString(), eq(String.class), any(), any())).thenReturn(List.of(snapshotJson));
        when(db.update(contains("ai_state='RUNNING'"), any(), any(), any())).thenReturn(0);
        when(db.queryForObject(contains("ai_state"), eq(String.class), any(), any())).thenReturn("DONE");
        int before = fake.calls;
        api.explain(auth, new QuickComparisonController.Explain(ticket));
        var cache = event(1);
        assertEquals(AiUsageRecords.CACHE_HIT, cache.outcome());
        assertFalse(cache.externalRequest());
        assertEquals(before, fake.calls);
    }
}
