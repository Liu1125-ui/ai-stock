package com.aistock.market.quotation;

import static org.junit.jupiter.api.Assertions.*;

import com.aistock.market.quotation.MarketResponseMapper.DailyPoint;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class MomentumSignalsTest {

    private static List<DailyPoint> steadySeries(int count, boolean includeJump, boolean overheatedLast) {
        var points = new ArrayList<DailyPoint>(count);
        LocalDate date = LocalDate.of(2026, 6, 1);
        BigDecimal price = new BigDecimal("10.00");
        for (int i = 0; i < count; i++) {
            date = date.plusDays(1);
            BigDecimal prev = price;
            if (includeJump && i == count - 5) {
                price = prev.multiply(new BigDecimal("0.80")).setScale(2, RoundingMode.HALF_UP);
            } else if (overheatedLast && i >= count - 5) {
                price = prev.multiply(new BigDecimal("1.045")).setScale(2, RoundingMode.HALF_UP);
            } else {
                price = prev.multiply(new BigDecimal("1.005")).setScale(2, RoundingMode.HALF_UP);
            }
            BigDecimal open = price.multiply(new BigDecimal("0.995")).setScale(2, RoundingMode.HALF_UP);
            BigDecimal high = price.multiply(new BigDecimal("1.008")).setScale(2, RoundingMode.HALF_UP);
            BigDecimal low = open.multiply(new BigDecimal("0.995")).setScale(2, RoundingMode.HALF_UP);
            BigDecimal amt = i >= count - 5 ? new BigDecimal("120000000") : new BigDecimal("80000000");
            BigDecimal ma5 = price.multiply(new BigDecimal("0.99")).setScale(4, RoundingMode.HALF_UP);
            BigDecimal ma10 = price.multiply(new BigDecimal("0.97")).setScale(4, RoundingMode.HALF_UP);
            BigDecimal ma20 = price.multiply(new BigDecimal("0.95")).setScale(4, RoundingMode.HALF_UP);
            BigDecimal ma60 = price.multiply(new BigDecimal("0.90")).setScale(4, RoundingMode.HALF_UP);
            String rsi = overheatedLast && i == count - 1 ? "78.50" : "60.20";
            points.add(new DailyPoint(
                    date.toString(), open.toPlainString(), high.toPlainString(), low.toPlainString(),
                    price.toPlainString(), "5000000", amt.toPlainString(), 1,
                    ma5.toPlainString(), ma10.toPlainString(), ma20.toPlainString(),
                    "0.25", "0.15", "0.20", rsi,
                    null, ma60.toPlainString(), null, null, null, null, null, null, null, null
            ));
        }
        return points;
    }

    @Test
    void scoresSteadyUptrendCleanlyAndAssignsSteadyTier() {
        var pts = steadySeries(70, false, false);
        var lastDate = pts.get(pts.size() - 1).date();
        var signal = MomentumSignals.evaluateOne("SH600030", "中信证券", lastDate, pts);
        assertTrue(signal.participated());
        assertFalse(signal.abnormalJump());
        assertEquals(MomentumSignals.TIER_STEADY, signal.tier());
        assertEquals(100, signal.momentumScore());
        assertEquals(30, signal.breakdown().trend());
        assertEquals(25, signal.breakdown().shortMomentum());
        assertEquals(25, signal.breakdown().position());
        assertEquals(20, signal.breakdown().volumePrice());
        assertTrue(signal.riskTags().isEmpty());
        assertTrue(signal.positiveTags().contains("均线多头排列"));
    }

    @Test
    void separatesOverheatedStockIntoWarningTier() {
        var pts = steadySeries(70, false, true);
        var lastDate = pts.get(pts.size() - 1).date();
        var signal = MomentumSignals.evaluateOne("SH600519", "贵州茅台", lastDate, pts);
        assertTrue(signal.participated());
        assertEquals(MomentumSignals.TIER_OVERHEATED, signal.tier());
        assertTrue(signal.riskTags().contains("短线偏热"));
        assertTrue(signal.riskTags().contains("RSI偏高"));
        assertTrue(signal.weakTags().contains("RSI_OVERBOUGHT"));
    }

    @Test
    void flagsAbnormalJumpAndExcludesFromSteadyList() {
        var pts = steadySeries(70, true, false);
        var lastDate = pts.get(pts.size() - 1).date();
        var signal = MomentumSignals.evaluateOne("SH600000", "浦发银行", lastDate, pts);
        assertTrue(signal.abnormalJump());
        assertNotNull(signal.recentJumpDate());
        assertEquals(MomentumSignals.TIER_NORMAL, signal.tier());
        assertTrue(signal.riskTags().contains("疑似除权除息/异常跳变"));
        var report = new MomentumSignals.Report(
                MomentumSignals.VERSION, MomentumSignals.BASIS_NOTE, MomentumSignals.ST_NOTE,
                lastDate, lastDate, 1, 1, 0, java.util.Map.of(), List.of(signal), java.util.Map.of("SH600000", signal));
        assertTrue(MomentumSignals.filterAndSort(report, MomentumSignals.TIER_STEADY, null, true, null, "score", 20).isEmpty());
    }

    @Test
    void marksSuspendedStaleAndInsufficientWithoutFabricatingReturns() {
        var pts = steadySeries(30, false, false);
        var lastDate = pts.get(pts.size() - 1).date();
        var insufficient = MomentumSignals.evaluateOne("SZ000001", "平安银行", lastDate, pts);
        assertFalse(insufficient.participated());
        assertEquals("insufficient", insufficient.excludeReason());
        assertNull(insufficient.momentumScore());

        var stale = MomentumSignals.evaluateOne("SZ000001", "平安银行", "2099-01-01", pts);
        assertFalse(stale.participated());
        assertEquals("staleDate", stale.excludeReason());

        var suspendedPts = new ArrayList<>(steadySeries(65, false, false));
        var last = suspendedPts.get(suspendedPts.size() - 1);
        suspendedPts.set(suspendedPts.size() - 1, new DailyPoint(
                last.date(), last.open(), last.high(), last.low(), last.close(), last.volumeShares(), last.amountYuan(), 0,
                last.ma5(), last.ma10(), last.ma20(), last.dif(), last.dea(), last.macd(), last.rsi14(),
                null, last.ma60(), null, null, null, null, null, null, null, null));
        var suspended = MomentumSignals.evaluateOne("SH600036", "招商银行", last.date(), suspendedPts);
        assertFalse(suspended.participated());
        assertEquals("suspended", suspended.excludeReason());
    }

    @Test
    void detectsWeakTagsOnMaBreakAndDeadCross() {
        var pts = new ArrayList<>(steadySeries(65, false, false));
        var prev = pts.get(pts.size() - 2);
        var last = pts.get(pts.size() - 1);
        pts.set(pts.size() - 2, new DailyPoint(
                prev.date(), prev.open(), prev.high(), prev.low(), prev.close(), prev.volumeShares(), prev.amountYuan(), 1,
                "12.10", "12.00", "12.00", "0.10", "0.10", "0.02", "45.00",
                null, "11.50", null, null, null, null, null, null, null, null));
        pts.set(pts.size() - 1, new DailyPoint(
                last.date(), "11.90", "11.95", "11.00", "11.10", last.volumeShares(), last.amountYuan(), 1,
                "11.80", "12.00", "12.00", "0.05", "0.08", "-0.06", "40.00",
                null, "11.50", null, null, null, null, null, null, null, null));
        var signal = MomentumSignals.evaluateOne("SH600030", "中信证券", last.date(), pts);
        assertTrue(signal.weakTags().contains("BREAK_MA20"));
        assertTrue(signal.weakTags().contains("MA_DEAD_CROSS"));
        assertTrue(signal.weakTags().contains("MACD_DEAD_CROSS"));
        assertTrue(signal.weakTags().contains("MACD_HIST_NEG"));
    }
}
