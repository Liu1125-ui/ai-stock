package com.aistock.market.quotation;

import com.aistock.market.refresh.AlgorithmCollectorClient;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import jakarta.annotation.PreDestroy;
import java.util.concurrent.Executors;
import java.util.concurrent.ExecutorService;

@Configuration(proxyBeanMethods = false)
@EnableScheduling
@org.springframework.boot.autoconfigure.condition.ConditionalOnExpression("'${MARKET_MAINLAND_DAILY_ENABLED:false}' == 'true' or '${aistock.market.expanded-daily-refresh-enabled:false}' == 'true'")
public class ExpandedDailyRefresh {
    private static final Logger LOG = LoggerFactory.getLogger(ExpandedDailyRefresh.class);
    private static final String ZONE = "Asia/Shanghai";
    private static final Set<String> SOURCE_ERRORS = Set.of("SOURCE_TIMEOUT", "SOURCE_UNAVAILABLE", "SOURCE_INVALID", "SOURCE_BUSY");
    private final ExpandedDailyStore store;
    private final AlgorithmCollectorClient collector;
    private final Clock clock;
    @org.springframework.beans.factory.annotation.Value("${MARKET_MAINLAND_DAILY_ENABLED:false}")
    private boolean mainland;
    @org.springframework.beans.factory.annotation.Value("${aistock.market.expanded-daily-refresh-enabled:false}")
    private boolean legacy;

    private List<String> instruments() {
        return ExpandedDailyStore.PILOT.stream()
            .filter(id -> legacy || (mainland && !id.startsWith("HK"))).toList();
    }
    private final ExecutorService worker = Executors.newSingleThreadExecutor(task -> new Thread(task,"expanded-daily-refresh"));

    public ExpandedDailyRefresh(ExpandedDailyStore store, AlgorithmCollectorClient collector, Clock clock) {
        this.store = store;
        this.collector = collector;
        this.clock = clock;
    }

    @PreDestroy
    void stop() {
        worker.shutdownNow();
    }

    @Scheduled(initialDelay = 25_000)
    public void bootstrap() {
        worker.execute(this::refreshMissing);
    }

    private void refreshMissing() {
        var now = ZonedDateTime.now(clock.withZone(ZoneId.of(ZONE)));
        if (now.getDayOfWeek().getValue() <= DayOfWeek.FRIDAY.getValue() && now.getHour() == 21
                && now.getMinute() < 16) return;
        var through = now.getHour() >= 21 ? now.toLocalDate() : now.toLocalDate().minusDays(1);
        for (String id : instruments()) {
            if (Thread.currentThread().isInterrupted()) return;
            var head = store.head(id);
            if (head == null || head.version() == null || (mainland && !id.startsWith("HK") && head.last().isBefore(through))) refreshSafely(id, through);
        }
    }

    @Scheduled(cron = "0 15 21 * * MON-FRI", zone = ZONE)
    public void refreshEvening() {
        var today = LocalDate.now(clock.withZone(ZoneId.of(ZONE)));
        worker.execute(() -> {
            for (String id : instruments()) {
                if (Thread.currentThread().isInterrupted()) return;
                refreshSafely(id, today);
            }
        });
    }

    private void refreshSafely(String id, LocalDate through) {
        try {
            refresh(id, through);
        } catch (RuntimeException failure) {
            LOG.warn("Expanded daily refresh for {} did not complete ({})", id, failure.getClass().getSimpleName());
        }
    }

    void refresh(String id, LocalDate through) {
        LocalDate from = through.minusYears(1).minusDays(30);
        Instant checked = clock.instant();
        String operation = UUID.randomUUID().toString();
        boolean domestic = mainland && !id.startsWith("HK");
        var result = domestic ? collector.collectMainland(operation,id,from,through)
                              : collector.collectExpanded(operation, id, from, through);
        var candidate = result.candidate();
        if (candidate == null) {
            var state = result.state();
            failed(id, state != null && SOURCE_ERRORS.contains(state) ? state : "SOURCE_INVALID", checked);
            return;
        }
        if (!operation.equals(result.operationId()) || !"AVAILABLE".equals(result.state())
                || !operation.equals(candidate.operationId()) || !id.equals(candidate.instrumentId())
                || !(domestic ? "baostock" : ExpandedDailyStore.PROVIDER).equals(candidate.provider()) || !"RAW".equals(candidate.priceBasis())
                || candidate.fetchedAt() == null || candidate.fetchedAt().isBefore(checked.minusSeconds(60))
                || candidate.fetchedAt().isAfter(clock.instant().plusSeconds(60)) || !valid(candidate.bars(), from, through)) {
            failed(id, "SOURCE_INVALID", checked);
            return;
        }
        if (store.publish(id, candidate.bars(), candidate.fetchedAt(), checked,candidate.provider())) {
            LOG.info("Expanded daily published for {} through {}", id, candidate.bars().get(candidate.bars().size()-1).date());
        } else failed(id, "SOURCE_COVERAGE_REGRESSION", checked);
    }

    static boolean valid(List<RawBar> rows, LocalDate from, LocalDate through) {
        return valid(rows,from,through,200);
    }

    static boolean valid(List<RawBar> rows, LocalDate from, LocalDate through,int minimum) {
        if (rows == null || rows.isEmpty() || rows.size() < minimum || rows.size() > 300) return false;
        LocalDate previous = from.minusDays(1);
        for (var bar : rows) {
            if (bar == null || bar.date() == null || !bar.date().isAfter(previous) || bar.date().isAfter(through)
                    || bar.date().getDayOfWeek().getValue() >= 6 || bar.tradeStatus() != 1
                    || bar.volumeShares() != null || bar.amountYuan() != null || bar.sourceAdjustmentRatio() != null
                    || !price(bar.open()) || !price(bar.high()) || !price(bar.low()) || !price(bar.close())
                    || bar.high().compareTo(bar.open().max(bar.close()).max(bar.low())) < 0
                    || bar.low().compareTo(bar.open().min(bar.close())) > 0) return false;
            previous = bar.date();
        }
        return !rows.get(0).date().isAfter(from.plusDays(10)) && !previous.isBefore(through.minusDays(10));
    }

    private static boolean price(java.math.BigDecimal value) {
        return value != null && value.signum() > 0 && value.scale() <= 6 && value.precision()-value.scale() <= 14;
    }

    private void failed(String id, String code, Instant checked) {
        store.fail(id, code, checked);
        LOG.warn("Expanded daily refresh for {} stopped with {}", id, code);
    }
}
