package com.aistock.user.watchlist;

import com.aistock.common.ApiResponse;
import com.aistock.common.BusinessException;
import com.aistock.user.session.Identity;
import com.aistock.user.support.AuthDatabaseFixture;
import feign.FeignException;
import feign.Request;
import feign.Response;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@Tag("mysql")
class WatchlistNotesMysqlTest {
    private static final UUID PREDICTION = UUID.fromString("33333333-3333-3333-3333-333333333333");
    private static final String MODEL = "44444444-4444-4444-4444-444444444444";

    private UsernamePasswordAuthenticationToken auth(UUID id) {
        return new UsernamePasswordAuthenticationToken(new Identity(id, "USER", false, 1), null);
    }
    private void user(AuthDatabaseFixture f, UUID id) {
        f.jdbc().update("INSERT INTO user_account(user_id,email,email_normalized,email_verified_at,password_hash,role_code,status,nickname,credential_version,created_at) "
                        + "VALUES (?,?,?,?,?,'USER','ENABLED','tester',1,?)", id.toString(), id + "@example.com", id + "@example.com",
                java.sql.Timestamp.from(f.clock().instant()), "$2a$12$" + "a".repeat(53), java.sql.Timestamp.from(f.clock().instant()));
    }
    private WatchlistNotes notes(AuthDatabaseFixture f, PredictionReferenceClient client, String token) {
        return new WatchlistNotes(f.jdbc(), client, token, f.clock(),
                new DataSourceTransactionManager(f.jdbc().getDataSource()));
    }
    private static PredictionReferenceClient.Reference ref(String instrument) {
        return new PredictionReferenceClient.Reference(PREDICTION.toString(), instrument, 5, "SUCCEEDED", false,
                "2026-12-16T01:30:00Z", MODEL, "model-artifact", "2026-12-15", "10.000000",
                List.of(new PredictionReferenceClient.Point(1, "2026-12-16", "10.100000")));
    }
    private static FeignException feign(int status) {
        var request = Request.create(Request.HttpMethod.GET, "/internal/v1/predictions/x", Map.of(), null, StandardCharsets.UTF_8);
        var response = Response.builder().status(status).reason("error").request(request).headers(Map.of()).build();
        return FeignException.errorStatus("reference", response);
    }
    private static String code(Throwable error) { return ((BusinessException) error).code(); }
    private int total(AuthDatabaseFixture f) {
        return f.jdbc().queryForObject("SELECT COUNT(*) FROM watchlist_note", Integer.class);
    }

    @Test void appendsInStableOrderIdempotentlyAndIsolatesAccounts() {
        var f = new AuthDatabaseFixture();
        var client = mock(PredictionReferenceClient.class);
        var service = notes(f, client, "service-token");
        var a = UUID.randomUUID(); var b = UUID.randomUUID();
        user(f, a); user(f, b);
        var first = auth(a); var second = auth(b);
        String id1 = UUID.randomUUID().toString();
        String id2 = UUID.randomUUID().toString();
        var one = service.add(first, new WatchlistNotes.NoteInput(id1.toUpperCase(), "SH600030", "  第一条：放量突破  ", null));
        assertEquals(id1, one.noteId());
        assertEquals("第一条：放量突破", one.body());
        assertNull(one.predictionId());
        assertEquals(f.clock().instant(), one.createdAt());
        var two = service.add(first, new WatchlistNotes.NoteInput(id2, "SH600030", "第二行\n仍是同一只股票", null));
        assertEquals("SH600030", two.instrumentId());
        // 非法预测编号（空串）应被拒绝。
        assertThrows(BusinessException.class, () -> service.add(first, new WatchlistNotes.NoteInput(UUID.randomUUID().toString(), "SH600030", "空预测编号", "")));
        var replay = service.add(first, new WatchlistNotes.NoteInput(id1, "SH600030", "第一条：放量突破", null));
        assertEquals(one.createdAt(), replay.createdAt());
        var conflict = assertThrows(BusinessException.class,
                () -> service.add(first, new WatchlistNotes.NoteInput(id1, "SH600030", "改写内容", null)));
        assertEquals("REQUEST_CONFLICT", conflict.code());
        assertEquals(409, conflict.status().value());
        var list = service.list(first, "SH600030");
        assertEquals(List.of(id1, id2), list.stream().map(WatchlistNotes.Note::noteId).toList());
        assertEquals("第二行\n仍是同一只股票", list.get(1).body());
        assertTrue(service.list(first, "SZ000002").isEmpty());
        // 另一账号不可见，且可以用同一 noteId 保存自己的笔记。
        assertTrue(service.list(second, "SH600030").isEmpty());
        var own = service.add(second, new WatchlistNotes.NoteInput(id1, "SH600030", "另一个人的笔记", null));
        assertEquals("另一个人的笔记", own.body());
        assertEquals(1, service.list(second, "SH600030").size());
        assertEquals(2, service.list(first, "SH600030").size());
        assertEquals(3, total(f));
    }

