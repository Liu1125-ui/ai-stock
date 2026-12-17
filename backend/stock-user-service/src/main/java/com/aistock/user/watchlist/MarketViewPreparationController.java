package com.aistock.user.watchlist;

import com.aistock.common.ApiResponse;
import com.aistock.common.BusinessException;
import com.aistock.common.TraceIds;
import com.aistock.user.session.Identity;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class MarketViewPreparationController {
    private final MarketViewPreparation preparation;

    public MarketViewPreparationController(MarketViewPreparation preparation) {
        this.preparation = preparation;
    }

    @PostMapping("/api/v1/users/me/watchlist/daily-preparation")
    public ApiResponse<Map<String,String>> prepare(Authentication auth, @RequestBody Map<String,Object> body,
            @RequestHeader(value = "X-Trace-Id", required = false) String trace) {
        if (auth == null || !(auth.getPrincipal() instanceof Identity owner)) {
            throw new BusinessException("AUTH_REQUIRED", "请先登录", HttpStatus.UNAUTHORIZED);
        }
        if (body == null || body.size() != 1 || !(body.get("instrumentId") instanceof String id)) {
            throw new BusinessException("VALIDATION_FAILED", "只接受证券代码", HttpStatus.BAD_REQUEST);
        }
        return ApiResponse.success(Map.of("state", preparation.prepare(owner,id)), TraceIds.normalize(trace));
    }
}
