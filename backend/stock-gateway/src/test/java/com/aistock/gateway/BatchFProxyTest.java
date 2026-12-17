package com.aistock.gateway;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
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
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/** F 批网关：回测与模型研究路由精确白名单、只读 GET 转发、query/变体拒绝与受控错误。 */
class BatchFProxyTest {
    private static final String UUID_ID="00000000-0000-0000-0000-000000000001";

    @Test void backtestAndModelEvaluationRoutesAreExactMethodAndShapeScoped(){
        String strategies="/api/v1/users/me/backtest-strategies";
        assertTrue(ProxyHeaderPolicy.allowed("GET",strategies));
        assertTrue(ProxyHeaderPolicy.allowed("POST",strategies));
        assertFalse(ProxyHeaderPolicy.allowed("PUT",strategies));
        assertFalse(ProxyHeaderPolicy.allowed("PATCH",strategies));
        assertFalse(ProxyHeaderPolicy.allowed("DELETE",strategies));
        assertFalse(ProxyHeaderPolicy.allowed("GET",strategies+"/extra"));
        assertFalse(ProxyHeaderPolicy.allowed("POST",strategies+"/extra"));
        assertFalse(ProxyHeaderPolicy.allowed("GET",strategies.toUpperCase()));
        assertFalse(ProxyHeaderPolicy.allowed("GET",strategies+"?userId=forged"));

        String runs="/api/v1/users/me/backtests";
        assertTrue(ProxyHeaderPolicy.allowed("GET",runs));
        assertTrue(ProxyHeaderPolicy.allowed("POST",runs));
        assertFalse(ProxyHeaderPolicy.allowed("PUT",runs));
        assertFalse(ProxyHeaderPolicy.allowed("PATCH",runs));
        assertFalse(ProxyHeaderPolicy.allowed("DELETE",runs));
        assertFalse(ProxyHeaderPolicy.allowed("GET",runs+"/"));
        assertTrue(ProxyHeaderPolicy.allowed("GET",runs+"/"+UUID_ID));
        assertFalse(ProxyHeaderPolicy.allowed("POST",runs+"/"+UUID_ID));
        assertFalse(ProxyHeaderPolicy.allowed("PUT",runs+"/"+UUID_ID));
        assertFalse(ProxyHeaderPolicy.allowed("DELETE",runs+"/"+UUID_ID));
        assertFalse(ProxyHeaderPolicy.allowed("GET",runs+"/not-a-uuid"));
        assertFalse(ProxyHeaderPolicy.allowed("GET",runs+"/"+UUID_ID+"/extra"));
        assertFalse(ProxyHeaderPolicy.allowed("GET",runs+"/compare"));
        assertTrue(ProxyHeaderPolicy.allowed("POST",runs+"/compare"));
        assertFalse(ProxyHeaderPolicy.allowed("GET",runs+"/compare/extra"));
        assertFalse(ProxyHeaderPolicy.allowed("PUT",runs+"/compare"));
        assertFalse(ProxyHeaderPolicy.allowed("POST",runs+"/compare/extra"));

        for(String path:new String[]{"/api/v1/model-evaluation/comparison","/api/v1/model-evaluation/applicability"}){
            assertTrue(ProxyHeaderPolicy.allowed("GET",path));
            assertFalse(ProxyHeaderPolicy.allowed("POST",path));
            assertFalse(ProxyHeaderPolicy.allowed("PUT",path));
            assertFalse(ProxyHeaderPolicy.allowed("DELETE",path));
            assertFalse(ProxyHeaderPolicy.allowed("GET",path+"/extra"));
            assertFalse(ProxyHeaderPolicy.allowed("GET",path+"/"));
            assertFalse(ProxyHeaderPolicy.allowed("GET",path.toUpperCase()));
            assertFalse(ProxyHeaderPolicy.allowed("GET",path+"?modelId=forged"));
        }
        assertFalse(ProxyHeaderPolicy.allowed("GET","/api/v1/model-evaluation/other"));
        assertFalse(ProxyHeaderPolicy.allowed("POST","/api/v1/model-evaluation/comparison"));
    }

