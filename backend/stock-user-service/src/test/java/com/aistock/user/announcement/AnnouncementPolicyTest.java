package com.aistock.user.announcement;

import static com.aistock.user.announcement.AnnouncementPolicy.*;
import static org.junit.jupiter.api.Assertions.*;

import com.aistock.common.BusinessException;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** H 批 37：公告状态机、字段校验、请求摘要与追踪回退规则（无数据库，纯逻辑）。 */
class AnnouncementPolicyTest {
    private static BusinessException error(Runnable action, String code, int status) {
        BusinessException error = assertThrows(BusinessException.class, action::run);
        assertEquals(code, error.code());
        assertEquals(status, error.status().value());
        return error;
    }

    @Test void stateMachineOnlyAllowsDraftOrOfflineToPublishAndPublishedToOffline() {
        assertEquals(PUBLISHED, targetStatus(ACTION_PUBLISH, DRAFT));
        assertEquals(PUBLISHED, targetStatus(ACTION_PUBLISH, OFFLINE));
        error(() -> targetStatus(ACTION_PUBLISH, PUBLISHED), "ANNOUNCEMENT_STATUS_INVALID", 422);
        assertEquals(OFFLINE, targetStatus(ACTION_OFFLINE, PUBLISHED));
        error(() -> targetStatus(ACTION_OFFLINE, DRAFT), "ANNOUNCEMENT_STATUS_INVALID", 422);
        error(() -> targetStatus(ACTION_OFFLINE, OFFLINE), "ANNOUNCEMENT_STATUS_INVALID", 422);
        // 未知动作、非状态转换动作与未知起点状态都按非法转换 422。
        for (String bad : new String[]{"CREATE", "UPDATE", "DELETE", "publish", " offline", ""}) {
            error(() -> targetStatus(bad, DRAFT), "ANNOUNCEMENT_STATUS_INVALID", 422);
            error(() -> requireTransitionAction(bad), "ANNOUNCEMENT_STATUS_INVALID", 422);
        }
        error(() -> targetStatus(null, DRAFT), "ANNOUNCEMENT_STATUS_INVALID", 422);
        error(() -> targetStatus(ACTION_PUBLISH, "ARCHIVED"), "ANNOUNCEMENT_STATUS_INVALID", 422);
        error(() -> targetStatus(ACTION_OFFLINE, null), "ANNOUNCEMENT_STATUS_INVALID", 422);
    }

    @Test void titleIsTrimmedCountedByCodePointsAndRejectsControls() {
        assertEquals("系统维护通知", title("  系统维护通知  "));
        String title120 = "公".repeat(120);
        assertEquals(title120, title(title120));
        error(() -> title("公".repeat(121)), "ANNOUNCEMENT_INPUT_INVALID", 422);
        String emoji120 = "📢".repeat(120);
        assertEquals(emoji120, title(emoji120));
        error(() -> title("📢".repeat(121)), "ANNOUNCEMENT_INPUT_INVALID", 422);
        for (String bad : new String[]{"公告\n第二行", "公告\t", "公告\u0000", "公告\u001b", "公告\u007f", "公告\u0085", "公告\r"}) {
            error(() -> title(bad), "ANNOUNCEMENT_INPUT_INVALID", 422);
        }
        for (String blank : new String[]{null, "", "   ", "\n\n"}) {
            error(() -> title(blank), "ANNOUNCEMENT_INPUT_INVALID", 422);
        }
        error(() -> title("坏\uD800字符"), "ANNOUNCEMENT_INPUT_INVALID", 422);
        error(() -> title("坏\uDC00字符"), "ANNOUNCEMENT_INPUT_INVALID", 422);
        assertEquals("é", title("e\u0301"));
        assertEquals(1, title("e\u0301").codePointCount(0, title("e\u0301").length()));
    }

    @Test void bodyAllowsNewlineButRejectsOtherControlsAndOverlongText() {
        assertEquals("第一行\n第二行", body("  第一行\n第二行  "));
        String body4000 = "文".repeat(4000);
        assertEquals(body4000, body(body4000));
        error(() -> body("文".repeat(4001)), "ANNOUNCEMENT_INPUT_INVALID", 422);
        String emoji4000 = "📢".repeat(4000);
        assertEquals(emoji4000, body(emoji4000));
        error(() -> body("📢".repeat(4001)), "ANNOUNCEMENT_INPUT_INVALID", 422);
        for (String bad : new String[]{"含\r回车", "含\t制表", "含\u0000", "含\u001b", "含\u007f", "含\u0085"}) {
            error(() -> body(bad), "ANNOUNCEMENT_INPUT_INVALID", 422);
        }
        for (String blank : new String[]{null, "", "   ", "\n\n"}) {
            error(() -> body(blank), "ANNOUNCEMENT_INPUT_INVALID", 422);
        }
        error(() -> body("坏\uD83D"), "ANNOUNCEMENT_INPUT_INVALID", 422);
        assertEquals("é", body("e\u0301"));
    }

