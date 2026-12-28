package com.aistock.user.watchlist;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

class BoardLotRulesTest {
    @Test
    void validatesMainAndStarBoardLotQuantities() {
        assertFalse(BoardLotRules.validBuyQty("SH688981", 199));
        assertTrue(BoardLotRules.validBuyQty("SH688981", 200));
        assertTrue(BoardLotRules.validBuyQty("SH688981", 201));
        assertFalse(BoardLotRules.validSellQty("SH688981", 100, 150));
        assertTrue(BoardLotRules.validSellQty("SH688981", 150, 150));
        assertTrue(BoardLotRules.validSellQty("SH688981", 100, 300));

        assertFalse(BoardLotRules.validBuyQty("SH600519", 150));
        assertTrue(BoardLotRules.validBuyQty("SH600519", 100));
        assertTrue(BoardLotRules.validSellQty("SH600519", 50, 150));
    }

    @Test
    void detectsOneWordLimitBoardsAndTBoardDifference() {
        // Regular mainland 10%: prevClose 10.00 -> limitUp 11.00, limitDown 9.00
        assertEquals(1100L, BoardLotRules.limitUpFen(1000L, "SH600030", false));
        assertEquals(900L, BoardLotRules.limitDownFen(1000L, "SH600030", false));
        assertTrue(BoardLotRules.isOneWordLimitUp(1100L, 1100L, 1100L, 1000L, "SH600030", false));
        // T-board opened intraday (low < high) is NOT one-word sealed.
        assertFalse(BoardLotRules.isOneWordLimitUp(1100L, 1100L, 1050L, 1000L, "SH600030", false));
        assertTrue(BoardLotRules.isOneWordLimitDown(900L, 900L, 900L, 1000L, "SH600030", false));

        // Dual-board 20%: prevClose 10.00 -> 12.00 / 8.00
        assertEquals(1200L, BoardLotRules.limitUpFen(1000L, "SH688981", false));
        assertEquals(800L, BoardLotRules.limitDownFen(1000L, "SZ300750", false));

        // ST current-name approx 5%: prevClose 10.00 -> 10.50 / 9.50
        assertEquals(1050L, BoardLotRules.limitUpFen(1000L, "SH600001", true));
        assertEquals(950L, BoardLotRules.limitDownFen(1000L, "SH600001", true));
    }
}
