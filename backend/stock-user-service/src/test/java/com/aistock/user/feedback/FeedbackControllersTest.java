package com.aistock.user.feedback;

import static com.aistock.user.feedback.FeedbackRecords.*;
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

/** G 批 36 控制器：会话身份、管理员角色、严格 JSON、query 约束、trace 回退与错误映射。 */
class FeedbackControllersTest {
    private static final UUID OWNER_ID = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID ADMIN_ID = UUID.fromString("22222222-2222-2222-2222-222222222222");
    private static final UUID OTHER_ID = UUID.fromString("33333333-3333-3333-3333-333333333333");
    private static final UUID TICKET_ID = UUID.fromString("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa");
    private static final UUID REQUEST_ID = UUID.fromString("bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb");
    private static final UUID MESSAGE_ID = UUID.fromString("cccccccc-cccc-cccc-cccc-cccccccccccc");
    private static final UUID ACTION_ID = UUID.fromString("dddddddd-dddd-dddd-dddd-dddddddddddd");
    private static final Instant AT = Instant.parse("2026-09-30T00:00:00Z");

    private final ObjectMapper json = new ObjectMapper().findAndRegisterModules().disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
    private final UsernamePasswordAuthenticationToken userToken = token(OWNER_ID, "USER");
    private final UsernamePasswordAuthenticationToken adminToken = token(ADMIN_ID, "ADMIN");
    private final UsernamePasswordAuthenticationToken otherToken = token(OTHER_ID, "USER");
    private FeedbackService service;
    private MockMvc mvc;

    private static UsernamePasswordAuthenticationToken token(UUID userId, String role) {
        return new UsernamePasswordAuthenticationToken(new Identity(userId, role, false, 1), null, List.of());
    }

    @BeforeEach void setup() {
        service = mock(FeedbackService.class);
        mvc = MockMvcBuilders.standaloneSetup(new FeedbackController(service, json), new AdminFeedbackController(service, json))
                .setControllerAdvice(new ApiExceptionHandler())
                .setMessageConverters(new MappingJackson2HttpMessageConverter(json))
                .setCustomArgumentResolvers(new HandlerMethodArgumentResolver() {
                    @Override public boolean supportsParameter(MethodParameter parameter) { return Authentication.class.isAssignableFrom(parameter.getParameterType()); }
                    @Override public Object resolveArgument(MethodParameter parameter, ModelAndViewContainer container, NativeWebRequest request, WebDataBinderFactory binder) { return request.getUserPrincipal(); }
                }).build();
    }

    private static FeedbackTicket ticket(String status, long revision) {
        return new FeedbackTicket(TICKET_ID, OWNER_ID, "无法查看自选列表", "BUG", status, revision, AT, AT, "CLOSED".equals(status) ? AT.plusSeconds(60) : null);
    }
    private static FeedbackMessage message(UUID author, String role, String body) {
        return new FeedbackMessage(MESSAGE_ID, TICKET_ID, author, role, body, AT);
    }
    private static FeedbackAction action(String actorRole, String action, String from, String to, String trace) {
        return new FeedbackAction(ACTION_ID, TICKET_ID, "ADMIN".equals(actorRole) ? ADMIN_ID : OWNER_ID, actorRole, action, from, to,
                trace, REQUEST_ID, AT);
    }
    private static FeedbackDetail detail() {
        return new FeedbackDetail(ticket("OPEN", 1), List.of(message(OWNER_ID, "USER", "无法查看自选列表")));
    }
    private static AdminFeedbackDetail adminDetail() {
        return new AdminFeedbackDetail(ticket("ACCEPTED", 2), List.of(message(OWNER_ID, "USER", "无法查看自选列表")),
                List.of(action("USER", "CREATE", null, "OPEN", REQUEST_ID.toString()), action("ADMIN", "ACCEPT", "OPEN", "ACCEPTED", "trace-0001")));
    }

