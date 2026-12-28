package com.aistock.user.strategy;

import static com.aistock.user.strategy.InvestmentPreferenceRecords.*;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/** 五套投资风格模板与指标目录（仅用于模拟体验与新建策略初始化，不认定用户风险适配性）。 */
public final class InvestmentStrategyTemplates {
    public static final String TEMPLATE_VERSION = "strategy-template-v1";
    public static final String DEFAULT_TEMPLATE = "BALANCED";
    public static final String DISCLAIMER = "以上模板仅用于模拟体验与新建策略参数预填，系统不会根据你的选择自动认定你适合某种投资方式；所有参数均可修改。";

    public static final List<String> STYLES = List.of("CONSERVATIVE", "BALANCED", "AGGRESSIVE", "LONG_TERM", "CUSTOM");
    public static final Set<String> STYLE_SET = Set.copyOf(STYLES);
    public static final Set<String> HORIZONS = Set.of("SHORT", "SWING", "MEDIUM_LONG", "LONG", "CUSTOM");
    public static final Set<String> ENTRY_BIASES = Set.of("LEFT", "RIGHT", "HYBRID");
    public static final Set<String> NOTIFY_FREQUENCIES = Set.of("IMMEDIATE", "DAILY", "DIGEST_ONLY");
    public static final List<String> INDICATOR_ORDER = List.of("MA", "MACD", "RSI", "VOLUME", "PREDICTION_5D");
    public static final Set<String> INDICATOR_SET = Set.copyOf(INDICATOR_ORDER);

    public static final List<IndicatorMeta> INDICATORS = List.of(
            new IndicatorMeta("MA", "均线（MA5/10/20/60）", "已发布未复权（RAW）历史日线", "至少 60 个交易日",
                    "AVAILABLE", "依赖行情服务日线缓存，节假日自动顺延", null),
            new IndicatorMeta("MACD", "动能指标（MACD）", "已发布未复权（RAW）历史日线", "至少 35 个交易日（12/26/9）",
                    "AVAILABLE", "仅基于收市日线判断金叉/死叉与柱体变化", null),
            new IndicatorMeta("RSI", "强弱指标（RSI14）", "已发布未复权（RAW）历史日线", "至少 15 个交易日",
                    "AVAILABLE", "常用于辅助观察超买/超卖与高位回落", null),
            new IndicatorMeta("VOLUME", "成交量与量能比", "已发布未复权（RAW）历史日线", "至少 20 个交易日（5日/20日均量）",
                    "AVAILABLE", "用于区分放量突破、温和放量与缩量回踩", null),
            new IndicatorMeta("PREDICTION_5D", "Transformer 五日预测", "已生成且未过期的五日预测快照", "未来 5 个目标交易日（保持原目标日）",
                    "EXPERIMENTAL", "实验性质辅助条件：此前多轮实验尚未证明稳定优于不变价基线",
                    "若某只股票暂无有效预测或预测已过期，将提示原因，不影响其余指标正常配置")
    );

