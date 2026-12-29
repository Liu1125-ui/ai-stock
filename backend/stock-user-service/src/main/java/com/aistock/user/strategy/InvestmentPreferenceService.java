package com.aistock.user.strategy;

import static com.aistock.user.strategy.InvestmentPreferenceRecords.*;

import com.aistock.common.BusinessException;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** 第一阶段（01—05）个人投资偏好服务：悲观行锁 + revision 乐观锁，仅影响新建策略。 */
@Service
public class InvestmentPreferenceService {
    private static final String SELECT = """
            SELECT style_template, template_version, horizon, custom_hold_days, review_cycle_days,
                   entry_bias, left_budget_pct, right_budget_pct, max_single_stock_pct,
                   indicators_json, notify_in_app, notify_email, daily_digest,
                   quiet_hours_enabled, quiet_start_hour, quiet_end_hour, notify_frequency,
                   default_buy_rules_json, default_sell_rules_json, onboarding_state,
                   revision, updated_at
            FROM user_investment_preference
            WHERE user_id = ?
            """;

    private final JdbcTemplate db;
    private final TransactionTemplate tx;
    private final Clock clock;
    private final ObjectMapper json;

    public InvestmentPreferenceService(
            JdbcTemplate db, PlatformTransactionManager manager, Clock clock, ObjectMapper mapper) {
        this.db = db;
        this.tx = new TransactionTemplate(manager);
        this.clock = clock;
        this.json = mapper;
    }

    private record AccountState(String userId, boolean emailVerified) {}

    private record Row(
            String styleTemplate, String templateVersion, String horizon,
            int customHoldDays, int reviewCycleDays, String entryBias,
            int leftBudgetPct, int rightBudgetPct, int maxSingleStockPct,
            List<String> indicators, boolean notifyInApp, boolean notifyEmail, boolean dailyDigest,
            boolean quietHoursEnabled, int quietStartHour, int quietEndHour, String notifyFrequency,
            BuyDefaults defaultBuyRules, SellDefaults defaultSellRules,
            String onboardingState, long revision, Instant updatedAt
    ) {}

    public InvestmentPreferenceView view(UUID owner) {
        AccountState account = readAccount(owner);
        Row row = db.query(SELECT, (rs, n) -> mapRow(rs), owner.toString()).stream().findFirst().orElse(null);
        return row == null ? defaultView(account.emailVerified()) : toView(row, account.emailVerified());
    }

    public InvestmentPreferenceView save(UUID owner, InvestmentPreferenceInput input) {
        validate(input);
        return tx.execute(status -> {
            AccountState account = lockAccount(owner);
            if (input.notifyEmail() && !account.emailVerified()) {
                throw new BusinessException(
                        "EMAIL_NOT_VERIFIED",
                        "邮箱尚未验证，请先前往个人中心「账号安全」完成验证后再开启邮件提醒",
                        HttpStatus.UNPROCESSABLE_ENTITY);
            }
            Row current = loadForUpdate(owner);
            checkRevision(current, input.revision());
            long nextRevision = (current == null ? 0L : current.revision()) + 1L;
            return write(owner, input.styleTemplate(), InvestmentStrategyTemplates.TEMPLATE_VERSION,
                    input.horizon(), input.customHoldDays(), input.reviewCycleDays(),
                    input.entryBias(), input.leftBudgetPct(), input.rightBudgetPct(), input.maxSingleStockPct(),
                    input.indicators(), input.notifyInApp(), input.notifyEmail(), input.dailyDigest(),
                    input.quietHoursEnabled(), input.quietStartHour(), input.quietEndHour(), input.notifyFrequency(),
                    input.defaultBuyRules(), input.defaultSellRules(),
                    "SAVED", nextRevision, account.emailVerified());
        });
    }

