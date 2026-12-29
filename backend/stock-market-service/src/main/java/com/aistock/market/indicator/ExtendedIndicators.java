package com.aistock.market.indicator;

import com.aistock.market.quotation.RawBar;
import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import org.springframework.stereotype.Component;

/**
 * tech-v2-ext: optional extended indicators (MA30/60/120/250, BOLL(20,2) with population stddev,
 * KDJ(9,3,3) seeded at K=D=50 with RSV=50 when high==low). Never modifies frozen tech-v1 outputs.
 */
@Component
public class ExtendedIndicators {
    public static final String FORMULA_VERSION = "tech-v2-ext";
    private static final int SCALE = 12;
    private static final MathContext SQRT_CONTEXT = new MathContext(18, RoundingMode.HALF_UP);
    private static final BigDecimal TWO = BigDecimal.valueOf(2);
    private static final BigDecimal THREE = BigDecimal.valueOf(3);
    private static final BigDecimal FIFTY = BigDecimal.valueOf(50);
    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

    public record ExtendedPoint(
            LocalDate date,
            BigDecimal ma30,
            BigDecimal ma60,
            BigDecimal ma120,
            BigDecimal ma250,
            BigDecimal bollMid,
            BigDecimal bollUpper,
            BigDecimal bollLower,
            BigDecimal kdjK,
            BigDecimal kdjD,
            BigDecimal kdjJ) {}

    public List<ExtendedPoint> calculate(List<RawBar> rows) {
        var result = new ArrayList<ExtendedPoint>();
        var closes = new ArrayList<BigDecimal>();
        var highs = new ArrayList<BigDecimal>();
        var lows = new ArrayList<BigDecimal>();
        BigDecimal prevK = FIFTY;
        BigDecimal prevD = FIFTY;
        for (var row : rows) {
            if (row.tradeStatus() == 0) {
                result.add(new ExtendedPoint(row.date(), null, null, null, null, null, null, null, null, null, null));
                continue;
            }
            var close = row.close();
            var high = row.high();
            var low = row.low();
            closes.add(close);
            highs.add(high);
            lows.add(low);

            BigDecimal bollMid = ma(closes, 20);
            BigDecimal bollUpper = null;
            BigDecimal bollLower = null;
            if (bollMid != null) {
                BigDecimal varianceSum = BigDecimal.ZERO;
                for (int i = closes.size() - 20; i < closes.size(); i++) {
                    BigDecimal diff = closes.get(i).subtract(bollMid);
                    varianceSum = varianceSum.add(diff.multiply(diff));
                }
                BigDecimal variance = varianceSum.divide(BigDecimal.valueOf(20), 18, RoundingMode.HALF_UP);
                BigDecimal sigma = variance.signum() == 0 ? BigDecimal.ZERO : variance.sqrt(SQRT_CONTEXT).setScale(SCALE, RoundingMode.HALF_UP);
                BigDecimal offset = sigma.multiply(TWO);
                bollUpper = bollMid.add(offset).setScale(SCALE, RoundingMode.HALF_UP);
                bollLower = bollMid.subtract(offset).setScale(SCALE, RoundingMode.HALF_UP);
            }

            BigDecimal kdjK = null;
            BigDecimal kdjD = null;
            BigDecimal kdjJ = null;
            if (closes.size() >= 9 && high != null && low != null) {
                BigDecimal highest = highs.get(highs.size() - 9);
                BigDecimal lowest = lows.get(lows.size() - 9);
                boolean valid = highest != null && lowest != null;
                for (int i = highs.size() - 8; i < highs.size() && valid; i++) {
                    BigDecimal h = highs.get(i);
                    BigDecimal l = lows.get(i);
                    if (h == null || l == null) {
                        valid = false;
                        break;
                    }
                    if (h.compareTo(highest) > 0) highest = h;
                    if (l.compareTo(lowest) < 0) lowest = l;
                }
                if (valid) {
                    BigDecimal range = highest.subtract(lowest);
                    BigDecimal rsv = range.signum() == 0
                            ? FIFTY
                            : close.subtract(lowest).multiply(HUNDRED).divide(range, SCALE, RoundingMode.HALF_UP);
                    kdjK = prevK.multiply(TWO).add(rsv).divide(THREE, SCALE, RoundingMode.HALF_UP);
                    kdjD = prevD.multiply(TWO).add(kdjK).divide(THREE, SCALE, RoundingMode.HALF_UP);
                    kdjJ = kdjK.multiply(THREE).subtract(kdjD.multiply(TWO)).setScale(SCALE, RoundingMode.HALF_UP);
                    prevK = kdjK;
                    prevD = kdjD;
                }
            }

            result.add(new ExtendedPoint(
                    row.date(),
                    ma(closes, 30),
                    ma(closes, 60),
                    ma(closes, 120),
                    ma(closes, 250),
                    bollMid,
                    bollUpper,
                    bollLower,
                    kdjK,
                    kdjD,
                    kdjJ));
        }
        return List.copyOf(result);
    }

    private static BigDecimal ma(List<BigDecimal> prices, int period) {
        if (prices.size() < period) return null;
        BigDecimal sum = BigDecimal.ZERO;
        for (int i = prices.size() - period; i < prices.size(); i++) {
            sum = sum.add(prices.get(i));
        }
        return sum.divide(BigDecimal.valueOf(period), SCALE, RoundingMode.HALF_UP);
    }
}
