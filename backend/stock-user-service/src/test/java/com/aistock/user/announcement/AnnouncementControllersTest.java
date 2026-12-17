package com.aistock.user.announcement;

import static com.aistock.user.announcement.AnnouncementRecords.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.aistock.common.ApiExceptionHandler;
import com.aistock.common.BusinessException;
import com.aistock.user.session.Identity;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.core.MethodParameter;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.support.WebDataBinderFactory;
import org.springframework.web.context.request.NativeWebRequest;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.method.support.ModelAndViewContainer;

/** H 批 37 控制器：会话身份、管理员角色、严格 JSON、query 约束、trace 回退、方法限制与错误映射。 */
class AnnouncementControllersTest {
    private static final UUID USER_ID = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID ADMIN_ID = UUID.fromString("22222222-2222-2222-2222-222222222222");
    private static final UUID OTHER_ID = UUID.fromString("33333333-3333-3333-3333-333333333333");
    private static final UUID ANNOUNCEMENT_ID = UUID.fromString("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa");
    private static final UUID REQUEST_ID = UUID.fromString("bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb");
    private static final UUID ACTION_ID = UUID.fromString("cccccccc-cccc-cccc-cccc-cccccccccccc");
    private static final Instant AT = Instant.parse("2026-12-17T00:00:00Z");

    private final ObjectMapper json = new ObjectMapper().findAndRegisterModules().disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
    private final UsernamePasswordAuthenticationToken userToken = token(USER_ID, "USER");
    private final UsernamePasswordAuthenticationToken adminToken = token(ADMIN_ID, "ADMIN");
    private final UsernamePasswordAuthenticationToken otherToken = token(OTHER_ID, "USER");
    private AnnouncementService service;
    private MockMvc mvc;

    private static UsernamePasswordAuthenticationToken token(UUID userId, String role) {
        return new UsernamePasswordAuthenticationToken(new Identity(userId, role, false, 1), null, List.of());
    }

    @BeforeEach void setup() {
        service = mock(AnnouncementService.class);
        mvc = MockMvcBuilders.standaloneSetup(new AnnouncementController(service), new AdminAnnouncementController(service, json))
                .setControllerAdvice(new ApiExceptionHandler())
                .setMessageConverters(new MappingJackson2HttpMessageConverter(json))
                .setCustomArgumentResolvers(new HandlerMethodArgumentResolver() {
                    @Override public boolean supportsParameter(MethodParameter parameter) { return Authentication.class.isAssignableFrom(parameter.getParameterType()); }
                    @Override public Object resolveArgument(MethodParameter parameter, ModelAndViewContainer container, NativeWebRequest request, WebDataBinderFactory binder) { return request.getUserPrincipal(); }
                }).build();
    }

    private static Announcement announcement(String status, long revision) {
        return new Announcement(ANNOUNCEMENT_ID, "系统维护通知", "第一行\n第二行", "MAINTENANCE", status, true, revision,
                "DRAFT".equals(status) ? null : AT.plusSeconds(60), ADMIN_ID, ADMIN_ID, AT, AT.plusSeconds(60));
    }
    private static AnnouncementAction action(String action, String from, String to, String trace) {
        return new AnnouncementAction(ACTION_ID, ANNOUNCEMENT_ID, ADMIN_ID, action, from, to, trace, REQUEST_ID, AT);
    }
    private static AnnouncementDetail draftDetail() {
        return new AnnouncementDetail(announcement("DRAFT", 1), List.of(action("CREATE", null, "DRAFT", REQUEST_ID.toString())));
    }
    private static PublishedAnnouncement published() {
        return new PublishedAnnouncement(ANNOUNCEMENT_ID, "系统维护通知", "第一行\n第二行", "MAINTENANCE", true, AT, AT, AT);
    }

    private static String createBody(String requestId, String title, String body, String category, String pinnedJson) {
        return "{\"requestId\":\"" + requestId + "\",\"title\":\"" + title + "\",\"body\":\"" + body + "\",\"category\":\"" + category + "\",\"pinned\":" + pinnedJson + "}";
    }
    private static String createBody() {
        return createBody(REQUEST_ID.toString(), "系统维护通知", "第一行\\n第二行", "MAINTENANCE", "true");
    }
    private static String updateBody(String requestId, String title, String body, String category, String pinnedJson, String revisionJson) {
        return "{\"requestId\":\"" + requestId + "\",\"title\":\"" + title + "\",\"body\":\"" + body + "\",\"category\":\"" + category + "\",\"pinned\":" + pinnedJson + ",\"expectedRevision\":" + revisionJson + "}";
    }
    private static String updateBody() {
        return updateBody(REQUEST_ID.toString(), "系统维护通知", "第一行\\n第二行", "MAINTENANCE", "true", "1");
    }
    private static String actionBody(String requestId, String action, String revisionJson) {
        return "{\"requestId\":\"" + requestId + "\",\"action\":\"" + action + "\",\"expectedRevision\":" + revisionJson + "}";
    }
    private static String actionBody(String action, long revision) {
        return actionBody(REQUEST_ID.toString(), action, Long.toString(revision));
    }

