package com.aistock.user.announcement;

import static com.aistock.user.announcement.AnnouncementRecords.*;

import com.aistock.common.ApiResponse;
import com.aistock.common.BusinessException;
import com.aistock.common.TraceIds;
import com.aistock.user.session.Identity;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

/**
 * H 批 37 管理员公告接口：仅 ADMIN 会话；列表可按单个 status 过滤，详情返回操作历史。
 * 路径与 /api/v1/admin/** 的既有 hasRole(ADMIN) 规则一致，控制器与服务层再做角色双校验。
 * 只提供 GET/POST/PUT，不提供 DELETE；非法方法显式返回 405，公告只用 PUBLISH/OFFLINE 下线。
 */
@RestController
@RequestMapping("/api/v1/admin/announcements")
public class AdminAnnouncementController {
    private static final Set<String> CREATE_FIELDS = Set.of("requestId", "title", "body", "category", "pinned");
    private static final Set<String> UPDATE_FIELDS = Set.of("requestId", "title", "body", "category", "pinned", "expectedRevision");
    private static final Set<String> ACTION_FIELDS = Set.of("requestId", "action", "expectedRevision");

    private final AnnouncementService announcements;
    private final ObjectMapper json;

    public AdminAnnouncementController(AnnouncementService announcements, ObjectMapper mapper) {
        this.announcements = announcements;
        this.json = mapper.copy().enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION).enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
    }

    @GetMapping
    public ApiResponse<AnnouncementList> list(Authentication auth, HttpServletRequest request) {
        Identity who = AnnouncementHttp.admin(auth);
        String status = AnnouncementHttp.filterStatus(request);
        return ApiResponse.success(announcements.listAll(who.userId(), status),
                TraceIds.normalize(AnnouncementHttp.traceHeader(request)));
    }

    @GetMapping("/{announcementId}")
    public ApiResponse<AnnouncementDetail> detail(Authentication auth, @PathVariable String announcementId, HttpServletRequest request) {
        Identity who = AnnouncementHttp.admin(auth);
        AnnouncementHttp.noQuery(request);
        return ApiResponse.success(announcements.getAdmin(who.userId(), AnnouncementHttp.parseUuid(announcementId)),
                TraceIds.normalize(AnnouncementHttp.traceHeader(request)));
    }

    @PostMapping
    public ApiResponse<AnnouncementDetail> create(Authentication auth, HttpServletRequest request) {
        Identity who = AnnouncementHttp.admin(auth);
        AnnouncementHttp.noQuery(request);
        JsonNode node = AnnouncementHttp.body(request, json, AnnouncementHttp.MAX_BODY_BYTES);
        AnnouncementHttp.fields(node, CREATE_FIELDS, CREATE_FIELDS);
        UUID requestId = AnnouncementHttp.uuid(node, "requestId");
        String title = AnnouncementHttp.text(node, "title");
        String body = AnnouncementHttp.text(node, "body");
        String category = AnnouncementHttp.text(node, "category");
        Boolean pinned = AnnouncementHttp.pinned(node);
        String traceHeader = AnnouncementHttp.traceHeader(request);
        AnnouncementDetail detail = announcements.create(who.userId(),
                new CreateInput(requestId, title, body, category, pinned), traceHeader);
        return ApiResponse.success(detail, AnnouncementPolicy.trace(traceHeader, requestId));
    }

    @PutMapping("/{announcementId}")
    public ApiResponse<AnnouncementDetail> update(Authentication auth, @PathVariable String announcementId, HttpServletRequest request) {
        Identity who = AnnouncementHttp.admin(auth);
        AnnouncementHttp.noQuery(request);
        UUID id = AnnouncementHttp.parseUuid(announcementId);
        JsonNode node = AnnouncementHttp.body(request, json, AnnouncementHttp.MAX_BODY_BYTES);
        AnnouncementHttp.fields(node, UPDATE_FIELDS, UPDATE_FIELDS);
        UUID requestId = AnnouncementHttp.uuid(node, "requestId");
        String title = AnnouncementHttp.text(node, "title");
        String body = AnnouncementHttp.text(node, "body");
        String category = AnnouncementHttp.text(node, "category");
        Boolean pinned = AnnouncementHttp.pinned(node);
        long expectedRevision = AnnouncementHttp.expectedRevision(node);
        String traceHeader = AnnouncementHttp.traceHeader(request);
        AnnouncementDetail detail = announcements.update(who.userId(), id,
                new UpdateInput(requestId, title, body, category, pinned, expectedRevision), traceHeader);
        return ApiResponse.success(detail, AnnouncementPolicy.trace(traceHeader, requestId));
    }

    @PostMapping("/{announcementId}/actions")
    public ApiResponse<AnnouncementDetail> act(Authentication auth, @PathVariable String announcementId, HttpServletRequest request) {
        Identity who = AnnouncementHttp.admin(auth);
        AnnouncementHttp.noQuery(request);
        UUID id = AnnouncementHttp.parseUuid(announcementId);
        JsonNode node = AnnouncementHttp.body(request, json, AnnouncementHttp.MAX_BODY_BYTES);
        AnnouncementHttp.fields(node, ACTION_FIELDS, ACTION_FIELDS);
        UUID requestId = AnnouncementHttp.uuid(node, "requestId");
        String action = AnnouncementHttp.text(node, "action");
        long expectedRevision = AnnouncementHttp.expectedRevision(node);
        String traceHeader = AnnouncementHttp.traceHeader(request);
        AnnouncementDetail detail = announcements.act(who.userId(), id,
                new ActionInput(requestId, action, expectedRevision), traceHeader);
        return ApiResponse.success(detail, AnnouncementPolicy.trace(traceHeader, requestId));
    }

    // ---------- 明确拒绝未提供的方法（不提供物理删除/改写集合） ----------

    @RequestMapping(method = {RequestMethod.PUT, RequestMethod.PATCH, RequestMethod.DELETE})
    public ApiResponse<Void> collectionMethodNotAllowed() {
        throw methodNotAllowed();
    }

    @RequestMapping(value = "/{announcementId}", method = {RequestMethod.POST, RequestMethod.PATCH, RequestMethod.DELETE})
    public ApiResponse<Void> itemMethodNotAllowed() {
        throw methodNotAllowed();
    }

    @RequestMapping(value = "/{announcementId}/actions", method = {RequestMethod.GET, RequestMethod.PUT, RequestMethod.PATCH, RequestMethod.DELETE})
    public ApiResponse<Void> actionsMethodNotAllowed() {
        throw methodNotAllowed();
    }

    private static BusinessException methodNotAllowed() {
        return new BusinessException("METHOD_NOT_ALLOWED", "公告接口不支持该方法；不提供物理删除，下线请使用 OFFLINE 动作", HttpStatus.METHOD_NOT_ALLOWED);
    }
}