    public InvestmentPreferenceView reset(UUID owner, String styleTemplate, long revision) {
        String resolvedTemplate = styleTemplate == null || styleTemplate.isBlank()
                ? InvestmentStrategyTemplates.DEFAULT_TEMPLATE
                : styleTemplate;
        if (!InvestmentStrategyTemplates.STYLE_SET.contains(resolvedTemplate)) {
            throw invalid("投资风格模板无效");
        }
        if (revision < 0) {
            throw invalid("偏好版本无效");
        }
        PreferenceDefaults d = InvestmentStrategyTemplates.defaultsFor(resolvedTemplate);
        return tx.execute(status -> {
            AccountState account = lockAccount(owner);
            Row current = loadForUpdate(owner);
            checkRevision(current, revision);
            long nextRevision = (current == null ? 0L : current.revision()) + 1L;
            return write(owner, resolvedTemplate, d.templateVersion(),
                    d.horizon(), d.customHoldDays(), d.reviewCycleDays(),
                    d.entryBias(), d.leftBudgetPct(), d.rightBudgetPct(), d.maxSingleStockPct(),
                    d.indicators(), d.notifyInApp(), d.notifyEmail(), d.dailyDigest(),
                    d.quietHoursEnabled(), d.quietStartHour(), d.quietEndHour(), d.notifyFrequency(),
                    d.defaultBuyRules(), d.defaultSellRules(),
                    "SAVED", nextRevision, account.emailVerified());
        });
    }

    public InvestmentPreferenceView skip(UUID owner) {
        return tx.execute(status -> {
            AccountState account = lockAccount(owner);
            Row current = loadForUpdate(owner);
            if (current != null && !"PENDING".equals(current.onboardingState())) {
                return toView(current, account.emailVerified());
            }
            if (current != null) {
                long nextRevision = current.revision() + 1L;
                return write(owner, current.styleTemplate(), current.templateVersion(),
                        current.horizon(), current.customHoldDays(), current.reviewCycleDays(),
                        current.entryBias(), current.leftBudgetPct(), current.rightBudgetPct(), current.maxSingleStockPct(),
                        current.indicators(), current.notifyInApp(), current.notifyEmail(), current.dailyDigest(),
                        current.quietHoursEnabled(), current.quietStartHour(), current.quietEndHour(), current.notifyFrequency(),
                        current.defaultBuyRules(), current.defaultSellRules(),
                        "SKIPPED", nextRevision, account.emailVerified());
            }
            PreferenceDefaults d = InvestmentStrategyTemplates.defaultsFor(InvestmentStrategyTemplates.DEFAULT_TEMPLATE);
            return write(owner, d.styleTemplate(), d.templateVersion(),
                    d.horizon(), d.customHoldDays(), d.reviewCycleDays(),
                    d.entryBias(), d.leftBudgetPct(), d.rightBudgetPct(), d.maxSingleStockPct(),
                    d.indicators(), d.notifyInApp(), d.notifyEmail(), d.dailyDigest(),
                    d.quietHoursEnabled(), d.quietStartHour(), d.quietEndHour(), d.notifyFrequency(),
                    d.defaultBuyRules(), d.defaultSellRules(),
                    "SKIPPED", 1L, account.emailVerified());
        });
    }

