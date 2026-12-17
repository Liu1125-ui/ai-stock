package com.aistock.user.feedback;

import static com.aistock.user.feedback.FeedbackPolicy.*;
import static org.junit.jupiter.api.Assertions.*;

import com.aistock.common.BusinessException;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** G 批 36：状态机、字段校验与追踪回退规则（无数据库，纯逻辑）。 */
class FeedbackPolicyTest {
    private static BusinessException error(Runnable action, String code, int status) {
        BusinessException error = assertThrows(BusinessException.class, action::run);
        assertEquals(code, error.code());
        assertEquals(status, error.status().value());
        return error;
    }

    @Test void userStateMachineCoversReplyCloseAndReopen() {
        for (String from : new String[]{OPEN, ACCEPTED, REPLIED}) {
            assertEquals(OPEN, targetStatus(ROLE_USER, ACTION_REPLY, from));
            assertEquals(CLOSED, targetStatus(ROLE_USER, ACTION_CLOSE, from));
            error(() -> targetStatus(ROLE_USER, ACTION_REOPEN, from), "FEEDBACK_STATUS_INVALID", 422);
        }
        assertEquals(OPEN, targetStatus(ROLE_USER, ACTION_REOPEN, CLOSED));
        error(() -> targetStatus(ROLE_USER, ACTION_REPLY, CLOSED), "FEEDBACK_STATUS_INVALID", 422);
        error(() -> targetStatus(ROLE_USER, ACTION_CLOSE, CLOSED), "FEEDBACK_STATUS_INVALID", 422);
        // 用户不可受理；未知动作、空动作与未知起点状态同样按非法转换 422。
        error(() -> targetStatus(ROLE_USER, ACTION_ACCEPT, OPEN), "FEEDBACK_STATUS_INVALID", 422);
        error(() -> targetStatus(ROLE_USER, "DELETE", OPEN), "FEEDBACK_STATUS_INVALID", 422);
        error(() -> targetStatus(ROLE_USER, null, OPEN), "FEEDBACK_STATUS_INVALID", 422);
        error(() -> targetStatus(ROLE_USER, ACTION_REPLY, "UNKNOWN"), "FEEDBACK_STATUS_INVALID", 422);
        error(() -> targetStatus(ROLE_USER, ACTION_REPLY, null), "FEEDBACK_STATUS_INVALID", 422);
        error(() -> targetStatus("GUEST", ACTION_REPLY, OPEN), "FEEDBACK_STATUS_INVALID", 422);
    }

    @Test void adminStateMachineCoversAcceptReplyAndClose() {
        assertEquals(ACCEPTED, targetStatus(ROLE_ADMIN, ACTION_ACCEPT, OPEN));
        for (String from : new String[]{OPEN, ACCEPTED, REPLIED}) {
            assertEquals(REPLIED, targetStatus(ROLE_ADMIN, ACTION_REPLY, from));
            assertEquals(CLOSED, targetStatus(ROLE_ADMIN, ACTION_CLOSE, from));
        }
        for (String from : new String[]{ACCEPTED, REPLIED, CLOSED}) {
            error(() -> targetStatus(ROLE_ADMIN, ACTION_ACCEPT, from), "FEEDBACK_STATUS_INVALID", 422);
        }
        error(() -> targetStatus(ROLE_ADMIN, ACTION_REPLY, CLOSED), "FEEDBACK_STATUS_INVALID", 422);
        error(() -> targetStatus(ROLE_ADMIN, ACTION_CLOSE, CLOSED), "FEEDBACK_STATUS_INVALID", 422);
        // 管理员不可重开或追加用户式回复之外的动作。
        error(() -> targetStatus(ROLE_ADMIN, ACTION_REOPEN, CLOSED), "FEEDBACK_STATUS_INVALID", 422);
        error(() -> targetStatus(ROLE_ADMIN, ACTION_CREATE, OPEN), "FEEDBACK_STATUS_INVALID", 422);
        error(() -> targetStatus(ROLE_ADMIN, "DELETE", OPEN), "FEEDBACK_STATUS_INVALID", 422);
    }

