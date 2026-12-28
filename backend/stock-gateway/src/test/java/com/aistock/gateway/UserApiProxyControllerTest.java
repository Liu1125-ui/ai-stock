package com.aistock.gateway;
import com.aistock.common.ApiExceptionHandler;
import org.junit.jupiter.api.Test;
import org.springframework.http.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

class UserApiProxyControllerTest {
    @Test void frameworkCorsRejectionRemainsForbiddenWithControlledJson() throws Exception {
        var client=mock(UserPublicClient.class);
        var request=feign.Request.create(feign.Request.HttpMethod.POST,"http://user/api/v1/auth/logout",java.util.Map.of(),null,java.nio.charset.StandardCharsets.UTF_8,new feign.RequestTemplate());
        var remote=feign.Response.builder().request(request).status(403).reason("Forbidden").headers(java.util.Map.of())
                .body("Invalid CORS request",java.nio.charset.StandardCharsets.UTF_8).build();
        when(client.post(anyString(),anyMap(),anyMap(),any(byte[].class))).thenThrow(feign.FeignException.errorStatus("logout",remote));
        var mvc=MockMvcBuilders.standaloneSetup(new UserApiProxyController(client,new com.fasterxml.jackson.databind.ObjectMapper())).setControllerAdvice(new ApiExceptionHandler()).build();
        mvc.perform(post("/api/v1/auth/logout").header("Origin","https://untrusted.example"))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("ACCESS_DENIED")).andExpect(jsonPath("$.data").doesNotExist());
    }
    @Test void proxyPreservesMultipleCookiesAndRemovesSpoofedInternalHeaders() throws Exception {
        var client=mock(UserPublicClient.class);
        when(client.post(anyString(),anyMap(),anyMap(),any(byte[].class))).thenAnswer(call->{
            java.util.Map<String,String> headers=call.getArgument(2);
            assertFalse(headers.containsKey("X-Service-Token"));assertFalse(headers.containsKey("X-User-Id"));assertFalse(headers.containsKey("X-Role"));
            assertEquals("http://127.0.0.1:15173",headers.get("Origin"));
            var responseHeaders=new HttpHeaders();responseHeaders.add("Set-Cookie","AISTOCK_SESSION=test; HttpOnly; SameSite=Lax");responseHeaders.add("Set-Cookie","XSRF-TOKEN=; Max-Age=0");responseHeaders.setContentType(MediaType.APPLICATION_JSON);
            return ResponseEntity.ok().headers(responseHeaders).body("{\"code\":\"OK\",\"data\":{}}".getBytes(java.nio.charset.StandardCharsets.UTF_8));
        });
        var mvc=MockMvcBuilders.standaloneSetup(new UserApiProxyController(client,new com.fasterxml.jackson.databind.ObjectMapper())).setControllerAdvice(new ApiExceptionHandler()).build();
        var response=mvc.perform(post("/api/v1/auth/login").contentType("application/json").content("{}")
                .header("X-Service-Token","forged").header("X-User-Id","fake").header("X-Role","ADMIN").header("Origin","http://127.0.0.1:15173"))
                .andExpect(status().isOk()).andReturn().getResponse();
        assertEquals(2,response.getHeaders("Set-Cookie").size());
    }
    @Test void unknownPathsAndUnavailableUserServiceAreControlled() throws Exception {
        var client=mock(UserPublicClient.class);
        when(client.get(anyString(),anyMap(),anyMap())).thenThrow(new IllegalStateException("unavailable test backend"));
        var mvc=MockMvcBuilders.standaloneSetup(new UserApiProxyController(client,new com.fasterxml.jackson.databind.ObjectMapper())).setControllerAdvice(new ApiExceptionHandler()).build();
        mvc.perform(get("/api/v1/auth/unknown")).andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/users/me")).andExpect(status().isServiceUnavailable()).andExpect(jsonPath("$.code").value("USER_SERVICE_UNAVAILABLE")).andExpect(jsonPath("$.data").doesNotExist());
    }
    @Test void simulationMarketUnavailableKeepsControlled503InsteadOfMaskingAsAccountOutage() throws Exception {
        var client=mock(UserPublicClient.class);
        var request=feign.Request.create(feign.Request.HttpMethod.POST,"http://user/api/v1/users/me/simulation-trades",java.util.Map.of(),null,java.nio.charset.StandardCharsets.UTF_8,new feign.RequestTemplate());
        var remote=feign.Response.builder().request(request).status(503).reason("Service Unavailable").headers(java.util.Map.of())
                .body("{\"code\":\"MARKET_SERVICE_UNAVAILABLE\",\"message\":\"private upstream detail\",\"data\":null}",java.nio.charset.StandardCharsets.UTF_8).build();
        when(client.post(anyString(),anyMap(),anyMap(),any(byte[].class))).thenThrow(feign.FeignException.errorStatus("simulation",remote));
        var mvc=MockMvcBuilders.standaloneSetup(new UserApiProxyController(client,new com.fasterxml.jackson.databind.ObjectMapper())).setControllerAdvice(new ApiExceptionHandler()).build();
        mvc.perform(post("/api/v1/users/me/simulation-trades").contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isServiceUnavailable()).andExpect(jsonPath("$.code").value("MARKET_SERVICE_UNAVAILABLE"))
                .andExpect(jsonPath("$.message").value("行情校验暂不可用，模拟流水未保存，请稍后重试"))
                .andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("private upstream detail"))));
    }
    @Test void passwordResetRoutesAreExactPublicWrites() {
        assertTrue(ProxyHeaderPolicy.allowed("POST","/api/v1/auth/password-reset-challenges"));
        assertTrue(ProxyHeaderPolicy.allowed("POST","/api/v1/auth/password-reset"));
        assertFalse(ProxyHeaderPolicy.allowed("GET","/api/v1/auth/password-reset"));
        assertFalse(ProxyHeaderPolicy.allowed("POST","/api/v1/auth/password-reset/extra"));
    }
    @Test void positionImportRoutesAreExactAndSeparateFromManualOperations() {
        String id="00000000-0000-0000-0000-000000000000";
        assertTrue(ProxyHeaderPolicy.allowed("POST","/api/v1/users/me/positions/imports/preflight"));
        assertTrue(ProxyHeaderPolicy.allowed("POST","/api/v1/users/me/positions/imports"));
        assertTrue(ProxyHeaderPolicy.allowed("GET","/api/v1/users/me/positions/imports/operations/"+id));
        assertFalse(ProxyHeaderPolicy.allowed("GET","/api/v1/users/me/positions/imports"));
        assertFalse(ProxyHeaderPolicy.allowed("POST","/api/v1/users/me/positions/imports/operations/"+id));
        assertFalse(ProxyHeaderPolicy.allowed("POST","/api/v1/users/me/positions/imports/extra"));
    }
    @Test void batchERoutesAreExactAndMethodScoped() {
        String pref="/api/v1/users/me/preferences";
        assertTrue(ProxyHeaderPolicy.allowed("GET",pref));
        assertTrue(ProxyHeaderPolicy.allowed("PUT",pref));
        assertFalse(ProxyHeaderPolicy.allowed("POST",pref));
        assertFalse(ProxyHeaderPolicy.allowed("PATCH",pref));
        assertFalse(ProxyHeaderPolicy.allowed("DELETE",pref));
        assertFalse(ProxyHeaderPolicy.allowed("GET",pref+"/skip"));
        assertTrue(ProxyHeaderPolicy.allowed("POST",pref+"/skip"));
        assertTrue(ProxyHeaderPolicy.allowed("POST",pref+"/reset"));
        assertFalse(ProxyHeaderPolicy.allowed("PUT",pref+"/reset"));
        assertFalse(ProxyHeaderPolicy.allowed("GET",pref+"/reset"));
        assertFalse(ProxyHeaderPolicy.allowed("POST",pref+"/extra"));
        assertFalse(ProxyHeaderPolicy.allowed("GET",pref+"/extra"));
        assertFalse(ProxyHeaderPolicy.allowed("GET",pref+";x"));
        assertFalse(ProxyHeaderPolicy.allowed("GET",pref.toUpperCase()));
        assertTrue(ProxyHeaderPolicy.allowed("GET","/api/v1/users/me/learning"));
        assertTrue(ProxyHeaderPolicy.allowed("POST","/api/v1/users/me/learning/favorites"));
        assertFalse(ProxyHeaderPolicy.allowed("GET","/api/v1/users/me/learning/favorites"));
        assertFalse(ProxyHeaderPolicy.allowed("DELETE","/api/v1/users/me/learning/favorites"));
        assertFalse(ProxyHeaderPolicy.allowed("POST","/api/v1/users/me/learning"));
        assertFalse(ProxyHeaderPolicy.allowed("GET","/api/v1/users/me/learning/extra"));
        assertTrue(ProxyHeaderPolicy.allowed("GET","/api/v1/users/me/risk-quiz"));
        assertTrue(ProxyHeaderPolicy.allowed("POST","/api/v1/users/me/risk-quiz/attempts"));
        assertFalse(ProxyHeaderPolicy.allowed("GET","/api/v1/users/me/risk-quiz/attempts"));
        assertFalse(ProxyHeaderPolicy.allowed("PUT","/api/v1/users/me/risk-quiz/attempts"));
        assertFalse(ProxyHeaderPolicy.allowed("POST","/api/v1/users/me/risk-quiz/attempts/extra"));
        assertTrue(ProxyHeaderPolicy.allowed("GET","/api/v1/users/me/quiz"));
        assertTrue(ProxyHeaderPolicy.allowed("POST","/api/v1/users/me/quiz-attempts"));
        assertFalse(ProxyHeaderPolicy.allowed("GET","/api/v1/users/me/quiz-attempts"));
        assertFalse(ProxyHeaderPolicy.allowed("DELETE","/api/v1/users/me/quiz-attempts"));
        assertFalse(ProxyHeaderPolicy.allowed("GET","/api/v1/users/me/quiz/extra"));
    }

    @Test void simulationAccountRoutesAreExactGetAndPut() {
        String path="/api/v1/users/me/simulation-account";
        assertTrue(ProxyHeaderPolicy.allowed("GET",path));
        assertTrue(ProxyHeaderPolicy.allowed("PUT",path));
        assertFalse(ProxyHeaderPolicy.allowed("POST",path));
        assertFalse(ProxyHeaderPolicy.allowed("DELETE",path));
        assertFalse(ProxyHeaderPolicy.allowed("GET",path+"/extra"));
        assertFalse(ProxyHeaderPolicy.allowed("PUT",path+"?userId=forged"));
        assertFalse(ProxyHeaderPolicy.allowed("GET","/api/v1/users/me/simulation-trades/extra"));
    }
    @Test void simulationOrderRoutesAreExactReadAndPostsOnly() {
        String base="/api/v1/users/me/simulation-orders";
        assertTrue(ProxyHeaderPolicy.allowed("GET",base));
        assertTrue(ProxyHeaderPolicy.allowed("POST",base));
        assertTrue(ProxyHeaderPolicy.allowed("POST",base+"/cancel"));
        assertTrue(ProxyHeaderPolicy.allowed("POST",base+"/settle"));
        assertFalse(ProxyHeaderPolicy.allowed("PUT",base));
        assertFalse(ProxyHeaderPolicy.allowed("PATCH",base));
        assertFalse(ProxyHeaderPolicy.allowed("DELETE",base));
        assertFalse(ProxyHeaderPolicy.allowed("GET",base+"/cancel"));
        assertFalse(ProxyHeaderPolicy.allowed("GET",base+"/settle"));
        assertFalse(ProxyHeaderPolicy.allowed("POST",base+"/extra"));
        assertFalse(ProxyHeaderPolicy.allowed("GET",base+"/extra"));
        assertFalse(ProxyHeaderPolicy.allowed("POST",base+"?userId=forged"));
    }
    @Test void simulationOrderDisabledKeepsControlled503InsteadOfAccountOutage() throws Exception {
        var client=mock(UserPublicClient.class);
        var request=feign.Request.create(feign.Request.HttpMethod.POST,"http://user/api/v1/users/me/simulation-orders",java.util.Map.of(),null,java.nio.charset.StandardCharsets.UTF_8,new feign.RequestTemplate());
        var remote=feign.Response.builder().request(request).status(503).reason("Service Unavailable").headers(java.util.Map.of())
                .body("{\"code\":\"SIMULATION_ORDER_DISABLED\",\"message\":\"private upstream detail\",\"data\":null}",java.nio.charset.StandardCharsets.UTF_8).build();
        when(client.post(anyString(),anyMap(),anyMap(),any(byte[].class))).thenThrow(feign.FeignException.errorStatus("simulation-order",remote));
        var mvc=MockMvcBuilders.standaloneSetup(new UserApiProxyController(client,new com.fasterxml.jackson.databind.ObjectMapper())).setControllerAdvice(new ApiExceptionHandler()).build();
        mvc.perform(post("/api/v1/users/me/simulation-orders").contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isServiceUnavailable()).andExpect(jsonPath("$.code").value("SIMULATION_ORDER_DISABLED"))
                .andExpect(jsonPath("$.message").value("模拟委托已暂停（停止新委托与自动结算），已有手工流水和历史委托不受影响，请稍后再试"))
                .andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("private upstream detail"))));
    }
    @Test void simulationLedgerRoutesAreExactAndReadsStayGets() {
        String id="00000000-0000-4000-8000-000000000000";
        assertTrue(ProxyHeaderPolicy.allowed("POST","/api/v1/users/me/simulation-trades/void"));
        assertTrue(ProxyHeaderPolicy.allowed("POST","/api/v1/users/me/simulation-ledger/reset"));
        assertTrue(ProxyHeaderPolicy.allowed("POST","/api/v1/users/me/simulation-trades/imports/preflight"));
        assertTrue(ProxyHeaderPolicy.allowed("POST","/api/v1/users/me/simulation-trades/imports"));
        assertTrue(ProxyHeaderPolicy.allowed("GET","/api/v1/users/me/simulation-archives"));
        assertTrue(ProxyHeaderPolicy.allowed("GET","/api/v1/users/me/simulation-archives/"+id));
        assertTrue(ProxyHeaderPolicy.allowed("GET","/api/v1/users/me/simulation-trades/imports/operations/"+id));
        assertFalse(ProxyHeaderPolicy.allowed("GET","/api/v1/users/me/simulation-trades/void"));
        assertFalse(ProxyHeaderPolicy.allowed("POST","/api/v1/users/me/simulation-archives"));
        assertFalse(ProxyHeaderPolicy.allowed("DELETE","/api/v1/users/me/simulation-archives/"+id));
        assertFalse(ProxyHeaderPolicy.allowed("GET","/api/v1/users/me/simulation-archives/not-a-uuid"));
        assertFalse(ProxyHeaderPolicy.allowed("GET","/api/v1/users/me/simulation-archives/"+id+"/extra"));
        assertFalse(ProxyHeaderPolicy.allowed("POST","/api/v1/users/me/simulation-trades/imports/extra"));
        assertFalse(ProxyHeaderPolicy.allowed("GET","/api/v1/users/me/simulation-trades/imports/operations/not-a-uuid"));
        assertTrue(ProxyHeaderPolicy.allowed("GET","/api/v1/users/me/simulation-market-history"));
        assertFalse(ProxyHeaderPolicy.allowed("POST","/api/v1/users/me/simulation-market-history"));
        assertFalse(ProxyHeaderPolicy.allowed("GET","/api/v1/users/me/simulation-market-history/extra"));
    }

    @Test void batchCRoutesAreExactAndMethodScoped() {
        String id="00000000-0000-4000-8000-000000000000";
        String other="11111111-1111-4111-8111-111111111111";
        assertTrue(ProxyHeaderPolicy.allowed("GET","/api/v1/users/me/screening-plans"));
        assertTrue(ProxyHeaderPolicy.allowed("POST","/api/v1/users/me/screening-plans"));
        assertTrue(ProxyHeaderPolicy.allowed("POST","/api/v1/users/me/screening-plans/copy"));
        assertTrue(ProxyHeaderPolicy.allowed("DELETE","/api/v1/users/me/screening-plans/"+id));
        assertFalse(ProxyHeaderPolicy.allowed("DELETE","/api/v1/users/me/screening-plans/not-a-uuid"));
        assertFalse(ProxyHeaderPolicy.allowed("DELETE","/api/v1/users/me/screening-plans"));
        assertFalse(ProxyHeaderPolicy.allowed("PUT","/api/v1/users/me/screening-plans"));
        assertFalse(ProxyHeaderPolicy.allowed("GET","/api/v1/users/me/screening-plans/"+id));
        assertTrue(ProxyHeaderPolicy.allowed("POST","/api/v1/users/me/screening-runs"));
        assertTrue(ProxyHeaderPolicy.allowed("POST","/api/v1/users/me/screening-runs/list"));
        assertTrue(ProxyHeaderPolicy.allowed("GET","/api/v1/users/me/screening-runs/"+id));
        assertTrue(ProxyHeaderPolicy.allowed("GET","/api/v1/users/me/screening-runs/"+id+"/compare/"+other));
        assertFalse(ProxyHeaderPolicy.allowed("GET","/api/v1/users/me/screening-runs/list"));
        assertFalse(ProxyHeaderPolicy.allowed("GET","/api/v1/users/me/screening-runs/not-a-uuid"));
        assertFalse(ProxyHeaderPolicy.allowed("GET","/api/v1/users/me/screening-runs/"+id+"/compare/not-a-uuid"));
        assertFalse(ProxyHeaderPolicy.allowed("POST","/api/v1/users/me/screening-runs/"+id+"/compare/"+other));
        assertTrue(ProxyHeaderPolicy.allowed("GET","/api/v1/users/me/watchlist-groups"));
        assertTrue(ProxyHeaderPolicy.allowed("POST","/api/v1/users/me/watchlist-groups/members"));
        assertTrue(ProxyHeaderPolicy.allowed("POST","/api/v1/users/me/watchlist-groups/delete"));
        assertFalse(ProxyHeaderPolicy.allowed("GET","/api/v1/users/me/watchlist-groups/members"));
        assertFalse(ProxyHeaderPolicy.allowed("DELETE","/api/v1/users/me/watchlist-groups"));
        assertTrue(ProxyHeaderPolicy.allowed("GET","/api/v1/users/me/watchlist-notes/SH600030"));
        assertTrue(ProxyHeaderPolicy.allowed("GET","/api/v1/users/me/watchlist-notes/SZ000002"));
        assertTrue(ProxyHeaderPolicy.allowed("POST","/api/v1/users/me/watchlist-notes"));
        assertFalse(ProxyHeaderPolicy.allowed("GET","/api/v1/users/me/watchlist-notes/HK00700"));
        assertFalse(ProxyHeaderPolicy.allowed("GET","/api/v1/users/me/watchlist-notes"));
        assertFalse(ProxyHeaderPolicy.allowed("DELETE","/api/v1/users/me/watchlist-notes/SH600030"));
        assertFalse(ProxyHeaderPolicy.allowed("PUT","/api/v1/users/me/watchlist-notes"));
    }
    @Test void marketBreadthRoutesAreReadOnly() {
        assertTrue(ProxyHeaderPolicy.allowed("GET","/api/v1/instruments/market-sentiment"));
        assertTrue(ProxyHeaderPolicy.allowed("GET","/api/v1/instruments/market-ranking"));
        assertFalse(ProxyHeaderPolicy.allowed("POST","/api/v1/instruments/market-sentiment"));
        assertFalse(ProxyHeaderPolicy.allowed("POST","/api/v1/instruments/market-ranking"));
        assertFalse(ProxyHeaderPolicy.allowed("GET","/api/v1/instruments/market-sentiment/extra"));
        assertFalse(ProxyHeaderPolicy.allowed("GET","/api/v1/instruments/market-ranking/extra"));
    }

    @Test void batchDRoutesAreExactAndMethodScoped() {
        assertTrue(ProxyHeaderPolicy.allowed("GET","/api/v1/users/me/portfolio-ledger"));
        assertTrue(ProxyHeaderPolicy.allowed("GET","/api/v1/users/me/portfolio-ledger/transactions"));
        assertTrue(ProxyHeaderPolicy.allowed("POST","/api/v1/users/me/portfolio-ledger/open"));
        assertTrue(ProxyHeaderPolicy.allowed("POST","/api/v1/users/me/portfolio-ledger/transactions"));
        assertTrue(ProxyHeaderPolicy.allowed("GET","/api/v1/users/me/portfolio-valuations"));
        assertTrue(ProxyHeaderPolicy.allowed("POST","/api/v1/users/me/portfolio-valuations"));
        assertTrue(ProxyHeaderPolicy.allowed("GET","/api/v1/users/me/portfolio-analytics"));
        assertFalse(ProxyHeaderPolicy.allowed("DELETE","/api/v1/users/me/portfolio-ledger"));
        assertFalse(ProxyHeaderPolicy.allowed("PUT","/api/v1/users/me/portfolio-ledger"));
        assertFalse(ProxyHeaderPolicy.allowed("GET","/api/v1/users/me/portfolio-ledger/open"));
        assertFalse(ProxyHeaderPolicy.allowed("POST","/api/v1/users/me/portfolio-analytics"));
        assertFalse(ProxyHeaderPolicy.allowed("GET","/api/v1/users/me/portfolio-ledger/transactions/extra"));
        assertFalse(ProxyHeaderPolicy.allowed("DELETE","/api/v1/users/me/portfolio-valuations"));
        assertFalse(ProxyHeaderPolicy.allowed("POST","/api/v1/users/me/portfolio-ledger/transactions/extra"));
        assertFalse(ProxyHeaderPolicy.allowed("GET","/api/v1/users/me/portfolio-analytics/extra"));
        assertFalse(ProxyHeaderPolicy.allowed("GET","/api/v1/Users/me/portfolio-ledger"));
        assertFalse(ProxyHeaderPolicy.allowed("POST","/api/v1/users/me/portfolio-ledger"));
    }

    @Test void investmentPreferenceRoutesAreExactAndMethodScoped() {
        String base="/api/v1/users/me/investment-preferences";
        assertTrue(ProxyHeaderPolicy.allowed("GET",base));
        assertTrue(ProxyHeaderPolicy.allowed("PUT",base));
        assertTrue(ProxyHeaderPolicy.allowed("POST",base+"/reset"));
        assertTrue(ProxyHeaderPolicy.allowed("POST",base+"/skip"));
        assertFalse(ProxyHeaderPolicy.allowed("POST",base));
        assertFalse(ProxyHeaderPolicy.allowed("PATCH",base));
        assertFalse(ProxyHeaderPolicy.allowed("DELETE",base));
        assertFalse(ProxyHeaderPolicy.allowed("GET",base+"/reset"));
        assertFalse(ProxyHeaderPolicy.allowed("PUT",base+"/reset"));
        assertFalse(ProxyHeaderPolicy.allowed("GET",base+"/skip"));
        assertFalse(ProxyHeaderPolicy.allowed("GET",base+"/extra"));
        assertFalse(ProxyHeaderPolicy.allowed("POST",base+"/extra"));
        assertFalse(ProxyHeaderPolicy.allowed("GET",base.toUpperCase()));
    }

    @Test void strategyRoutesAreExactAndMethodScoped() {
        String id="00000000-0000-4000-8000-000000000000";
        assertTrue(ProxyHeaderPolicy.allowed("POST","/api/v1/users/me/email-change-challenges"));
        assertTrue(ProxyHeaderPolicy.allowed("GET","/api/v1/users/me/strategies"));
        assertTrue(ProxyHeaderPolicy.allowed("POST","/api/v1/users/me/strategies"));
        assertTrue(ProxyHeaderPolicy.allowed("GET","/api/v1/users/me/strategies/"+id));
        assertTrue(ProxyHeaderPolicy.allowed("PUT","/api/v1/users/me/strategies/"+id));
        assertTrue(ProxyHeaderPolicy.allowed("POST","/api/v1/users/me/strategies/"+id+"/copy"));
        assertTrue(ProxyHeaderPolicy.allowed("POST","/api/v1/users/me/strategies/"+id+"/status"));
        assertTrue(ProxyHeaderPolicy.allowed("GET","/api/v1/users/me/strategies/"+id+"/stats"));
        assertTrue(ProxyHeaderPolicy.allowed("POST","/api/v1/users/me/strategies/evaluate"));
        assertTrue(ProxyHeaderPolicy.allowed("GET","/api/v1/users/me/strategy-signals"));
        assertTrue(ProxyHeaderPolicy.allowed("POST","/api/v1/users/me/strategy-signals/"+id+"/read-state"));
        assertTrue(ProxyHeaderPolicy.allowed("POST","/api/v1/users/me/strategy-signals/"+id+"/retry-email"));
        assertTrue(ProxyHeaderPolicy.allowed("POST","/api/v1/users/me/strategy-signals/"+id+"/order-draft"));
        assertTrue(ProxyHeaderPolicy.allowed("GET","/api/v1/users/me/strategy-plans"));
        assertTrue(ProxyHeaderPolicy.allowed("GET","/api/v1/users/me/strategy-executions"));
        assertTrue(ProxyHeaderPolicy.allowed("POST","/api/v1/users/me/strategy-executions"));
        assertTrue(ProxyHeaderPolicy.allowed("GET","/api/v1/users/me/strategy-reviews"));
        assertTrue(ProxyHeaderPolicy.allowed("POST","/api/v1/users/me/strategy-reviews"));
        assertTrue(ProxyHeaderPolicy.allowed("POST","/api/v1/users/me/strategy-explanations"));
        assertTrue(ProxyHeaderPolicy.allowed("GET","/api/v1/users/me/strategy-capabilities"));
        assertTrue(ProxyHeaderPolicy.allowed("GET","/api/v1/users/me/strategy-batches"));
        assertFalse(ProxyHeaderPolicy.allowed("DELETE","/api/v1/users/me/strategies/"+id));
        assertFalse(ProxyHeaderPolicy.allowed("GET","/api/v1/users/me/strategies/not-a-uuid"));
        assertFalse(ProxyHeaderPolicy.allowed("POST","/internal/v1/strategies/eval-batch"));
    }
}