    static void validate(InvestmentPreferenceInput input) {
        if (input == null) throw invalid("偏好参数不能为空");
        if (input.revision() < 0) throw invalid("偏好版本无效");
        if (input.styleTemplate() == null || !InvestmentStrategyTemplates.STYLE_SET.contains(input.styleTemplate())) {
            throw invalid("投资风格模板无效");
        }
        if (input.horizon() == null || !InvestmentStrategyTemplates.HORIZONS.contains(input.horizon())) {
            throw invalid("投资周期无效");
        }
        if (input.customHoldDays() < 1 || input.customHoldDays() > 750) {
            throw invalid("预期持有交易日数需在 1 至 750 之间");
        }
        if (input.reviewCycleDays() < 1 || input.reviewCycleDays() > 365) {
            throw invalid("复核周期交易日数需在 1 至 365 之间");
        }
        if (input.entryBias() == null || !InvestmentStrategyTemplates.ENTRY_BIASES.contains(input.entryBias())) {
            throw invalid("建仓偏好无效");
        }
        if (input.maxSingleStockPct() < 1 || input.maxSingleStockPct() > 100) {
            throw invalid("单只股票仓位上限需在 1% 至 100% 之间");
        }
        if (input.leftBudgetPct() < 0 || input.leftBudgetPct() > 100
                || input.rightBudgetPct() < 0 || input.rightBudgetPct() > 100) {
            throw invalid("左右侧预算占比需在 0% 至 100% 之间");
        }
        if ("LEFT".equals(input.entryBias()) && (input.leftBudgetPct() != 100 || input.rightBudgetPct() != 0)) {
            throw invalid("左侧交易模式下预算分配须为左侧 100%、右侧 0%");
        }
        if ("RIGHT".equals(input.entryBias()) && (input.leftBudgetPct() != 0 || input.rightBudgetPct() != 100)) {
            throw invalid("右侧交易模式下预算分配须为左侧 0%、右侧 100%");
        }
        if ("HYBRID".equals(input.entryBias())) {
            int sum = input.leftBudgetPct() + input.rightBudgetPct();
            if (sum <= 0 || sum > 100) {
                throw invalid("混合模式下左侧与右侧预算占比之和须大于 0% 且不超过 100%");
            }
        }
        if (input.indicators() == null || input.indicators().isEmpty()) {
            throw invalid("至少需要选择一项关注指标");
        }
        var seen = new HashSet<String>();
        for (String code : input.indicators()) {
            if (code == null || !InvestmentStrategyTemplates.INDICATOR_SET.contains(code) || !seen.add(code)) {
                throw invalid("关注指标包含不支持或重复的项");
            }
        }
        if (input.quietStartHour() < 0 || input.quietStartHour() > 23
                || input.quietEndHour() < 0 || input.quietEndHour() > 23) {
            throw invalid("免打扰小时数需在 0 至 23 之间");
        }
        if (input.notifyFrequency() == null || !InvestmentStrategyTemplates.NOTIFY_FREQUENCIES.contains(input.notifyFrequency())) {
            throw invalid("提醒频率无效");
        }
        BuyDefaults buy = input.defaultBuyRules();
        if (buy == null || buy.tranchePcts() == null || buy.tranchePcts().isEmpty() || buy.tranchePcts().size() > 6) {
            throw invalid("默认分批建仓比例需为 1 至 6 批");
        }
        int trancheSum = 0;
        for (Integer pct : buy.tranchePcts()) {
            if (pct == null || pct < 1 || pct > 100) throw invalid("每批建仓比例需在 1% 至 100% 之间");
            trancheSum += pct;
        }
        if (trancheSum != 100) throw invalid("默认分批建仓各批比例合计须等于 100%");
        if (buy.minIntervalDays() < 0 || buy.minIntervalDays() > 60) {
            throw invalid("两次建仓最小间隔需在 0 至 60 个交易日之间");
        }
        SellDefaults sell = input.defaultSellRules();
        if (sell == null) throw invalid("默认卖出规则不能为空");
        if (sell.takeProfitPct() < 1 || sell.takeProfitPct() > 500) {
            throw invalid("默认固定止盈比例需在 1% 至 500% 之间");
        }
        if (sell.trailingDrawdownPct() < 1 || sell.trailingDrawdownPct() > 80) {
            throw invalid("默认移动回撤比例需在 1% 至 80% 之间");
        }
        if (sell.stopLossPct() < 1 || sell.stopLossPct() > 80) {
            throw invalid("默认固定止损比例需在 1% 至 80% 之间");
        }
        if (sell.maxHoldDays() < 1 || sell.maxHoldDays() > 750) {
            throw invalid("默认持有复核期限需在 1 至 750 个交易日之间");
        }
    }

    private AccountState readAccount(UUID owner) {
        return db.query(
                "SELECT user_id, email_verified_at IS NOT NULL FROM user_account WHERE user_id = ?",
                (rs, n) -> new AccountState(rs.getString(1), rs.getBoolean(2)),
                owner.toString()).stream().findFirst()
                .orElseThrow(() -> new BusinessException("AUTH_REQUIRED", "请先登录", HttpStatus.UNAUTHORIZED));
    }

    private AccountState lockAccount(UUID owner) {
        return db.query(
                "SELECT user_id, email_verified_at IS NOT NULL FROM user_account WHERE user_id = ? FOR UPDATE",
                (rs, n) -> new AccountState(rs.getString(1), rs.getBoolean(2)),
                owner.toString()).stream().findFirst()
                .orElseThrow(() -> new BusinessException("AUTH_REQUIRED", "请先登录", HttpStatus.UNAUTHORIZED));
    }

    private Row loadForUpdate(UUID owner) {
        return db.query(SELECT + " FOR UPDATE", (rs, n) -> mapRow(rs), owner.toString())
                .stream().findFirst().orElse(null);
    }

