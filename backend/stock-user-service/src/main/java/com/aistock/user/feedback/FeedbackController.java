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
 * G 批 36 用户反馈接口：本人会话、严格 JSON、无 query（除管理员列表的 status 外均不接受）。
 * 普通用户只读取/操作自己的工单，非本人统一 404 FEEDBACK_NOT_FOUND。
 */
@RestController
@RequestMapping("/api/v1/feedback")
public class FeedbackController {
    private static final Set<String> CREATE_FIELDS = Set.of("requestId", "subject", "category", "body");
    private static final Set<String> ACTION_FIELDS = Set.of("requestId", "action", "body", "expectedRevision");
    private static final Set<String> ACTION_REQUIRED = Set.of("requestId", "action", "expectedRevision");

    private final FeedbackService feedback;
    private final ObjectMapper json;

    public FeedbackController(FeedbackService feedback, ObjectMapper mapper) {
        this.feedback = feedback;
        this.json = mapper.copy().enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION).enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
    }

    @GetMapping
    public ApiResponse<FeedbackList> list(Authentication auth, HttpServletRequest request) {
        Identity who = FeedbackHttp.owner(auth);
        FeedbackHttp.noQuery(request);
        return ApiResponse.success(feedback.listMine(who.userId()), TraceIds.normalize(FeedbackHttp.traceHeader(request)));
    }

    @PostMapping
    public ApiResponse<FeedbackDetail> create(Authentication auth, HttpServletRequest request) {
        Identity who = FeedbackHttp.owner(auth);
        FeedbackHttp.noQuery(request);
        JsonNode node = FeedbackHttp.body(request, json, FeedbackHttp.MAX_BODY_BYTES);
        FeedbackHttp.exactFields(node, CREATE_FIELDS);
        UUID requestId = FeedbackHttp.uuid(node, "requestId");
        String subject = FeedbackHttp.text(node, "subject");
        String category = FeedbackHttp.text(node, "category");
        String body = FeedbackHttp.text(node, "body");
        String traceHeader = FeedbackHttp.traceHeader(request);
        FeedbackDetail detail = feedback.create(who.userId(), new CreateInput(requestId, subject, category, body), traceHeader);
        return ApiResponse.success(detail, FeedbackPolicy.trace(traceHeader, requestId));
    }

    @GetMapping("/{ticketId}")
    public ApiResponse<FeedbackDetail> detail(Authentication auth, @PathVariable String ticketId, HttpServletRequest request) {
        Identity who = FeedbackHttp.owner(auth);
        FeedbackHttp.noQuery(request);
        return ApiResponse.success(feedback.getMine(who.userId(), FeedbackHttp.parseUuid(ticketId)),
                TraceIds.normalize(FeedbackHttp.traceHeader(request)));
    }

    @PostMapping("/{ticketId}/actions")
    public ApiResponse<FeedbackDetail> act(Authentication auth, @PathVariable String ticketId, HttpServletRequest request) {
        Identity who = FeedbackHttp.owner(auth);
        FeedbackHttp.noQuery(request);
        UUID ticket = FeedbackHttp.parseUuid(ticketId);
        JsonNode node = FeedbackHttp.body(request, json, FeedbackHttp.MAX_BODY_BYTES);
        FeedbackHttp.fields(node, ACTION_FIELDS, ACTION_REQUIRED);
        UUID requestId = FeedbackHttp.uuid(node, "requestId");
        String action = FeedbackHttp.text(node, "action");
        String body = FeedbackHttp.optionalText(node, "body");
        long expectedRevision = FeedbackHttp.expectedRevision(node);
        String traceHeader = FeedbackHttp.traceHeader(request);
        FeedbackDetail detail = feedback.userAction(who.userId(), ticket, new ActionInput(requestId, action, body, expectedRevision), traceHeader);
        return ApiResponse.success(detail, FeedbackPolicy.trace(traceHeader, requestId));
    }
}
