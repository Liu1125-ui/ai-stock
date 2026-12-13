package com.aistock.market.quotation;

import java.time.*;
import java.util.*;
import java.security.MessageDigest;
import java.nio.charset.StandardCharsets;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
public class FutuDaily {
    private final ExpandedDailyStore store;
    private final Clock clock;
    private final String token;

    public FutuDaily(ExpandedDailyStore store, Clock clock,
                     @Value("${aistock.market.live-pilot-token:}") String token) {
        this.store = store;
        this.clock = clock;
        this.token = token;
    }

    record Batch(String id, String basis, LocalDate through, List<RawBar> bars) {}

    @PostMapping("/internal/v1/realtime/hk-daily")
    ResponseEntity<Void> publish(@RequestHeader(value="X-Quote-Token", required=false) String supplied,
                                 @RequestBody Batch batch) {
        if (token.isBlank() || supplied == null || !MessageDigest.isEqual(
                token.getBytes(StandardCharsets.UTF_8), supplied.getBytes(StandardCharsets.UTF_8)))
            return ResponseEntity.status(403).build();
        var now = ZonedDateTime.now(clock.withZone(ZoneId.of("Asia/Hong_Kong")));
        var day = now.toLocalDate();
        if (now.getHour() < 21) day = day.minusDays(1);
        while (day.getDayOfWeek().getValue() > 5) day = day.minusDays(1);
        if (!("HK00700".equals(batch.id()) || "HK09988".equals(batch.id()))
                || !"RAW".equals(batch.basis()) || !day.equals(batch.through())
                || !ExpandedDailyRefresh.valid(batch.bars(),day.minusDays(395),day))
            return ResponseEntity.badRequest().build();
        var at = now.toInstant();
        return store.publish(batch.id(),batch.bars(),at,at,"futu-opend")
                ? ResponseEntity.noContent().build() : ResponseEntity.status(409).build();
    }
}
