package com.aistock.scheduler.task;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
class CatalogueDailyBackfill {
    private static final Logger LOG = LoggerFactory.getLogger(CatalogueDailyBackfill.class);
    private static final ZoneId MARKET_ZONE = ZoneId.of("Asia/Shanghai");

    private final CatalogueDailyBackfillRepository repository;
    private final PredictionTaskHttp marketHttp;
    private final String marketUrl;
    private final Clock clock;
    private final boolean backfillEnabled;
    private final boolean incrementEnabled;
    private final int batchSize;
    private final int pendingLimit;
    @Value("${MARKET_SPLIT_INCREMENT_ENABLED:true}")
    boolean splitMarkets;
    private boolean shenzhenFirst = true;

    CatalogueDailyBackfill(CatalogueDailyBackfillRepository repository, ObjectMapper mapper, Clock clock,
            @Value("${aistock.internal.token:}") String token,
            @Value("${MARKET_CATALOGUE_BACKFILL_URL:}") String marketUrl,
            @Value("${MARKET_CATALOGUE_BACKFILL_ENABLED:false}") boolean backfillEnabled,
            @Value("${MARKET_CATALOGUE_INCREMENT_ENABLED:false}") boolean incrementEnabled,
            @Value("${MARKET_CATALOGUE_BACKFILL_BATCH:6}") int batchSize,
            @Value("${MARKET_CATALOGUE_BACKFILL_PENDING:12}") int pendingLimit) {
        if (batchSize < 1 || batchSize > 100 || pendingLimit < batchSize || pendingLimit > 500
                || backfillEnabled && incrementEnabled && batchSize < 2) {
            throw new IllegalArgumentException("Invalid catalogue backfill limits");
        }
        this.repository = repository;
        this.marketHttp = new PredictionTaskHttp(token, mapper);
        this.marketUrl = marketUrl;
        this.clock = clock;
        this.backfillEnabled = backfillEnabled;
        this.incrementEnabled = incrementEnabled;
        this.batchSize = batchSize;
        this.pendingLimit = pendingLimit;
    }

    @Scheduled(initialDelayString = "${MARKET_CATALOGUE_BACKFILL_POLL_MS:60000}",
            fixedDelayString = "${MARKET_CATALOGUE_BACKFILL_POLL_MS:60000}")
    void tick() {
        if (!backfillEnabled && !incrementEnabled) return;
        var now = clock.instant();
        var marketTime = now.atZone(MARKET_ZONE);
        var target = latestWeekday(marketTime.toLocalDate().minusDays(marketTime.getHour() < 20 ? 1 : 0));
        int incrementBudget = backfillEnabled ? batchSize / 2 : batchSize;
        int incrementUsed = incrementEnabled ? increment(target, now, incrementBudget) : 0;
        int backfillBudget = batchSize - incrementUsed;
        int backfillUsed = backfillEnabled ? scan(1, "/missing-daily", target, now, backfillBudget) : 0;
        if (backfillEnabled && incrementEnabled && incrementUsed == incrementBudget && backfillUsed < backfillBudget) {
            increment(target, now, backfillBudget - backfillUsed);
        }
    }

    private int increment(LocalDate target, Instant now, int budget) {
        if (!splitMarkets) return scan(2, "/daily-due", target, now, budget);
        int slots = Math.min(budget, pendingLimit - repository.pending());
        if (slots <= 0) return 0;
        int first = shenzhenFirst ? 3 : 2;
        int second = shenzhenFirst ? 2 : 3;
        shenzhenFirst = !shenzhenFirst;
        int used = scan(first, "/daily-due", target, now, (slots + 1) / 2);
        if (used < slots) used += scan(second, "/daily-due", target, now, slots - used);
        if (used < slots) used += scan(first, "/daily-due", target, now, slots - used);
        return used;
    }

    private static LocalDate latestWeekday(LocalDate date) {
        while (date.getDayOfWeek() == DayOfWeek.SATURDAY || date.getDayOfWeek() == DayOfWeek.SUNDAY) {
            date = date.minusDays(1);
        }
        return date;
    }

    private int scan(int scanId, String endpoint, LocalDate target, Instant now, int budget) {
        try {
            var cursor = repository.cursor(scanId);
            if (now.isBefore(cursor.nextScan())) return 0;
            int limit = Math.min(budget, pendingLimit - repository.pending());
            if (limit <= 0) return 0;

            String after = cursor.after();
            if (scanId == 3 && after.isEmpty()) after = "SH999999";
            if (splitMarkets && scanId == 2 && after.startsWith("SZ")) after = "";
            String path = "/internal/v1/instruments" + endpoint + "?after=" + after
                    + "&limit=" + limit + (scanId != 1 ? "&through=" + target : "");
            var response = marketHttp.call(marketUrl, path, null, Duration.ofSeconds(8));
            var data = response.path("data");
            if (!"OK".equals(response.path("code").asText()) || !data.isArray() || data.size() > limit) {
                throw new IllegalStateException("Invalid catalogue backfill page");
            }
            var ids = new ArrayList<String>(data.size());
            var previous = after;
            for (var item : data) {
                var id = item.asText();
                if (!id.matches("(SH|SZ)[0-9]{6}") || id.compareTo(previous) <= 0) {
                    throw new IllegalStateException("Invalid catalogue backfill order");
                }
                if (splitMarkets && scanId == 2 && id.startsWith("SZ")) break;
                ids.add(id);
                previous = id;
            }
            repository.register(scanId, cursor, List.copyOf(ids), target, now, pendingLimit);
            return ids.size();
        } catch (RuntimeException failure) {
            LOG.warn("Daily catalogue backfill paused this cycle. The last saved position is retained ({})",
                    failure.getClass().getSimpleName());
            return 0;
        }
    }
}
