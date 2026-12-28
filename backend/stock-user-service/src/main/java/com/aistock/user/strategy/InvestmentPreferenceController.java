package com.aistock.user.strategy;

import static com.aistock.user.strategy.InvestmentPreferenceRecords.*;

import com.aistock.common.ApiResponse;
import com.aistock.common.BusinessException;
import com.aistock.common.TraceIds;
import com.aistock.user.session.Identity;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 第一阶段（01—05）投资偏好接口：本人会话、严格 JSON、无 query。 */
@RestController
@RequestMapping("/api/v1/users/me/investment-preferences")
public class InvestmentPreferenceController {
    private static final int MAX_BODY_BYTES = 8192;
    private static final Set<String> SAVE_FIELDS = Set.of(
            "styleTemplate", "horizon", "customHoldDays", "reviewCycleDays",
            "entryBias", "leftBudgetPct", "rightBudgetPct", "maxSingleStockPct",
            "indicators", "notifyInApp", "notifyEmail", "dailyDigest",
            "quietHoursEnabled", "quietStartHour", "quietEndHour", "notifyFrequency",
            "defaultBuyRules", "defaultSellRules", "revision"
    );
    private static final Set<String> BUY_FIELDS = Set.of(
            "tranchePcts", "minIntervalDays", "useTrendConfirm", "usePullback", "predictionOptional"
    );
    private static final Set<String> SELL_FIELDS = Set.of(
            "takeProfitPct", "trailingDrawdownPct", "stopLossPct", "maxHoldDays", "techSellEnabled"
    );

    private final InvestmentPreferenceService service;
    private final ObjectMapper json;

    public InvestmentPreferenceController(InvestmentPreferenceService service, ObjectMapper mapper) {
        this.service = service;
        this.json = mapper.copy()
                .enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
                .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
    }

    @GetMapping
    public ApiResponse<InvestmentPreferenceView> view(Authentication auth, HttpServletRequest request) {
        Identity who = owner(auth);
        noQuery(request);
        return ok(service.view(who.userId()), request);
    }

    @PutMapping
    public ApiResponse<InvestmentPreferenceView> save(Authentication auth, HttpServletRequest request) {
        Identity who = owner(auth);
        noQuery(request);
        JsonNode node = body(request, false);
        exactFields(node, SAVE_FIELDS);
        JsonNode buyNode = objectField(node, "defaultBuyRules");
        exactFields(buyNode, BUY_FIELDS);
        JsonNode sellNode = objectField(node, "defaultSellRules");
        exactFields(sellNode, SELL_FIELDS);

        InvestmentPreferenceInput input = new InvestmentPreferenceInput(
                text(node, "styleTemplate"),
                text(node, "horizon"),
                intVal(node, "customHoldDays"),
                intVal(node, "reviewCycleDays"),
                text(node, "entryBias"),
                intVal(node, "leftBudgetPct"),
                intVal(node, "rightBudgetPct"),
                intVal(node, "maxSingleStockPct"),
                stringList(node, "indicators"),
                boolVal(node, "notifyInApp"),
                boolVal(node, "notifyEmail"),
                boolVal(node, "dailyDigest"),
                boolVal(node, "quietHoursEnabled"),
                intVal(node, "quietStartHour"),
                intVal(node, "quietEndHour"),
                text(node, "notifyFrequency"),
                new BuyDefaults(
                        intList(buyNode, "tranchePcts"),
                        intVal(buyNode, "minIntervalDays"),
                        boolVal(buyNode, "useTrendConfirm"),
                        boolVal(buyNode, "usePullback"),
                        boolVal(buyNode, "predictionOptional")
                ),
                new SellDefaults(
                        intVal(sellNode, "takeProfitPct"),
                        intVal(sellNode, "trailingDrawdownPct"),
                        intVal(sellNode, "stopLossPct"),
                        intVal(sellNode, "maxHoldDays"),
                        boolVal(sellNode, "techSellEnabled")
                ),
                longVal(node, "revision")
        );
        return ok(service.save(who.userId(), input), request);
    }

    @PostMapping("/reset")
    public ApiResponse<InvestmentPreferenceView> reset(Authentication auth, HttpServletRequest request) {
        Identity who = owner(auth);
        noQuery(request);
        JsonNode node = body(request, false);
        Set<String> names = fieldNames(node);
        if (!names.equals(Set.of("revision")) && !names.equals(Set.of("revision", "styleTemplate"))) {
            throw malformed();
        }
        String template = names.contains("styleTemplate") ? text(node, "styleTemplate") : InvestmentStrategyTemplates.DEFAULT_TEMPLATE;
        long revision = longVal(node, "revision");
        return ok(service.reset(who.userId(), template, revision), request);
    }

