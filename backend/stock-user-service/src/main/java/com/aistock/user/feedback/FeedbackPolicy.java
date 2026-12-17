package com.aistock.user.feedback;

import com.aistock.common.BusinessException;
import java.text.Normalizer;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.http.HttpStatus;

/**
 * G 批 36 反馈工单状态机、字段校验与追踪编号规则（纯逻辑，便于脱离数据库测试）。
 *
 * 状态：OPEN / ACCEPTED / REPLIED / CLOSED。
 * 用户动作：REPLY（非 CLOSED→OPEN）、CLOSE（未关闭→CLOSED）、REOPEN（CLOSED→OPEN）。
 * 管理员动作：ACCEPT（OPEN→ACCEPTED）、REPLY（非 CLOSED→REPLIED）、CLOSE（未关闭→CLOSED）。
 * 其余组合一律 422 FEEDBACK_STATUS_INVALID。
 */
public final class FeedbackPolicy {
    public static final String OPEN = "OPEN";
    public static final String ACCEPTED = "ACCEPTED";
    public static final String REPLIED = "REPLIED";
    public static final String CLOSED = "CLOSED";
    public static final Set<String> STATUSES = Set.of(OPEN, ACCEPTED, REPLIED, CLOSED);

    public static final String CATEGORY_BUG = "BUG";
    public static final String CATEGORY_SUGGESTION = "SUGGESTION";
    public static final String CATEGORY_DATA = "DATA";
    public static final String CATEGORY_ACCOUNT = "ACCOUNT";
    public static final String CATEGORY_OTHER = "OTHER";
    public static final Set<String> CATEGORIES = Set.of(CATEGORY_BUG, CATEGORY_SUGGESTION, CATEGORY_DATA, CATEGORY_ACCOUNT, CATEGORY_OTHER);

    public static final String ROLE_USER = "USER";
    public static final String ROLE_ADMIN = "ADMIN";

    public static final String ACTION_CREATE = "CREATE";
    public static final String ACTION_REPLY = "REPLY";
    public static final String ACTION_CLOSE = "CLOSE";
    public static final String ACTION_REOPEN = "REOPEN";
    public static final String ACTION_ACCEPT = "ACCEPT";
    public static final Set<String> USER_ACTIONS = Set.of(ACTION_REPLY, ACTION_CLOSE, ACTION_REOPEN);
    public static final Set<String> ADMIN_ACTIONS = Set.of(ACTION_ACCEPT, ACTION_REPLY, ACTION_CLOSE);
    public static final Set<String> ACTIONS = Set.of(ACTION_CREATE, ACTION_REPLY, ACTION_CLOSE, ACTION_REOPEN, ACTION_ACCEPT);

    public static final int MAX_SUBJECT = 120;
    public static final int MAX_BODY = 2000;
    public static final int MIN_TRACE = 8;
    public static final int MAX_TRACE = 64;

    /** 与 TraceIds 保持同一安全字符集：仅字母、数字、下划线与连字符。 */
    private static final Pattern SAFE_TRACE = Pattern.compile("[A-Za-z0-9_-]{8,64}");

    private FeedbackPolicy() { }

    /** 管理员列表筛选状态；null 表示不过滤，其余非法值 400。 */
    public static String filterStatus(String status) {
        if (status == null) return null;
        if (!STATUSES.contains(status)) throw new BusinessException("VALIDATION_FAILED", "状态筛选条件不正确", HttpStatus.BAD_REQUEST);
        return status;
    }

    /** 校验动作是否属于该角色；未知动作或越权动作都按非法状态转换处理。 */
    public static String requireAction(String actorRole, String action) {
        if (ROLE_USER.equals(actorRole) && action != null && USER_ACTIONS.contains(action)) return action;
        if (ROLE_ADMIN.equals(actorRole) && action != null && ADMIN_ACTIONS.contains(action)) return action;
        throw invalidStatus();
    }

