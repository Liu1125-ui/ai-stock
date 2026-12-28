package com.aistock.market.quotation;
import com.aistock.market.quotation.MarketResponseMapper.DailyPoint;

import com.aistock.common.BusinessException;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class MarketBreadthCalculatorTest {
    static DailyPoint p(String date, String close, String high, String low, String amount, int status) {
        return new DailyPoint(date, close, high, low, close, "100", amount, status, null, null, null, null, null, null, null);
    }

    static MarketSnapshotService.Series series(String id, String name, List<DailyPoint> points) {
        return new MarketSnapshotService.Series(id, name, true, points);
    }

    static MarketSnapshotService.Snapshot sample() {
        var directory = new ArrayList<MarketSnapshotService.Entry>();
        var series = new HashMap<String, MarketSnapshotService.Series>();
        // 多日历史用于阶段涨幅
        List<String> dates = new ArrayList<>();
        for (int i = 0; i < 21; i++) dates.add("2026-11-" + String.format("%02d", i + 1));
        String today = dates.get(20);
        // 上涨 +10%，成交额 1000
        var up = new ArrayList<DailyPoint>();
        for (int i = 0; i < 21; i++) up.add(p(dates.get(i), "10", "12", "5", i == 20 ? "1000" : "500", 1));
        up.set(20, p(today, "11", "12", "5", "1000", 1));
        // 下跌 -10%，成交额 2000
        var down = new ArrayList<DailyPoint>();
        for (int i = 0; i < 21; i++) down.add(p(dates.get(i), "10", "12", "5", i == 20 ? "2000" : "500", 1));
        down.set(20, p(today, "9", "12", "5", "2000", 1));
        // 平盘，成交额缺失（不计入成交额排行）
        var flat = new ArrayList<DailyPoint>();
        for (int i = 0; i < 21; i++) flat.add(p(dates.get(i), "10", "12", "5", null, 1));
        // 与 down 并列 -10%，代码更小，排序在前
        var tie = new ArrayList<DailyPoint>();
        for (int i = 0; i < 21; i++) tie.add(p(dates.get(i), "10", "12", "5", i == 20 ? "300" : "500", 1));
        tie.set(20, p(today, "9", "12", "5", "300", 1));
        // 仅两日，无法算 5/20 日阶段收益
        var shortHistory = List.of(p("2026-11-19", "10", "12", "5", "100", 1), p(today, "9", "12", "5", "100", 1));

        add(directory, series, "SZ000001", "并列跌", tie);
        add(directory, series, "SH600000", "甲涨", up);
        add(directory, series, "SH600001", "乙跌", down);
        add(directory, series, "SH600002", "丙平", flat);
        add(directory, series, "SH600003", "丁缺前收", List.of(p(today, "10", "12", "5", "100", 1)));
        add(directory, series, "SH600004", "戊停牌", List.of(p(today, "10", "12", "5", "100", 0)));
        add(directory, series, "SH600005", "己过期", List.of(p("2026-11-20", "10", "12", "5", "100", 1)));
        add(directory, series, "SH600006", "庚无行情", List.of());
        add(directory, series, "SH600008", "辛短史", shortHistory);
        directory.add(new MarketSnapshotService.Entry("SH600007", "壬缺失", true));
        return new MarketSnapshotService.Snapshot(today, List.copyOf(directory), Map.copyOf(series), 1L);
    }

    private static void add(List<MarketSnapshotService.Entry> directory, Map<String, MarketSnapshotService.Series> series,
                            String id, String name, List<DailyPoint> points) {
        directory.add(new MarketSnapshotService.Entry(id, name, true));
        series.put(id, series(id, name, points));
    }

    @Test void sentimentCountsReconcileAndMissingNotFlat() {
        var report = MarketBreadthCalculator.compute(sample());
        assertEquals("2026-11-21", report.tradeDate());
        assertEquals(10, report.directoryTotal());
        assertEquals(5, report.participated());
        assertEquals(1, report.up());
        assertEquals(3, report.down());
        assertEquals(1, report.flat());
        assertEquals(5, report.excluded());
        assertEquals(2, report.excludedReasons().noData());
        assertEquals(1, report.excludedReasons().staleDate());
        assertEquals(1, report.excludedReasons().suspended());
        assertEquals(1, report.excludedReasons().noPrevious());
        assertEquals(0, report.excludedReasons().invalid());
        assertEquals(report.directoryTotal(), report.participated() + report.excluded());
        assertEquals(report.participated(), report.up() + report.down() + report.flat());
        var metrics = report.metrics();
        assertNotNull(metrics);
        assertEquals("3400", metrics.totalAmountYuan());
        assertEquals(1, metrics.amountMissing());
        assertEquals(1, metrics.limitUpApprox());
        assertEquals(3, metrics.limitDownApprox());
        assertEquals(1, metrics.strongUp());
        assertEquals(3, metrics.strongDown());
        assertEquals(9, metrics.distribution().size());
        assertEquals(report.participated(), metrics.distribution().stream().mapToInt(MarketBreadthCalculator.Bucket::count).sum());
    }

    @Test void limitThresholdsRespectDualBoardAndStName() {
        var today = "2026-11-21";
        var directory = new ArrayList<MarketSnapshotService.Entry>();
        var series = new HashMap<String, MarketSnapshotService.Series>();
        add(directory, series, "SZ300001", "创业板涨停", List.of(p("2026-11-20", "10", "10", "10", "100", 1), p(today, "12", "12", "10", "200", 1)));
        add(directory, series, "SZ300002", "创业板未板", List.of(p("2026-11-20", "10", "10", "10", "100", 1), p(today, "11", "11", "10", "200", 1)));
        add(directory, series, "SH600009", "*ST样板", List.of(p("2026-11-20", "10", "10", "10", "100", 1), p(today, "10.5", "10.5", "10", "150", 1)));
        var report = MarketBreadthCalculator.compute(new MarketSnapshotService.Snapshot(today, List.copyOf(directory), Map.copyOf(series), 1L));
        assertEquals(2, report.metrics().limitUpApprox());
        assertEquals(0, report.metrics().limitDownApprox());
        assertEquals("550", report.metrics().totalAmountYuan());
        assertTrue(report.metrics().limitRuleNote().contains("近似"));
    }

    @Test void rankingIsStableByCodeAndHasStageReturns() {
        var report = MarketBreadthCalculator.compute(sample());
        var gain = report.rankings().get("GAIN");
        assertEquals("SH600000", gain.get(0).instrumentId());
        assertEquals("10.0000", gain.get(0).changePercent());
        assertEquals("10.0000", gain.get(0).return20());
        var loss = report.rankings().get("LOSS");
        assertEquals(List.of("SH600001", "SH600008", "SZ000001"), loss.stream().map(r -> r.instrumentId()).toList());
        assertEquals(1, loss.get(0).rank());
        assertEquals(2, loss.get(1).rank());
        assertEquals("-10.0000", loss.get(0).changePercent());
        var turnover = report.rankings().get("TURNOVER");
        assertEquals(List.of("SH600001", "SH600000", "SZ000001", "SH600008"),
                turnover.stream().map(r -> r.instrumentId()).toList());
        var return5 = report.rankings().get("RETURN5");
        assertTrue(return5.stream().noneMatch(r -> r.instrumentId().equals("SH600008")));
        assertTrue(report.rankings().get("RETURN20").stream().allMatch(r -> r.return20() != null));
        assertTrue(report.rankings().values().stream().flatMap(List::stream).allMatch(r -> r.date().equals("2026-11-21")));
    }

    @Test void breadthServiceComputesAndPaginatesWithoutGaps() throws Exception {
        var loader = mock(MarketSnapshotService.class);
        when(loader.load()).thenReturn(sample());
        var service = new MarketBreadthService(loader);
        var first = service.sentiment();
        assertEquals("RUNNING", first.state());
        var deadline = System.currentTimeMillis() + 3000;
        while (!"DONE".equals(service.sentiment().state()) && System.currentTimeMillis() < deadline) Thread.sleep(10);
        var sentiment = service.sentiment();
        assertEquals("DONE", sentiment.state());
        assertEquals(5, sentiment.participated());
        assertEquals(5, sentiment.excluded());
        assertEquals(10, sentiment.directoryTotal());
        assertNotNull(sentiment.finished());
        var page1 = service.ranking("LOSS", 1, 2);
        var page2 = service.ranking("LOSS", 2, 2);
        var page3 = service.ranking("LOSS", 3, 2);
        assertEquals(3, page1.total());
        assertEquals(2, page1.totalPages());
        assertEquals(2, page1.items().size());
        assertEquals(1, page2.items().size());
        assertTrue(page3.items().isEmpty());
        var ids = new ArrayList<String>();
        page1.items().forEach(i -> ids.add(i.instrumentId()));
        page2.items().forEach(i -> ids.add(i.instrumentId()));
        assertEquals(3, new HashSet<>(ids).size());
        assertEquals(ids.size(), new HashSet<>(ids).size());
        var gain = service.ranking("GAIN", 1, 20);
        assertEquals(1, gain.total());
        assertEquals(4, gain.metricMissing());
        assertEquals("SH600000", gain.items().get(0).instrumentId());
        assertEquals(1, service.ranking("TURNOVER", 1, 2).metricMissing());
        assertEquals(1, service.ranking("RETURN20", 1, 10).metricMissing());
        assertEquals("LOSS", service.ranking("loss", 1, 20).type());
        assertThrows(BusinessException.class, () -> service.ranking("BAD", 1, 20));
        assertThrows(BusinessException.class, () -> service.ranking("GAIN", 0, 20));
        assertThrows(BusinessException.class, () -> service.ranking("GAIN", 1, 51));
        var empty = service.ranking("TURNOVER", 9, 2);
        assertTrue(empty.items().isEmpty());
        assertEquals(4, empty.total());
        service.close();
    }
}
