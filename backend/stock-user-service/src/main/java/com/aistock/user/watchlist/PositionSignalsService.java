package com.aistock.user.watchlist;

import com.aistock.common.BusinessException;
import com.aistock.user.position.PositionService;
import com.aistock.user.session.Identity;
import feign.FeignException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;

/**
 * 结合本人持仓/模拟持仓成本与行情服务客观转弱指标，生成“可关注卖出/减仓信号”。
 * 严格按会话账号隔离；固定默认阈值（止盈 +20% / 止损 -8% / 20日高点回撤 10%）；不自动下单、不传成本给行情服务。
 */
@Service
public class PositionSignalsService {
    private static final Logger log = LoggerFactory.getLogger(PositionSignalsService.class);
    public static final BigDecimal TAKE_PROFIT_PCT = new BigDecimal("20");
    public static final BigDecimal STOP_LOSS_PCT = new BigDecimal("-8");
    public static final BigDecimal DRAWDOWN_PCT = new BigDecimal("10");

    public static final String LEVEL_HIGH = "HIGH";
    public static final String LEVEL_MEDIUM = "MEDIUM";
    public static final String LEVEL_WATCH = "WATCH";
    public static final String LEVEL_OK = "OK";
    public static final String LEVEL_REVIEW = "REVIEW";
    public static final String LEVEL_UNAVAILABLE = "UNAVAILABLE";

    public record Trigger(String code, String label, String level, String detail) {}

    public record HoldingSignal(
            String instrumentId,
            String name,
            String source,
            boolean owned,
            String quantity,
            String frozenSellQty,
            String availableSellQty,
            String averageCost,
            String close,
            String tradeDate,
            String profitPct,
            String ret1d,
            String ret5d,
            String ret20d,
            String drawdown20Pct,
            String rsi14,
            boolean abnormalJump,
            String recentJumpDate,
            String level,
            String summary,
            List<Trigger> triggers
    ) {}

    public record Counts(int high, int medium, int watch, int review, int unavailable, int ok) {}

    public record Thresholds(String takeProfitPct, String stopLossPct, String drawdown20Pct) {}

    public record Response(
            String source,
            String tradeDate,
            String basisNote,
            boolean marketUnavailable,
            String marketMessage,
            Thresholds thresholds,
            Counts counts,
            List<HoldingSignal> items
    ) {}

    private record HoldingBase(
            String instrumentId,
            BigDecimal quantity,
            BigDecimal frozenSellQty,
            BigDecimal averageCost,
            boolean owned
    ) {}

    private final PositionService positions;
    private final PersonalStorage storage;
    private final SimulationOrders orders;
    private final WatchlistRepository watchlist;
    private final MomentumSignalsClient market;
    private final String token;

    public PositionSignalsService(
            PositionService positions,
            PersonalStorage storage,
            SimulationOrders orders,
            WatchlistRepository watchlist,
            MomentumSignalsClient market,
            @Value("${aistock.internal.token:}") String token) {
        this.positions = positions;
        this.storage = storage;
        this.orders = orders;
        this.watchlist = watchlist;
        this.market = market;
        this.token = token == null ? "" : token;
    }

