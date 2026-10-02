package com.aistock.market.refresh;
import com.aistock.market.ingestion.MarketCandidate;
import java.time.LocalDate;
@FunctionalInterface public interface MarketCollector {
    Collected collect(String operationId,String instrumentId,LocalDate start,LocalDate end);
    record Collected(String operationId,String state,MarketCandidate candidate,String errorCode) {}
}