    private static String createBody(String requestId, String subject, String category, String body) {
        return "{\"requestId\":\"" + requestId + "\",\"subject\":\"" + subject + "\",\"category\":\"" + category + "\",\"body\":\"" + body + "\"}";
    }
    private static String actionBody(String requestId, String action, String body, long revision) {
        return "{\"requestId\":\"" + requestId + "\",\"action\":\"" + action + "\",\"body\":\"" + body + "\",\"expectedRevision\":" + revision + "}";
    }
    private static String actionBody(String requestId, String action, long revision) {
        return "{\"requestId\":\"" + requestId + "\",\"action\":\"" + action + "\",\"expectedRevision\":" + revision + "}";
    }

    // ---------- 用户查询 ----------

    @Test void userListAndDetailUseSessionIdentityOnly() throws Exception {
        doReturn(new FeedbackList(List.of(ticket("OPEN", 1)))).when(service).listMine(OWNER_ID);
        doReturn(detail()).when(service).getMine(OWNER_ID, TICKET_ID);

        mvc.perform(get("/api/v1/feedback").principal(userToken).header("X-Trace-Id", "trace-0001"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.code").value("OK"))
                .andExpect(jsonPath("$.traceId").value("trace-0001"))
                .andExpect(jsonPath("$.data.items[0].ticketId").value(TICKET_ID.toString()))
                .andExpect(jsonPath("$.data.items[0].subject").value("无法查看自选列表"))
                .andExpect(jsonPath("$.data.items[0].category").value("BUG"))
                .andExpect(jsonPath("$.data.items[0].status").value("OPEN"))
                .andExpect(jsonPath("$.data.items[0].revision").value(1))
                .andExpect(jsonPath("$.data.items[0].ownerId").value(OWNER_ID.toString()));
        mvc.perform(get("/api/v1/feedback/" + TICKET_ID).principal(userToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.ticket.ticketId").value(TICKET_ID.toString()))
                .andExpect(jsonPath("$.data.messages[0].messageId").value(MESSAGE_ID.toString()))
                .andExpect(jsonPath("$.data.messages[0].authorRole").value("USER"))
                .andExpect(jsonPath("$.data.messages[0].body").value("无法查看自选列表"))
                // 普通用户详情不返回操作历史（操作历史仅管理员可见）。
                .andExpect(jsonPath("$.data.actions").doesNotExist());
        verify(service).listMine(OWNER_ID);
        verify(service).getMine(OWNER_ID, TICKET_ID);

        // 未认证、伪造 query 参数与非法路径。
        mvc.perform(get("/api/v1/feedback")).andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("AUTH_REQUIRED"));
        mvc.perform(get("/api/v1/feedback/" + TICKET_ID)).andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("AUTH_REQUIRED"));
        mvc.perform(get("/api/v1/feedback").principal(userToken).queryParam("userId", "forged"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        mvc.perform(get("/api/v1/feedback/" + TICKET_ID).principal(userToken).queryParam("x", "1"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        mvc.perform(get("/api/v1/feedback/" + TICKET_ID.toString().toUpperCase()).principal(userToken))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        mvc.perform(get("/api/v1/feedback/not-a-uuid").principal(userToken))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        // 非法路径/query 不触达服务层：仅上面的合法一次调用。
        verify(service, times(1)).getMine(eq(OWNER_ID), any());

        // 非本人/不存在由服务层统一 404 FEEDBACK_NOT_FOUND，控制器不区分。
        doThrow(new BusinessException("FEEDBACK_NOT_FOUND", "反馈工单不存在或不属于当前账号", HttpStatus.NOT_FOUND))
                .when(service).getMine(OTHER_ID, TICKET_ID);
        mvc.perform(get("/api/v1/feedback/" + TICKET_ID).principal(otherToken))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("FEEDBACK_NOT_FOUND"))
                .andExpect(jsonPath("$.data").doesNotExist());
    }

    // ---------- 创建 ----------

    @Test void createValidatesStrictJsonAndUsesTraceFallback() throws Exception {
        doReturn(detail()).when(service).create(eq(OWNER_ID), any(), any());

        mvc.perform(post("/api/v1/feedback").principal(userToken).header("X-Trace-Id", "trace-0001")
                        .contentType(MediaType.APPLICATION_JSON).content(createBody(REQUEST_ID.toString(), "无法查看自选列表", "BUG", "详情\\n第二行")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.code").value("OK"))
                .andExpect(jsonPath("$.traceId").value("trace-0001"))
                .andExpect(jsonPath("$.data.ticket.ticketId").value(TICKET_ID.toString()));
        ArgumentCaptor<CreateInput> input = ArgumentCaptor.forClass(CreateInput.class);
        verify(service).create(eq(OWNER_ID), input.capture(), eq("trace-0001"));
        assertEquals(new CreateInput(REQUEST_ID, "无法查看自选列表", "BUG", "详情\n第二行"), input.getValue());

        // 缺省 X-Trace-Id：动作记录与响应 traceId 都回退为 requestId；非法 X-Trace-Id 同样回退。
        mvc.perform(post("/api/v1/feedback").principal(userToken).contentType(MediaType.APPLICATION_JSON)
                        .content(createBody(REQUEST_ID.toString(), "主题", "OTHER", "正文")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.traceId").value(REQUEST_ID.toString()));
        mvc.perform(post("/api/v1/feedback").principal(userToken).header("X-Trace-Id", "bad trace!").contentType(MediaType.APPLICATION_JSON)
                        .content(createBody(REQUEST_ID.toString(), "主题", "OTHER", "正文")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.traceId").value(REQUEST_ID.toString()));
        ArgumentCaptor<String> headers = ArgumentCaptor.forClass(String.class);
        verify(service, times(3)).create(eq(OWNER_ID), any(), headers.capture());
        assertEquals("trace-0001", headers.getAllValues().get(0));
        assertNull(headers.getAllValues().get(1));
        assertEquals("bad trace!", headers.getAllValues().get(2));

        // 未认证、query、严格 JSON（缺字段/多字段/重复键/尾随/类型/规范 UUID/注入用户 ID）。
        mvc.perform(post("/api/v1/feedback").contentType(MediaType.APPLICATION_JSON)
                        .content(createBody(REQUEST_ID.toString(), "主题", "BUG", "正文")))
                .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("AUTH_REQUIRED"));
        mvc.perform(post("/api/v1/feedback").principal(userToken).queryParam("x", "1").contentType(MediaType.APPLICATION_JSON)
                        .content(createBody(REQUEST_ID.toString(), "主题", "BUG", "正文")))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        String valid = createBody(REQUEST_ID.toString(), "主题", "BUG", "正文");
        for (String body : new String[]{
                "{}", "", "   ", "[]", "null",
                valid.replace("\"subject\":\"主题\",", ""),
                valid.replace(",\"category\":\"BUG\"", ""),
                valid.replace(",\"body\":\"正文\"", ""),
                valid.replace("\"requestId\":\"" + REQUEST_ID + "\",", ""),
                valid.replace("\"category\":\"BUG\"", "\"category\":\"BUG\",\"extra\":1"),
                valid.replace("\"category\":\"BUG\"", "\"category\":\"BUG\",\"userId\":\"" + OTHER_ID + "\""),
                valid.replace("\"subject\":\"主题\"", "\"subject\":123"),
                valid.replace("\"body\":\"正文\"", "\"body\":[]"),
                valid.replace("\"requestId\":\"" + REQUEST_ID + "\"", "\"requestId\":\"" + REQUEST_ID.toString().toUpperCase() + "\""),
                valid.replace("\"requestId\":\"" + REQUEST_ID + "\"", "\"requestId\":\"1-1-1-1-1\""),
                valid.replace("\"requestId\":\"" + REQUEST_ID + "\"", "\"requestId\":\"not-a-uuid\""),
                valid.replace("{\"requestId\"", "{\"requestId\":\"" + REQUEST_ID + "\",\"requestId\""),
                valid + " trailing",
        }) {
            mvc.perform(post("/api/v1/feedback").principal(userToken).contentType(MediaType.APPLICATION_JSON).content(body))
                    .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        }
        // 请求体大小上限。
        mvc.perform(post("/api/v1/feedback").principal(userToken).contentType(MediaType.APPLICATION_JSON)
                        .content(createBody(REQUEST_ID.toString(), "主题", "BUG", "x".repeat(17000))))
                .andExpect(status().isPayloadTooLarge()).andExpect(jsonPath("$.code").value("PAYLOAD_TOO_LARGE"));
        // 内容级校验交给服务层（422），控制器不吞掉错误码。
        doThrow(new BusinessException("FEEDBACK_INPUT_INVALID", "主题须为 1 至 120 个字符且不能包含控制字符", HttpStatus.UNPROCESSABLE_ENTITY))
                .when(service).create(eq(OWNER_ID), any(), any());
        mvc.perform(post("/api/v1/feedback").principal(userToken).contentType(MediaType.APPLICATION_JSON)
                        .content(createBody(REQUEST_ID.toString(), "主题", "BUG", "正文")))
                .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.code").value("FEEDBACK_INPUT_INVALID"));
        doThrow(new BusinessException("FEEDBACK_REQUEST_CONFLICT", "请求编号已用于其他反馈操作", HttpStatus.CONFLICT))
                .when(service).create(eq(OWNER_ID), any(), any());
        mvc.perform(post("/api/v1/feedback").principal(userToken).contentType(MediaType.APPLICATION_JSON)
                        .content(createBody(REQUEST_ID.toString(), "主题", "BUG", "正文")))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("FEEDBACK_REQUEST_CONFLICT"));
        // 3 次成功 + 422 + 409；会话身份来自认证对象，不读取 body 中的用户 ID。
        verify(service, times(5)).create(eq(OWNER_ID), any(), any());
    }

    // ---------- 用户动作 ----------

    @Test void userActionsParseStrictBodiesAndMapFailures() throws Exception {
        doReturn(detail()).when(service).userAction(eq(OWNER_ID), eq(TICKET_ID), any(), any());

        mvc.perform(post("/api/v1/feedback/" + TICKET_ID + "/actions").principal(userToken).header("X-Trace-Id", "trace-0001")
                        .contentType(MediaType.APPLICATION_JSON).content(actionBody(REQUEST_ID.toString(), "REPLY", "补充说明", 1)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.traceId").value("trace-0001"))
                .andExpect(jsonPath("$.data.ticket.ticketId").value(TICKET_ID.toString()));
        ArgumentCaptor<ActionInput> reply = ArgumentCaptor.forClass(ActionInput.class);
        verify(service).userAction(eq(OWNER_ID), eq(TICKET_ID), reply.capture(), eq("trace-0001"));
        assertEquals(new ActionInput(REQUEST_ID, "REPLY", "补充说明", 1), reply.getValue());

        // CLOSE/REOPEN 不携带 body（缺省或显式 null）；无 X-Trace-Id 时响应 traceId 回退 requestId。
        mvc.perform(post("/api/v1/feedback/" + TICKET_ID + "/actions").principal(userToken).contentType(MediaType.APPLICATION_JSON)
                        .content(actionBody(REQUEST_ID.toString(), "CLOSE", 2)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.traceId").value(REQUEST_ID.toString()));
        mvc.perform(post("/api/v1/feedback/" + TICKET_ID + "/actions").principal(userToken).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"requestId\":\"" + REQUEST_ID + "\",\"action\":\"REOPEN\",\"body\":null,\"expectedRevision\":3}"))
                .andExpect(status().isOk());
        ArgumentCaptor<ActionInput> actions = ArgumentCaptor.forClass(ActionInput.class);
        verify(service, times(3)).userAction(eq(OWNER_ID), eq(TICKET_ID), actions.capture(), any());
        assertEquals(new ActionInput(REQUEST_ID, "CLOSE", null, 2), actions.getAllValues().get(1));
        assertEquals(new ActionInput(REQUEST_ID, "REOPEN", null, 3), actions.getAllValues().get(2));

        // 未认证、query、路径与严格 JSON。
        mvc.perform(post("/api/v1/feedback/" + TICKET_ID + "/actions").contentType(MediaType.APPLICATION_JSON)
                        .content(actionBody(REQUEST_ID.toString(), "CLOSE", 1)))
                .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("AUTH_REQUIRED"));
        mvc.perform(post("/api/v1/feedback/" + TICKET_ID + "/actions").principal(userToken).queryParam("x", "1")
                        .contentType(MediaType.APPLICATION_JSON).content(actionBody(REQUEST_ID.toString(), "CLOSE", 1)))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        mvc.perform(post("/api/v1/feedback/" + TICKET_ID.toString().toUpperCase() + "/actions").principal(userToken)
                        .contentType(MediaType.APPLICATION_JSON).content(actionBody(REQUEST_ID.toString(), "CLOSE", 1)))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        String valid = actionBody(REQUEST_ID.toString(), "REPLY", "补充", 1);
        for (String body : new String[]{
                "{}", "", "[]", "null",
                actionBody(REQUEST_ID.toString(), "CLOSE", 1).replace(",\"expectedRevision\":1", ""),
                actionBody(REQUEST_ID.toString(), "CLOSE", 1).replace("\"requestId\":\"" + REQUEST_ID + "\",", ""),
                actionBody(REQUEST_ID.toString(), "CLOSE", 1).replace("\"action\":\"CLOSE\",", ""),
                actionBody(REQUEST_ID.toString(), "CLOSE", 1).replace("\"expectedRevision\":1", "\"expectedRevision\":\"1\""),
                actionBody(REQUEST_ID.toString(), "CLOSE", 1).replace("\"expectedRevision\":1", "\"expectedRevision\":1.0"),
                actionBody(REQUEST_ID.toString(), "CLOSE", 1).replace("\"expectedRevision\":1", "\"expectedRevision\":-1"),
                actionBody(REQUEST_ID.toString(), "CLOSE", 1).replace("\"expectedRevision\":1", "\"expectedRevision\":null"),
                actionBody(REQUEST_ID.toString(), "CLOSE", 1).replace("\"expectedRevision\":1", "\"expectedRevision\":9223372036854775808"),
                valid.replace("\"body\":\"补充\"", "\"body\":123"),
                valid.replace("\"action\":\"REPLY\"", "\"action\":\"REPLY\",\"extra\":1"),
                valid.replace("\"body\":\"补充\"", "\"body\":\"补充\",\"userId\":\"" + OTHER_ID + "\""),
                valid.replace("\"requestId\":\"" + REQUEST_ID + "\"", "\"requestId\":\"bad\""),
                valid.replace("{\"requestId\"", "{\"requestId\":\"" + REQUEST_ID + "\",\"requestId\""),
                valid + " trailing",
        }) {
            mvc.perform(post("/api/v1/feedback/" + TICKET_ID + "/actions").principal(userToken).contentType(MediaType.APPLICATION_JSON).content(body))
                    .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        }
        mvc.perform(post("/api/v1/feedback/" + TICKET_ID + "/actions").principal(userToken).contentType(MediaType.APPLICATION_JSON)
                        .content(valid + " ".repeat(17000)))
                .andExpect(status().isPayloadTooLarge()).andExpect(jsonPath("$.code").value("PAYLOAD_TOO_LARGE"));
        verify(service, times(3)).userAction(eq(OWNER_ID), eq(TICKET_ID), any(), any());

        // 业务错误映射：404 非本人/不存在、409 版本冲突、422 状态非法与输入非法、409 请求编号冲突、403 权限。
        for (Object[] failure : new Object[][]{
                {"FEEDBACK_NOT_FOUND", "反馈工单不存在或不属于当前账号", HttpStatus.NOT_FOUND, 404},
                {"FEEDBACK_REVISION_CONFLICT", "工单已被更新，请刷新后重试", HttpStatus.CONFLICT, 409},
                {"FEEDBACK_STATUS_INVALID", "当前工单状态不支持该操作", HttpStatus.UNPROCESSABLE_ENTITY, 422},
                {"FEEDBACK_INPUT_INVALID", "正文须为 1 至 2000 个字符", HttpStatus.UNPROCESSABLE_ENTITY, 422},
                {"FEEDBACK_REQUEST_CONFLICT", "请求编号已用于其他反馈操作", HttpStatus.CONFLICT, 409},
        }) {
            doThrow(new BusinessException((String) failure[0], (String) failure[1], (HttpStatus) failure[2]))
                    .when(service).userAction(eq(OWNER_ID), eq(TICKET_ID), any(), any());
            mvc.perform(post("/api/v1/feedback/" + TICKET_ID + "/actions").principal(userToken).contentType(MediaType.APPLICATION_JSON)
                            .content(actionBody(REQUEST_ID.toString(), "REPLY", "补充", 1)))
                    .andExpect(status().is((Integer) failure[3]))
                    .andExpect(jsonPath("$.code").value(failure[0]))
                    .andExpect(jsonPath("$.data").doesNotExist());
        }
    }

    // ---------- 管理员接口 ----------

    @Test void adminListRequiresAdminRoleAndStrictStatusQuery() throws Exception {
        doReturn(new FeedbackList(List.of(ticket("OPEN", 1)))).when(service).listAll(ADMIN_ID, null);
        doReturn(new FeedbackList(List.of(ticket("ACCEPTED", 2)))).when(service).listAll(ADMIN_ID, "ACCEPTED");

        mvc.perform(get("/api/v1/admin/feedback").principal(adminToken).header("X-Trace-Id", "trace-admin1"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.traceId").value("trace-admin1"))
                .andExpect(jsonPath("$.data.items[0].ticketId").value(TICKET_ID.toString()))
                .andExpect(jsonPath("$.data.items[0].ownerId").value(OWNER_ID.toString()));
        mvc.perform(get("/api/v1/admin/feedback").principal(adminToken).queryParam("status", "ACCEPTED"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.items[0].status").value("ACCEPTED"));
        verify(service).listAll(ADMIN_ID, null);
        verify(service).listAll(ADMIN_ID, "ACCEPTED");

        // 未认证 401、普通用户 403（先于 query/body 解析）。
        mvc.perform(get("/api/v1/admin/feedback")).andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("AUTH_REQUIRED"));
        mvc.perform(get("/api/v1/admin/feedback").principal(userToken)).andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
        mvc.perform(get("/api/v1/admin/feedback").principal(userToken).queryParam("status", "BAD"))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
        mvc.perform(get("/api/v1/admin/feedback").principal(otherToken)).andExpect(status().isForbidden());

        // 仅单个 status 查询参数；非法值、空值、重复值、未知参数一律 400。
        mvc.perform(get("/api/v1/admin/feedback").principal(adminToken).queryParam("status", "PENDING"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        mvc.perform(get("/api/v1/admin/feedback").principal(adminToken).queryParam("status", "open"))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/api/v1/admin/feedback").principal(adminToken).queryParam("status", ""))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/api/v1/admin/feedback").principal(adminToken).queryParam("status", "OPEN", "status", "CLOSED"))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/api/v1/admin/feedback").principal(adminToken).queryParam("page", "2"))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/api/v1/admin/feedback").principal(adminToken).queryParam("status", "OPEN").queryParam("x", "1"))
                .andExpect(status().isBadRequest());
        verify(service, times(2)).listAll(eq(ADMIN_ID), any());
    }

    @Test void adminDetailAndActionsExposeTraceHistoryOnlyToAdmin() throws Exception {
        doReturn(adminDetail()).when(service).getAdmin(ADMIN_ID, TICKET_ID);
        doReturn(adminDetail()).when(service).adminAction(eq(ADMIN_ID), eq(TICKET_ID), any(), any());

        mvc.perform(get("/api/v1/admin/feedback/" + TICKET_ID).principal(adminToken).header("X-Trace-Id", "trace-admin2"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.traceId").value("trace-admin2"))
                .andExpect(jsonPath("$.data.ticket.status").value("ACCEPTED"))
                .andExpect(jsonPath("$.data.messages[0].body").value("无法查看自选列表"))
                .andExpect(jsonPath("$.data.actions[0].action").value("CREATE"))
                .andExpect(jsonPath("$.data.actions[0].actorRole").value("USER"))
                .andExpect(jsonPath("$.data.actions[0].fromStatus").doesNotExist())
                .andExpect(jsonPath("$.data.actions[1].action").value("ACCEPT"))
                .andExpect(jsonPath("$.data.actions[1].actorId").value(ADMIN_ID.toString()))
                .andExpect(jsonPath("$.data.actions[1].actorRole").value("ADMIN"))
                .andExpect(jsonPath("$.data.actions[1].fromStatus").value("OPEN"))
                .andExpect(jsonPath("$.data.actions[1].toStatus").value("ACCEPTED"))
                .andExpect(jsonPath("$.data.actions[1].traceId").value("trace-0001"))
                .andExpect(jsonPath("$.data.actions[1].createdAt").value("2026-09-30T00:00:00Z"));

        // 受理：无 body；带合法 X-Trace-Id 时响应 traceId 为请求头值。
        mvc.perform(post("/api/v1/admin/feedback/" + TICKET_ID + "/actions").principal(adminToken).header("X-Trace-Id", "trace-admin3")
                        .contentType(MediaType.APPLICATION_JSON).content(actionBody(REQUEST_ID.toString(), "ACCEPT", 1)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.traceId").value("trace-admin3"))
                .andExpect(jsonPath("$.data.actions[1].traceId").value("trace-0001"));
        ArgumentCaptor<ActionInput> input = ArgumentCaptor.forClass(ActionInput.class);
        verify(service).adminAction(eq(ADMIN_ID), eq(TICKET_ID), input.capture(), eq("trace-admin3"));
        assertEquals(new ActionInput(REQUEST_ID, "ACCEPT", null, 1), input.getValue());

        // 管理员回复：body 必填并由服务层校验；缺省 trace 回退 requestId。
        mvc.perform(post("/api/v1/admin/feedback/" + TICKET_ID + "/actions").principal(adminToken).contentType(MediaType.APPLICATION_JSON)
                        .content(actionBody(REQUEST_ID.toString(), "REPLY", "已受理并回复", 2)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.traceId").value(REQUEST_ID.toString()));
        verify(service, times(2)).adminAction(eq(ADMIN_ID), eq(TICKET_ID), any(), any());

        // 未认证 401、普通用户 403、路径/query/JSON 严格校验。
        mvc.perform(get("/api/v1/admin/feedback/" + TICKET_ID)).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/admin/feedback/" + TICKET_ID).principal(userToken)).andExpect(status().isForbidden());
        mvc.perform(post("/api/v1/admin/feedback/" + TICKET_ID + "/actions").principal(userToken).contentType(MediaType.APPLICATION_JSON)
                        .content(actionBody(REQUEST_ID.toString(), "ACCEPT", 1)))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
        mvc.perform(get("/api/v1/admin/feedback/not-a-uuid").principal(adminToken))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        mvc.perform(get("/api/v1/admin/feedback/" + TICKET_ID).principal(adminToken).queryParam("x", "1"))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/api/v1/admin/feedback/" + TICKET_ID + "/actions").principal(adminToken).queryParam("x", "1")
                        .contentType(MediaType.APPLICATION_JSON).content(actionBody(REQUEST_ID.toString(), "ACCEPT", 1)))
                .andExpect(status().isBadRequest());
        for (String body : new String[]{
                "{}", "", "[]", "null",
                actionBody(REQUEST_ID.toString(), "ACCEPT", 1).replace(",\"expectedRevision\":1", ""),
                actionBody(REQUEST_ID.toString(), "ACCEPT", 1).replace("\"action\":\"ACCEPT\",", ""),
                actionBody(REQUEST_ID.toString(), "ACCEPT", 1).replace("\"expectedRevision\":1", "\"expectedRevision\":-1"),
                actionBody(REQUEST_ID.toString(), "ACCEPT", 1).replace("\"requestId\":\"" + REQUEST_ID + "\"", "\"requestId\":\"bad\""),
                actionBody(REQUEST_ID.toString(), "ACCEPT", 1).replace("}", ",\"role\":\"ADMIN\"}"),
                actionBody(REQUEST_ID.toString(), "ACCEPT", 1) + " trailing",
        }) {
            mvc.perform(post("/api/v1/admin/feedback/" + TICKET_ID + "/actions").principal(adminToken).contentType(MediaType.APPLICATION_JSON).content(body))
                    .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        }
        mvc.perform(post("/api/v1/admin/feedback/" + TICKET_ID + "/actions").principal(adminToken).contentType(MediaType.APPLICATION_JSON)
                        .content(actionBody(REQUEST_ID.toString(), "REPLY", "x".repeat(17000), 2)))
                .andExpect(status().isPayloadTooLarge()).andExpect(jsonPath("$.code").value("PAYLOAD_TOO_LARGE"));

        // 错误映射：管理员不可受理非 OPEN、非管理员 403、不存在 404、版本冲突 409。
        for (Object[] failure : new Object[][]{
                {"FEEDBACK_STATUS_INVALID", "当前工单状态不支持该操作", HttpStatus.UNPROCESSABLE_ENTITY, 422},
                {"FEEDBACK_REVISION_CONFLICT", "工单已被更新，请刷新后重试", HttpStatus.CONFLICT, 409},
                {"FEEDBACK_REQUEST_CONFLICT", "请求编号已用于其他反馈操作", HttpStatus.CONFLICT, 409},
                {"FEEDBACK_NOT_FOUND", "反馈工单不存在或不属于当前账号", HttpStatus.NOT_FOUND, 404},
        }) {
            doThrow(new BusinessException((String) failure[0], (String) failure[1], (HttpStatus) failure[2]))
                    .when(service).adminAction(eq(ADMIN_ID), eq(TICKET_ID), any(), any());
            mvc.perform(post("/api/v1/admin/feedback/" + TICKET_ID + "/actions").principal(adminToken).contentType(MediaType.APPLICATION_JSON)
                            .content(actionBody(REQUEST_ID.toString(), "ACCEPT", 1)))
                    .andExpect(status().is((Integer) failure[3]))
                    .andExpect(jsonPath("$.code").value(failure[0]))
                    .andExpect(jsonPath("$.data").doesNotExist());
        }
        doThrow(new BusinessException("ACCESS_DENIED", "需要管理员权限", HttpStatus.FORBIDDEN)).when(service).getAdmin(ADMIN_ID, TICKET_ID);
        mvc.perform(get("/api/v1/admin/feedback/" + TICKET_ID).principal(adminToken))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
    }

    @Test void responsesExposeOnlyWhitelistedFields() throws Exception {
        doReturn(adminDetail()).when(service).getAdmin(ADMIN_ID, TICKET_ID);
        doReturn(detail()).when(service).getMine(OWNER_ID, TICKET_ID);
        mvc.perform(get("/api/v1/admin/feedback/" + TICKET_ID).principal(adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.ticket.ownerEmail").doesNotExist())
                .andExpect(jsonPath("$.data.ticket.passwordHash").doesNotExist())
                .andExpect(jsonPath("$.data.messages[0].password").doesNotExist())
                .andExpect(jsonPath("$.data.actions[0].body").doesNotExist())
                .andExpect(jsonPath("$.data.actions[0].traceId").exists())
                .andExpect(jsonPath("$.data.actions[0].requestId").value(REQUEST_ID.toString()));
        mvc.perform(get("/api/v1/feedback/" + TICKET_ID).principal(userToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.ticket.ownerEmail").doesNotExist())
                .andExpect(jsonPath("$.data.actions").doesNotExist());
    }
}
