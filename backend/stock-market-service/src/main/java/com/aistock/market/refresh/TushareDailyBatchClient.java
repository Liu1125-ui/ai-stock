package com.aistock.market.refresh;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
class TushareDailyBatchClient {
    private static final URI ENDPOINT = URI.create("https://api.tushare.pro");
    private static final List<String> FIELDS = List.of("ts_code", "trade_date", "open", "high", "low", "close", "vol", "amount");
    private static final Pattern CODE = Pattern.compile("([0-9]{6})\\.(SH|SZ|BJ)");
    private static final ObjectMapper JSON = new ObjectMapper()
            .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3))
            .followRedirects(HttpClient.Redirect.NEVER).build();
    private final Path tokenFile;

    TushareDailyBatchClient(@Value("${MARKET_TUSHARE_CLOSE_TOKEN_FILE:}") String tokenFile) {
        this.tokenFile = tokenFile.isBlank() ? null : Path.of(tokenFile);
    }

    boolean configured() {
        try {
            return tokenFile != null && Files.isRegularFile(tokenFile) && Files.isReadable(tokenFile)
                    && Files.size(tokenFile) > 0 && Files.size(tokenFile) <= 1024;
        } catch (java.io.IOException failure) {
            return false;
        }
    }

    Batch collect(LocalDate day, Set<String> directory) {
        if (directory.isEmpty()) throw new Failure("TUSHARE_DIRECTORY_EMPTY", true);
        if (!configured()) throw new Failure("TUSHARE_TOKEN_NOT_CONFIGURED", true);
        try {
            var token = Files.readString(tokenFile, StandardCharsets.UTF_8).strip();
            if (!token.matches("[A-Za-z0-9_-]{24,256}")) throw new Failure("TUSHARE_TOKEN_INVALID", false);
            var payload = JSON.writeValueAsString(Map.of("api_name", "daily", "token", token,
                    "params", Map.of("trade_date", day.format(DateTimeFormatter.BASIC_ISO_DATE)),
                    "fields", String.join(",", FIELDS)));
            var request = HttpRequest.newBuilder(ENDPOINT).header("Content-Type", "application/json")
                    .timeout(Duration.ofSeconds(25)).POST(HttpRequest.BodyPublishers.ofString(payload)).build();
            var body = new AlgorithmCollectorClient.LimitedBody(4 * 1024 * 1024);
            var future = http.sendAsync(request, ignored -> body);
            try {
                HttpResponse<byte[]> response = future.get(25, TimeUnit.SECONDS);
                if (response.statusCode() == 401 || response.statusCode() == 403) {
                    throw new Failure("TUSHARE_AUTH_REJECTED", false);
                }
                if (response.statusCode() != 200) throw new Failure("TUSHARE_SOURCE_UNAVAILABLE", true);
                return normalize(JSON.readTree(response.body()), day, directory);
            } finally {
                if (!future.isDone()) {
                    future.cancel(true);
                    body.cancel();
                }
            }
        } catch (Failure failure) {
            throw failure;
        } catch (InterruptedException failure) {
            Thread.currentThread().interrupt();
            throw new Failure("TUSHARE_SOURCE_UNAVAILABLE", true);
        } catch (com.fasterxml.jackson.core.JsonProcessingException failure) {
            throw invalid();
        } catch (Exception failure) {
            throw new Failure("TUSHARE_SOURCE_UNAVAILABLE", true);
        }
    }

    static Batch normalize(JsonNode root, LocalDate day, Set<String> directory) {
        if (root == null || !root.path("code").isIntegralNumber()) throw invalid();
        int code = root.path("code").intValue();
        if (code == 40101) throw new Failure("TUSHARE_AUTH_REJECTED", false);
        if (code != 0) throw new Failure("TUSHARE_API_REJECTED", code == 40203);
        var data = root.path("data");
        var fields = data.path("fields");
        var items = data.path("items");
        if (!fields.isArray() || !items.isArray()) throw invalid();
        if (items.size() >= 6000) throw new Failure("TUSHARE_BATCH_LIMIT", false);
        var indexes = new HashMap<String, Integer>();
        for (int i = 0; i < fields.size(); i++) {
            if (!fields.get(i).isTextual() || indexes.put(fields.get(i).asText(), i) != null) throw invalid();
        }
        if (!indexes.keySet().containsAll(FIELDS)) throw invalid();

        var seen = new HashSet<String>();
        var normalized = new TreeMap<String, List<String>>();
        String desired = day.format(DateTimeFormatter.BASIC_ISO_DATE);
        for (var item : items) {
            if (!item.isArray() || item.size() != fields.size() || !desired.equals(item.get(indexes.get("trade_date")).asText())) {
                throw invalid();
            }
            var codeMatcher = CODE.matcher(item.get(indexes.get("ts_code")).asText());
            if (!codeMatcher.matches()) throw invalid();
            var market = codeMatcher.group(2);
            var stock = market + codeMatcher.group(1);
            if (!seen.add(stock)) throw invalid();
            if (market.equals("BJ") || !directory.contains(stock)) continue;
            var open = number(item, indexes.get("open"), 20, 6);
            var high = number(item, indexes.get("high"), 20, 6);
            var low = number(item, indexes.get("low"), 20, 6);
            var close = number(item, indexes.get("close"), 20, 6);
            var vol = scaled(item, indexes.get("vol"), 2, 20, 4);
            var amount = scaled(item, indexes.get("amount"), 3, 24, 6);
            if (open.signum() <= 0 || low.signum() <= 0 || close.signum() <= 0
                    || high.compareTo(open.max(close)) < 0 || low.compareTo(open.min(close)) > 0
                    || vol.signum() <= 0 || amount.signum() <= 0) throw invalid();
            normalized.put(stock, List.of(text(open), text(high), text(low), text(close), text(vol), text(amount)));
        }
        if (normalized.isEmpty() || normalized.size() * 100L < directory.size() * 95L) {
            throw new Failure("TUSHARE_BATCH_LOW_COVERAGE", true);
        }
        try {
            String json = JSON.writeValueAsString(Map.of("source", "tushare", "tradeDate", day.toString(),
                    "columns", List.of("open","high","low","close","volumeShares","amountYuan"), "rows", normalized));
            String content = day + ":" + JSON.writeValueAsString(normalized);
            String hash = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(content.getBytes(StandardCharsets.UTF_8)));
            return new Batch(normalized.size(), hash, json);
        } catch (Exception failure) {
            throw invalid();
        }
    }

    private static BigDecimal number(JsonNode row, int index, int precision, int scale) {
        return scaled(row, index, 0, precision, scale);
    }

    private static BigDecimal scaled(JsonNode row, int index, int places, int precision, int scale) {
        var value = row.get(index);
        if (!value.isNumber()) throw invalid();
        var decimal = value.decimalValue();
        if (Math.abs((long) decimal.scale()) > 24 || decimal.precision() > 28) throw invalid();
        decimal = decimal.scaleByPowerOfTen(places).stripTrailingZeros();
        if (decimal.scale() > scale || decimal.precision() - decimal.scale() > precision - scale) throw invalid();
        return decimal;
    }

    private static String text(BigDecimal value) {
        return value.stripTrailingZeros().toPlainString();
    }

    private static Failure invalid() {
        return new Failure("TUSHARE_BATCH_INVALID", false);
    }

    record Batch(int rows, String hash, String json) {}

    static final class Failure extends RuntimeException {
        private final boolean retryable;
        Failure(String code, boolean retryable) {
            super(code);
            this.retryable = retryable;
        }
        String code() { return getMessage(); }
        boolean retryable() { return retryable; }
    }
}
