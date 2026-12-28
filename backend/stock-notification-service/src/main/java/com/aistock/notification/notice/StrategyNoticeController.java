package com.aistock.notification.notice;

import com.aistock.common.ApiResponse;
import com.aistock.common.TraceIds;
import com.aistock.notification.alert.NotificationSecurityFilter;
import com.fasterxml.jackson.databind.JsonNode;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Set;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

/** 策略通知内部投递接口（由 AlertEvaluationTokenFilter 校验 X-Service-Token）及用户读取接口。 */
@RestController
public class StrategyNoticeController {
    private final StrategyNoticeService service;

    public StrategyNoticeController(StrategyNoticeService service) {
        this.service = service;
    }

    @PostMapping("/internal/v1/strategy-notices")
    public ApiResponse<StrategyNoticeService.DeliveryResult> deliver(
            @RequestBody StrategyNoticeService.CreateCommand command,
            @RequestHeader(value = "X-Trace-Id", required = false) String trace) {
        return ApiResponse.success(service.deliver(command), TraceIds.normalize(trace));
    }

    @GetMapping("/api/v1/messages/strategy-notices")
    public ApiResponse<StrategyNoticeService.Page> list(
            @RequestAttribute(NotificationSecurityFilter.OWNER) UUID owner,
            HttpServletRequest request) {
        AccountNoticeController.query(request, Set.of("page", "size", "unreadOnly"));
        String unread = request.getParameter("unreadOnly");
        if (unread != null && !Set.of("true", "false").contains(unread)) throw AccountNoticeService.invalid();
        return AccountNoticeController.ok(
                service.list(owner, AccountNoticeController.page(request, "page", 1),
                        AccountNoticeController.page(request, "size", 20), "true".equals(unread)),
                request);
    }

    @PatchMapping("/api/v1/messages/strategy-notices/{id}/read")
    public ApiResponse<StrategyNoticeService.NoticeView> read(
            @RequestAttribute(NotificationSecurityFilter.OWNER) UUID owner,
            @PathVariable String id,
            @RequestBody JsonNode body,
            HttpServletRequest request) {
        AccountNoticeController.query(request, Set.of());
        if (body == null || !body.isObject() || !body.isEmpty()) throw AccountNoticeService.invalid();
        return AccountNoticeController.ok(service.markRead(owner, AccountNoticeController.uuid(id)), request);
    }
}