    public static final List<StyleTemplate> TEMPLATES = List.of(
            new StyleTemplate(
                    "CONSERVATIVE", TEMPLATE_VERSION, "稳健型",
                    "侧重控制单股波动与分批节奏，强调趋势确认和较低单股仓位上限。",
                    "右侧分批建仓（30%/30%/40%，间隔 5 个交易日）",
                    "固定止盈 15% · 移动回撤 6% · 固定止损 6% · 60 日复核",
                    List.of("沪深 A 股已发布未复权日线", "至少 60 个交易日历史样本"),
                    List.of("可修改建仓批次、止盈止损比例与单股上限", "修改偏好只影响新建策略，不影响已有运行中策略"),
                    new PreferenceDefaults(
                            "CONSERVATIVE", TEMPLATE_VERSION, "MEDIUM_LONG", 60, 20,
                            "RIGHT", 0, 100, 15,
                            List.of("MA", "MACD", "RSI", "VOLUME"),
                            true, false, true, false, 22, 8, "DAILY",
                            new BuyDefaults(List.of(30, 30, 40), 5, true, false, true),
                            new SellDefaults(15, 6, 6, 60, true)
                    )
            ),
            new StyleTemplate(
                    "BALANCED", TEMPLATE_VERSION, "均衡型",
                    "兼顾分批回调与趋势确认，默认采用混合建仓并保留五日预测作可选参考。",
                    "混合分批（左侧 40% / 右侧 60%，四批 40/30/20/10，间隔 3 日）",
                    "固定止盈 20% · 移动回撤 8% · 固定止损 8% · 20 日复核",
                    List.of("沪深 A 股已发布未复权日线", "五日预测为可选辅助条件（缺失时仍可继续）"),
                    List.of("混合模式可调整左/右侧预算占比，合计不超过 100%", "可随时关闭五日预测或邮件通知"),
                    new PreferenceDefaults(
                            "BALANCED", TEMPLATE_VERSION, "SWING", 20, 10,
                            "HYBRID", 40, 60, 25,
                            List.of("MA", "MACD", "RSI", "VOLUME", "PREDICTION_5D"),
                            true, false, true, false, 22, 8, "DAILY",
                            new BuyDefaults(List.of(40, 30, 20, 10), 3, true, true, true),
                            new SellDefaults(20, 8, 8, 20, true)
                    )
            ),
            new StyleTemplate(
                    "AGGRESSIVE", TEMPLATE_VERSION, "进取型",
                    "聚焦短期价格突破与动量变化，缩短持有与复核周期并配合较严回撤提醒。",
                    "右侧突破确认（50%/30%/20%，间隔 2 个交易日）",
                    "固定止盈 25% · 移动回撤 10% · 固定止损 7% · 10 日复核",
                    List.of("沪深 A 股已发布未复权日线", "五日预测仅作可选参考"),
                    List.of("短周期对行情完整性要求更高，停牌或缺失日将标注待数据", "单股上限可按模拟账户需求自行收紧"),
                    new PreferenceDefaults(
                            "AGGRESSIVE", TEMPLATE_VERSION, "SHORT", 10, 5,
                            "RIGHT", 0, 100, 30,
                            List.of("MA", "MACD", "RSI", "VOLUME", "PREDICTION_5D"),
                            true, false, true, false, 22, 8, "DAILY",
                            new BuyDefaults(List.of(50, 30, 20), 2, true, false, true),
                            new SellDefaults(25, 10, 7, 10, true)
                    )
            ),
            new StyleTemplate(
                    "LONG_TERM", TEMPLATE_VERSION, "长期持有型",
                    "拉长观察与持有逻辑复核周期，减少短期指标噪声并侧重分批左侧配置。",
                    "左侧低位分批（25%/25%/25%/25%，间隔 10 个交易日）",
                    "固定止盈 35% · 移动回撤 15% · 固定止损 15% · 120 日复核",
                    List.of("沪深 A 股已发布未复权日线", "建议配合持有逻辑复核记录使用"),
                    List.of("周期只预填持有期限与复核周期，不改变五日预测目标日", "估值数据尚未全量接入，后续阶段再开放估值止盈"),
                    new PreferenceDefaults(
                            "LONG_TERM", TEMPLATE_VERSION, "LONG", 120, 30,
                            "LEFT", 100, 0, 20,
                            List.of("MA", "VOLUME"),
                            true, false, true, false, 22, 8, "DIGEST_ONLY",
                            new BuyDefaults(List.of(25, 25, 25, 25), 10, false, true, true),
                            new SellDefaults(35, 15, 15, 120, false)
                    )
            ),
            new StyleTemplate(
                    "CUSTOM", TEMPLATE_VERSION, "自定义型",
                    "自主组合周期、左右侧偏好、指标和通知方式，保留完整个性化空间。",
                    "按你填写的批次与左右侧比例预填",
                    "按你填写的止盈、回撤、止损与技术条件预填",
                    List.of("沪深 A 股已发布未复权日线", "按所选指标分别校验数据窗口"),
                    List.of("适合已熟悉策略参数的模拟体验用户", "随时可选择上方模板预览差异后再决定是否恢复"),
                    new PreferenceDefaults(
                            "CUSTOM", TEMPLATE_VERSION, "SWING", 20, 10,
                            "RIGHT", 0, 100, 25,
                            List.of("MA", "MACD", "RSI", "VOLUME"),
                            true, false, true, false, 22, 8, "DAILY",
                            new BuyDefaults(List.of(40, 30, 20, 10), 3, true, false, true),
                            new SellDefaults(20, 8, 8, 20, true)
                    )
            )
    );

    private static final Map<String, StyleTemplate> BY_CODE = TEMPLATES.stream()
            .collect(Collectors.toUnmodifiableMap(StyleTemplate::code, t -> t));

    private InvestmentStrategyTemplates() {}

    public static StyleTemplate template(String code) {
        if (code == null) return BY_CODE.get(DEFAULT_TEMPLATE);
        return BY_CODE.get(code);
    }

    public static PreferenceDefaults defaultsFor(String code) {
        StyleTemplate t = template(code);
        return t == null ? BY_CODE.get(DEFAULT_TEMPLATE).defaults() : t.defaults();
    }
}