    @Test void subjectIsTrimmedCountedByCodePointsAndRejectsControls() {
        assertEquals("无法查看自选列表", subject("  无法查看自选列表  "));
        // 120 个汉字/码点可接受，121 个拒绝。
        String subject120 = "问".repeat(120);
        assertEquals(subject120, subject(subject120));
        error(() -> subject("问".repeat(121)), "FEEDBACK_INPUT_INVALID", 422);
        // 表情按码点计 1；120 个表情可接受。
        String emoji120 = "😀".repeat(120);
        assertEquals(emoji120, subject(emoji120));
        error(() -> subject("😀".repeat(121)), "FEEDBACK_INPUT_INVALID", 422);
        // 主题不允许任何控制字符（含换行、制表、NUL、ESC、DEL、C1）。
        for (String bad : new String[]{"主题\n第二行", "主题\t", "主题\u0000", "主题\u001b", "主题\u007f", "主题\u0085", "主题\r"}) {
            error(() -> subject(bad), "FEEDBACK_INPUT_INVALID", 422);
        }
        for (String blank : new String[]{null, "", "   ", "\n\n"}) {
            error(() -> subject(blank), "FEEDBACK_INPUT_INVALID", 422);
        }
        // 未配对代理项与 NFC 归一化。
        error(() -> subject("坏\uD800字符"), "FEEDBACK_INPUT_INVALID", 422);
        error(() -> subject("坏\uDC00字符"), "FEEDBACK_INPUT_INVALID", 422);
        assertEquals("é", subject("e\u0301"));
        assertEquals(1, subject("e\u0301").codePointCount(0, subject("e\u0301").length()));
        // 内部空白与中间换行由调用方自行控制；这里只验证首尾修剪与长度。
        assertEquals("带 空格", subject("  带 空格  "));
    }

    @Test void bodyAllowsNewlineButRejectsOtherControlsAndOverlongText() {
        assertEquals("第一行\n第二行", body("  第一行\n第二行  "));
        String body2000 = "文".repeat(2000);
        assertEquals(body2000, body(body2000));
        error(() -> body("文".repeat(2001)), "FEEDBACK_INPUT_INVALID", 422);
        String emoji2000 = "😀".repeat(2000);
        assertEquals(emoji2000, body(emoji2000));
        error(() -> body("😀".repeat(2001)), "FEEDBACK_INPUT_INVALID", 422);
        for (String bad : new String[]{"含\r回车", "含\t制表", "含\u0000", "含\u001b", "含\u007f", "含\u0085"}) {
            error(() -> body(bad), "FEEDBACK_INPUT_INVALID", 422);
        }
        for (String blank : new String[]{null, "", "   ", "\n\n"}) {
            error(() -> body(blank), "FEEDBACK_INPUT_INVALID", 422);
        }
        error(() -> body("坏\uD83D"), "FEEDBACK_INPUT_INVALID", 422);
        assertEquals("é", body("e\u0301"));
    }

    @Test void categoryAndActionBodyRulesAreStrict() {
        for (String category : new String[]{"BUG", "SUGGESTION", "DATA", "ACCOUNT", "OTHER"}) {
            assertEquals(category, category(category));
        }
        for (String bad : new String[]{null, "", "bug", "BUG ", " COMPLAINT", "FEATURE"}) {
            error(() -> category(bad), "FEEDBACK_INPUT_INVALID", 422);
        }
        // REPLY 必须带正文；其余动作不得携带正文。
        assertEquals("回复内容", actionBody(ACTION_REPLY, "回复内容"));
        error(() -> actionBody(ACTION_REPLY, null), "FEEDBACK_INPUT_INVALID", 422);
        error(() -> actionBody(ACTION_REPLY, "   "), "FEEDBACK_INPUT_INVALID", 422);
        assertNull(actionBody(ACTION_CLOSE, null));
        assertNull(actionBody(ACTION_REOPEN, null));
        assertNull(actionBody(ACTION_ACCEPT, null));
        for (String action : new String[]{ACTION_CLOSE, ACTION_REOPEN, ACTION_ACCEPT}) {
            error(() -> actionBody(action, "不应携带正文"), "VALIDATION_FAILED", 400);
        }
    }

    @Test void traceUsesSafeHeaderOrFallsBackToRequestId() {
        UUID requestId = UUID.fromString("11111111-1111-1111-1111-111111111111");
        assertEquals("trace-0001", trace("trace-0001", requestId));
        assertEquals("Trace_abc-123", trace("Trace_abc-123", requestId));
        assertEquals(requestId.toString(), trace(null, requestId));
        // 长度不足/超长、空格、中文、标点均视为缺省并回退 requestId。
        for (String bad : new String[]{"short", "x".repeat(65), "trace 0001", "追踪-0001", "trace/0001", "trace.0001"}) {
            assertEquals(requestId.toString(), trace(bad, requestId), "trace fallback for " + bad);
        }
        assertEquals(requestId.toString(), trace("", requestId));
    }

    @Test void filterStatusAcceptsOnlyKnownStatuses() {
        assertNull(filterStatus(null));
        for (String status : new String[]{OPEN, ACCEPTED, REPLIED, CLOSED}) {
            assertEquals(status, filterStatus(status));
        }
        for (String bad : new String[]{"", "PENDING", "open", "OPEN "}) {
            error(() -> filterStatus(bad), "VALIDATION_FAILED", 400);
        }
    }
}