    /** 返回执行动作后的目标状态；非法组合抛 422 FEEDBACK_STATUS_INVALID。 */
    public static String targetStatus(String actorRole, String action, String fromStatus) {
        requireAction(actorRole, action);
        if (fromStatus == null || !STATUSES.contains(fromStatus)) throw invalidStatus();
        if (ROLE_USER.equals(actorRole)) {
            if (ACTION_REPLY.equals(action)) {
                if (CLOSED.equals(fromStatus)) throw invalidStatus();
                return OPEN;
            }
            if (ACTION_CLOSE.equals(action)) {
                if (CLOSED.equals(fromStatus)) throw invalidStatus();
                return CLOSED;
            }
            if (ACTION_REOPEN.equals(action)) {
                if (!CLOSED.equals(fromStatus)) throw invalidStatus();
                return OPEN;
            }
            throw invalidStatus();
        }
        if (ACTION_ACCEPT.equals(action)) {
            if (!OPEN.equals(fromStatus)) throw invalidStatus();
            return ACCEPTED;
        }
        if (ACTION_REPLY.equals(action)) {
            if (CLOSED.equals(fromStatus)) throw invalidStatus();
            return REPLIED;
        }
        if (ACTION_CLOSE.equals(action)) {
            if (CLOSED.equals(fromStatus)) throw invalidStatus();
            return CLOSED;
        }
        throw invalidStatus();
    }

    /** 主题：1–120 个码点，禁止任何控制字符（含换行）。 */
    public static String subject(String raw) {
        String value = clean(raw, MAX_SUBJECT, false);
        if (value == null) throw inputInvalid("主题须为 1 至 120 个字符且不能包含控制字符");
        return value;
    }

    /** 正文：1–2000 个码点；允许换行（\\n），其余控制字符拒绝。 */
    public static String body(String raw) {
        String value = clean(raw, MAX_BODY, true);
        if (value == null) throw inputInvalid("正文须为 1 至 2000 个字符，可含换行但不能包含其他控制字符");
        return value;
    }

    /** 分类必须是固定枚举之一；不接受自造分类。 */
    public static String category(String raw) {
        if (raw == null || !CATEGORIES.contains(raw)) throw inputInvalid("反馈分类不正确");
        return raw;
    }

    /** REPLY 必须有正文；其他动作不接受正文（携带正文按格式错误 400 处理）。 */
    public static String actionBody(String action, String rawBody) {
        if (ACTION_REPLY.equals(action)) return body(rawBody);
        if (rawBody != null) throw new BusinessException("VALIDATION_FAILED", "该操作不接受正文", HttpStatus.BAD_REQUEST);
        return null;
    }

    /** 追踪编号：合法的 X-Trace-Id 原样记录，否则回退为 requestId。 */
    public static String trace(String header, UUID requestId) {
        if (header != null && SAFE_TRACE.matcher(header).matches()) return header;
        return requestId.toString();
    }

    /** 统一清洗：NFC、拒绝未配对代理项与控制字符、去首尾空白后按码点计长。 */
    private static String clean(String raw, int maxCodePoints, boolean allowNewline) {
        if (raw == null) return null;
        String normalized = Normalizer.normalize(raw, Normalizer.Form.NFC);
        for (int i = 0; i < normalized.length(); i++) {
            char c = normalized.charAt(i);
            if (Character.isHighSurrogate(c)) {
                if (i + 1 >= normalized.length() || !Character.isLowSurrogate(normalized.charAt(i + 1))) return null;
                i++;
            } else if (Character.isLowSurrogate(c)) {
                return null;
            } else if (Character.isISOControl(c) && !(allowNewline && c == '\n')) {
                return null;
            }
        }
        String stripped = normalized.strip();
        int count = stripped.codePointCount(0, stripped.length());
        if (count < 1 || count > maxCodePoints) return null;
        return stripped;
    }

    public static BusinessException invalidStatus() {
        return new BusinessException("FEEDBACK_STATUS_INVALID", "当前工单状态不支持该操作", HttpStatus.UNPROCESSABLE_ENTITY);
    }

    public static BusinessException inputInvalid(String message) {
        return new BusinessException("FEEDBACK_INPUT_INVALID", message, HttpStatus.UNPROCESSABLE_ENTITY);
    }
}
