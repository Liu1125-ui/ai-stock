package com.aistock.market.refresh;

import com.aistock.market.calendar.CalendarRecords.Day;
import com.aistock.market.calendar.CalendarService;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
class TushareCloseSchedule {
    private static final Logger LOG = LoggerFactory.getLogger(TushareCloseSchedule.class);
    private static final ZoneId MARKET_ZONE = ZoneId.of("Asia/Shanghai");
    private final CalendarService calendars;
    private final TushareCloseLedger ledger;
    private final TushareDailyBatchClient source;
    private final Clock clock;
    private final boolean enabled;
    private final LocalDate firstDay;
    private final int hour;

    TushareCloseSchedule(CalendarService calendars, TushareCloseLedger ledger,
            TushareDailyBatchClient source, Clock clock,
            @Value("${MARKET_TUSHARE_CLOSE_STAGE_ENABLED:false}") boolean enabled,
            @Value("${MARKET_TUSHARE_CLOSE_FIRST_DAY:}") String firstDay,
            @Value("${aistock.market.update-hour:20}") int hour) {
        this.calendars = calendars;
        this.ledger = ledger;
        this.source = source;
        this.clock = clock;
        this.enabled = enabled;
        if (hour < 0 || hour > 23 || enabled && firstDay.isBlank()) {
            throw new IllegalArgumentException("Invalid Tushare closing schedule");
        }
        this.firstDay = firstDay.isBlank() ? null : LocalDate.parse(firstDay);
        this.hour = hour;
    }

    @Scheduled(initialDelayString = "60000", fixedDelayString = "60000")
    void tick() {
        if (!enabled) return;
        var now = clock.instant();
        var local = now.atZone(MARKET_ZONE);
        var due = local.toLocalDate().minusDays(local.getHour() < hour ? 1 : 0);
        if (due.isBefore(firstDay) || !source.configured()) return;
        try {
            var snapshot = calendars.covering(due, due);
            if (snapshot.isEmpty()) return;
            for (Day day : snapshot.get().candidate().days()) {
                if (!Boolean.TRUE.equals(day.open()) || day.date().isAfter(due) || day.date().isBefore(firstDay)
                        || day.date().isBefore(due.minusDays(6))) continue;
                var claimed = ledger.claim(day.date(), clock.instant());
                if (claimed.isEmpty()) continue;
                collect(claimed.get());
                break;
            }
        } catch (RuntimeException error) {
            LOG.warn("Tushare close schedule paused due to a local dependency ({})", error.getClass().getSimpleName());
        }
    }

    private void collect(TushareCloseLedger.Attempt attempt) {
        try {
            var batch = source.collect(attempt.day(), ledger.directory());
            if (ledger.stage(attempt, clock.instant(), batch)) {
                LOG.info("Tushare close batch staged for {}, {} rows", attempt.day(), batch.rows());
            }
        } catch (TushareDailyBatchClient.Failure failure) {
            ledger.fail(attempt, clock.instant(), failure.code(), failure.retryable());
            LOG.warn("Tushare close stage failed for {}: {}", attempt.day(), failure.code());
        } catch (RuntimeException error) {
            ledger.fail(attempt, clock.instant(), "TUSHARE_LOCAL_ERROR", true);
        }
    }
}
