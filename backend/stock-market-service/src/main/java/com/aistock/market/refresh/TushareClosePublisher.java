package com.aistock.market.refresh;

import com.aistock.market.calendar.CalendarService;
import com.aistock.market.ingestion.MarketCandidate;
import com.aistock.market.ingestion.PublicationService;
import com.aistock.market.quotation.TradingDay;
import com.aistock.market.version.MarketVersionRepository;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
class TushareClosePublisher {
    private static final Logger LOG = LoggerFactory.getLogger(TushareClosePublisher.class);
    private static final ZoneId MARKET_ZONE = ZoneId.of("Asia/Shanghai");
    private final TushareCloseLedger ledger;
    private final CalendarService calendars;
    private final MarketVersionRepository versions;
    private final PublicationService publication;
    private final Clock clock;
    private final List<String> scope;
    private final boolean publishAll;

    @Autowired
    TushareClosePublisher(TushareCloseLedger ledger, CalendarService calendars, MarketVersionRepository versions,
            PublicationService publication, Clock clock,
            @Value("${MARKET_TUSHARE_CLOSE_PUBLISH_ENABLED:false}") boolean enabled,
            @Value("${MARKET_TUSHARE_READ_CANARY:}") String canary,
            @Value("${MARKET_TUSHARE_CLOSE_PUBLISH_ALL:false}") boolean publishAll) {
        this.ledger = ledger;
        this.calendars = calendars;
        this.versions = versions;
        this.publication = publication;
        this.clock = clock;
        this.publishAll = publishAll;
        if (enabled && publishAll) {
            scope = ledger.directory().stream()
                    .filter(stock -> stock.matches("(SH|SZ)[0-9]{6}"))
                    .sorted().toList();
        } else if (enabled && !canary.isBlank()) {
            scope = Arrays.stream(canary.split(",", -1)).map(String::strip).distinct().sorted().toList();
        } else {
            scope = List.of();
        }
        if (scope.stream().anyMatch(stock -> !stock.matches("(SH|SZ)[0-9]{6}"))) {
            throw new IllegalArgumentException("Invalid Tushare closing publication scope");
        }
        if (!scope.isEmpty()) {
            LOG.info("Tushare closing publication enabled for {} instruments (publishAll={})", scope.size(), publishAll);
        }
    }

    /** Test/backward-compatible constructor: canary scope only unless publishAll is set. */
    TushareClosePublisher(TushareCloseLedger ledger, CalendarService calendars, MarketVersionRepository versions,
            PublicationService publication, Clock clock, boolean enabled, String canary) {
        this(ledger, calendars, versions, publication, clock, enabled, canary, false);
    }

    @Scheduled(initialDelayString = "60000", fixedDelayString = "60000")
    void tick() {
        if (scope.isEmpty()) return;
        var cutoff = LocalDate.now(clock.withZone(MARKET_ZONE));
        for (var stock : scope) {
            try {
                appendNext(stock, cutoff);
            } catch (RuntimeException failure) {
                LOG.warn("Tushare close publication paused for {} ({})", stock, failure.getClass().getSimpleName());
            }
        }
    }

    private void appendNext(String stock, LocalDate cutoff) {
        var saved = ledger.closeHead(stock);
        if (saved.isEmpty()) return;
        var head = saved.get();
        var staged = ledger.nextCloseBar(stock, head.end(), cutoff);
        if (staged.isEmpty() || staged.get().bar() == null) return;
        var close = staged.get();
        var from = head.end().plusDays(1);
        var verified = calendars.covering(from, close.day());
        if (verified.isEmpty()) return;
        var sessions = verified.get().candidate().days().stream()
                .filter(day -> !day.date().isBefore(from) && !day.date().isAfter(close.day()))
                .map(day -> new TradingDay(day.date(), Boolean.TRUE.equals(day.open())))
                .toList();
        var merged = TushareCloseMerge.append(versions.bars(head.versionId()), versions.calendar(head.versionId()),
                close.day(), close.bar(), sessions);
        if (merged.state() != TushareCloseMerge.State.READY) return;

        var candidate = new MarketCandidate("tushare-close-" + close.day() + "-" + stock,
                stock, stock, head.name(), false, "UNKNOWN", "tushare", "RAW", close.fetchedAt(),
                "close-" + close.day() + "-base-" + head.versionId(), sourceHash(head, close),
                merged.bars(), merged.calendar(),
                "tushare".equals(head.provider()) ? head.revision() : 0L);
        publication.publishTushareClose(candidate);
        LOG.info("Tushare close published for {} on {}", stock, close.day());
    }

    private String sourceHash(TushareCloseLedger.CloseHead head, TushareCloseLedger.StagedClose close) {
        try {
            var input = head.sourceHash() + ":" + close.hash();
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(input.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException failure) {
            throw new IllegalStateException("SHA-256 unavailable", failure);
        }
    }
}
