package com.aistock.common;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice
public class ApiExceptionHandler {
    @ExceptionHandler(BusinessException.class)
    public ResponseEntity<ApiResponse<Void>> handleBusiness(BusinessException error,
            HttpServletRequest request) {
        String traceId = TraceIds.normalize(request.getHeader("X-Trace-Id"));
        return ResponseEntity.status(error.status())
                .body(ApiResponse.failure(error.code(), error.getMessage(), traceId));
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ApiResponse<Void>> handleUnexpected(Exception error,
            HttpServletRequest request) {
        String traceId = TraceIds.normalize(request.getHeader("X-Trace-Id"));
        return ResponseEntity.internalServerError()
                .body(ApiResponse.failure("INTERNAL_ERROR", "服务暂时不可用", traceId));
    }
}