    @PostMapping("/skip")
    public ApiResponse<InvestmentPreferenceView> skip(Authentication auth, HttpServletRequest request) {
        Identity who = owner(auth);
        noQuery(request);
        JsonNode node = body(request, true);
        if (node != null) exactFields(node, Set.of());
        return ok(service.skip(who.userId()), request);
    }

    private JsonNode body(HttpServletRequest request, boolean allowEmpty) {
        try {
            byte[] bytes = request.getInputStream().readNBytes(MAX_BODY_BYTES + 1);
            if (bytes.length > MAX_BODY_BYTES) {
                throw new BusinessException("PAYLOAD_TOO_LARGE", "请求体超过大小限制", HttpStatus.PAYLOAD_TOO_LARGE);
            }
            if (bytes.length == 0 || new String(bytes, StandardCharsets.UTF_8).trim().isEmpty()) {
                if (allowEmpty) return null;
                throw malformed();
            }
            JsonNode node = json.readTree(bytes);
            if (node == null || !node.isObject()) throw malformed();
            return node;
        } catch (BusinessException error) {
            throw error;
        } catch (Exception error) {
            throw malformed();
        }
    }

    private static Set<String> fieldNames(JsonNode node) {
        var names = new HashSet<String>();
        node.fieldNames().forEachRemaining(names::add);
        if (names.size() != node.size()) throw malformed();
        return names;
    }

    private static void exactFields(JsonNode node, Set<String> allowed) {
        if (!allowed.equals(fieldNames(node))) throw malformed();
    }

    private static JsonNode objectField(JsonNode node, String field) {
        JsonNode value = node.get(field);
        if (value == null || !value.isObject()) throw malformed();
        return value;
    }

    private static String text(JsonNode node, String field) {
        JsonNode value = node.get(field);
        if (value == null || !value.isTextual() || value.asText().isBlank() || value.asText().length() > 32) {
            throw malformed();
        }
        return value.asText();
    }

    private static int intVal(JsonNode node, String field) {
        JsonNode value = node.get(field);
        if (value == null || !value.isIntegralNumber() || !value.canConvertToInt()) throw malformed();
        return value.intValue();
    }

    private static long longVal(JsonNode node, String field) {
        JsonNode value = node.get(field);
        if (value == null || !value.isIntegralNumber() || !value.canConvertToLong()) throw malformed();
        return value.longValue();
    }

    private static boolean boolVal(JsonNode node, String field) {
        JsonNode value = node.get(field);
        if (value == null || !value.isBoolean()) throw malformed();
        return value.booleanValue();
    }

    private static List<String> stringList(JsonNode node, String field) {
        JsonNode value = node.get(field);
        if (value == null || !value.isArray() || value.size() > 16) throw malformed();
        var out = new ArrayList<String>(value.size());
        for (JsonNode item : value) {
            if (item == null || !item.isTextual() || item.asText().isBlank() || item.asText().length() > 32) {
                throw malformed();
            }
            out.add(item.asText());
        }
        return List.copyOf(out);
    }

    private static List<Integer> intList(JsonNode node, String field) {
        JsonNode value = node.get(field);
        if (value == null || !value.isArray() || value.size() > 12) throw malformed();
        var out = new ArrayList<Integer>(value.size());
        for (JsonNode item : value) {
            if (item == null || !item.isIntegralNumber() || !item.canConvertToInt()) throw malformed();
            out.add(item.intValue());
        }
        return List.copyOf(out);
    }

    private static Identity owner(Authentication auth) {
        if (auth == null || !auth.isAuthenticated() || !(auth.getPrincipal() instanceof Identity identity)) {
            throw new BusinessException("AUTH_REQUIRED", "请先登录", HttpStatus.UNAUTHORIZED);
        }
        return identity;
    }

    private static void noQuery(HttpServletRequest request) {
        if (!request.getParameterMap().isEmpty()) throw malformed();
    }

    private static BusinessException malformed() {
        return new BusinessException("VALIDATION_FAILED", "投资偏好请求格式不正确", HttpStatus.BAD_REQUEST);
    }

    private static <T> ApiResponse<T> ok(T data, HttpServletRequest request) {
        return ApiResponse.success(data, TraceIds.normalize(request.getHeader("X-Trace-Id")));
    }
}
