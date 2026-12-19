package com.aistock.user.watchlist;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Locale;

/**
 * Pure A-share board-lot and price-limit rules shared by simulation orders and historical backtests.
 * Note: without a historical daily ST snapshot table, ST status is estimated from the current security name
 * and must be disclosed explicitly via LIMIT_PRICE_BASIS.
 */
public final class BoardLotRules {
    public static final String RULE_VERSION_V1 = "sim-limit-v1";
    public static final String RULE_VERSION_V2 = "sim-limit-v2";
    public static final String LIMIT_PRICE_BASIS_CURRENT_NAME = "CURRENT_NAME_ESTIMATE";
    private static final BigDecimal ONE_MILLION = BigDecimal.valueOf(1_000_000L);

    private BoardLotRules() {}

    public static boolean isStarBoard(String instrumentId) {
        return instrumentId != null && instrumentId.trim().toUpperCase(Locale.ROOT).startsWith("SH688");
    }

    public static boolean isChiNext(String instrumentId) {
        if (instrumentId == null) return false;
        String upper = instrumentId.trim().toUpperCase(Locale.ROOT);
        return upper.startsWith("SZ300") || upper.startsWith("SZ301");
    }

    public static boolean isStCurrentName(String name) {
        return name != null && name.toUpperCase(Locale.ROOT).contains("ST");
    }

    public static int minBuyQty(String instrumentId) {
        return isStarBoard(instrumentId) ? 200 : 100;
    }

    public static int buyStep(String instrumentId) {
        return isStarBoard(instrumentId) ? 1 : 100;
    }

    public static boolean validBuyQty(String instrumentId, int qty) {
        if (qty <= 0) return false;
        if (isStarBoard(instrumentId)) return qty >= 200;
        return qty % 100 == 0;
    }

    public static boolean validSellQty(String instrumentId, long qty, long freeQty) {
        if (qty <= 0 || qty > freeQty) return false;
        if (isStarBoard(instrumentId) && freeQty < 200) {
            return qty == freeQty;
        }
        return true;
    }

    /** Daily price limit ratio in ppm: 200_000 (20%) dual-board, 50_000 (5%) mainland ST, 100_000 (10%) regular. */
    public static int limitRatePpm(String instrumentId, boolean stCurrentName) {
        if (isStarBoard(instrumentId) || isChiNext(instrumentId)) return 200_000;
        if (stCurrentName) return 50_000;
        return 100_000;
    }

    public static long limitUpFen(long prevCloseFen, String instrumentId, boolean stCurrentName) {
        long factor = 1_000_000L + limitRatePpm(instrumentId, stCurrentName);
        return BigDecimal.valueOf(prevCloseFen).multiply(BigDecimal.valueOf(factor))
                .divide(ONE_MILLION, 0, RoundingMode.HALF_UP).longValueExact();
    }

    public static long limitDownFen(long prevCloseFen, String instrumentId, boolean stCurrentName) {
        long factor = 1_000_000L - limitRatePpm(instrumentId, stCurrentName);
        return BigDecimal.valueOf(prevCloseFen).multiply(BigDecimal.valueOf(factor))
                .divide(ONE_MILLION, 0, RoundingMode.HALF_UP).longValueExact();
    }

    public static boolean isOneWordLimitUp(long openFen, long highFen, long lowFen, long prevCloseFen,
                                           String instrumentId, boolean stCurrentName) {
        if (prevCloseFen <= 0) return false;
        long up = limitUpFen(prevCloseFen, instrumentId, stCurrentName);
        return openFen == highFen && highFen == lowFen && openFen >= up;
    }

    public static boolean isOneWordLimitDown(long openFen, long highFen, long lowFen, long prevCloseFen,
                                             String instrumentId, boolean stCurrentName) {
        if (prevCloseFen <= 0) return false;
        long down = limitDownFen(prevCloseFen, instrumentId, stCurrentName);
        return openFen == highFen && highFen == lowFen && openFen <= down;
    }
}
