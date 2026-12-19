package com.aistock.scheduler.task;

/** Per-worker inter-request delay. Never changes the persisted retry schedule. */
final class MarketPace {
    private int delay = 200;
    private int successes;
    int delay() { return delay; }

    void record(boolean success, String error) {
        if (success) {
            if (++successes == 8) {
                delay = Math.max(50, delay / 2);
                successes = 0;
            }
            return;
        }
        successes = 0;
        int floor = switch (error == null ? "SOURCE_UNAVAILABLE" : error) {
            case "SOURCE_BUSY" -> 5000;
            case "SOURCE_TIMEOUT", "SOURCE_UNAVAILABLE" -> 1000;
            default -> 0;
        };
        if (floor > 0) delay = Math.min(60000, Math.max(floor, delay * 2));
    }
}