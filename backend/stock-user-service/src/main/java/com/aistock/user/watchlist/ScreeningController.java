package com.aistock.user.watchlist;

import com.aistock.common.ApiResponse;
import com.aistock.common.BusinessException;
import com.aistock.common.TraceIds;
import com.aistock.user.session.Identity;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/users/me")
public class ScreeningController {
    private static final int MAX_BODY_BYTES = 262144;
    private final ScreeningService service;
    private final ObjectMapper json;

    public ScreeningController(ScreeningService service, ObjectMapper mapper) {
        this.service = service;
        this.json = mapper.copy().enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
                .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
    }

    @GetMapping("/screening-plans")
    public ApiResponse<?> plans(Authentication auth, HttpServletRequest request) {
        owner(auth); noQuery(request);
        return ok(service.plans(auth), request);
    }

    @PostMapping("/screening-plans")
    public ApiResponse<?> savePlan(Authentication auth, HttpServletRequest request) {
        owner(auth); noQuery(request);
        var node = body(request, Set.of("planId", "name", "rules", "modelOnly"));
        require(node, "name"); require(node, "rules");
        var input = new ScreeningService.PlanInput(optionalText(node, "planId"), text(node, "name"),
                strings(node, "rules"), optionalBool(node, "modelOnly"));
        return ok(service.savePlan(auth, input), request);
    }

    @PostMapping("/screening-plans/copy")
    public ApiResponse<?> copyPlan(Authentication auth, HttpServletRequest request) {
        owner(auth); noQuery(request);
        var node = body(request, Set.of("planId", "name"));
        return ok(service.copyPlan(auth, new ScreeningService.CopyInput(text(node, "planId"), text(node, "name"))), request);
    }

    @DeleteMapping("/screening-plans/{planId}")
    public ApiResponse<?> deletePlan(Authentication auth, @PathVariable String planId, HttpServletRequest request) {
        owner(auth); noQuery(request);
        service.deletePlan(auth, planId);
        return ok(null, request);
    }

    @PostMapping("/screening-runs")
    public ApiResponse<?> saveRun(Authentication auth, HttpServletRequest request) {
        owner(auth); noQuery(request);
        var node = body(request, Set.of("runId", "planId", "planName", "rules", "modelOnly", "tradeDate",
                "scanned", "participated", "missing", "failed", "hits"));
        for (String required : List.of("runId", "rules", "tradeDate", "scanned", "participated", "missing", "hits")) require(node, required);
        var hitsNode = node.get("hits");
        if (!hitsNode.isArray()) throw malformed();
        List<ScreeningService.Hit> hits = new ArrayList<>();
        for (JsonNode item : hitsNode) {
            if (item == null || !item.isObject()) throw malformed();
            var names = new HashSet<String>();
            item.fieldNames().forEachRemaining(names::add);
            if (!Set.of("id", "name", "rules").containsAll(names) || !names.contains("id") || !names.contains("rules")) throw malformed();
            hits.add(new ScreeningService.Hit(text(item, "id"), optionalText(item, "name"), strings(item, "rules")));
        }
        var input = new ScreeningService.RunInput(text(node, "runId"), optionalText(node, "planId"),
                optionalText(node, "planName"), strings(node, "rules"), optionalBool(node, "modelOnly"),
                text(node, "tradeDate"), integral(node, "scanned"), integral(node, "participated"),
                integral(node, "missing"), optionalIntegral(node, "failed"), hits);
        return ok(service.saveRun(auth, input), request);
    }

    @PostMapping("/screening-runs/list")
    public ApiResponse<?> runs(Authentication auth, HttpServletRequest request) {
        owner(auth); noQuery(request);
        var node = body(request, Set.of("planId", "limit"));
        return ok(service.runs(auth, optionalText(node, "planId"), optionalIntegral(node, "limit")), request);
    }

    @GetMapping("/screening-runs/{runId}")
    public ApiResponse<?> run(Authentication auth, @PathVariable String runId, HttpServletRequest request) {
        owner(auth); noQuery(request);
        return ok(service.runDetail(auth, runId), request);
    }

    @GetMapping("/screening-runs/{from}/compare/{to}")
    public ApiResponse<?> compare(Authentication auth, @PathVariable String from, @PathVariable String to, HttpServletRequest request) {
        owner(auth); noQuery(request);
        return ok(service.compare(auth, from, to), request);
    }

    private JsonNode body(HttpServletRequest request, Set<String> allowed) {
        try {
            byte[] bytes = request.getInputStream().readNBytes(MAX_BODY_BYTES + 1);
            if (bytes.length > MAX_BODY_BYTES) throw new BusinessException("PAYLOAD_TOO_LARGE", "请求体超过大小限制", HttpStatus.PAYLOAD_TOO_LARGE);
            var node = json.readTree(bytes);
            if (node == null || !node.isObject()) throw malformed();
            var names = new HashSet<String>();
            node.fieldNames().forEachRemaining(names::add);
            if (!allowed.containsAll(names)) throw malformed();
            return node;
        } catch (BusinessException error) {
            throw error;
        } catch (IOException error) {
            throw malformed();
        }
    }

    private static void require(JsonNode node, String field) {
        if (!node.has(field)) throw malformed();
    }
    private static String text(JsonNode node, String field) {
        if (!node.path(field).isTextual()) throw malformed();
        return node.get(field).asText();
    }
    private static String optionalText(JsonNode node, String field) {
        var value = node.get(field);
        if (value == null || value.isNull()) return null;
        if (!value.isTextual()) throw malformed();
        return value.asText();
    }
    private static Boolean optionalBool(JsonNode node, String field) {
        var value = node.get(field);
        if (value == null || value.isNull()) return null;
        if (!value.isBoolean()) throw malformed();
        return value.booleanValue();
    }
    private static Integer optionalIntegral(JsonNode node, String field) {
        var value = node.get(field);
        if (value == null || value.isNull()) return null;
        if (!value.isIntegralNumber() || !value.canConvertToInt()) throw malformed();
        return value.intValue();
    }
    private static int integral(JsonNode node, String field) {
        var value = node.get(field);
        if (value == null || !value.isIntegralNumber() || !value.canConvertToInt()) throw malformed();
        return value.intValue();
    }
    private static List<String> strings(JsonNode node, String field) {
        var value = node.get(field);
        if (value == null || !value.isArray()) throw malformed();
        List<String> out = new ArrayList<>();
        for (JsonNode item : value) {
            if (!item.isTextual()) throw malformed();
            out.add(item.asText());
        }
        return out;
    }
    private Identity owner(Authentication auth) {
        if (auth == null || !auth.isAuthenticated() || !(auth.getPrincipal() instanceof Identity identity))
            throw new BusinessException("AUTH_REQUIRED", "请先登录", HttpStatus.UNAUTHORIZED);
        return identity;
    }
    private static void noQuery(HttpServletRequest request) {
        if (!request.getParameterMap().isEmpty()) throw malformed();
    }
    private static BusinessException malformed() {
        return new BusinessException("VALIDATION_FAILED", "选股方案请求格式不正确", HttpStatus.BAD_REQUEST);
    }
    private ApiResponse<?> ok(Object data, HttpServletRequest request) {
        return ApiResponse.success(data, TraceIds.normalize(request.getHeader("X-Trace-Id")));
    }
}
