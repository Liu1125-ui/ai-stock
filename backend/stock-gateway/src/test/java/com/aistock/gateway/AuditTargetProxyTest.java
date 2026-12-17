package com.aistock.gateway;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.aistock.common.ApiExceptionHandler;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.ResponseEntity;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/** H 批完善：审计页按公告/目标编号（targetId）查询时，网关只转发白名单 query。 */
class AuditTargetProxyTest {
    @Test void auditTargetQueryIsForwardedWithTraceAndLimitOnly() throws Exception {
        var client = mock(UserPublicClient.class);
        when(client.get(anyString(), anyMap(), anyMap()))
                .thenReturn(ResponseEntity.ok("{\"code\":\"OK\",\"data\":[]}".getBytes(StandardCharsets.UTF_8)));
        var mvc = MockMvcBuilders.standaloneSetup(new UserApiProxyController(client, new ObjectMapper()))
                .setControllerAdvice(new ApiExceptionHandler()).build();
        mvc.perform(get("/api/v1/admin/audits").header("Cookie", "AISTOCK_SESSION=test")
                        .param("traceId", "trace-publish").param("targetId", "00000000-0000-0000-0000-0000000000aa")
                        .param("limit", "5").param("userId", "forged"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.code").value("OK"));
        @SuppressWarnings("unchecked") ArgumentCaptor<Map<String, String>> query = ArgumentCaptor.forClass(Map.class);
        verify(client).get(eq("admin/audits"), query.capture(), anyMap());
        assertEquals("trace-publish", query.getValue().get("traceId"));
        assertEquals("00000000-0000-0000-0000-0000000000aa", query.getValue().get("targetId"));
        assertEquals("5", query.getValue().get("limit"));
        assertFalse(query.getValue().containsKey("userId"));
    }
}
