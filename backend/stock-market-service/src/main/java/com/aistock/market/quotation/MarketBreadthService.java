package com.aistock.market.quotation;

import com.aistock.common.BusinessException;
import jakarta.annotation.PreDestroy;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

/** 后台计算并缓存市场情绪与排行；GET 仅返回当前状态，不阻塞等待全市场扫描。 */
@Service
public class MarketBreadthService {
    private static final Logger log = LoggerFactory.getLogger(MarketBreadthService.class);
    public record SentimentView(String state, String tradeDate, Integer directoryTotal, Integer participated,
                                Integer up, Integer down, Integer flat, Integer excluded,
                                MarketBreadthCalculator.Excluded excludedReasons, String finished,
                                String totalAmountYuan, Integer amountMissing, Integer limitUpApprox,
                                Integer limitDownApprox, Integer strongUp, Integer strongDown,
                                String limitRuleNote, List<MarketBreadthCalculator.Bucket> distribution) {}
    public record RankingView(String state, String tradeDate, Integer directoryTotal, Integer participated,
                              Integer missing, String type, Integer page, Integer size, Integer total,
                              Integer totalPages, Integer metricMissing, String finished,
                              List<MarketBreadthCalculator.Ranked> items) {}
    private record State(String state, MarketBreadthCalculator.Report report, long timestamp) {}

    private static final long DONE_TTL_MS = 600_000;
    private static final long FAILED_TTL_MS = 30_000;
    private final MarketSnapshotService snapshots;
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private volatile State state = new State("IDLE", null, 0);

    public MarketBreadthService(MarketSnapshotService snapshots) {
        this.snapshots = snapshots;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void warmUp() {
        try {
            sentiment();
        } catch (Throwable ignored) {
            // Non-blocking best-effort warm-up at startup.
        }
    }

    @PreDestroy void close() { worker.shutdownNow(); }

    public synchronized SentimentView sentiment() {
        ensureFresh();
        var current = state;
        if (!"DONE".equals(current.state()) || current.report() == null) {
            return new SentimentView(current.state(), null, null, null, null, null, null, null, null, finished(current),
                    null, null, null, null, null, null, null, null);
        }
        var r = current.report();
        var m = r.metrics();
        return new SentimentView("DONE", r.tradeDate(), r.directoryTotal(), r.participated(), r.up(), r.down(), r.flat(),
                r.excluded(), r.excludedReasons(), finished(current),
                m == null ? null : m.totalAmountYuan(), m == null ? null : m.amountMissing(),
                m == null ? null : m.limitUpApprox(), m == null ? null : m.limitDownApprox(),
                m == null ? null : m.strongUp(), m == null ? null : m.strongDown(),
                m == null ? null : m.limitRuleNote(), m == null ? null : m.distribution());
    }

    public synchronized RankingView ranking(String typeInput, int page, int size) {
        String type = typeInput == null ? "" : typeInput.trim().toUpperCase(java.util.Locale.ROOT);
        if (!MarketBreadthCalculator.TYPES.contains(type)) throw invalid("排行类型必须是 GAIN、LOSS、TURNOVER、RETURN5 或 RETURN20");
        if (page < 1 || page > 10000) throw invalid("页码超出范围");
        if (size < 1 || size > 50) throw invalid("每页数量须为 1 到 50");
        ensureFresh();
        var current = state;
        if (!"DONE".equals(current.state()) || current.report() == null) {
            return new RankingView(current.state(), null, null, null, null, type, page, size, null, null, null, finished(current), List.of());
        }
        var r = current.report();
        List<MarketBreadthCalculator.Ranked> all = r.rankings().getOrDefault(type, List.of());
        int total = all.size();
        int totalPages = total == 0 ? 0 : (total + size - 1) / size;
        int from = Math.min(total, (page - 1) * size);
        int to = Math.min(total, from + size);
        var items = from >= to ? List.<MarketBreadthCalculator.Ranked>of() : all.subList(from, to);
        int missing = r.excluded();
        int metricMissing = r.participated() - total;
        return new RankingView("DONE", r.tradeDate(), r.directoryTotal(), r.participated(), missing, type, page, size,
                total, totalPages, metricMissing, finished(current), List.copyOf(items));
    }

    private void ensureFresh() {
        if ("RUNNING".equals(state.state())) return;
        long now = System.currentTimeMillis();
        if ("DONE".equals(state.state()) && now - state.timestamp() < DONE_TTL_MS) return;
        if ("FAILED".equals(state.state()) && now - state.timestamp() < FAILED_TTL_MS) return;
        state = new State("RUNNING", state.report(), now);
        worker.submit(() -> {
            try {
                var report = MarketBreadthCalculator.compute(snapshots.load());
                state = new State("DONE", report, System.currentTimeMillis());
            } catch (Throwable ex) {
                log.warn("Market breadth scan failed: {}", ex.getClass().getSimpleName());
                state = new State("FAILED", null, System.currentTimeMillis());
                if (ex instanceof VirtualMachineError vmError) throw vmError;
            }
        });
    }

    private static String finished(State current) {
        return "DONE".equals(current.state()) || "FAILED".equals(current.state())
                ? Instant.ofEpochMilli(current.timestamp()).toString() : null;
    }

    private static BusinessException invalid(String message) {
        return new BusinessException("VALIDATION_FAILED", message, HttpStatus.BAD_REQUEST);
    }
}
