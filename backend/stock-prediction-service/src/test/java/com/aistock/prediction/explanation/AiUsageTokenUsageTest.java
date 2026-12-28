package com.aistock.prediction.explanation;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.aistock.prediction.aiusage.*;
import com.fasterxml.jackson.databind.*;
import com.sun.net.httpserver.HttpServer;
import java.net.*;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/** Verifies provider usage is read from the MaaS envelope and flows into the AI usage event; absent usage stays null. */
class AiUsageTokenUsageTest {
    private final ObjectMapper m = new ObjectMapper();

    private HttpMaasClient client(String responseBody, HttpServer[] holder) throws Exception {
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        holder[0] = server;
        server.createContext("/chat", e -> {
            e.getRequestBody().readAllBytes();
            byte[] bytes = responseBody.getBytes();
            e.sendResponseHeaders(200, bytes.length);
            e.getResponseBody().write(bytes);
            e.close();
        });
        server.start();
        return new HttpMaasClient("http://127.0.0.1:" + server.getAddress().getPort() + "/chat", "deepseek-v4-flash", "private",
                true, m, Duration.ofSeconds(2), true);
    }

    private static String envelope(String usage) {
        return "{\"choices\":[{\"message\":{\"content\":\"{\\\"paragraphs\\\":[]}\"}}]" + (usage == null ? "" : ",\"usage\":" + usage) + "}";
    }

    @Test void reportsProviderTokensFromEnvelope() throws Exception {
        var holder = new HttpServer[1];
        try {
            var client = client(envelope("{\"prompt_tokens\":11,\"completion_tokens\":7,\"total_tokens\":18}"), holder);
            client.generate(Map.of("PRICE", "100元"));
            var usage = client.lastTokenUsage();
            assertEquals(11, usage.promptTokens());
            assertEquals(7, usage.completionTokens());
            assertEquals(18, usage.totalTokens());
            assertFalse(usage.allUnknown());
        } finally {
            holder[0].stop(0);
        }
    }

    @Test void absentOrMalformedUsageIsUnknownNotZero() throws Exception {
        // Missing usage object: everything stays null.
        var absentHolder = new HttpServer[1];
        try {
            var client = client(envelope(null), absentHolder);
            client.generate(Map.of("PRICE", "100元"));
            assertTrue(client.lastTokenUsage().allUnknown());
        } finally {
            absentHolder[0].stop(0);
        }
        // Only the valid total is kept; string and negative values become unknown (never 0).
        var partialHolder = new HttpServer[1];
        try {
            var client = client(envelope("{\"prompt_tokens\":\"11\",\"completion_tokens\":-1,\"total_tokens\":18}"), partialHolder);
            client.generate(Map.of("PRICE", "100元"));
            var reported = client.lastTokenUsage();
            assertNull(reported.promptTokens());
            assertNull(reported.completionTokens());
            assertEquals(18, reported.totalTokens());
            assertFalse(reported.allUnknown());
        } finally {
            partialHolder[0].stop(0);
        }
        // Fractional, null and boolean token values are all ignored.
        var malformedHolder = new HttpServer[1];
        try {
            var client = client(envelope("{\"prompt_tokens\":1.5,\"completion_tokens\":null,\"total_tokens\":true}"), malformedHolder);
            client.generate(Map.of("PRICE", "100元"));
            assertTrue(client.lastTokenUsage().allUnknown());
        } finally {
            malformedHolder[0].stop(0);
        }
    }

    @Test void decoratedHttpCallPersistsReportedTokens() throws Exception {
        var holder = new HttpServer[1];
        try {
            var client = client(envelope("{\"prompt_tokens\":11,\"completion_tokens\":7,\"total_tokens\":18}"), holder);
            var repository = mock(AiUsageRepository.class);
            var clock = Clock.fixed(Instant.parse("2026-12-16T04:00:00Z"), ZoneOffset.UTC);
            var recorder = new AiUsageRecorder(repository, clock);
            var decorated = new AiUsageMaasClient(client, recorder);
            try (var attempt = recorder.attempt(AiUsageRecords.PREDICTION_EXPLANATION, client.model())) {
                decorated.generate(Map.of("PRICE", "100元"));
            }
            var captor = ArgumentCaptor.forClass(AiUsageRecords.Event.class);
            verify(repository).insert(captor.capture());
            var event = captor.getValue();
            assertEquals(AiUsageRecords.SUCCESS, event.outcome());
            assertTrue(event.externalRequest());
            assertEquals("deepseek-v4-flash", event.model());
            assertEquals(11, event.promptTokens());
            assertEquals(7, event.completionTokens());
            assertEquals(18, event.totalTokens());
            assertNull(event.errorCode());
        } finally {
            holder[0].stop(0);
        }
    }
}
