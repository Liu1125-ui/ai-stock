package com.aistock.user.strategy;

import com.aistock.user.watchlist.MarketCalendarClient;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.TreeSet;

/**
 * C03 / D06 连续覆盖交易日历与交易日计数纯函数工具：
 * - 严禁以周一至周五替代未确认开市日，严禁凭空拼接未来 60 天工作日；
 * - 按 390 天分段拉取、排序、按日去重并逐日核验覆盖连续性；
 * - 存在任何未知缺口时返回待确认（UNKNOWN），绝不跳过未知日期提前触发定投或清零冷静期/持有天数。
 */
public final class StrategyTradingCalendar {
    public static final int MAX_SEGMENT_DAYS = 390;

    public enum DayStatus { OPEN, CLOSED, UNKNOWN }

    public record Coverage(
            LocalDate start,
            LocalDate end,
            Map<LocalDate, DayStatus> statuses,
            List<LocalDate> openDates,
            List<LocalDate> missingDates,
            String versionId,
            boolean complete,
            String unavailableReason
    ) {
        public DayStatus statusOf(LocalDate date) {
            if (date == null) return DayStatus.UNKNOWN;
            return statuses.getOrDefault(date, DayStatus.UNKNOWN);
        }

        public boolean coversContiguously(LocalDate from, LocalDate to) {
            if (from == null || to == null || to.isBefore(from)) return false;
            for (LocalDate d = from; !d.isAfter(to); d = d.plusDays(1)) {
                if (statusOf(d) == DayStatus.UNKNOWN) return false;
            }
            return true;
        }

        /** C03: Walk forward from plannedDate; fail closed on ANY unknown day before finding a confirmed open day. */
        public Optional<LocalDate> nextConfirmedOpenDate(LocalDate plannedDate) {
            if (plannedDate == null) return Optional.empty();
            for (LocalDate d = plannedDate; end != null && !d.isAfter(end); d = d.plusDays(1)) {
                DayStatus st = statusOf(d);
                if (st == DayStatus.UNKNOWN) return Optional.empty();
                if (st == DayStatus.OPEN) return Optional.of(d);
            }
            return Optional.empty();
        }

        /**
         * D06: Count confirmed open trading days strictly after {@code firstFillDate} up to and including {@code cutoffDate}
         * (first fill date = Day 0). Returns empty when date order is invalid or ANY gap exists in (firstFillDate, cutoffDate].
         */
        public OptionalInt countTradingDaysAfter(LocalDate firstFillDate, LocalDate cutoffDate) {
            if (firstFillDate == null || cutoffDate == null || cutoffDate.isBefore(firstFillDate)) {
                return OptionalInt.empty();
            }
            if (cutoffDate.equals(firstFillDate)) {
                return OptionalInt.of(0);
            }
            int count = 0;
            for (LocalDate d = firstFillDate.plusDays(1); !d.isAfter(cutoffDate); d = d.plusDays(1)) {
                DayStatus st = statusOf(d);
                if (st == DayStatus.UNKNOWN) return OptionalInt.empty();
                if (st == DayStatus.OPEN) count++;
            }
            return OptionalInt.of(count);
        }
    }

    private StrategyTradingCalendar() {}

    public static Coverage fromDays(LocalDate start, LocalDate end, Map<LocalDate, Boolean> knownDays, String versionId, String err) {
        if (start == null || end == null || end.isBefore(start)) {
            return new Coverage(start, end, Map.of(), List.of(), List.of(), versionId, false,
                    err == null ? "日历请求区间无效" : err);
        }
        var statusMap = new LinkedHashMap<LocalDate, DayStatus>();
        var openSet = new TreeSet<LocalDate>();
        var missing = new ArrayList<LocalDate>();
        for (LocalDate d = start; !d.isAfter(end); d = d.plusDays(1)) {
            Boolean open = knownDays == null ? null : knownDays.get(d);
            if (open == null) {
                statusMap.put(d, DayStatus.UNKNOWN);
                missing.add(d);
            } else if (open) {
                statusMap.put(d, DayStatus.OPEN);
                openSet.add(d);
            } else {
                statusMap.put(d, DayStatus.CLOSED);
            }
        }
        boolean complete = missing.isEmpty();
        String reason = complete ? null : (err != null ? err : "交易日历存在缺口（缺失 " + missing.size() + " 天，首缺 " + missing.get(0) + "）");
        return new Coverage(start, end, Map.copyOf(statusMap), List.copyOf(openSet), List.copyOf(missing), versionId, complete, reason);
    }

    /** Segmented fetch covering arbitrary multi-year spans (e.g. > 365 calendar days / 240+ trading days). */
    public static Coverage fetch(MarketCalendarClient client, String internalToken, LocalDate start, LocalDate end) {
        if (start == null || end == null || end.isBefore(start)) {
            return fromDays(start, end, Map.of(), null, "日历查询区间无效");
        }
        if (client == null || internalToken == null || internalToken.isBlank()) {
            return fromDays(start, end, Map.of(), null, "交易日历服务未配置或不可用");
        }
        var merged = new LinkedHashMap<LocalDate, Boolean>();
        var versions = new TreeSet<String>();
        String error = null;
        LocalDate segStart = start;
        while (!segStart.isAfter(end)) {
            long remain = ChronoUnit.DAYS.between(segStart, end);
            LocalDate segEnd = remain > MAX_SEGMENT_DAYS ? segStart.plusDays(MAX_SEGMENT_DAYS) : end;
            try {
                var resp = client.calendar(segStart.toString(), segEnd.toString(), internalToken);
                if (resp == null || !"OK".equals(resp.code()) || resp.data() == null || resp.data().candidate() == null) {
                    error = "交易日历接口返回异常";
                } else {
                    if (resp.data().versionId() != null && !resp.data().versionId().isBlank()) {
                        versions.add(resp.data().versionId());
                    }
                    var days = resp.data().candidate().days();
                    if (days != null) {
                        for (var day : days) {
                            if (day != null && day.date() != null && day.open() != null) {
                                LocalDate dt = LocalDate.parse(day.date());
                                if (!dt.isBefore(segStart) && !dt.isAfter(segEnd)) {
                                    merged.put(dt, day.open());
                                }
                            }
                        }
                    }
                }
            } catch (RuntimeException ex) {
                error = "交易日历服务调用失败：" + ex.getClass().getSimpleName();
            }
            segStart = segEnd.plusDays(1);
        }
        String ver = versions.isEmpty() ? null : String.join(",", versions);
        return fromDays(start, end, merged, ver, error);
    }
}
