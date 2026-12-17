package com.aistock.user.announcement;

import com.aistock.common.BusinessException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.text.Normalizer;
import java.util.HexFormat;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.http.HttpStatus;

/**
 * H 批 37 站内公告状态机、字段校验、请求内容摘要与追踪编号规则（纯逻辑，便于脱离数据库测试）。
 *
 * 状态：DRAFT（草稿）/ PUBLISHED（已发布）/ OFFLINE（已下线）。
 * 创建为 DRAFT；编辑任意状态且不改变状态；PUBLISH 仅 DRAFT/OFFLINE→PUBLISHED（首次或重新发布设置 published_at）；
 * OFFLINE 仅 PUBLISHED→OFFLINE；其余组合及未知动作一律 422 ANNOUNCEMENT_STATUS_INVALID。
 */
public final class AnnouncementPolicy {
    public static final String DRAFT = "DRAFT";
    public static final String PUBLISHED = "PUBLISHED";
    public static final String OFFLINE = "OFFLINE";
    public static final Set<String> STATUSES = Set.of(DRAFT, PUBLISHED, OFFLINE);

    public static final String CATEGORY_NOTICE = "NOTICE";
    public static final String CATEGORY_MAINTENANCE = "MAINTENANCE";
    public static final String CATEGORY_UPDATE = "UPDATE";
    public static final String CATEGORY_OTHER = "OTHER";
    public static final Set<String> CATEGORIES = Set.of(CATEGORY_NOTICE, CATEGORY_MAINTENANCE, CATEGORY_UPDATE, CATEGORY_OTHER);

    public static final String ACTION_CREATE = "CREATE";
    public static final String ACTION_UPDATE = "UPDATE";
    public static final String ACTION_PUBLISH = "PUBLISH";
    public static final String ACTION_OFFLINE = "OFFLINE";
    public static final Set<String> ACTIONS = Set.of(ACTION_CREATE, ACTION_UPDATE, ACTION_PUBLISH, ACTION_OFFLINE);
    /** 仅通过 POST /actions 接受的状态转换动作；编辑走 PUT，创建走 POST 集合。 */
    public static final Set<String> TRANSITION_ACTIONS = Set.of(ACTION_PUBLISH, ACTION_OFFLINE);

    public static final int MAX_TITLE = 120;
    public static final int MAX_BODY = 4000;
    public static final int MIN_TRACE = 8;
    public static final int MAX_TRACE = 64;

    /** 与 TraceIds 保持同一安全字符集：仅字母、数字、下划线与连字符。 */
    private static final Pattern SAFE_TRACE = Pattern.compile("[A-Za-z0-9_-]{8,64}");

    private AnnouncementPolicy() { }

    /** 管理员列表筛选状态；null 表示不过滤，其余非法值 400。 */
    public static String filterStatus(String status) {
        if (status == null) return null;
        if (!STATUSES.contains(status)) throw new BusinessException("VALIDATION_FAILED", "状态筛选条件不正确", HttpStatus.BAD_REQUEST);
        return status;
    }

    /** 校验状态动作；未知动作、CREATE/UPDATE 等非状态转换动作都按非法状态转换处理。 */
    public static String requireTransitionAction(String action) {
        if (action != null && TRANSITION_ACTIONS.contains(action)) return action;
        throw invalidStatus();
    }

    /** 返回执行状态动作后的目标状态；非法组合抛 422 ANNOUNCEMENT_STATUS_INVALID。 */
    public static String targetStatus(String action, String fromStatus) {
        requireTransitionAction(action);
        if (fromStatus == null || !STATUSES.contains(fromStatus)) throw invalidStatus();
        if (ACTION_PUBLISH.equals(action)) {
            if (DRAFT.equals(fromStatus) || OFFLINE.equals(fromStatus)) return PUBLISHED;
            throw invalidStatus();
        }
        if (ACTION_OFFLINE.equals(action)) {
            if (PUBLISHED.equals(fromStatus)) return OFFLINE;
            throw invalidStatus();
        }
        throw invalidStatus();
    }

    /** 标题：1–120 个码点，禁止任何控制字符（含换行）。 */
    public static String title(String raw) {
        String value = clean(raw, MAX_TITLE, false);
        if (value == null) throw inputInvalid("公告标题须为 1 至 120 个字符且不能包含控制字符");
        return value;
    }

    /** 正文：1–4000 个码点；允许换行（\\n），其余控制字符拒绝。 */
    public static String body(String raw) {
        String value = clean(raw, MAX_BODY, true);
        if (value == null) throw inputInvalid("公告正文须为 1 至 4000 个字符，可含换行但不能包含其他控制字符");
        return value;
    }

    /** 分类固定为 NOTICE/MAINTENANCE/UPDATE/OTHER，不接受自造分类。 */
    public static String category(String raw) {
        if (raw == null || !CATEGORIES.contains(raw)) throw inputInvalid("公告分类不正确");
        return raw;
    }

    /** 置顶标记必须是布尔值；缺失或非布尔由调用方传入 null，这里映射 422。 */
    public static boolean pinned(Boolean raw) {
        if (raw == null) throw inputInvalid("公告置顶标记不正确");
        return raw;
    }

    /** 追踪编号：合法的 X-Trace-Id 原样记录，否则回退为 requestId。 */
    public static String trace(String header, UUID requestId) {
        if (header != null && SAFE_TRACE.matcher(header).matches()) return header;
        return requestId.toString();
    }

    /**
     * 创建请求内容摘要：动作 + 规范化后的标题/正文/分类/置顶。
     * 摘要只用于识别“同号不同内容”，不保存、不返回请求原文。
     */
    public static String createDigest(String title, String body, String category, boolean pinned) {
        return digest("CREATE|" + framed(title) + "|" + framed(body) + "|" + framed(category) + "|" + (pinned ? "1" : "0"));
    }

    /** 编辑请求内容摘要：公告编号 + 规范化字段 + expectedRevision。 */
    public static String updateDigest(UUID announcementId, String title, String body, String category,
                                      boolean pinned, long expectedRevision) {
        return digest("UPDATE|" + announcementId + "|" + framed(title) + "|" + framed(body) + "|" + framed(category)
                + "|" + (pinned ? "1" : "0") + "|" + expectedRevision);
    }

    /** 状态动作请求内容摘要：公告编号 + 动作 + expectedRevision。 */
    public static String actionDigest(UUID announcementId, String action, long expectedRevision) {
        return digest("ACTION|" + announcementId + "|" + action + "|" + expectedRevision);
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

    /** 带长度前缀的字段编码，避免正文中的分隔符造成摘要歧义。 */
    private static String framed(String value) {
        return value.length() + ":" + value;
    }

    private static String digest(String canonical) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(canonical.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("SHA-256 unavailable", impossible);
        }
    }

    public static BusinessException invalidStatus() {
        return new BusinessException("ANNOUNCEMENT_STATUS_INVALID", "当前公告状态不支持该操作", HttpStatus.UNPROCESSABLE_ENTITY);
    }

    public static BusinessException inputInvalid(String message) {
        return new BusinessException("ANNOUNCEMENT_INPUT_INVALID", message, HttpStatus.UNPROCESSABLE_ENTITY);
    }
}
