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

/** H 批 37 站内公告：网关精确方法/路径白名单、query 白名单与转发。 */
class AnnouncementProxyTest {
    private static final String ID = "00000000-0000-0000-0000-000000000001";

    @Test void announcementRoutesAreExactAndMethodScoped() {
        assertTrue(ProxyHeaderPolicy.allowed("GET", "/api/v1/announcements"));
        assertTrue(ProxyHeaderPolicy.allowed("GET", "/api/v1/admin/announcements"));
        assertTrue(ProxyHeaderPolicy.allowed("GET", "/api/v1/admin/announcements/" + ID));
        assertTrue(ProxyHeaderPolicy.allowed("POST", "/api/v1/admin/announcements"));
        assertTrue(ProxyHeaderPolicy.allowed("PUT", "/api/v1/admin/announcements/" + ID));
        assertTrue(ProxyHeaderPolicy.allowed("POST", "/api/v1/admin/announcements/" + ID + "/actions"));

        assertFalse(ProxyHeaderPolicy.allowed("POST", "/api/v1/announcements"));
        assertFalse(ProxyHeaderPolicy.allowed("PUT", "/api/v1/announcements"));
        assertFalse(ProxyHeaderPolicy.allowed("DELETE", "/api/v1/announcements"));
        assertFalse(ProxyHeaderPolicy.allowed("POST", "/api/v1/admin/announcements/" + ID));
        assertFalse(ProxyHeaderPolicy.allowed("PUT", "/api/v1/admin/announcements"));
        assertFalse(ProxyHeaderPolicy.allowed("DELETE", "/api/v1/admin/announcements/" + ID));
        assertFalse(ProxyHeaderPolicy.allowed("GET", "/api/v1/admin/announcements/" + ID + "/actions"));
        assertFalse(ProxyHeaderPolicy.allowed("GET", "/api/v1/admin/announcements/" + ID + "/extra"));
        assertFalse(ProxyHeaderPolicy.allowed("GET", "/api/v1/admin/announcements/not-a-uuid"));
        assertFalse(ProxyHeaderPolicy.allowed("GET", "/api/v1/announcements/extra"));
        assertTrue(ProxyHeaderPolicy.allowed("OPTIONS", "/api/v1/announcements"));
        assertTrue(ProxyHeaderPolicy.allowed("OPTIONS", "/api/v1/admin/announcements/" + ID + "/actions"));
    }

    @Test void announcementProxyForwardsGetQueryAndPostBodyWithSessionOnly() throws Exception {
        var client = mock(UserPublicClient.class);
        when(client.get(anyString(), anyMap(), anyMap()))
                .thenReturn(ResponseEntity.ok("{\"code\":\"OK\",\"data\":{\"items\":[]}}".getBytes(StandardCharsets.UTF_8)));
        when(client.post(anyString(), anyMap(), anyMap(), any(byte[].class)))
                .thenReturn(ResponseEntity.ok("{\"code\":\"OK\",\"data\":{}}".getBytes(StandardCharsets.UTF_8)));
        var mvc = MockMvcBuilders.standaloneSetup(new UserApiProxyController(client, new ObjectMapper()))
                .setControllerAdvice(new ApiExceptionHandler()).build();

        mvc.perform(get("/api/v1/admin/announcements").queryParam("status", "DRAFT")
                        .header("Cookie", "AISTOCK_SESSION=test-session").header("X-Trace-Id", "trace-h1")
                        .header("X-Role", "ADMIN").header("X-Service-Token", "forged"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.code").value("OK"));
        @SuppressWarnings("unchecked") ArgumentCaptor<Map<String, String>> query = ArgumentCaptor.forClass(Map.class);
        @SuppressWarnings("unchecked") ArgumentCaptor<Map<String, String>> headers = ArgumentCaptor.forClass(Map.class);
        verify(client).get(eq("admin/announcements"), query.capture(), headers.capture());
        assertEquals("DRAFT", query.getValue().get("status"));
        assertEquals("AISTOCK_SESSION=test-session", headers.getValue().get("Cookie"));
        assertEquals("trace-h1", headers.getValue().get("X-Trace-Id"));
        assertFalse(headers.getValue().containsKey("X-Role"));
        assertFalse(headers.getValue().containsKey("X-Service-Token"));

        mvc.perform(post("/api/v1/admin/announcements").contentType("application/json").content("{\"requestId\":\"" + ID + "\"}"))
                .andExpect(status().isOk());
        verify(client).post(eq("admin/announcements"), anyMap(), anyMap(), any(byte[].class));

        mvc.perform(post("/api/v1/admin/announcements/" + ID + "/actions").contentType("application/json").content("{}"))
                .andExpect(status().isOk());
        verify(client).post(eq("admin/announcements/" + ID + "/actions"), anyMap(), anyMap(), any(byte[].class));

        mvc.perform(delete("/api/v1/admin/announcements/" + ID)).andExpect(status().isNotFound());
        verifyNoMoreInteractions(client);
    }
}
