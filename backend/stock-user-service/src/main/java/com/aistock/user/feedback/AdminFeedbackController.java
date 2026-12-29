package com.aistock.user.feedback;

import static com.aistock.user.feedback.FeedbackRecords.*;

import com.aistock.common.ApiResponse;
import com.aistock.common.TraceIds;
import com.aistock.user.session.Identity;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Set;
import java.util.UUID;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

/**
 * G 批 36 管理员反馈接口：仅 ADMIN 会话；列表可按单个 status 过滤，详情返回可追踪操作历史。
 * 路径与 /api/v1/admin/** 的既有 hasRole(ADMIN) 规则一致，控制器与服务层再做角色双校验。
 */
@RestController
@RequestMapping("/api/v1/admin/feedback")
public class AdminFeedbackController {
    private static final Set<String> ACTION_FIELDS = Set.of("requestId", "action", "body", "expectedRevision");
    private static final Set<String> ACTION_REQUIRED = Set.of("requestId", "action", "expectedRevision");

    private final FeedbackService feedback;
    private final ObjectMapper json;

    public AdminFeedbackController(FeedbackService feedback, ObjectMapper mapper) {
        this.feedback = feedback;
        this.json = mapper.copy().enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION).enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
    }

    @GetMapping
    public ApiResponse<FeedbackList> list(Authentication auth, HttpServletRequest request) {
        Identity who = FeedbackHttp.admin(auth);
        String status = FeedbackHttp.filterStatus(request);
        return ApiResponse.success(feedback.listAll(who.userId(), status), TraceIds.normalize(FeedbackHttp.traceHeader(request)));
    }

    @GetMapping("/{ticketId}")
    public ApiResponse<AdminFeedbackDetail> detail(Authentication auth, @PathVariable String ticketId, HttpServletRequest request) {
        Identity who = FeedbackHttp.admin(auth);
        FeedbackHttp.noQuery(request);
        return ApiResponse.success(feedback.getAdmin(who.userId(), FeedbackHttp.parseUuid(ticketId)),
                TraceIds.normalize(FeedbackHttp.traceHeader(request)));
    }

    @PostMapping("/{ticketId}/actions")
    public ApiResponse<AdminFeedbackDetail> act(Authentication auth, @PathVariable String ticketId, HttpServletRequest request) {
        Identity who = FeedbackHttp.admin(auth);
        FeedbackHttp.noQuery(request);
        UUID ticket = FeedbackHttp.parseUuid(ticketId);
        JsonNode node = FeedbackHttp.body(request, json, FeedbackHttp.MAX_BODY_BYTES);
        FeedbackHttp.fields(node, ACTION_FIELDS, ACTION_REQUIRED);
        UUID requestId = FeedbackHttp.uuid(node, "requestId");
        String action = FeedbackHttp.text(node, "action");
        String body = FeedbackHttp.optionalText(node, "body");
        long expectedRevision = FeedbackHttp.expectedRevision(node);
        String traceHeader = FeedbackHttp.traceHeader(request);
        AdminFeedbackDetail detail = feedback.adminAction(who.userId(), ticket, new ActionInput(requestId, action, body, expectedRevision), traceHeader);
        return ApiResponse.success(detail, FeedbackPolicy.trace(traceHeader, requestId));
    }
}