    @Test void validatesBodyInstrumentAndPredictionIdFormat() {
        var f = new AuthDatabaseFixture();
        var client = mock(PredictionReferenceClient.class);
        var service = notes(f, client, "service-token");
        var a = UUID.randomUUID();
        user(f, a);
        var first = auth(a);
        String noteId = UUID.randomUUID().toString();
        assertThrows(BusinessException.class, () -> service.add(first, new WatchlistNotes.NoteInput(noteId, "SH600030", "   ", null)));
        assertThrows(BusinessException.class, () -> service.add(first, new WatchlistNotes.NoteInput(noteId, "SH600030", "字".repeat(501), null)));
        var longest = service.add(first, new WatchlistNotes.NoteInput(noteId, "SH600030", "字".repeat(500), null));
        assertEquals(500, longest.body().codePointCount(0, longest.body().length()));
        assertThrows(BusinessException.class, () -> service.add(first, new WatchlistNotes.NoteInput(UUID.randomUUID().toString(), "SH600030", "坏\u0007控制", null)));
        assertThrows(BusinessException.class, () -> service.add(first, new WatchlistNotes.NoteInput(UUID.randomUUID().toString(), "HK00700", "港股不支持", null)));
        assertThrows(BusinessException.class, () -> service.add(first, new WatchlistNotes.NoteInput("not-a-uuid", "SH600030", "编号错误", null)));
        assertThrows(BusinessException.class, () -> service.add(first, new WatchlistNotes.NoteInput(UUID.randomUUID().toString(), "SH600030", "预测编号错误", "bad")));
        assertThrows(BusinessException.class, () -> service.list(first, "BAD"));
        assertEquals(1, total(f));
        verifyNoInteractions(client);
    }

    @Test void verifiesPredictionReferenceAndNeverStoresOnFailure() {
        var f = new AuthDatabaseFixture();
        var client = mock(PredictionReferenceClient.class);
        var a = UUID.randomUUID();
        user(f, a);
        var first = auth(a);
        var userId = a.toString();
        var service = notes(f, client, "service-token");
        String noteId = UUID.randomUUID().toString();
        doReturn(ApiResponse.success(ref("SH600030"), "trace")).when(client)
                .reference(PREDICTION.toString(), userId, "service-token");
        var saved = service.add(first, new WatchlistNotes.NoteInput(noteId, "SH600030", "引用预测", PREDICTION.toString().toUpperCase()));
        assertEquals(PREDICTION.toString(), saved.predictionId());
        // 相同 noteId 同内容重放不会再请求预测服务。
        var replay = service.add(first, new WatchlistNotes.NoteInput(noteId, "SH600030", "引用预测", PREDICTION.toString()));
        assertEquals(saved.createdAt(), replay.createdAt());
        verify(client, times(1)).reference(PREDICTION.toString(), userId, "service-token");

        // 股票不一致 -> 422 NOTE_PREDICTION_INVALID，不落库。
        String mismatchId = UUID.randomUUID().toString();
        doReturn(ApiResponse.success(ref("SZ000002"), "trace")).when(client)
                .reference(PREDICTION.toString(), userId, "service-token");
        var mismatch = assertThrows(BusinessException.class,
                () -> service.add(first, new WatchlistNotes.NoteInput(mismatchId, "SH600030", "股票不一致", PREDICTION.toString())));
        assertEquals("NOTE_PREDICTION_INVALID", mismatch.code());
        assertEquals(422, mismatch.status().value());
        assertEquals(1, total(f));

        // 预测记录不存在或不属于本人 -> 422。
        var notFound = assertThrows(BusinessException.class,
                () -> service.add(first, new WatchlistNotes.NoteInput(mismatchId, "SH600030", "不存在", PREDICTION.toString())));
        assertEquals("NOTE_PREDICTION_INVALID", notFound.code());
        doThrow(feign(404)).when(client).reference(PREDICTION.toString(), userId, "service-token");
        var missing = assertThrows(BusinessException.class,
                () -> service.add(first, new WatchlistNotes.NoteInput(mismatchId, "SH600030", "404", PREDICTION.toString())));
        assertEquals("NOTE_PREDICTION_INVALID", missing.code());

        // 服务异常 -> 503 PREDICTION_SERVICE_UNAVAILABLE，不落库。
        doThrow(new RuntimeException("down")).when(client).reference(PREDICTION.toString(), userId, "service-token");
        var down = assertThrows(BusinessException.class,
                () -> service.add(first, new WatchlistNotes.NoteInput(mismatchId, "SH600030", "服务不可用", PREDICTION.toString())));
        assertEquals("PREDICTION_SERVICE_UNAVAILABLE", down.code());
        assertEquals(503, down.status().value());
        assertEquals(1, total(f));

        // 未配置服务令牌时关闭失败，不调用预测服务也不落库。
        var noToken = notes(f, client, " ");
        var noTokenError = assertThrows(BusinessException.class,
                () -> noToken.add(first, new WatchlistNotes.NoteInput(mismatchId, "SH600030", "无令牌", PREDICTION.toString())));
        assertEquals("PREDICTION_SERVICE_UNAVAILABLE", noTokenError.code());
        assertEquals(1, total(f));
        // 不带预测引用的笔记不受令牌缺失影响。
        var plain = noToken.add(first, new WatchlistNotes.NoteInput(mismatchId, "SH600030", "普通笔记", null));
        assertNull(plain.predictionId());
        assertEquals(2, total(f));
    }
}