    public Response evaluate(Authentication auth, String rawSource) {
        if (auth == null || !(auth.getPrincipal() instanceof Identity identity)) {
            throw new BusinessException("AUTH_REQUIRED", "请先登录", HttpStatus.UNAUTHORIZED);
        }
        String source = normalizeSource(rawSource);
        List<HoldingBase> holdings = switch (source) {
            case "SIM" -> loadSimulationHoldings(auth, identity.userId().toString());
            case "WATCH" -> loadWatchlistItems(identity);
            default -> loadRealHoldings(identity);
        };
        var thresholds = new Thresholds("20", "-8", "10");
        String defaultBasis = "基于已发布未复权（RAW）历史日线与固定默认阈值计算 · 仅供辅助观察，不构成买卖建议";
        if (holdings.isEmpty()) {
            return new Response(source, null, defaultBasis, false, "", thresholds,
                    new Counts(0, 0, 0, 0, 0, 0), List.of());
        }

        List<String> ids = holdings.stream()
                .map(HoldingBase::instrumentId)
                .filter(id -> id.matches("(SH|SZ)[0-9]{6}"))
                .distinct()
                .limit(100)
                .toList();

        boolean marketUnavailable = false;
        String marketMessage = "";
        String tradeDate = null;
        String basisNote = defaultBasis;
        Map<String, MomentumSignalsClient.StockSignal> signalsById = Map.of();

        if (!ids.isEmpty()) {
            if (token.isBlank()) {
                marketUnavailable = true;
                marketMessage = "行情服务令牌未配置，暂无法读取技术面指标。";
            } else {
                try {
                    var reply = market.batch(new MomentumSignalsClient.BatchRequest(ids), token);
                    if (reply != null && "OK".equals(reply.code()) && reply.data() != null) {
                        tradeDate = reply.data().tradeDate();
                        if (reply.data().basisNote() != null && !reply.data().basisNote().isBlank()) {
                            basisNote = reply.data().basisNote();
                        }
                        if (reply.data().items() != null) signalsById = reply.data().items();
                        if ("RUNNING".equals(reply.data().state()) && signalsById.isEmpty()) {
                            marketUnavailable = true;
                            marketMessage = "全市场日线指标正在首次计算，请稍后刷新。";
                        }
                    } else {
                        marketUnavailable = true;
                        marketMessage = "行情指标服务暂不可用，已保留持仓列表，请稍后重试。";
                    }
                } catch (RuntimeException error) {
                    log.warn("Momentum signals batch unavailable: {}", error.getClass().getSimpleName());
                    marketUnavailable = true;
                    marketMessage = "行情指标服务暂不可用，已保留持仓列表，请稍后重试。";
                }
            }
        }

        var items = new ArrayList<HoldingSignal>(holdings.size());
        int high = 0, medium = 0, watch = 0, review = 0, unavailable = 0, ok = 0;
        for (HoldingBase h : holdings) {
            HoldingSignal evaluated = evaluateOne(source, h, signalsById.get(h.instrumentId()), marketUnavailable);
            items.add(evaluated);
            switch (evaluated.level()) {
                case LEVEL_HIGH -> high++;
                case LEVEL_MEDIUM -> medium++;
                case LEVEL_WATCH -> watch++;
                case LEVEL_REVIEW -> review++;
                case LEVEL_UNAVAILABLE -> unavailable++;
                default -> ok++;
            }
        }
        items.sort(Comparator.comparingInt((HoldingSignal s) -> levelRank(s.level()))
                .thenComparing(HoldingSignal::instrumentId));
        return new Response(source, tradeDate, basisNote, marketUnavailable, marketMessage, thresholds,
                new Counts(high, medium, watch, review, unavailable, ok), List.copyOf(items));
    }

    private List<HoldingBase> loadRealHoldings(Identity identity) {
        var book = positions.list(identity);
        var out = new ArrayList<HoldingBase>();
        for (var p : book.items()) {
            BigDecimal qty = decimal(p.quantity());
            if (qty == null || qty.signum() <= 0) continue;
            BigDecimal cost = decimal(p.averageCost());
            out.add(new HoldingBase(p.instrumentId(), qty, BigDecimal.ZERO, cost != null && cost.signum() > 0 ? cost : null, true));
        }
        return out;
    }

