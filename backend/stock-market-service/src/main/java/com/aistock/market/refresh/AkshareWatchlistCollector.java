package com.aistock.market.refresh;

import com.fasterxml.jackson.databind.JsonNode;
import java.time.LocalDate;

@FunctionalInterface
public interface AkshareWatchlistCollector {
    Result prepare(String operationId, String instrument, LocalDate start, LocalDate target);

    record Result(String state, JsonNode candidate) {}
}
