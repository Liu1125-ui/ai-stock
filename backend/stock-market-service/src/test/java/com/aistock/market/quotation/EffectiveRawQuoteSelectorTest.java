package com.aistock.market.quotation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.aistock.market.quotation.EffectiveRawQuoteSelector.Candidate;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;

/** T03 / A02 / A06：多源未复权有效报价选择器的顺序无关性、脏数据排除、OHLC 一致性与停牌保留测试。 */
class EffectiveRawQuoteSelectorTest {
    private static final LocalDate DEC_25 = LocalDate.of(2026, 12, 25);
    private static final LocalDate DEC_28 = LocalDate.of(2026, 12, 28);
    private static final LocalDate DEC_29 = LocalDate.of(2026, 12, 29);

    private static Candidate bar(
            String id, String ver, String provider, String basis, String status,
            LocalDate date, String close, int tradeStatus, String pub) {
        BigDecimal c = close == null ? null : new BigDecimal(close);
        return new Candidate(id, ver, provider, basis, status, date, c, c, c, c, tradeStatus, Instant.parse(pub));
    }

    @Test
    void picksNewerValidQuoteRegardlessOfInputOrder() {
        var oldBao = bar("SH600036", "v-bao-25", "baostock", "RAW", "AVAILABLE", DEC_25, "44.09", 1, "2026-12-25T10:00:00Z");
        var newTs = bar("SH600036", "v-ts-28", "tushare", "RAW", "AVAILABLE", DEC_28, "44.22", 1, "2026-12-28T10:00:00Z");

        var forward = EffectiveRawQuoteSelector.select(List.of(oldBao, newTs), "SH600036", DEC_28, "RAW");
        var reversed = EffectiveRawQuoteSelector.select(List.of(newTs, oldBao), "SH600036", DEC_28, "RAW");

        assertTrue(forward.isPresent());
        assertTrue(reversed.isPresent());
        assertEquals("v-ts-28", forward.get().versionId());
        assertEquals("44.22", forward.get().close().toPlainString());
        assertEquals(forward.get(), reversed.get());
    }

    @Test
    void excludesUnpublishedFutureWrongBasisWrongSymbolAndInvalidPrice() {
        var valid = bar("SH600036", "v-bao-25", "baostock", "RAW", "AVAILABLE", DEC_25, "44.09", 1, "2026-12-25T10:00:00Z");
        var staging = bar("SH600036", "v-stage", "tushare", "RAW", "STAGING", DEC_28, "44.99", 1, "2026-12-28T10:00:00Z");
        var future = bar("SH600036", "v-future", "tushare", "RAW", "AVAILABLE", DEC_29, "45.00", 1, "2026-12-28T11:00:00Z");
        var wrongBasis = bar("SH600036", "v-qfq", "tushare", "FORWARD", "AVAILABLE", DEC_28, "44.50", 1, "2026-12-28T10:00:00Z");
        var wrongSymbol = bar("SH600030", "v-other", "tushare", "RAW", "AVAILABLE", DEC_28, "25.47", 1, "2026-12-28T10:00:00Z");
        var zeroPrice = bar("SH600036", "v-zero", "tushare", "RAW", "AVAILABLE", DEC_28, "0", 1, "2026-12-28T10:00:00Z");
        var nullPrice = bar("SH600036", "v-null", "tushare", "RAW", "AVAILABLE", DEC_28, null, 1, "2026-12-28T10:00:00Z");

        var chosen = EffectiveRawQuoteSelector.select(
                List.of(staging, future, wrongBasis, wrongSymbol, zeroPrice, nullPrice, valid),
                "SH600036", DEC_28, "RAW");

        assertTrue(chosen.isPresent());
        assertEquals("v-bao-25", chosen.get().versionId());
        assertEquals("44.09", chosen.get().close().toPlainString());
    }

    @Test
    void breaksSameDayTieByProviderThenPublishedAtThenVersionId() {
        var bao = bar("SH600036", "v-z-bao", "baostock", "RAW", "AVAILABLE", DEC_28, "44.20", 1, "2026-12-28T12:00:00Z");
        var tsOlder = bar("SH600036", "v-a-ts", "tushare", "RAW", "AVAILABLE", DEC_28, "44.22", 1, "2026-12-28T09:00:00Z");
        var tsNewer = bar("SH600036", "v-b-ts", "tushare", "RAW", "AVAILABLE", DEC_28, "44.23", 1, "2026-12-28T10:00:00Z");

        var picked1 = EffectiveRawQuoteSelector.select(List.of(bao, tsOlder, tsNewer), "SH600036", DEC_28, "RAW");
        var picked2 = EffectiveRawQuoteSelector.select(List.of(tsNewer, bao, tsOlder), "SH600036", DEC_28, "RAW");
        assertEquals("v-b-ts", picked1.orElseThrow().versionId());
        assertEquals(picked1, picked2);
    }

    @Test
    void keepsSuspendedLatestBarVisibleWhileTradableSelectorSkipsIt() {
        var prevValid = bar("SH600036", "v-25", "baostock", "RAW", "AVAILABLE", DEC_25, "44.09", 1, "2026-12-25T10:00:00Z");
        var suspended = bar("SH600036", "v-28-sus", "tushare", "RAW", "AVAILABLE", DEC_28, null, 0, "2026-12-28T10:00:00Z");

        var latest = EffectiveRawQuoteSelector.select(List.of(prevValid, suspended), "SH600036", DEC_28, "RAW");
        var tradable = EffectiveRawQuoteSelector.selectLatestTradable(List.of(prevValid, suspended), "SH600036", DEC_28, "RAW");

        assertEquals(0, latest.orElseThrow().tradeStatus());
        assertEquals(DEC_28, latest.orElseThrow().tradeDate());
        assertEquals("v-25", tradable.orElseThrow().versionId());
    }

    @Test
    void rejectsInconsistentOhlcBars() {
        var badHighLow = new Candidate("SH600036", "v-bad-hl", "tushare", "RAW", "AVAILABLE",
                DEC_28, new BigDecimal("44.00"), new BigDecimal("43.00"),
                new BigDecimal("44.50"), new BigDecimal("44.22"), 1, Instant.parse("2026-12-28T10:00:00Z"));
        var badOpen = new Candidate("SH600036", "v-bad-open", "tushare", "RAW", "AVAILABLE",
                DEC_28, BigDecimal.ZERO, new BigDecimal("44.50"),
                new BigDecimal("43.90"), new BigDecimal("44.22"), 1, Instant.parse("2026-12-28T10:00:00Z"));
        var goodOlder = new Candidate("SH600036", "v-good", "baostock", "RAW", "AVAILABLE",
                DEC_25, new BigDecimal("44.00"), new BigDecimal("44.20"),
                new BigDecimal("43.80"), new BigDecimal("44.09"), 1, Instant.parse("2026-12-25T10:00:00Z"));
        var chosen = EffectiveRawQuoteSelector.select(List.of(badHighLow, badOpen, goodOlder),
                "SH600036", DEC_28, "RAW");
        assertTrue(chosen.isPresent());
        assertEquals("v-good", chosen.get().versionId());
    }
}
