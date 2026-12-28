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
public class WatchlistGroupsController {
    private static final int MAX_BODY_BYTES = 16384;
    private final WatchlistGroups service;
    private final ObjectMapper json;

    public WatchlistGroupsController(WatchlistGroups service, ObjectMapper mapper) {
        this.service = service;
        this.json = mapper.copy().enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
                .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
    }

    @GetMapping("/watchlist-groups")
    public ApiResponse<?> state(Authentication auth, HttpServletRequest request) {
        owner(auth); noQuery(request);
        return ok(service.state(auth), request);
    }

    @PostMapping("/watchlist-groups/members")
    public ApiResponse<?> updateMembers(Authentication auth, HttpServletRequest request) {
        owner(auth); noQuery(request);
        var node = body(request, Set.of("ids", "group", "add"));
        var idsNode = node.get("ids");
        if (idsNode == null || !idsNode.isArray()) throw malformed();
        List<String> ids = new ArrayList<>();
        for (JsonNode item : idsNode) {
            if (!item.isTextual()) throw malformed();
            ids.add(item.asText());
        }
        if (!node.path("group").isTextual()) throw malformed();
        if (!node.path("add").isBoolean()) throw malformed();
        return ok(service.updateMembers(auth, new WatchlistGroups.MemberInput(ids, node.get("group").asText(),
                node.get("add").booleanValue())), request);
    }

    @PostMapping("/watchlist-groups/delete")
    public ApiResponse<?> deleteGroup(Authentication auth, HttpServletRequest request) {
        owner(auth); noQuery(request);
        var node = body(request, Set.of("group"));
        if (!node.path("group").isTextual()) throw malformed();
        return ok(service.deleteGroup(auth, node.get("group").asText()), request);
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

    private Identity owner(Authentication auth) {
        if (auth == null || !auth.isAuthenticated() || !(auth.getPrincipal() instanceof Identity identity))
            throw new BusinessException("AUTH_REQUIRED", "请先登录", HttpStatus.UNAUTHORIZED);
        return identity;
    }
    private static void noQuery(HttpServletRequest request) {
        if (!request.getParameterMap().isEmpty()) throw malformed();
    }
    private static BusinessException malformed() {
        return new BusinessException("VALIDATION_FAILED", "自选分组请求格式不正确", HttpStatus.BAD_REQUEST);
    }
    private ApiResponse<?> ok(Object data, HttpServletRequest request) {
        return ApiResponse.success(data, TraceIds.normalize(request.getHeader("X-Trace-Id")));
    }
}