    // ---------- 用户查询 ----------

    @Test void userListUsesSessionAndReturnsPublishedWhitelist() throws Exception {
        doReturn(new PublishedAnnouncementList(List.of(published()))).when(service).listPublished(USER_ID);

        mvc.perform(get("/api/v1/announcements").principal(userToken).header("X-Trace-Id", "trace-user-0001"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value("OK"))
                .andExpect(jsonPath("$.traceId").value("trace-user-0001"))
                .andExpect(jsonPath("$.data.items[0].announcementId").value(ANNOUNCEMENT_ID.toString()))
                .andExpect(jsonPath("$.data.items[0].title").value("系统维护通知"))
                .andExpect(jsonPath("$.data.items[0].body").value("第一行\n第二行"))
                .andExpect(jsonPath("$.data.items[0].category").value("MAINTENANCE"))
                .andExpect(jsonPath("$.data.items[0].pinned").value(true))
                .andExpect(jsonPath("$.data.items[0].publishedAt").value("2026-12-17T00:00:00Z"))
                // 用户视图不返回草稿/下线状态、版本与操作者编号。
                .andExpect(jsonPath("$.data.items[0].status").doesNotExist())
                .andExpect(jsonPath("$.data.items[0].revision").doesNotExist())
                .andExpect(jsonPath("$.data.items[0].createdBy").doesNotExist())
                .andExpect(jsonPath("$.data.items[0].updatedBy").doesNotExist());
        verify(service).listPublished(USER_ID);

        // 未认证 401；query 不接受；写方法与物理删除明确 405，且都不触达服务层。
        mvc.perform(get("/api/v1/announcements")).andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("AUTH_REQUIRED"));
        mvc.perform(get("/api/v1/announcements").principal(userToken).queryParam("status", "DRAFT"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        mvc.perform(get("/api/v1/announcements").principal(userToken).queryParam("userId", "forged"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        for (var request : List.of(
                post("/api/v1/announcements").contentType(MediaType.APPLICATION_JSON).content("{}"),
                put("/api/v1/announcements").contentType(MediaType.APPLICATION_JSON).content("{}"),
                patch("/api/v1/announcements").contentType(MediaType.APPLICATION_JSON).content("{}"),
                delete("/api/v1/announcements"))) {
            mvc.perform(request.principal(userToken)).andExpect(status().isMethodNotAllowed())
                    .andExpect(jsonPath("$.code").value("METHOD_NOT_ALLOWED"));
        }
        verify(service, times(1)).listPublished(USER_ID);
    }

    // ---------- 管理员列表 ----------

    @Test void adminListRequiresAdminRoleAndStrictStatusQuery() throws Exception {
        doReturn(new AnnouncementList(List.of(announcement("DRAFT", 1)))).when(service).listAll(ADMIN_ID, null);
        doReturn(new AnnouncementList(List.of(announcement("PUBLISHED", 2)))).when(service).listAll(ADMIN_ID, "PUBLISHED");

        mvc.perform(get("/api/v1/admin/announcements").principal(adminToken).header("X-Trace-Id", "trace-admin1"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.traceId").value("trace-admin1"))
                .andExpect(jsonPath("$.data.items[0].announcementId").value(ANNOUNCEMENT_ID.toString()))
                .andExpect(jsonPath("$.data.items[0].status").value("DRAFT"))
                .andExpect(jsonPath("$.data.items[0].revision").value(1))
                .andExpect(jsonPath("$.data.items[0].createdBy").value(ADMIN_ID.toString()))
                .andExpect(jsonPath("$.data.items[0].updatedBy").value(ADMIN_ID.toString()));
        mvc.perform(get("/api/v1/admin/announcements").principal(adminToken).queryParam("status", "PUBLISHED"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.items[0].status").value("PUBLISHED"));
        verify(service).listAll(ADMIN_ID, null);
        verify(service).listAll(ADMIN_ID, "PUBLISHED");

        // 未认证 401、普通用户 403（先于 query 解析）、禁用/未知管理员由服务层 403。
        mvc.perform(get("/api/v1/admin/announcements")).andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("AUTH_REQUIRED"));
        mvc.perform(get("/api/v1/admin/announcements").principal(userToken)).andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
        mvc.perform(get("/api/v1/admin/announcements").principal(userToken).queryParam("status", "BAD")).andExpect(status().isForbidden());
        doThrow(new BusinessException("ACCESS_DENIED", "需要管理员权限", HttpStatus.FORBIDDEN)).when(service).listAll(ADMIN_ID, null);
        mvc.perform(get("/api/v1/admin/announcements").principal(adminToken)).andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("ACCESS_DENIED"));

        // 仅单个 status 查询参数；非法值、空值、重复值、未知参数一律 400。
        doReturn(new AnnouncementList(List.of())).when(service).listAll(eq(ADMIN_ID), any());
        for (var request : List.of(
                get("/api/v1/admin/announcements").principal(adminToken).queryParam("status", "ARCHIVED"),
                get("/api/v1/admin/announcements").principal(adminToken).queryParam("status", "draft"),
                get("/api/v1/admin/announcements").principal(adminToken).queryParam("status", ""),
                get("/api/v1/admin/announcements").principal(adminToken).queryParam("status", "DRAFT", "status", "OFFLINE"),
                get("/api/v1/admin/announcements").principal(adminToken).queryParam("page", "2"),
                get("/api/v1/admin/announcements").principal(adminToken).queryParam("status", "DRAFT").queryParam("x", "1"))) {
            mvc.perform(request).andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        }
        // 非法 query 不触达服务层：上面仅 null、PUBLISHED、403 复核各 1 次。
        verify(service, times(2)).listAll(ADMIN_ID, null);
        verify(service, times(1)).listAll(ADMIN_ID, "PUBLISHED");
    }

    // ---------- 管理员详情 ----------

    @Test void adminDetailReturnsActionsAndValidatesRolePathAndQuery() throws Exception {
        AnnouncementDetail detail = new AnnouncementDetail(announcement("PUBLISHED", 2),
                List.of(action("CREATE", null, "DRAFT", REQUEST_ID.toString()), action("PUBLISH", "DRAFT", "PUBLISHED", "trace-publish-0001")));
        doReturn(detail).when(service).getAdmin(ADMIN_ID, ANNOUNCEMENT_ID);

        mvc.perform(get("/api/v1/admin/announcements/" + ANNOUNCEMENT_ID).principal(adminToken).header("X-Trace-Id", "trace-admin2"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.traceId").value("trace-admin2"))
                .andExpect(jsonPath("$.data.announcement.status").value("PUBLISHED"))
                .andExpect(jsonPath("$.data.announcement.publishedAt").value("2026-12-17T00:01:00Z"))
                .andExpect(jsonPath("$.data.actions[0].action").value("CREATE"))
                .andExpect(jsonPath("$.data.actions[0].actorId").value(ADMIN_ID.toString()))
                .andExpect(jsonPath("$.data.actions[0].fromStatus").doesNotExist())
                .andExpect(jsonPath("$.data.actions[0].toStatus").value("DRAFT"))
                .andExpect(jsonPath("$.data.actions[0].traceId").value(REQUEST_ID.toString()))
                .andExpect(jsonPath("$.data.actions[0].requestId").value(REQUEST_ID.toString()))
                .andExpect(jsonPath("$.data.actions[1].action").value("PUBLISH"))
                .andExpect(jsonPath("$.data.actions[1].fromStatus").value("DRAFT"))
                .andExpect(jsonPath("$.data.actions[1].toStatus").value("PUBLISHED"))
                .andExpect(jsonPath("$.data.actions[1].traceId").value("trace-publish-0001"));
        verify(service).getAdmin(ADMIN_ID, ANNOUNCEMENT_ID);

        mvc.perform(get("/api/v1/admin/announcements/" + ANNOUNCEMENT_ID)).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/admin/announcements/" + ANNOUNCEMENT_ID).principal(userToken)).andExpect(status().isForbidden());
        for (var request : List.of(
                get("/api/v1/admin/announcements/" + ANNOUNCEMENT_ID.toString().toUpperCase()).principal(adminToken),
                get("/api/v1/admin/announcements/not-a-uuid").principal(adminToken),
                get("/api/v1/admin/announcements/" + ANNOUNCEMENT_ID).principal(adminToken).queryParam("x", "1"))) {
            mvc.perform(request).andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        }
        verify(service, times(1)).getAdmin(any(), any());

        doThrow(new BusinessException("ANNOUNCEMENT_NOT_FOUND", "公告不存在", HttpStatus.NOT_FOUND)).when(service).getAdmin(ADMIN_ID, ANNOUNCEMENT_ID);
        mvc.perform(get("/api/v1/admin/announcements/" + ANNOUNCEMENT_ID).principal(adminToken))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("ANNOUNCEMENT_NOT_FOUND"))
                .andExpect(jsonPath("$.data").doesNotExist());
    }

    // ---------- 创建 ----------

    @Test void createValidatesStrictJsonRoleAndUsesTraceFallback() throws Exception {
        doReturn(draftDetail()).when(service).create(eq(ADMIN_ID), any(), any());

        mvc.perform(post("/api/v1/admin/announcements").principal(adminToken).header("X-Trace-Id", "trace-create-0001")
                        .contentType(MediaType.APPLICATION_JSON).content(createBody()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.code").value("OK"))
                .andExpect(jsonPath("$.traceId").value("trace-create-0001"))
                .andExpect(jsonPath("$.data.announcement.status").value("DRAFT"))
                .andExpect(jsonPath("$.data.announcement.revision").value(1))
                .andExpect(jsonPath("$.data.actions[0].action").value("CREATE"));
        ArgumentCaptor<CreateInput> input = ArgumentCaptor.forClass(CreateInput.class);
        verify(service).create(eq(ADMIN_ID), input.capture(), eq("trace-create-0001"));
        assertEquals(new CreateInput(REQUEST_ID, "系统维护通知", "第一行\n第二行", "MAINTENANCE", true), input.getValue());

        // 缺省/非法 X-Trace-Id：响应 traceId 回退为 requestId。
        mvc.perform(post("/api/v1/admin/announcements").principal(adminToken).contentType(MediaType.APPLICATION_JSON).content(createBody()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.traceId").value(REQUEST_ID.toString()));
        mvc.perform(post("/api/v1/admin/announcements").principal(adminToken).header("X-Trace-Id", "bad trace!").contentType(MediaType.APPLICATION_JSON).content(createBody()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.traceId").value(REQUEST_ID.toString()));
        ArgumentCaptor<String> headers = ArgumentCaptor.forClass(String.class);
        verify(service, times(3)).create(eq(ADMIN_ID), any(), headers.capture());
        assertEquals("trace-create-0001", headers.getAllValues().get(0));
        assertNull(headers.getAllValues().get(1));
        assertEquals("bad trace!", headers.getAllValues().get(2));

        // 未认证 401；普通用户 403；query 拒绝。
        mvc.perform(post("/api/v1/admin/announcements").contentType(MediaType.APPLICATION_JSON).content(createBody()))
                .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("AUTH_REQUIRED"));
        mvc.perform(post("/api/v1/admin/announcements").principal(userToken).contentType(MediaType.APPLICATION_JSON).content(createBody()))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
        mvc.perform(post("/api/v1/admin/announcements").principal(adminToken).queryParam("x", "1").contentType(MediaType.APPLICATION_JSON).content(createBody()))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        verify(service, times(3)).create(eq(ADMIN_ID), any(), any());

        // 严格 JSON：缺字段/多字段/重复键/尾随/类型错误/非规范 UUID 均 400；置顶非布尔 422。
        String valid = createBody();
        for (String body : new String[]{
                "{}", "", "   ", "[]", "null",
                valid.replace("\"requestId\":\"" + REQUEST_ID + "\",", ""),
                valid.replace("\"title\":\"系统维护通知\",", ""),
                valid.replace(",\"body\":\"第一行\\n第二行\"", ""),
                valid.replace(",\"category\":\"MAINTENANCE\"", ""),
                valid.replace(",\"pinned\":true", ""),
                valid.replace("\"category\":\"MAINTENANCE\"", "\"category\":\"MAINTENANCE\",\"extra\":1"),
                valid.replace("\"category\":\"MAINTENANCE\"", "\"category\":\"MAINTENANCE\",\"userId\":\"" + OTHER_ID + "\""),
                valid.replace("\"title\":\"系统维护通知\"", "\"title\":123"),
                valid.replace("\"body\":\"第一行\\n第二行\"", "\"body\":[]"),
                valid.replace("\"category\":\"MAINTENANCE\"", "\"category\":123"),
                valid.replace("\"requestId\":\"" + REQUEST_ID + "\"", "\"requestId\":\"" + REQUEST_ID.toString().toUpperCase() + "\""),
                valid.replace("\"requestId\":\"" + REQUEST_ID + "\"", "\"requestId\":\"1-1-1-1-1\""),
                valid.replace("\"requestId\":\"" + REQUEST_ID + "\"", "\"requestId\":\"not-a-uuid\""),
                valid.replace("{\"requestId\"", "{\"requestId\":\"" + REQUEST_ID + "\",\"requestId\""),
                valid + " trailing",
                valid + "{",
        }) {
            mvc.perform(post("/api/v1/admin/announcements").principal(adminToken).contentType(MediaType.APPLICATION_JSON).content(body))
                    .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        }
        for (String badPinned : new String[]{"\"yes\"", "null", "1", "[]", "{}"}) {
            mvc.perform(post("/api/v1/admin/announcements").principal(adminToken).contentType(MediaType.APPLICATION_JSON)
                            .content(valid.replace("\"pinned\":true", "\"pinned\":" + badPinned)))
                    .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.code").value("ANNOUNCEMENT_INPUT_INVALID"));
        }
        // 请求体大小上限。
        mvc.perform(post("/api/v1/admin/announcements").principal(adminToken).contentType(MediaType.APPLICATION_JSON)
                        .content(createBody(REQUEST_ID.toString(), "主题", "x".repeat(33000), "NOTICE", "false")))
                .andExpect(status().isPayloadTooLarge()).andExpect(jsonPath("$.code").value("PAYLOAD_TOO_LARGE"));

        // 服务层内容校验 422、幂等冲突 409、数据库角色拒绝 403 均原样映射。
        doThrow(new BusinessException("ANNOUNCEMENT_INPUT_INVALID", "公告标题须为 1 至 120 个字符且不能包含控制字符", HttpStatus.UNPROCESSABLE_ENTITY))
                .when(service).create(eq(ADMIN_ID), any(), any());
        mvc.perform(post("/api/v1/admin/announcements").principal(adminToken).contentType(MediaType.APPLICATION_JSON).content(createBody()))
                .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.code").value("ANNOUNCEMENT_INPUT_INVALID"));
        doThrow(new BusinessException("ANNOUNCEMENT_REQUEST_CONFLICT", "请求编号已用于其他公告操作，请生成新编号后重试", HttpStatus.CONFLICT))
                .when(service).create(eq(ADMIN_ID), any(), any());
        mvc.perform(post("/api/v1/admin/announcements").principal(adminToken).contentType(MediaType.APPLICATION_JSON).content(createBody()))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("ANNOUNCEMENT_REQUEST_CONFLICT"));
        doThrow(new BusinessException("ACCESS_DENIED", "需要管理员权限", HttpStatus.FORBIDDEN))
                .when(service).create(eq(ADMIN_ID), any(), any());
        mvc.perform(post("/api/v1/admin/announcements").principal(adminToken).contentType(MediaType.APPLICATION_JSON).content(createBody()))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
    }

    // ---------- 编辑 ----------

    @Test void updateValidatesStrictJsonRolePathAndErrorMapping() throws Exception {
        doReturn(draftDetail()).when(service).update(eq(ADMIN_ID), eq(ANNOUNCEMENT_ID), any(), any());

        mvc.perform(put("/api/v1/admin/announcements/" + ANNOUNCEMENT_ID).principal(adminToken).header("X-Trace-Id", "trace-update-0001")
                        .contentType(MediaType.APPLICATION_JSON).content(updateBody()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.traceId").value("trace-update-0001"));
        ArgumentCaptor<UpdateInput> input = ArgumentCaptor.forClass(UpdateInput.class);
        verify(service).update(eq(ADMIN_ID), eq(ANNOUNCEMENT_ID), input.capture(), eq("trace-update-0001"));
        assertEquals(new UpdateInput(REQUEST_ID, "系统维护通知", "第一行\n第二行", "MAINTENANCE", true, 1L), input.getValue());

        mvc.perform(put("/api/v1/admin/announcements/" + ANNOUNCEMENT_ID).principal(adminToken)
                        .contentType(MediaType.APPLICATION_JSON).content(updateBody()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.traceId").value(REQUEST_ID.toString()));
        verify(service, times(2)).update(eq(ADMIN_ID), eq(ANNOUNCEMENT_ID), any(), any());

        mvc.perform(put("/api/v1/admin/announcements/" + ANNOUNCEMENT_ID).contentType(MediaType.APPLICATION_JSON).content(updateBody()))
                .andExpect(status().isUnauthorized());
        mvc.perform(put("/api/v1/admin/announcements/" + ANNOUNCEMENT_ID).principal(userToken).contentType(MediaType.APPLICATION_JSON).content(updateBody()))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
        mvc.perform(put("/api/v1/admin/announcements/" + ANNOUNCEMENT_ID).principal(adminToken).queryParam("x", "1")
                        .contentType(MediaType.APPLICATION_JSON).content(updateBody()))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));

        String valid = updateBody();
        for (String body : new String[]{
                "{}", "", "[]", "null",
                valid.replace(",\"expectedRevision\":1", ""),
                valid.replace("\"requestId\":\"" + REQUEST_ID + "\",", ""),
                valid.replace("\"title\":\"系统维护通知\",", ""),
                valid.replace("\"expectedRevision\":1", "\"expectedRevision\":\"1\""),
                valid.replace("\"expectedRevision\":1", "\"expectedRevision\":1.0"),
                valid.replace("\"expectedRevision\":1", "\"expectedRevision\":-1"),
                valid.replace("\"expectedRevision\":1", "\"expectedRevision\":null"),
                valid.replace("\"expectedRevision\":1", "\"expectedRevision\":9223372036854775808"),
                valid.replace("\"category\":\"MAINTENANCE\"", "\"category\":\"MAINTENANCE\",\"extra\":1"),
                valid.replace("\"title\":\"系统维护通知\"", "\"title\":[]"),
                valid.replace("{\"requestId\"", "{\"requestId\":\"" + REQUEST_ID + "\",\"requestId\""),
                valid + " trailing",
        }) {
            mvc.perform(put("/api/v1/admin/announcements/" + ANNOUNCEMENT_ID).principal(adminToken).contentType(MediaType.APPLICATION_JSON).content(body))
                    .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        }
        for (String badPinned : new String[]{"\"yes\"", "null", "0"}) {
            mvc.perform(put("/api/v1/admin/announcements/" + ANNOUNCEMENT_ID).principal(adminToken).contentType(MediaType.APPLICATION_JSON)
                            .content(valid.replace("\"pinned\":true", "\"pinned\":" + badPinned)))
                    .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.code").value("ANNOUNCEMENT_INPUT_INVALID"));
        }
        for (String path : new String[]{ANNOUNCEMENT_ID.toString().toUpperCase(), "not-a-uuid"}) {
            mvc.perform(put("/api/v1/admin/announcements/" + path).principal(adminToken).contentType(MediaType.APPLICATION_JSON).content(updateBody()))
                    .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        }
        verify(service, times(2)).update(eq(ADMIN_ID), eq(ANNOUNCEMENT_ID), any(), any());

        for (Object[] failure : new Object[][]{
                {"ANNOUNCEMENT_NOT_FOUND", "公告不存在", HttpStatus.NOT_FOUND, 404},
                {"ANNOUNCEMENT_REVISION_CONFLICT", "公告已被更新，请刷新后重试", HttpStatus.CONFLICT, 409},
                {"ANNOUNCEMENT_REQUEST_CONFLICT", "请求编号已用于其他公告操作，请生成新编号后重试", HttpStatus.CONFLICT, 409},
                {"ANNOUNCEMENT_INPUT_INVALID", "公告正文须为 1 至 4000 个字符", HttpStatus.UNPROCESSABLE_ENTITY, 422},
        }) {
            doThrow(new BusinessException((String) failure[0], (String) failure[1], (HttpStatus) failure[2]))
                    .when(service).update(eq(ADMIN_ID), eq(ANNOUNCEMENT_ID), any(), any());
            mvc.perform(put("/api/v1/admin/announcements/" + ANNOUNCEMENT_ID).principal(adminToken).contentType(MediaType.APPLICATION_JSON).content(updateBody()))
                    .andExpect(status().is((Integer) failure[3]))
                    .andExpect(jsonPath("$.code").value(failure[0]))
                    .andExpect(jsonPath("$.data").doesNotExist());
        }
    }

    // ---------- 状态动作 ----------

    @Test void actionsParseStrictBodiesTraceFallbackAndMapFailures() throws Exception {
        doReturn(draftDetail()).when(service).act(eq(ADMIN_ID), eq(ANNOUNCEMENT_ID), any(), any());

        mvc.perform(post("/api/v1/admin/announcements/" + ANNOUNCEMENT_ID + "/actions").principal(adminToken).header("X-Trace-Id", "trace-publish-0001")
                        .contentType(MediaType.APPLICATION_JSON).content(actionBody("PUBLISH", 1L)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.traceId").value("trace-publish-0001"));
        ArgumentCaptor<ActionInput> input = ArgumentCaptor.forClass(ActionInput.class);
        verify(service).act(eq(ADMIN_ID), eq(ANNOUNCEMENT_ID), input.capture(), eq("trace-publish-0001"));
        assertEquals(new ActionInput(REQUEST_ID, "PUBLISH", 1L), input.getValue());

        mvc.perform(post("/api/v1/admin/announcements/" + ANNOUNCEMENT_ID + "/actions").principal(adminToken)
                        .contentType(MediaType.APPLICATION_JSON).content(actionBody("OFFLINE", 2L)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.traceId").value(REQUEST_ID.toString()));
        verify(service, times(2)).act(eq(ADMIN_ID), eq(ANNOUNCEMENT_ID), any(), any());

        mvc.perform(post("/api/v1/admin/announcements/" + ANNOUNCEMENT_ID + "/actions").contentType(MediaType.APPLICATION_JSON).content(actionBody("PUBLISH", 1L)))
                .andExpect(status().isUnauthorized());
        mvc.perform(post("/api/v1/admin/announcements/" + ANNOUNCEMENT_ID + "/actions").principal(userToken).contentType(MediaType.APPLICATION_JSON).content(actionBody("PUBLISH", 1L)))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
        mvc.perform(post("/api/v1/admin/announcements/" + ANNOUNCEMENT_ID + "/actions").principal(adminToken).queryParam("x", "1")
                        .contentType(MediaType.APPLICATION_JSON).content(actionBody("PUBLISH", 1L)))
                .andExpect(status().isBadRequest());

        String valid = actionBody("PUBLISH", 1L);
        for (String body : new String[]{
                "{}", "", "[]", "null",
                valid.replace(",\"expectedRevision\":1", ""),
                valid.replace("\"requestId\":\"" + REQUEST_ID + "\",", ""),
                valid.replace("\"action\":\"PUBLISH\",", ""),
                valid.replace("\"action\":\"PUBLISH\"", "\"action\":123"),
                valid.replace("\"action\":\"PUBLISH\"", "\"action\":null"),
                valid.replace("\"expectedRevision\":1", "\"expectedRevision\":\"1\""),
                valid.replace("\"expectedRevision\":1", "\"expectedRevision\":1.0"),
                valid.replace("\"expectedRevision\":1", "\"expectedRevision\":-1"),
                valid.replace("\"expectedRevision\":1", "\"expectedRevision\":9223372036854775808"),
                valid.replace("\"action\":\"PUBLISH\"", "\"action\":\"PUBLISH\",\"extra\":1"),
                valid.replace("\"requestId\":\"" + REQUEST_ID + "\"", "\"requestId\":\"bad\""),
                valid.replace("{\"requestId\"", "{\"requestId\":\"" + REQUEST_ID + "\",\"requestId\""),
                valid + " trailing",
        }) {
            mvc.perform(post("/api/v1/admin/announcements/" + ANNOUNCEMENT_ID + "/actions").principal(adminToken).contentType(MediaType.APPLICATION_JSON).content(body))
                    .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        }
        for (String path : new String[]{ANNOUNCEMENT_ID.toString().toUpperCase(), "not-a-uuid"}) {
            mvc.perform(post("/api/v1/admin/announcements/" + path + "/actions").principal(adminToken).contentType(MediaType.APPLICATION_JSON).content(valid))
                    .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        }
        mvc.perform(post("/api/v1/admin/announcements/" + ANNOUNCEMENT_ID + "/actions").principal(adminToken).contentType(MediaType.APPLICATION_JSON)
                        .content(valid + " ".repeat(33000)))
                .andExpect(status().isPayloadTooLarge()).andExpect(jsonPath("$.code").value("PAYLOAD_TOO_LARGE"));
        verify(service, times(2)).act(eq(ADMIN_ID), eq(ANNOUNCEMENT_ID), any(), any());

        // 未知动作字符串由服务层映射 422 STATUS_INVALID。
        doThrow(new BusinessException("ANNOUNCEMENT_STATUS_INVALID", "当前公告状态不支持该操作", HttpStatus.UNPROCESSABLE_ENTITY))
                .when(service).act(eq(ADMIN_ID), eq(ANNOUNCEMENT_ID), any(), any());
        mvc.perform(post("/api/v1/admin/announcements/" + ANNOUNCEMENT_ID + "/actions").principal(adminToken).contentType(MediaType.APPLICATION_JSON)
                        .content(actionBody("DELETE", 1L)))
                .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.code").value("ANNOUNCEMENT_STATUS_INVALID"));
        ArgumentCaptor<ActionInput> unknown = ArgumentCaptor.forClass(ActionInput.class);
        verify(service, times(3)).act(eq(ADMIN_ID), eq(ANNOUNCEMENT_ID), unknown.capture(), any());
        assertEquals(new ActionInput(REQUEST_ID, "DELETE", 1L), unknown.getValue());

        for (Object[] failure : new Object[][]{
                {"ANNOUNCEMENT_NOT_FOUND", "公告不存在", HttpStatus.NOT_FOUND, 404},
                {"ANNOUNCEMENT_REVISION_CONFLICT", "公告已被更新，请刷新后重试", HttpStatus.CONFLICT, 409},
                {"ANNOUNCEMENT_REQUEST_CONFLICT", "请求编号已用于其他公告操作，请生成新编号后重试", HttpStatus.CONFLICT, 409},
                {"ANNOUNCEMENT_STATUS_INVALID", "当前公告状态不支持该操作", HttpStatus.UNPROCESSABLE_ENTITY, 422},
        }) {
            doThrow(new BusinessException((String) failure[0], (String) failure[1], (HttpStatus) failure[2]))
                    .when(service).act(eq(ADMIN_ID), eq(ANNOUNCEMENT_ID), any(), any());
            mvc.perform(post("/api/v1/admin/announcements/" + ANNOUNCEMENT_ID + "/actions").principal(adminToken).contentType(MediaType.APPLICATION_JSON)
                            .content(actionBody("PUBLISH", 1L)))
                    .andExpect(status().is((Integer) failure[3]))
                    .andExpect(jsonPath("$.code").value(failure[0]))
                    .andExpect(jsonPath("$.data").doesNotExist());
        }
    }

    // ---------- 不提供物理删除/非法方法 ----------

    @Test void unsupportedMethodsReturn405WithoutTouchingService() throws Exception {
        for (var request : List.of(
                delete("/api/v1/admin/announcements").principal(adminToken),
                put("/api/v1/admin/announcements").principal(adminToken).contentType(MediaType.APPLICATION_JSON).content(createBody()),
                patch("/api/v1/admin/announcements").principal(adminToken).contentType(MediaType.APPLICATION_JSON).content("{}"),
                post("/api/v1/admin/announcements/" + ANNOUNCEMENT_ID).principal(adminToken).contentType(MediaType.APPLICATION_JSON).content("{}"),
                patch("/api/v1/admin/announcements/" + ANNOUNCEMENT_ID).principal(adminToken).contentType(MediaType.APPLICATION_JSON).content("{}"),
                delete("/api/v1/admin/announcements/" + ANNOUNCEMENT_ID).principal(adminToken),
                get("/api/v1/admin/announcements/" + ANNOUNCEMENT_ID + "/actions").principal(adminToken),
                put("/api/v1/admin/announcements/" + ANNOUNCEMENT_ID + "/actions").principal(adminToken).contentType(MediaType.APPLICATION_JSON).content(actionBody("PUBLISH", 1L)),
                patch("/api/v1/admin/announcements/" + ANNOUNCEMENT_ID + "/actions").principal(adminToken).contentType(MediaType.APPLICATION_JSON).content("{}"),
                delete("/api/v1/admin/announcements/" + ANNOUNCEMENT_ID + "/actions").principal(adminToken))) {
            mvc.perform(request).andExpect(status().isMethodNotAllowed())
                    .andExpect(jsonPath("$.code").value("METHOD_NOT_ALLOWED"))
                    .andExpect(jsonPath("$.data").doesNotExist());
        }
        verifyNoInteractions(service);
    }

    // ---------- 响应白名单 ----------

    @Test void responsesExposeOnlyWhitelistedFields() throws Exception {
        AnnouncementDetail detail = new AnnouncementDetail(announcement("PUBLISHED", 2),
                List.of(action("CREATE", null, "DRAFT", REQUEST_ID.toString()), action("PUBLISH", "DRAFT", "PUBLISHED", "trace-publish-0001")));
        doReturn(detail).when(service).getAdmin(ADMIN_ID, ANNOUNCEMENT_ID);
        doReturn(new PublishedAnnouncementList(List.of(published()))).when(service).listPublished(USER_ID);

        mvc.perform(get("/api/v1/admin/announcements/" + ANNOUNCEMENT_ID).principal(adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.announcement.email").doesNotExist())
                .andExpect(jsonPath("$.data.announcement.password").doesNotExist())
                .andExpect(jsonPath("$.data.announcement.passwordHash").doesNotExist())
                .andExpect(jsonPath("$.data.announcement.requestHash").doesNotExist())
                .andExpect(jsonPath("$.data.actions[0].requestHash").doesNotExist())
                .andExpect(jsonPath("$.data.actions[0].traceId").exists())
                .andExpect(jsonPath("$.data.actions[0].requestId").value(REQUEST_ID.toString()));
        mvc.perform(get("/api/v1/announcements").principal(userToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].createdBy").doesNotExist())
                .andExpect(jsonPath("$.data.items[0].requestHash").doesNotExist())
                .andExpect(jsonPath("$.data.items[0].status").doesNotExist());
    }
}
