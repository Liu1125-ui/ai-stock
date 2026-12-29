package com.aistock.scheduler.strategy;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** 26 每日收盘后（默认上海时间 21:00）自动触发策略批处理评估，跳过周末与法定休市日，幂等重试待数据。 */
@Component
public class StrategyEvalPlan {
    private static final Logger log = LoggerFactory.getLogger(StrategyEvalPlan.class);
    private static final ZoneId SHANGHAI = ZoneId.of("Asia/Shanghai");

    private final boolean enabled;
    private final int evalHour;
    private final String userBaseUrl;
    private final String marketBaseUrl;
    private final String internalToken;
    private final Clock clock;
    private final ObjectMapper json;
    private final HttpClient http;
    private volatile LocalDate lastCompletedDate;
    private volatile LocalDate retryDate;
    private volatile int retryAttempts;
    private static final int MAX_RETRIES = 3;

    public StrategyEvalPlan(
            @Value("${aistock.strategy.eval-plan-enabled:false}") boolean enabled,
            @Value("${aistock.strategy.eval-hour:21}") int evalHour,
            @Value("${aistock.user.url:}") String userBaseUrl,
            @Value("${aistock.alert.market-url:${aistock.revision.market-url:http://127.0.0.1:18082}}") String marketBaseUrl,
            @Value("${aistock.internal.token:}") String internalToken,
            Clock clock,
            ObjectMapper json) {
        this.enabled = enabled;
        this.evalHour = evalHour;
        this.userBaseUrl = userBaseUrl == null ? "" : userBaseUrl.trim().replaceAll("/+$", "");
        this.marketBaseUrl = marketBaseUrl == null ? "" : marketBaseUrl.trim().replaceAll("/+$", "");
        this.internalToken = internalToken == null ? "" : internalToken;
        this.clock = clock;
        this.json = json;
        this.http = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(3))
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
    }

    @Scheduled(
            initialDelayString = "${aistock.strategy.eval-initial-delay-ms:60000}",
            fixedDelayString = "${aistock.strategy.eval-poll-ms:300000}")
    public synchronized void tick() {
        if (!enabled || internalToken.isBlank() || userBaseUrl.isBlank()) return;
        ZonedDateTime now = clock.instant().atZone(SHANGHAI);
        LocalDate today = now.toLocalDate();
        if (now.getHour() < evalHour) return;
        DayOfWeek dow = today.getDayOfWeek();
        if (dow == DayOfWeek.SATURDAY || dow == DayOfWeek.SUNDAY) return;
        if (today.equals(lastCompletedDate)) return;
        if (!today.equals(retryDate)) {
            retryDate = today;
            retryAttempts = 0;
        }
        if (retryAttempts >= MAX_RETRIES) return;

        Boolean open = checkTradingDay(today);
        if (Boolean.FALSE.equals(open)) {
            log.info("Strategy eval skipped on holiday {}", today);
            lastCompletedDate = today;
            return;
        }
        if (open == null) {
            log.warn("Strategy eval deferred because trading calendar check was unavailable for {}", today);
            return;
        }
        triggerEvalBatch(today);
    }

    Boolean checkTradingDay(LocalDate today) {
        if (marketBaseUrl.isBlank()) return null;
        try {
            String url = marketBaseUrl + "/internal/v1/market/calendar?start=" + today.minusDays(10) + "&end=" + today;
            HttpRequest req = HttpRequest.newBuilder(URI.create(url))
                    .timeout(Duration.ofSeconds(8))
                    .header("X-Service-Token", internalToken)
                    .GET().build();
            HttpResponse<String> resp = http.send(req, HttpResponse.BodyHandlers.ofString());
            if (resp.statusCode() != 200) return null;
            JsonNode days = json.readTree(resp.body()).path("data").path("candidate").path("days");
            if (!days.isArray()) return null;
            String want = today.toString();
            for (JsonNode d : days) {
                if (want.equals(d.path("date").asText()) && d.path("open").isBoolean()) {
                    return d.path("open").asBoolean();
                }
            }
            return null;
        } catch (Exception err) {
            log.warn("Strategy eval calendar probe error: {}", err.getClass().getSimpleName());
            return null;
        }
    }

    void triggerEvalBatch(LocalDate tradeDate) {
        try {
            String url = userBaseUrl + "/internal/v1/strategies/eval-batch?date=" + tradeDate;
            HttpRequest req = HttpRequest.newBuilder(URI.create(url))
                    .timeout(Duration.ofSeconds(60))
                    .header("X-Service-Token", internalToken)
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.noBody())
                    .build();
            HttpResponse<String> resp = http.send(req, HttpResponse.BodyHandlers.ofString());
            if (resp.statusCode() != 200) {
                log.warn("Strategy eval batch HTTP {} for {}", resp.statusCode(), tradeDate);
                return;
            }
            JsonNode data = json.readTree(resp.body()).path("data");
            String state = data.path("state").asText("");
            int eligible = data.path("eligibleCount").asInt(0);
            int checked = data.path("checkedCount").asInt(0);
            int pending = data.path("pendingDataCount").asInt(0);
            int failed = data.path("failedCount").asInt(0);
            if (eligible > 0 && checked == 0) {
                log.warn("Strategy eval anomaly date={} state={} eligible={} checked=0", tradeDate, state, eligible);
            } else {
                log.info("Strategy eval batch completed date={} state={} eligible={} checked={} triggered={} pending={} failed={}",
                        tradeDate, state, eligible, checked, data.path("triggeredCount").asInt(), pending, failed);
            }
            if ("DONE".equals(state) && pending == 0 && failed == 0 && !(eligible > 0 && checked == 0)) {
                lastCompletedDate = tradeDate;
            } else {
                retryAttempts++;
            }
        } catch (Exception err) {
            retryAttempts++;
            log.warn("Strategy eval batch trigger error: {}", err.getClass().getSimpleName());
        }
    }
}