    private void checkRevision(Row current, long expected) {
        long actual = current == null ? 0L : current.revision();
        if (expected != actual) {
            throw new BusinessException(
                    "REVISION_CONFLICT",
                    "投资偏好已在其他窗口更新，请先加载最新设置后再保存（当前草稿已保留）",
                    HttpStatus.CONFLICT);
        }
    }

    private InvestmentPreferenceView write(
            UUID owner, String styleTemplate, String templateVersion,
            String horizon, int customHoldDays, int reviewCycleDays,
            String entryBias, int leftBudgetPct, int rightBudgetPct, int maxSingleStockPct,
            List<String> indicators, boolean notifyInApp, boolean notifyEmail, boolean dailyDigest,
            boolean quietHoursEnabled, int quietStartHour, int quietEndHour, String notifyFrequency,
            BuyDefaults buyRules, SellDefaults sellRules,
            String onboardingState, long revision, boolean emailVerified) {
        Instant instant = clock.instant();
        LocalDateTime now = LocalDateTime.ofInstant(instant, ZoneOffset.UTC);
        String indicatorsJson = encode(indicators);
        String buyJson = encode(buyRules);
        String sellJson = encode(sellRules);
        int updated = db.update("""
                UPDATE user_investment_preference
                SET style_template=?, template_version=?, horizon=?, custom_hold_days=?, review_cycle_days=?,
                    entry_bias=?, left_budget_pct=?, right_budget_pct=?, max_single_stock_pct=?,
                    indicators_json=?, notify_in_app=?, notify_email=?, daily_digest=?,
                    quiet_hours_enabled=?, quiet_start_hour=?, quiet_end_hour=?, notify_frequency=?,
                    default_buy_rules_json=?, default_sell_rules_json=?, onboarding_state=?,
                    revision=?, updated_at=?
                WHERE user_id=?
                """,
                styleTemplate, templateVersion, horizon, customHoldDays, reviewCycleDays,
                entryBias, leftBudgetPct, rightBudgetPct, maxSingleStockPct,
                indicatorsJson, notifyInApp, notifyEmail, dailyDigest,
                quietHoursEnabled, quietStartHour, quietEndHour, notifyFrequency,
                buyJson, sellJson, onboardingState, revision, now, owner.toString());
        if (updated == 0) {
            db.update("""
                    INSERT INTO user_investment_preference(
                        user_id, style_template, template_version, horizon, custom_hold_days, review_cycle_days,
                        entry_bias, left_budget_pct, right_budget_pct, max_single_stock_pct,
                        indicators_json, notify_in_app, notify_email, daily_digest,
                        quiet_hours_enabled, quiet_start_hour, quiet_end_hour, notify_frequency,
                        default_buy_rules_json, default_sell_rules_json, onboarding_state,
                        revision, updated_at
                    ) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)
                    """,
                    owner.toString(), styleTemplate, templateVersion, horizon, customHoldDays, reviewCycleDays,
                    entryBias, leftBudgetPct, rightBudgetPct, maxSingleStockPct,
                    indicatorsJson, notifyInApp, notifyEmail, dailyDigest,
                    quietHoursEnabled, quietStartHour, quietEndHour, notifyFrequency,
                    buyJson, sellJson, onboardingState, revision, now);
        }
        return toView(new Row(
                styleTemplate, templateVersion, horizon, customHoldDays, reviewCycleDays,
                entryBias, leftBudgetPct, rightBudgetPct, maxSingleStockPct,
                List.copyOf(indicators), notifyInApp, notifyEmail, dailyDigest,
                quietHoursEnabled, quietStartHour, quietEndHour, notifyFrequency,
                buyRules, sellRules, onboardingState, revision, instant
        ), emailVerified);
    }

    private Row mapRow(java.sql.ResultSet rs) throws java.sql.SQLException {
        Timestamp updated = rs.getTimestamp(22);
        return new Row(
                rs.getString(1), rs.getString(2), rs.getString(3),
                rs.getInt(4), rs.getInt(5), rs.getString(6),
                rs.getInt(7), rs.getInt(8), rs.getInt(9),
                decode(rs.getString(10), new TypeReference<List<String>>() {}),
                rs.getBoolean(11), rs.getBoolean(12), rs.getBoolean(13),
                rs.getBoolean(14), rs.getInt(15), rs.getInt(16), rs.getString(17),
                decode(rs.getString(18), new TypeReference<BuyDefaults>() {}),
                decode(rs.getString(19), new TypeReference<SellDefaults>() {}),
                rs.getString(20), rs.getLong(21),
                updated == null ? null : updated.toInstant()
        );
    }