    private List<HoldingBase> loadSimulationHoldings(Authentication auth, String userId) {
        var qtyMap = new LinkedHashMap<String, Long>();
        var costFenMap = new LinkedHashMap<String, BigDecimal>();
        for (var t : storage.tradeRows(userId)) {
            if (t.voided()) continue;
            String id = t.id();
            long held = qtyMap.getOrDefault(id, 0L);
            BigDecimal costTotal = costFenMap.getOrDefault(id, BigDecimal.ZERO);
            if (t.qty() > 0) {
                held += t.qty();
                costTotal = costTotal.add(BigDecimal.valueOf((long) t.qty() * t.price() + t.fee()));
            } else if (t.qty() < 0 && held > 0) {
                long sold = Math.min(held, -((long) t.qty()));
                BigDecimal avg = costTotal.divide(BigDecimal.valueOf(held), 8, RoundingMode.HALF_UP);
                held -= sold;
                costTotal = held == 0 ? BigDecimal.ZERO : costTotal.subtract(avg.multiply(BigDecimal.valueOf(sold)));
            }
            qtyMap.put(id, held);
            costFenMap.put(id, costTotal);
        }
        var frozenSell = new LinkedHashMap<String, Long>();
        for (var o : orders.list(auth)) {
            if (o.side() == -1 && ("PENDING".equals(o.status()) || "NEEDS_REVIEW".equals(o.status()))) {
                frozenSell.merge(o.instrumentId(), (long) o.qty(), Long::sum);
            }
        }
        var out = new ArrayList<HoldingBase>();
        for (var entry : qtyMap.entrySet()) {
            long held = entry.getValue();
            if (held <= 0) continue;
            BigDecimal avgYuan = costFenMap.getOrDefault(entry.getKey(), BigDecimal.ZERO)
                    .divide(BigDecimal.valueOf(held).multiply(BigDecimal.valueOf(100)), 4, RoundingMode.HALF_UP);
            long frozen = frozenSell.getOrDefault(entry.getKey(), 0L);
            out.add(new HoldingBase(entry.getKey(), BigDecimal.valueOf(held), BigDecimal.valueOf(frozen),
                    avgYuan.signum() > 0 ? avgYuan : null, true));
        }
        return out;
    }

    private List<HoldingBase> loadWatchlistItems(Identity identity) {
        var page = watchlist.list(identity.userId(), 1, 100);
        var out = new ArrayList<HoldingBase>();
        for (var item : page.items()) {
            out.add(new HoldingBase(item.instrumentId(), BigDecimal.ZERO, BigDecimal.ZERO, null, false));
        }
        return out;
    }

