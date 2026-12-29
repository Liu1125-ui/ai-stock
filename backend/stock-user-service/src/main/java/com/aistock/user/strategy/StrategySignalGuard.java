package com.aistock.user.strategy;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.List;

/**
 * B01—B05 策略信号转委托草稿/提交的统一资格与时效守卫（纯函数）：
 * 仅允许「已启用 + 同版本 + 最新未被取代 + TRIGGERED + 未超期 + 未关联委托」的买卖信号进入下单流程。
 * 交易日历未知且已跨过信号日时，不以周一至周五替代确认，显式阻断并提示原因。
 */
public final class StrategySignalGuard {
    private static final ZoneId SHANGHAI = ZoneId.of("Asia/Shanghai");
    private static final LocalTime OPEN_CUTOFF = LocalTime.of(9, 30);

    private StrategySignalGuard() {}

    public record Input(
            String strategyStatus,
            int strategyCurrentVersion,
            int signalStrategyVersion,
            String signalStatus,
            String signalDirection,
            LocalDate signalTradeDate,
            boolean supersededByNewerSignal,
            String existingOrderId,
            String existingOrderStatus,
            LocalDate today,
            Instant now,
            List<LocalDate> confirmedOpenDates,
            boolean calendarCoversThroughToday
    ) {}

    public record Result(
            boolean allowed,
            String code,
            String message,
            LocalDate expiresAfterDate,
            boolean calendarUnknown
    ) {}

    public static Result check(Input in) {
        if ("PAUSED".equals(in.strategyStatus())) {
            return deny("STRATEGY_PAUSED", "策略已暂停，不能基于历史信号创建或提交委托；恢复运行并重新核对后再操作", null, false);
        }
        if ("ARCHIVED".equals(in.strategyStatus())) {
            return deny("STRATEGY_ARCHIVED", "策略已归档（只读），禁止创建或提交委托；原成交与复盘仍可查阅", null, false);
        }
        if (!"ACTIVE".equals(in.strategyStatus())) {
            return deny("STRATEGY_NOT_ACTIVE", "策略当前非运行中状态，禁止创建或提交委托", null, false);
        }
        if (in.signalStrategyVersion() != in.strategyCurrentVersion()) {
            return deny("SIGNAL_VERSION_OUTDATED",
                    "该信号属于旧版本 v" + in.signalStrategyVersion() + "（当前为 v" + in.strategyCurrentVersion() + "），仅可查看历史依据，不可下单",
                    null, false);
        }
        if (!"BUY".equals(in.signalDirection()) && !"SELL".equals(in.signalDirection())) {
            return deny("SIGNAL_DIRECTION_INVALID", "仅买入或卖出信号可生成委托（冲突/复核信号请先人工判断）", null, false);
        }
        if (!"TRIGGERED".equals(in.signalStatus())) {
            return deny("SIGNAL_NOT_EXECUTABLE", "该信号状态为 " + in.signalStatus() + "（非已触发），不可生成或提交委托", null, false);
        }
        if (in.supersededByNewerSignal()) {
            return deny("SIGNAL_SUPERSEDED", "该信号已被更新的评估结果取代，请查看最新信号后再决定", null, false);
        }
        if (in.existingOrderId() != null && !in.existingOrderId().isBlank()) {
            String st = in.existingOrderStatus() == null ? "" : in.existingOrderStatus();
            if ("PENDING".equals(st) || "NEEDS_REVIEW".equals(st) || "FILLED".equals(st)) {
                return deny("SIGNAL_ALREADY_ORDERED",
                        "该信号已关联委托 " + in.existingOrderId().substring(0, Math.min(8, in.existingOrderId().length())) + "…，不可重复下单，请打开原委托查看",
                        null, false);
            }
            return deny("SIGNAL_ORDER_CLOSED",
                    "原信号关联委托已撤销或失效，不可复用旧信号重复提交；请重新评估策略获取新信号",
                    null, false);
        }

        // B03: Signal validity window ends at 09:30 Asia/Shanghai on the next confirmed trading day after signalTradeDate.
        LocalDate nextOpen = null;
        if (in.confirmedOpenDates() != null && in.signalTradeDate() != null) {
            for (LocalDate d : in.confirmedOpenDates()) {
                if (d != null && d.isAfter(in.signalTradeDate())) {
                    nextOpen = d;
                    break;
                }
            }
        }
        if (nextOpen != null) {
            Instant cutoff = nextOpen.atTime(OPEN_CUTOFF).atZone(SHANGHAI).toInstant();
            if (in.today().isAfter(nextOpen) || (in.today().equals(nextOpen) && !in.now().isBefore(cutoff))) {
                return deny("SIGNAL_EXPIRED",
                        "信号已超过有效截止时间（" + nextOpen + " 09:30 上海时间），不可再生成或提交委托，请按最新收盘重新评估",
                        nextOpen, false);
            }
            return new Result(true, "OK", "信号在有效期内且策略运行中", nextOpen, false);
        }
        if (in.signalTradeDate() != null && in.today().isAfter(in.signalTradeDate())) {
            if (!in.calendarCoversThroughToday()) {
                return deny("CALENDAR_UNKNOWN",
                        "交易日历暂未覆盖至 " + in.today() + "，无法确认该历史信号是否仍在有效期内；暂不允许下单",
                        null, true);
            }
            // Calendar covers through today and contains no open trading day between signalTradeDate and today (e.g. weekend/holiday): still valid!
            return new Result(true, "OK", "休市期间信号仍待下一开市日开盘前确认", null, false);
        }
        return new Result(true, "OK", "信号为当日最新结果，待下一交易日开盘前可人工确认", null, false);
    }

    private static Result deny(String code, String message, LocalDate expiresAfterDate, boolean calendarUnknown) {
        return new Result(false, code, message, expiresAfterDate, calendarUnknown);
    }
}
