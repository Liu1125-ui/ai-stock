package com.aistock.market.quotation;

import com.aistock.common.ApiResponse;
import com.aistock.common.BusinessException;
import com.aistock.common.TraceIds;
import jakarta.servlet.http.HttpServletRequest;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

/**
 * 内部只读当前行业分类映射：GET /internal/v1/market/industry?ids=SH600030,...
 * 服务令牌由 CandidateRequestFilter 统一校验；只读当前快照，不写库、不经网关、不重算历史成员。
 */
@RestController
public class IndustryController {
    private static final String INSTRUMENT = "(SH|SZ)[0-9]{6}";
    private final IndustryMapping mapping;

    public IndustryController(IndustryMapping mapping) {
        this.mapping = mapping;
    }

    @GetMapping("/internal/v1/market/industry")
    public ApiResponse<IndustryMapping.Snapshot> industry(@RequestParam(required = false) String ids,
            HttpServletRequest request, @RequestHeader(value = "X-Trace-Id", required = false) String trace) {
        if (!request.getParameterMap().keySet().equals(Set.of("ids"))
                || request.getParameterMap().values().stream().anyMatch(values -> values.length != 1))
            throw invalid();
        return ApiResponse.success(mapping.snapshot(parse(ids)), TraceIds.normalize(trace));
    }

    static List<String> parse(String ids) {
        if (ids == null || ids.isBlank()) throw invalid();
        String[] parts = ids.split(",", -1);
        if (parts.length < 1 || parts.length > 100) throw invalid();
        Set<String> seen = new HashSet<>();
        List<String> out = new ArrayList<>(parts.length);
        for (String part : parts) {
            if (part == null || !part.matches(INSTRUMENT) || !seen.add(part)) throw invalid();
            out.add(part);
        }
        return List.copyOf(out);
    }

    private static BusinessException invalid() {
        return new BusinessException("VALIDATION_FAILED", "ids 必须为 1–100 个不重复的沪深证券代码，逗号分隔", HttpStatus.BAD_REQUEST);
    }
}
