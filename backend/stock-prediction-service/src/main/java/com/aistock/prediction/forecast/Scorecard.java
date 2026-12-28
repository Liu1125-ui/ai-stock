package com.aistock.prediction.forecast;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.LocalDate;
import java.util.*;

final class Scorecard {
    record Key(String stock, String version, String date, int step) {}
    static final class Bucket {
        public int count, pending, wins, directions, hits;
        public double modelSum, baseSum;
    }
    record Entry(Key key, Bucket totals) {}
    record View(int scanned, int failed, List<Entry> groups) {}

    private final Map<Key,Bucket> groups = new LinkedHashMap<>();
    private final ObjectMapper mapper;
    private final LocalDate today;
    private int scanned, failed;

    Scorecard(ObjectMapper mapper, LocalDate today) {
        this.mapper = mapper;
        this.today = today;
    }

    void add(String stock, String modelId, String model, String snapshot, String evaluation) {
        scanned++;
        try {
            var m = mapper.readTree(model);
            var s = mapper.readTree(snapshot);
            var origin = price(s.path("input").path("originRawClose"));
            var version = modelId + " · " + m.required("artifactId").asText() + " · r" + m.required("revision").asInt();
            var points = new TreeMap<Integer,JsonNode>();
            if (evaluation != null) {
                for (var p : mapper.readTree(evaluation).required("points"))
                    points.putIfAbsent(p.required("step").asInt(), p);
            }
            // Validate the whole forecast before contributing any of its points.
            var batch = new LinkedHashMap<Key,JsonNode>();
            for (var target : s.required("prediction").required("points")) {
                int step = target.required("step").asInt();
                var date = LocalDate.parse(target.required("targetDate").asText());
                var p = points.get(step);
                if (step < 1 || step > 5 || (p != null && !date.toString().equals(p.path("targetDate").asText())))
                    throw new IllegalArgumentException();
                if (p != null && "VERIFIED".equals(p.path("state").asText())) {
                    price(p.path("referencePrice"));
                    price(p.path("actualPrice"));
                }
                batch.put(new Key(stock, version, date.toString(), step), p);
            }
            if (batch.size()!=5 || batch.keySet().stream().map(Key::step).distinct().count()!=5)
                throw new IllegalArgumentException();
            batch.forEach((key,p)-> {
                var date = LocalDate.parse(key.date());
                if (date.isAfter(today) || date.isBefore(today.minusDays(179))) return;
                var state = p == null ? "WAITING" : p.path("state").asText();
                var b = groups.computeIfAbsent(key, ignored -> new Bucket());
                if ("WAITING".equals(state) || "PENDING".equals(state)) b.pending++;
                if (!"VERIFIED".equals(state)) return;
                long actual = price(p.path("actualPrice"));
                long error = Math.abs(price(p.path("referencePrice")) - actual);
                long base = Math.abs(origin - actual);
                b.count++;
                b.modelSum += (double)error / origin;
                b.baseSum += (double)base / origin;
                if (error < base) b.wins++;
                if (p.path("directionHit").isBoolean()) {
                    b.directions++;
                    if (p.path("directionHit").asBoolean()) b.hits++;
                }
            });
        } catch (java.io.IOException | RuntimeException invalid) {
            failed++;
        }
    }

    private static long price(JsonNode n) {
        long value = new java.math.BigDecimal(n.asText()).movePointRight(6)
            .setScale(0, java.math.RoundingMode.HALF_UP).longValueExact();
        if (value<=0 || value>9007199254740991L) throw new IllegalArgumentException();
        return value;
    }

    View view() {
        return new View(scanned, failed, groups.entrySet().stream()
            .map(e->new Entry(e.getKey(),e.getValue())).toList());
    }
}