    private static InvestmentPreferenceView defaultView(boolean emailVerified) {
        PreferenceDefaults d = InvestmentStrategyTemplates.defaultsFor(InvestmentStrategyTemplates.DEFAULT_TEMPLATE);
        return new InvestmentPreferenceView(
                d.styleTemplate(), d.templateVersion(), d.horizon(), d.customHoldDays(), d.reviewCycleDays(),
                d.entryBias(), d.leftBudgetPct(), d.rightBudgetPct(), d.maxSingleStockPct(),
                d.indicators(), d.notifyInApp(), d.notifyEmail(), d.dailyDigest(),
                d.quietHoursEnabled(), d.quietStartHour(), d.quietEndHour(), d.notifyFrequency(),
                d.defaultBuyRules(), d.defaultSellRules(),
                "PENDING", emailVerified, false, 0L, null,
                InvestmentStrategyTemplates.DISCLAIMER,
                InvestmentStrategyTemplates.TEMPLATES,
                InvestmentStrategyTemplates.INDICATORS
        );
    }

    private static InvestmentPreferenceView toView(Row row, boolean emailVerified) {
        PreferenceDefaults d = InvestmentStrategyTemplates.defaultsFor(InvestmentStrategyTemplates.DEFAULT_TEMPLATE);
        boolean customized = !Objects.equals(row.styleTemplate(), d.styleTemplate())
                || !Objects.equals(row.horizon(), d.horizon())
                || row.customHoldDays() != d.customHoldDays()
                || row.reviewCycleDays() != d.reviewCycleDays()
                || !Objects.equals(row.entryBias(), d.entryBias())
                || row.leftBudgetPct() != d.leftBudgetPct()
                || row.rightBudgetPct() != d.rightBudgetPct()
                || row.maxSingleStockPct() != d.maxSingleStockPct()
                || !Objects.equals(row.indicators(), d.indicators())
                || row.notifyInApp() != d.notifyInApp()
                || row.notifyEmail() != d.notifyEmail()
                || row.dailyDigest() != d.dailyDigest()
                || row.quietHoursEnabled() != d.quietHoursEnabled()
                || row.quietStartHour() != d.quietStartHour()
                || row.quietEndHour() != d.quietEndHour()
                || !Objects.equals(row.notifyFrequency(), d.notifyFrequency())
                || !Objects.equals(row.defaultBuyRules(), d.defaultBuyRules())
                || !Objects.equals(row.defaultSellRules(), d.defaultSellRules());
        return new InvestmentPreferenceView(
                row.styleTemplate(), row.templateVersion(), row.horizon(), row.customHoldDays(), row.reviewCycleDays(),
                row.entryBias(), row.leftBudgetPct(), row.rightBudgetPct(), row.maxSingleStockPct(),
                row.indicators(), row.notifyInApp(), row.notifyEmail(), row.dailyDigest(),
                row.quietHoursEnabled(), row.quietStartHour(), row.quietEndHour(), row.notifyFrequency(),
                row.defaultBuyRules(), row.defaultSellRules(),
                row.onboardingState(), emailVerified, customized, row.revision(), row.updatedAt(),
                InvestmentStrategyTemplates.DISCLAIMER,
                InvestmentStrategyTemplates.TEMPLATES,
                InvestmentStrategyTemplates.INDICATORS
        );
    }

    private String encode(Object value) {
        try {
            return json.writeValueAsString(value);
        } catch (JsonProcessingException error) {
            throw new IllegalStateException("Failed to serialize investment preference", error);
        }
    }

    private <T> T decode(String raw, TypeReference<T> type) {
        try {
            return json.readValue(raw, type);
        } catch (JsonProcessingException error) {
            throw new IllegalStateException("Failed to parse investment preference", error);
        }
    }

    private static BusinessException invalid(String message) {
        return new BusinessException("INVESTMENT_PREFERENCE_INVALID", message, HttpStatus.UNPROCESSABLE_ENTITY);
    }
}
