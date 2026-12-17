package com.aistock.market.quotation;
import com.aistock.market.quotation.MarketResponseMapper.DailyPoint;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class FeatureScoreTest {
    static DailyPoint point(int i, String close, String volume, String ma20, String rsi) {
        return new DailyPoint("2026-01-" + String.format("%02d", i + 1), close, close, close, close, volume, null, 1,
                null, null, ma20, null, null, null, rsi);
    }

    static List<DailyPoint> sample(int days) {
        var rows = new ArrayList<DailyPoint>();
        for (int i = 0; i < days; i++) {
            rows.add(point(i, String.valueOf(10 + i), "100", "20", "60"));
        }
        return rows;
    }

    @Test void fixedSampleAllFactorsScoresHundred() {
        var result = FeatureScore.score(sample(21));
        assertNotNull(result);
        assertEquals(100, result.score());
        assertEquals("feature-score-v1", result.version());
        assertTrue(result.factors().values().stream().allMatch(Boolean::booleanValue));
        assertEquals(List.of("trend", "momentum", "volume", "rsi", "breakout"), List.copyOf(result.factors().keySet()));
        assertEquals(100, FeatureScore.spec().totalWeight());
        assertEquals(100, FeatureScore.FACTORS.stream().mapToInt(FeatureScore.Factor::weight).sum());
        assertTrue(FeatureScore.spec().note().contains("不是上涨概率"));
    }

    @Test void boundaryEqualityDoesNotTriggerStrictFactors() {
        var rows = sample(21);
        rows.set(20, point(20, "30", "99", "30", "80"));
        rows.set(15, point(15, "30", "100", "20", "60"));
        rows.set(19, point(19, "30", "100", "20", "60"));
        var result = FeatureScore.score(rows);
        assertNotNull(result);
        assertEquals(0, result.score());
        assertFalse(result.factors().get("trend"));
        assertFalse(result.factors().get("momentum"));
        assertFalse(result.factors().get("volume"));
        assertFalse(result.factors().get("rsi"));
        assertFalse(result.factors().get("breakout"));
    }

    @Test void partialFactorsScoreWeights() {
        var rows = sample(21);
        rows.set(20, point(20, "30", "100", "20", "75"));
        var result = FeatureScore.score(rows);
        assertNotNull(result);
        assertEquals(100, result.score());
        rows.set(20, point(20, "30", "500", "20", "50"));
        result = FeatureScore.score(rows);
        assertEquals(100, result.score());
        rows = sample(21);
        rows.set(20, point(20, "30", "99", "35", "40"));
        result = FeatureScore.score(rows);
        assertNotNull(result);
        assertEquals(40, result.score());
        assertFalse(result.factors().get("trend"));
        assertTrue(result.factors().get("momentum"));
        assertFalse(result.factors().get("volume"));
        assertFalse(result.factors().get("rsi"));
        assertTrue(result.factors().get("breakout"));
    }

    @Test void insufficientOrMissingDataProducesNoScore() {
        assertNull(FeatureScore.score(sample(20)));
        var missingIndicator = sample(21);
        missingIndicator.set(20, point(20, "30", "100", null, "60"));
        assertNull(FeatureScore.score(missingIndicator));
        var missingVolume = sample(21);
        missingVolume.set(20, point(20, "30", null, "20", "60"));
        assertNull(FeatureScore.score(missingVolume));
        var suspended = sample(21);
        var row = suspended.get(20);
        suspended.set(20, new DailyPoint(row.date(), row.open(), row.high(), row.low(), row.close(), row.volumeShares(),
                null, 0, null, null, row.ma20(), null, null, null, row.rsi14()));
        assertNull(FeatureScore.score(suspended));
        assertNull(FeatureScore.score(null));
    }

    @Test void sameFixedSampleRecomputesDeterministically() {
        var first = FeatureScore.score(sample(30));
        var second = FeatureScore.score(sample(30));
        assertEquals(first, second);
        assertEquals(100, first.score());
        assertThrows(UnsupportedOperationException.class, () -> first.factors().put("x", true));
    }
}
