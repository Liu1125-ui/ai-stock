package com.aistock.user.feedback;

import com.aistock.common.BusinessException;
import com.aistock.user.session.Identity;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;

/** G 批 36 反馈接口的严格 JSON、query 与身份读取辅助；不读取请求体以外的任何用户输入。 */
final class FeedbackHttp {
    static final int MAX_BODY_BYTES = 16 * 1024;

    private FeedbackHttp() { }

    static JsonNode body(HttpServletRequest request, ObjectMapper json, int maxBytes) {
        try {
            byte[] bytes = request.getInputStream().readNBytes(maxBytes + 1);
            if (bytes.length > maxBytes) throw new BusinessException("PAYLOAD_TOO_LARGE", "请求体超过大小限制", HttpStatus.PAYLOAD_TOO_LARGE);
            if (bytes.length == 0 || new String(bytes, StandardCharsets.UTF_8).trim().isEmpty()) throw malformed();
            JsonNode node = json.readTree(bytes);
            if (node == null || !node.isObject()) throw malformed();
            return node;
        } catch (BusinessException error) {
            throw error;
        } catch (Exception error) {
            throw malformed();
        }
    }

    static void exactFields(JsonNode node, Set<String> allowed) {
        fields(node, allowed, allowed);
    }

    /** 必填字段必须齐全、可选字段只允许白名单内、不允许重复/未知字段。 */
    static void fields(JsonNode node, Set<String> allowed, Set<String> required) {
        var names = new HashSet<String>();
        node.fieldNames().forEachRemaining(names::add);
        if (names.size() != node.size() || !allowed.containsAll(names) || !names.containsAll(required)) throw malformed();
    }

    static UUID uuid(JsonNode node, String field) {
        JsonNode value = node.get(field);
        if (value == null || !value.isTextual()) throw malformed();
        return parseUuid(value.asText());
    }

    static UUID parseUuid(String value) {
        try {
            UUID id = UUID.fromString(value);
            // 只接受规范小写 UUID；库内 id 列为 ascii_bin，大写等变体一律按格式错误拒绝。
            if (!id.toString().equals(value)) throw malformed();
            return id;
        } catch (BusinessException error) {
            throw error;
        } catch (RuntimeException error) {
            throw malformed();
        }
    }

    static String text(JsonNode node, String field) {
        JsonNode value = node.get(field);
        if (value == null || !value.isTextual()) throw malformed();
        return value.asText();
    }

    /** 可选文本：缺省或显式 null 返回 null；其余非字符串类型 400。 */
    static String optionalText(JsonNode node, String field) {
        JsonNode value = node.get(field);
        if (value == null || value.isNull()) return null;
        if (!value.isTextual()) throw malformed();
        return value.asText();
    }

    static long expectedRevision(JsonNode node) {
        JsonNode value = node.get("expectedRevision");
        if (value == null || !value.isIntegralNumber() || !value.canConvertToLong()) throw malformed();
        long revision = value.longValue();
        if (revision < 0) throw malformed();
        return revision;
    }

    static Identity owner(Authentication auth) {
        if (auth == null || !auth.isAuthenticated() || !(auth.getPrincipal() instanceof Identity identity))
            throw new BusinessException("AUTH_REQUIRED", "请先登录", HttpStatus.UNAUTHORIZED);
        return identity;
    }

    /** 管理员接口：先要求本人会话，再要求会话角色为 ADMIN；数据库内角色由服务层再次校验。 */
    static Identity admin(Authentication auth) {
        Identity identity = owner(auth);
        if (!"ADMIN".equals(identity.role()))
            throw new BusinessException("ACCESS_DENIED", "需要管理员权限", HttpStatus.FORBIDDEN);
        return identity;
    }

    static void noQuery(HttpServletRequest request) {
        if (!request.getParameterMap().isEmpty()) throw malformed();
    }

    /** 管理员列表仅允许单个可选 status 查询参数；其余参数、重复值或非法值一律 400。 */
    static String filterStatus(HttpServletRequest request) {
        var params = request.getParameterMap();
        for (String name : params.keySet()) if (!"status".equals(name)) throw malformed();
        String[] values = params.get("status");
        if (values == null) return null;
        if (values.length != 1) throw malformed();
        return FeedbackPolicy.filterStatus(values[0]);
    }

    static String traceHeader(HttpServletRequest request) { return request.getHeader("X-Trace-Id"); }

    static BusinessException malformed() {
        return new BusinessException("VALIDATION_FAILED", "反馈请求格式不正确", HttpStatus.BAD_REQUEST);
    }
}
