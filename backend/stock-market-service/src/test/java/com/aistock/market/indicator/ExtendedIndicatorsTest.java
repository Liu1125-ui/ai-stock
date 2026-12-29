package com.aistock.market.indicator;

import static org.junit.jupiter.api.Assertions.*;

import com.aistock.market.quotation.RawBar;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class ExtendedIndicatorsTest {
    private static RawBar bar(LocalDate date, String price, int status) {
        BigDecimal p = new BigDecimal(price);
        return new RawBar(date, p, p, p, p, BigDecimal.valueOf(1000), BigDecimal.valueOf(10000), status, null);
    }

    @Test
    void calculatesBollAndKdjWithSuspendedDayAndFlatLimitBoard() {
        var rows = new ArrayList<RawBar>();
        LocalDate start = LocalDate.of(2026, 1, 1);
        for (int i = 0; i < 10; i++) {
            // Flat limit board (high == low): RSV must fall back to 50 without division by zero.
            rows.add(bar(start.plusDays(i), "10.00", 1));
        }
        // Suspended bar in the middle must produce null indicators and not advance windows.
        rows.add(bar(start.plusDays(10), "10.00", 0));
        for (int i = 1; i <= 20; i++) {
            String close = BigDecimal.valueOf(10 + i).toPlainString();
            BigDecimal c = new BigDecimal(close);
            rows.add(new RawBar(start.plusDays(10 + i), c, c.add(BigDecimal.ONE), c.subtract(BigDecimal.ONE), c,
                    BigDecimal.valueOf(2000), BigDecimal.valueOf(20000), 1, null));
        }

        var points = new ExtendedIndicators().calculate(rows);
        assertEquals(rows.size(), points.size());

        // 9th normal bar (index 8): flat board => RSV=50, K=50, D=50, J=50.
        assertEquals(0, new BigDecimal("50").compareTo(points.get(8).kdjK()));
        assertEquals(0, new BigDecimal("50").compareTo(points.get(8).kdjD()));
        assertEquals(0, new BigDecimal("50").compareTo(points.get(8).kdjJ()));
        assertNull(points.get(7).kdjK());

        // Suspended bar (index 10) must be all nulls.
        var suspended = points.get(10);
        assertNull(suspended.ma30());
        assertNull(suspended.bollMid());
        assertNull(suspended.kdjK());

        // 30th normal bar (last row, index 30): MA30 is defined, MA60/120/250 still null.
        var last = points.get(rows.size() - 1);
        assertNotNull(last.ma30());
        assertNull(last.ma60());
        assertNull(last.ma120());
        assertNull(last.ma250());

        // Last 20 normal closes are 11..30 => mean = 20.5, population variance = 33.25.
        assertEquals(0, new BigDecimal("20.5").compareTo(last.bollMid()));
        double expectedSigma = Math.sqrt(33.25);
        BigDecimal expectedUpper = BigDecimal.valueOf(20.5 + 2 * expectedSigma).setScale(4, RoundingMode.HALF_UP);
        BigDecimal expectedLower = BigDecimal.valueOf(20.5 - 2 * expectedSigma).setScale(4, RoundingMode.HALF_UP);
        assertEquals(expectedUpper, last.bollUpper().setScale(4, RoundingMode.HALF_UP));
        assertEquals(expectedLower, last.bollLower().setScale(4, RoundingMode.HALF_UP));

        // Verify KDJ J = 3*K - 2*D identity strictly.
        BigDecimal expectedJ = last.kdjK().multiply(BigDecimal.valueOf(3))
                .subtract(last.kdjD().multiply(BigDecimal.valueOf(2)));
        assertEquals(0, expectedJ.setScale(10, RoundingMode.HALF_UP).compareTo(last.kdjJ().setScale(10, RoundingMode.HALF_UP)));
    }
}