    static HoldingSignal evaluateOne(
            String source,
            HoldingBase h,
            MomentumSignalsClient.StockSignal s,
            boolean marketUnavailable) {
        String id = h.instrumentId();
        String available = h.owned() ? h.quantity().subtract(h.frozenSellQty()).max(BigDecimal.ZERO).toPlainString() : "0";
        String costStr = h.averageCost() == null ? null : h.averageCost().stripTrailingZeros().toPlainString();
        if (!id.matches("(SH|SZ)[0-9]{6}")) {
            return new HoldingSignal(id, id, source, h.owned(), h.quantity().toPlainString(), h.frozenSellQty().toPlainString(),
                    available, costStr, null, null, null, null, null, null, null, null, false, null,
                    LEVEL_UNAVAILABLE, "暂仅支持沪深 A 股日线信号评估", List.of());
        }
        if (s == null) {
            String msg = marketUnavailable ? "行情指标暂不可用，请稍后重试" : "暂无该股已发布日线指标";
            return new HoldingSignal(id, id, source, h.owned(), h.quantity().toPlainString(), h.frozenSellQty().toPlainString(),
                    available, costStr, null, null, null, null, null, null, null, null, false, null,
                    LEVEL_UNAVAILABLE, msg, List.of());
        }
        if (!s.participated() || s.close() == null) {
            String reason = switch (s.excludeReason() == null ? "" : s.excludeReason()) {
                case "suspended" -> "当日停牌或无正常交易，暂不评估";
                case "staleDate" -> "行情日期落后，暂不评估";
                case "insufficient" -> "历史样本不足 60 个交易日，暂不评估";
                default -> "缺少有效日线价格，暂不评估";
            };
            return new HoldingSignal(id, s.name(), source, h.owned(), h.quantity().toPlainString(), h.frozenSellQty().toPlainString(),
                    available, costStr, s.close(), s.tradeDate(), null, s.ret1d(), s.ret5d(), s.ret20d(), s.drawdown20Pct(), s.rsi14(),
                    s.abnormalJump(), s.recentJumpDate(), LEVEL_UNAVAILABLE, reason, List.of());
        }

        BigDecimal close = decimal(s.close());
        BigDecimal profitPct = (h.owned() && h.averageCost() != null && h.averageCost().signum() > 0 && close != null)
                ? close.subtract(h.averageCost()).multiply(BigDecimal.valueOf(100))
                        .divide(h.averageCost(), 2, RoundingMode.HALF_UP)
                : null;
        String profitStr = profitPct == null ? null : profitPct.toPlainString();

        // 疑似除权除息/异常跳变：优先提示人工核对，避免把分红缺口误报为止损卖出！
        if (s.abnormalJump()) {
            String dateText = s.recentJumpDate() == null ? "" : "（" + s.recentJumpDate() + "）";
            var triggers = List.of(new Trigger(
                    "ABNORMAL_JUMP",
                    "疑似除权除息/异常跳变",
                    LEVEL_REVIEW,
                    "近 60 个交易日出现超常规单日跳变" + dateText + "，基于未复权收盘价不直接触发止损，请先核对公告或复权行情"));
            return new HoldingSignal(id, s.name(), source, h.owned(), h.quantity().toPlainString(), h.frozenSellQty().toPlainString(),
                    available, costStr, s.close(), s.tradeDate(), profitStr, s.ret1d(), s.ret5d(), s.ret20d(), s.drawdown20Pct(), s.rsi14(),
                    true, s.recentJumpDate(), LEVEL_REVIEW, "存在异常跳变，建议核对后再决定", triggers);
        }

        var triggers = new ArrayList<Trigger>();
        var weak = s.weakTags() == null ? List.<String>of() : s.weakTags();
        BigDecimal dd20 = decimal(s.drawdown20Pct());
        BigDecimal rsi = decimal(s.rsi14());

        if (h.owned()) {
            if (profitPct != null && profitPct.compareTo(STOP_LOSS_PCT) <= 0) {
                triggers.add(new Trigger("STOP_LOSS", "触及止损参考线", LEVEL_HIGH,
                        "当前浮动盈亏 " + profitStr + "% ≤ 默认止损线 -8%"));
            }
            if (dd20 != null && dd20.compareTo(DRAWDOWN_PCT) >= 0) {
                triggers.add(new Trigger("DRAWDOWN_HIGH_20", "距20日高点明显回撤", LEVEL_HIGH,
                        "较近 20 日收盘高点 " + s.highClose20() + " 回撤 " + s.drawdown20Pct() + "%（≥ 10%）"));
            }
            if (weak.contains("BREAK_MA20")) {
                triggers.add(new Trigger("BREAK_MA20", "跌破 MA20", LEVEL_MEDIUM,
                        "收盘价 " + s.close() + " 低于 MA20（" + s.ma20() + "）"));
            }
            if (weak.contains("MA_DEAD_CROSS")) {
                triggers.add(new Trigger("MA_DEAD_CROSS", "MA5 下穿 MA20", LEVEL_MEDIUM,
                        "短期均线由上向下穿过 20 日均线"));
            }
            if (weak.contains("MACD_DEAD_CROSS")) {
                triggers.add(new Trigger("MACD_DEAD_CROSS", "MACD 死叉", LEVEL_MEDIUM,
                        "DIF 下穿 DEA，短线动能转弱"));
            } else if (weak.contains("MACD_HIST_NEG")) {
                triggers.add(new Trigger("MACD_HIST_NEG", "MACD 柱转负", LEVEL_MEDIUM,
                        "MACD 红柱转为绿柱"));
            }
            if (profitPct != null && profitPct.compareTo(TAKE_PROFIT_PCT) >= 0) {
                String extra = weak.contains("RSI_OVERBOUGHT") || weak.contains("STALL_HIGH") ? "，且出现过热/高位收阴" : "";
                triggers.add(new Trigger("TAKE_PROFIT", "达到止盈参考线", LEVEL_WATCH,
                        "当前浮动盈亏 " + profitStr + "% ≥ 默认止盈线 +20%" + extra + "，可评估分批减仓计划"));
            } else if (weak.contains("RSI_OVERBOUGHT")) {
                triggers.add(new Trigger("RSI_OVERBOUGHT", "RSI14 偏高", LEVEL_WATCH,
                        "RSI14 为 " + s.rsi14() + "（≥ 75），短线留意回调"));
            }
        } else {
            // 自选但未持有：只作中性技术转弱观察，绝不使用止损/止盈/可抛售语义！
            if (weak.contains("BREAK_MA20")) {
                triggers.add(new Trigger("BREAK_MA20", "位于 MA20 下方", LEVEL_WATCH,
                        "收盘价 " + s.close() + " 低于 MA20（" + s.ma20() + "）"));
            }
            if (weak.contains("MA_DEAD_CROSS")) {
                triggers.add(new Trigger("MA_DEAD_CROSS", "MA5 下穿 MA20", LEVEL_WATCH,
                        "短期均线转弱"));
            }
            if (weak.contains("MACD_DEAD_CROSS")) {
                triggers.add(new Trigger("MACD_DEAD_CROSS", "MACD 死叉", LEVEL_WATCH,
                        "DIF 下穿 DEA"));
            }
            if (weak.contains("RSI_OVERBOUGHT")) {
                triggers.add(new Trigger("RSI_OVERBOUGHT", "RSI14 偏高", LEVEL_WATCH,
                        "RSI14 为 " + s.rsi14() + "（≥ 75）"));
            }
            if (dd20 != null && dd20.compareTo(DRAWDOWN_PCT) >= 0) {
                triggers.add(new Trigger("DRAWDOWN_HIGH_20", "距20日高点回撤较大", LEVEL_WATCH,
                        "较近 20 日收盘高点回撤 " + s.drawdown20Pct() + "%"));
            }
        }

        String level = LEVEL_OK;
        for (Trigger t : triggers) {
            if (levelRank(t.level()) < levelRank(level)) level = t.level();
        }
        String summary;
        if (!h.owned()) {
            summary = triggers.isEmpty() ? "未持有 · 暂未出现明显技术转弱信号" : "未持有 · 存在 " + triggers.size() + " 项技术转弱/过热观察";
        } else if (h.averageCost() == null) {
            summary = triggers.isEmpty()
                    ? "未填有效成本价，仅核对技术面（暂未触发）"
                    : "未填有效成本价，仅核对技术面（触发 " + triggers.size() + " 项）";
        } else if (triggers.isEmpty()) {
            summary = "暂未触发止盈、止损或明显转弱信号";
        } else {
            summary = "触发 " + triggers.size() + " 项关注信号：" + triggers.get(0).label();
        }
        return new HoldingSignal(id, s.name(), source, h.owned(), h.quantity().toPlainString(), h.frozenSellQty().toPlainString(),
                available, costStr, s.close(), s.tradeDate(), profitStr, s.ret1d(), s.ret5d(), s.ret20d(), s.drawdown20Pct(), s.rsi14(),
                false, null, level, summary, List.copyOf(triggers));
    }

    private static int levelRank(String level) {
        return switch (level) {
            case LEVEL_HIGH -> 0;
            case LEVEL_MEDIUM -> 1;
            case LEVEL_REVIEW -> 2;
            case LEVEL_WATCH -> 3;
            case LEVEL_UNAVAILABLE -> 4;
            default -> 5;
        };
    }

    private static String normalizeSource(String raw) {
        if (raw == null || raw.isBlank()) return "REAL";
        String upper = raw.strip().toUpperCase(Locale.ROOT);
        if ("REAL".equals(upper) || "SIM".equals(upper) || "WATCH".equals(upper)) return upper;
        throw new BusinessException("VALIDATION_FAILED", "source 仅支持 REAL、SIM 或 WATCH", HttpStatus.BAD_REQUEST);
    }

    private static BigDecimal decimal(String v) {
        if (v == null || v.isBlank()) return null;
        try { return new BigDecimal(v.trim()); } catch (NumberFormatException ignored) { return null; }
    }
}
