package com.aistock.user.strategy;

import com.aistock.common.ApiResponse;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.time.LocalDate;
import java.util.UUID;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;

/** 调用通知服务投递策略触发站内通知与邮件（尊重免打扰与邮箱验证）。 */
@FeignClient(name = "stock-notification-service", contextId = "strategyNoticeClient", url = "${aistock.notification.url:}")
public interface StrategyNoticeClient {
    record CreateCommand(
            String noticeKey,
            UUID ownerId,
            UUID strategyId,
            int strategyVersion,
            UUID signalId,
            String instrumentId,
            LocalDate tradeDate,
            String direction,
            String status,
            String title,
            String body,
            boolean inAppWanted,
            boolean emailWanted,
            boolean quietHoursActive
    ) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    record DeliveryResult(
            UUID noticeId,
            boolean created,
            String inAppStatus,
            String emailStatus,
            String emailNote
    ) {}

    @PostMapping("/internal/v1/strategy-notices")
    ApiResponse<DeliveryResult> deliver(
            @RequestBody CreateCommand command,
            @RequestHeader("X-Service-Token") String token);
}
