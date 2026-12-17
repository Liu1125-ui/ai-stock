package com.aistock.user.watchlist;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** Trace fallback rule for the SIMULATION_LEDGER_RESET audit row. */
class PersonalStorageAuditTraceTest {
    private static final String REQUEST_ID="7f1c7a1e-3c2b-4e9a-8f10-2b6d5a9c0e11";
    @Test void safeRequestTraceIsKeptForAudit(){
        assertEquals("trace-reset-0001",PersonalStorage.auditTrace("trace-reset-0001",REQUEST_ID));
        assertEquals("A".repeat(64),PersonalStorage.auditTrace("A".repeat(64),REQUEST_ID));
    }
    @Test void missingBlankOrUnsafeTraceFallsBackToTheResetRequestId(){
        for(String unsafe:new String[]{null,"","   ","short","trace with space","trace\tbad","trace\u0000bad","x".repeat(65),"<script>"})
            assertEquals(REQUEST_ID,PersonalStorage.auditTrace(unsafe,REQUEST_ID),"unsafe trace: "+unsafe);
    }
}
