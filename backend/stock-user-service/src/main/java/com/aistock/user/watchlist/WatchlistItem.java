package com.aistock.user.watchlist;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.Instant;

public record WatchlistItem(String instrumentId, Instant createdAt,
                            @JsonInclude(JsonInclude.Include.NON_NULL) String marketPreparation) {
    public WatchlistItem(String instrumentId, Instant createdAt) {
        this(instrumentId, createdAt, null);
    }
}
