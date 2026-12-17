package com.aistock.market;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

public interface InstrumentRepository {
    Optional<InstrumentView> findById(String instrumentId);
    List<String> missingDaily(String after, int limit);
    List<String> dueDaily(String after, int limit, LocalDate through);
}
