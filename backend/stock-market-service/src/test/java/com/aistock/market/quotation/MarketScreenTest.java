package com.aistock.market.quotation;

import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class MarketScreenTest {
    @Test void priorHighAndVolumeExcludeToday() {
        var rows = new ArrayList<MarketResponseMapper.DailyPoint>();
        for (int i = 0; i <= 20; i++) {
            boolean end = i == 20;
            rows.add(new MarketResponseMapper.DailyPoint("d", "9", end ? "14" : "10", "8", end ? "12" : "9",
                    end ? "200" : "100", null, 1, end ? "10" : "9", null, "9", end ? "1" : "0", "0", null, "52"));
        }
        assertEquals(Set.of("high", "rise", "ma", "macd", "volume", "rsi"), MarketScreen.rules(rows));
        assertFalse(MarketScreen.rules(rows.subList(1, 21)).contains("high"));
        assertTrue(MarketScreen.rules(List.of()).isEmpty());
        // 今日最高价高于前高，但收盘未高于前 20 日最高价时不命中
        var todayHighOnly = new ArrayList<>(rows.subList(0, 20));
        todayHighOnly.add(new MarketResponseMapper.DailyPoint("d", "9", "20", "8", "9.9", "100", null, 1,
                "10", null, "9", "1", "0", null, "52"));
        assertFalse(MarketScreen.rules(todayHighOnly).contains("high"));
        // 前高窗口必须排除当日
        var excludingTodayVolume = new ArrayList<>(rows.subList(0, 20));
        excludingTodayVolume.add(new MarketResponseMapper.DailyPoint("d", "9", "10", "8", "9", "100", null, 1,
                "9", null, "9", "0", "0", null, "52"));
        assertFalse(MarketScreen.rules(excludingTodayVolume).contains("volume"));
    }

    @Test void computesSameDateSampleAndMissingBreakdown() {
        var rows = new ArrayList<MarketResponseMapper.DailyPoint>();
        for (int i = 0; i < 21; i++) {
            rows.add(new MarketResponseMapper.DailyPoint("2026-12-15", "9", "10", "8", String.valueOf(10 + i),
                    "100", null, 1, "9", null, "9", null, null, null, "60"));
        }
        var directory = List.of(new MarketSnapshotService.Entry("SH600000", "甲", true),
                new MarketSnapshotService.Entry("SH600001", "乙", true),
                new MarketSnapshotService.Entry("SH600002", "丙", true),
                new MarketSnapshotService.Entry("SH600004", "丁", true));
        var stale = List.of(new MarketResponseMapper.DailyPoint("2026-12-14", "9", "10", "8", "10", "100", null, 1, null, null, "9", null, null, null, "60"));
        var suspended = List.of(new MarketResponseMapper.DailyPoint("2026-12-15", "9", "10", "8", "10", "100", null, 0, null, null, "9", null, null, null, null));
        var series = Map.of(
                "SH600000", new MarketSnapshotService.Series("SH600000", "甲", true, rows),
                "SH600001", new MarketSnapshotService.Series("SH600001", "乙", true, stale),
                "SH600002", new MarketSnapshotService.Series("SH600002", "丙", true, suspended));
        var snapshot = new MarketSnapshotService.Snapshot("2026-12-15", directory, series, 1L);
        var status = MarketScreen.compute(snapshot, IndustryReview.load(""), false, "2026-12-16T00:00:00Z");
        assertEquals("DONE", status.state());
        assertEquals("2026-12-15", status.tradeDate());
        assertEquals(4, status.scanned());
        assertEquals(1, status.participated());
        assertEquals(3, status.missing());
        assertEquals(3, status.skipped());
        assertEquals(1, status.missingReasons().get("staleDate"));
        assertEquals(1, status.missingReasons().get("suspended"));
        assertEquals(1, status.missingReasons().get("noData"));
        assertEquals(1, status.items().size());
        var hit = status.items().get(0);
        assertEquals("SH600000", hit.instrumentId());
        assertEquals("甲", hit.name());
        assertTrue(hit.rules().containsAll(Set.of("rsi", "rise", "high")));
        assertNotNull(hit.score());
        assertEquals(100, hit.score().score());
        assertEquals(6, status.rulesSpec().size());
        assertEquals("feature-score-v1", status.scoreSpec().version());
        assertFalse(status.industryConfigured());
        assertNull(status.industry());
    }

    @Test void scanPublishesDoneOrFailedFromSnapshot() {
        var loader = mock(MarketSnapshotService.class);
        when(loader.load()).thenThrow(new IllegalStateException("db down"));
        var scan = new MarketScreen(loader);
        scan.scan();
        assertEquals("FAILED", scan.snapshot().state());
        doReturn(new MarketSnapshotService.Snapshot(null, List.of(), Map.of(), 1L)).when(loader).load();
        scan.scan();
        assertEquals("DONE", scan.snapshot().state());
        assertEquals(0, scan.snapshot().scanned());
        scan.close();
    }
}
