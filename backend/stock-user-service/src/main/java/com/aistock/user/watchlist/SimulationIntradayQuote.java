package com.aistock.user.watchlist;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Reads the best bid or ask from the local OpenD adapter. Daily prices never enter this path. */
@Component
public class SimulationIntradayQuote {
    record Bid(String instrumentId, int priceFen, long quantity, Instant quoteTime) {}

    private final String baseUrl;
    private final ObjectMapper mapper;
    private final HttpClient client = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(1)).build();

    public SimulationIntradayQuote(@Value("${aistock.simulation.orders.intraday-quote-url:}") String url,
                                   ObjectMapper mapper) {
        this.baseUrl = url.strip().replaceAll("/+$", "");
        this.mapper = mapper;
    }

    boolean enabled() {
        return !baseUrl.isBlank();
    }

    Optional<Bid> bestBid(String instrumentId, Instant notBefore) {
        return bestQuote("/bid/", instrumentId, notBefore);
    }

    Optional<Bid> bestAsk(String instrumentId, Instant notBefore) {
        return bestQuote("/ask/", instrumentId, notBefore);
    }

    private Optional<Bid> bestQuote(String path, String instrumentId, Instant notBefore) {
        if (!enabled() || !instrumentId.matches("(SH|SZ)[0-9]{6}")) return Optional.empty();
        try {
            var request = HttpRequest.newBuilder(URI.create(baseUrl + path + instrumentId + "?since=" + notBefore.toEpochMilli()))
                    .timeout(Duration.ofSeconds(5)).GET().build();
            var response = client.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() != 200) return Optional.empty();
            var body = mapper.readTree(response.body());
            if (!instrumentId.equals(body.path("instrumentId").asText())
                    || !"FUTU_OPEND".equals(body.path("source").asText())
                    || !body.path("priceFen").isIntegralNumber() || !body.path("priceFen").canConvertToInt()
                    || !body.path("quantity").isIntegralNumber() || !body.path("quantity").canConvertToLong()) {
                return Optional.empty();
            }
            return Optional.of(new Bid(instrumentId, body.path("priceFen").asInt(),
                    body.path("quantity").asLong(), Instant.parse(body.path("quoteTime").asText())));
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return Optional.empty();
        } catch (Exception unavailable) {
            return Optional.empty();
        }
    }
}