    @Test void modelEvaluationProxyForwardsGetStripsIdentityAndRejectsQueryAndWriteMethods() throws Exception {
        var prediction=mock(PredictionPublicClient.class);var user=mock(UserPublicClient.class);
        when(prediction.get(anyString(),anyMap())).thenReturn(ResponseEntity.ok("{\"code\":\"OK\",\"data\":{}}".getBytes(StandardCharsets.UTF_8)));
        var mvc=MockMvcBuilders.standaloneSetup(new ModelApiProxyController(prediction,new ObjectMapper()),new UserApiProxyController(user,new ObjectMapper()))
                .setControllerAdvice(new ApiExceptionHandler()).build();
        mvc.perform(get("/api/v1/model-evaluation/comparison").header("Cookie","AISTOCK_SESSION=test-session")
                        .header("X-Trace-Id","trace-f").header("X-Role","ADMIN").header("X-Service-Token","forged"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.code").value("OK"));
        @SuppressWarnings("unchecked") ArgumentCaptor<Map<String,String>> headers=ArgumentCaptor.forClass(Map.class);
        verify(prediction).get(eq("model-evaluation/comparison"),headers.capture());
        assertEquals("AISTOCK_SESSION=test-session",headers.getValue().get("Cookie"));
        assertEquals("trace-f",headers.getValue().get("X-Trace-Id"));
        assertFalse(headers.getValue().containsKey("X-Role"));
        assertFalse(headers.getValue().containsKey("X-Service-Token"));
        verifyNoInteractions(user);

        mvc.perform(get("/api/v1/model-evaluation/applicability").header("Cookie","AISTOCK_SESSION=test-session"))
                .andExpect(status().isOk());
        verify(prediction).get(eq("model-evaluation/applicability"),anyMap());
        clearInvocations(prediction);

        mvc.perform(get("/api/v1/model-evaluation/comparison").queryParam("modelId","m1"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        mvc.perform(get("/api/v1/model-evaluation/applicability").queryParam("x","1"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        verifyNoInteractions(prediction);
        mvc.perform(post("/api/v1/model-evaluation/comparison").contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));
        mvc.perform(delete("/api/v1/model-evaluation/comparison"))
                .andExpect(status().isNotFound());
        verifyNoInteractions(prediction);
    }

    @Test void modelEvaluationProxyPassesThroughControlledUpstreamErrors() throws Exception {
        var prediction=mock(PredictionPublicClient.class);
        var upstreamRequest=feign.Request.create(feign.Request.HttpMethod.GET,"http://prediction/api/v1/model-evaluation/comparison",Map.of(),null,StandardCharsets.UTF_8,new feign.RequestTemplate());
        var upstream=feign.Response.builder().status(401).reason("Unauthorized").headers(Map.of()).request(upstreamRequest)
                .body("{\"code\":\"AUTH_REQUIRED\",\"message\":\"请先登录\",\"data\":null}",StandardCharsets.UTF_8).build();
        var error=feign.FeignException.errorStatus("model-evaluation",upstream);
        doThrow(error).when(prediction).get(anyString(),anyMap());
        var mvc=MockMvcBuilders.standaloneSetup(new ModelApiProxyController(prediction,new ObjectMapper())).setControllerAdvice(new ApiExceptionHandler()).build();
        mvc.perform(get("/api/v1/model-evaluation/comparison").header("X-Trace-Id","trace-2222"))
                .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("AUTH_REQUIRED"))
                .andExpect(jsonPath("$.message").value("请先登录")).andExpect(jsonPath("$.traceId").value("trace-2222"));
        // 上游不可用或普通 5xx 统一受控 503。
        doThrow(new IllegalStateException("private detail")).when(prediction).get(anyString(),anyMap());
        mvc.perform(get("/api/v1/model-evaluation/applicability"))
                .andExpect(status().isServiceUnavailable()).andExpect(jsonPath("$.code").value("PREDICTION_SERVICE_UNAVAILABLE"))
                .andExpect(content().string(not(containsString("private detail"))));
    }

    @Test void userBacktestProxyForwardsAllowedRequestsRejectsQueriesAndSanitizesMarketOutage() throws Exception {
        var client=mock(UserPublicClient.class);
        when(client.get(anyString(),anyMap(),anyMap())).thenReturn(ResponseEntity.ok("{\"code\":\"OK\",\"data\":{\"items\":[]}}".getBytes(StandardCharsets.UTF_8)));
        when(client.post(anyString(),anyMap(),anyMap(),any(byte[].class))).thenReturn(ResponseEntity.ok("{\"code\":\"OK\",\"data\":{}}".getBytes(StandardCharsets.UTF_8)));
        var mvc=MockMvcBuilders.standaloneSetup(new UserApiProxyController(client,new ObjectMapper())).setControllerAdvice(new ApiExceptionHandler()).build();

        mvc.perform(get("/api/v1/users/me/backtest-strategies").header("Cookie","AISTOCK_SESSION=test"))
                .andExpect(status().isOk());
        verify(client).get(eq("users/me/backtest-strategies"),eq(Map.of()),anyMap());
        mvc.perform(get("/api/v1/users/me/backtests/"+UUID_ID).header("Cookie","AISTOCK_SESSION=test"))
                .andExpect(status().isOk());
        verify(client).get(eq("users/me/backtests/"+UUID_ID),eq(Map.of()),anyMap());
        mvc.perform(post("/api/v1/users/me/backtest-strategies").contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isOk());
        verify(client).post(eq("users/me/backtest-strategies"),eq(Map.of()),anyMap(),any(byte[].class));
        mvc.perform(post("/api/v1/users/me/backtests/compare").contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isOk());
        verify(client).post(eq("users/me/backtests/compare"),eq(Map.of()),anyMap(),any(byte[].class));

        // 任何查询参数在网关即拒绝，不转发到用户服务。
        for(String call:new String[]{"GET /api/v1/users/me/backtest-strategies?x=1","POST /api/v1/users/me/backtest-strategies?x=1",
                "GET /api/v1/users/me/backtests?q=1","GET /api/v1/users/me/backtests/"+UUID_ID+"?page=1","POST /api/v1/users/me/backtests/compare?x=1"}){
            String method=call.substring(0,call.indexOf(' ')),path=call.substring(call.indexOf(' ')+1);
            var request="GET".equals(method)?get(path):post(path);
            mvc.perform(request.contentType(MediaType.APPLICATION_JSON).content("{}"))
                    .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        }
        clearInvocations(client);
        // 未在白名单的方法/路径返回 404。
        mvc.perform(delete("/api/v1/users/me/backtests/"+UUID_ID)).andExpect(status().isNotFound());
        mvc.perform(put("/api/v1/users/me/backtest-strategies").contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/users/me/backtests/not-a-uuid")).andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/users/me/backtest-strategies/extra")).andExpect(status().isNotFound());
        verifyNoInteractions(client);

        // 回测行情不可用时，保留受控 503 与回测语义文案，不泄露上游细节。
        var request=feign.Request.create(feign.Request.HttpMethod.POST,"http://user/api/v1/users/me/backtests",Map.of(),null,StandardCharsets.UTF_8,new feign.RequestTemplate());
        var upstream=feign.Response.builder().status(503).reason("Service Unavailable").headers(Map.of()).request(request)
                .body("{\"code\":\"MARKET_SERVICE_UNAVAILABLE\",\"message\":\"private upstream detail\",\"data\":null}",StandardCharsets.UTF_8).build();
        doThrow(feign.FeignException.errorStatus("backtests",upstream))
                .when(client).post(anyString(),anyMap(),anyMap(),any(byte[].class));
        mvc.perform(post("/api/v1/users/me/backtests").contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("MARKET_SERVICE_UNAVAILABLE"))
                .andExpect(jsonPath("$.message").value("行情服务暂不可用，本次未保存回测记录，请稍后重试"))
                .andExpect(content().string(not(containsString("private upstream detail"))));
    }
}
