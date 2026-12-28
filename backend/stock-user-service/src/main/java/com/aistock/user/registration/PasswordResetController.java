package com.aistock.user.registration;

import com.aistock.common.ApiResponse;
import com.aistock.common.ClientSources;
import com.aistock.common.TraceIds;
import jakarta.servlet.http.HttpServletRequest;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/auth")
public class PasswordResetController {
    public record RequestInput(String email) {
        @Override public String toString() { return "RequestInput[redacted]"; }
    }
    public record ConfirmInput(UUID challengeId, String code, String password) {
        @Override public String toString() { return "ConfirmInput[redacted]"; }
    }
    private final PasswordResetService service;
    @Value("${aistock.internal.token:}") private String serviceToken = "";

    public PasswordResetController(PasswordResetService service) {
        this.service = service;
    }

    @PostMapping("/password-reset-challenges")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public ApiResponse<PasswordResetService.RequestView> request(@RequestBody RequestInput input, HttpServletRequest request) {
        var source = ClientSources.user(request, serviceToken);
        return ApiResponse.success(service.request(input == null ? null : input.email(), source),
                TraceIds.normalize(request.getHeader("X-Trace-Id")));
    }

    @PostMapping("/password-reset")
    public ApiResponse<Void> confirm(@RequestBody ConfirmInput input, HttpServletRequest request) {
        var source = ClientSources.user(request, serviceToken);
        if (input == null) throw new com.aistock.common.BusinessException("VALIDATION_FAILED", "请输入有效的重置信息", HttpStatus.BAD_REQUEST);
        service.confirm(input.challengeId(), input.code(), input.password(), source);
        return ApiResponse.success(null, TraceIds.normalize(request.getHeader("X-Trace-Id")));
    }
}