    @Test void categoryAndPinnedAreStrict() {
        for (String category : new String[]{"NOTICE", "MAINTENANCE", "UPDATE", "OTHER"}) {
            assertEquals(category, category(category));
        }
        for (String bad : new String[]{null, "", "notice", "NOTICE ", " COMPLAINT", "NEWS"}) {
            error(() -> category(bad), "ANNOUNCEMENT_INPUT_INVALID", 422);
        }
        assertTrue(pinned(Boolean.TRUE));
        assertFalse(pinned(Boolean.FALSE));
        error(() -> pinned(null), "ANNOUNCEMENT_INPUT_INVALID", 422);
    }

    @Test void traceUsesSafeHeaderOrFallsBackToRequestId() {
        UUID requestId = UUID.fromString("11111111-1111-1111-1111-111111111111");
        assertEquals("trace-0001", trace("trace-0001", requestId));
        assertEquals("Trace_abc-123", trace("Trace_abc-123", requestId));
        assertEquals(requestId.toString(), trace(null, requestId));
        for (String bad : new String[]{"short", "x".repeat(65), "trace 0001", "追踪-0001", "trace/0001", "trace.0001"}) {
            assertEquals(requestId.toString(), trace(bad, requestId), "trace fallback for " + bad);
        }
        assertEquals(requestId.toString(), trace("", requestId));
    }

    @Test void filterStatusAcceptsOnlyKnownStatuses() {
        assertNull(filterStatus(null));
        for (String status : new String[]{DRAFT, PUBLISHED, OFFLINE}) {
            assertEquals(status, filterStatus(status));
        }
        for (String bad : new String[]{"", "ARCHIVED", "draft", "DRAFT ", "PUBLISHED,OFFLINE"}) {
            error(() -> filterStatus(bad), "VALIDATION_FAILED", 400);
        }
    }

    @Test void requestDigestsAreStableHexAndSensitiveToEveryField() {
        UUID id = UUID.fromString("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa");
        String create = createDigest("标题", "第一行\n第二行", "NOTICE", true);
        assertEquals(64, create.length());
        assertTrue(create.matches("[0-9a-f]{64}"));
        assertEquals(create, createDigest("标题", "第一行\n第二行", "NOTICE", true));
        assertNotEquals(create, createDigest("另一个标题", "第一行\n第二行", "NOTICE", true));
        assertNotEquals(create, createDigest("标题", "另一段正文", "NOTICE", true));
        assertNotEquals(create, createDigest("标题", "第一行\n第二行", "UPDATE", true));
        assertNotEquals(create, createDigest("标题", "第一行\n第二行", "NOTICE", false));
        // 摘要不保存请求原文，且字段边界不会因拼接产生歧义（"a"+"bc" 与 "ab"+"c" 不同）。
        assertFalse(create.contains("标题"));
        assertFalse(create.contains("第一行"));
        assertNotEquals(createDigest("a", "bc", "NOTICE", false), createDigest("ab", "c", "NOTICE", false));

        String update = updateDigest(id, "标题", "正文", "NOTICE", true, 1L);
        assertEquals(64, update.length());
        assertEquals(update, updateDigest(id, "标题", "正文", "NOTICE", true, 1L));
        assertNotEquals(update, updateDigest(UUID.randomUUID(), "标题", "正文", "NOTICE", true, 1L));
        assertNotEquals(update, updateDigest(id, "标题", "正文", "NOTICE", true, 2L));
        assertNotEquals(update, updateDigest(id, "标题", "正文", "UPDATE", true, 1L));
        assertNotEquals(update, createDigest("标题", "正文", "NOTICE", true));

        String publish = actionDigest(id, ACTION_PUBLISH, 1L);
        assertEquals(64, publish.length());
        assertEquals(publish, actionDigest(id, ACTION_PUBLISH, 1L));
        assertNotEquals(publish, actionDigest(id, ACTION_OFFLINE, 1L));
        assertNotEquals(publish, actionDigest(id, ACTION_PUBLISH, 2L));
        assertNotEquals(publish, actionDigest(UUID.randomUUID(), ACTION_PUBLISH, 1L));
    }
}
