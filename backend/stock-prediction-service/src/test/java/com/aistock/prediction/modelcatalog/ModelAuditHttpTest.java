package com.aistock.prediction.modelcatalog;

import com.aistock.common.ApiExceptionHandler;
import com.aistock.common.ApiResponse;
import com.aistock.prediction.modelcatalog.ModelRecords.ModelAudit;
import com.aistock.prediction.security.PredictionSecurityConfiguration;
import com.aistock.prediction.security.SessionIdentityClient;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.mock.web.MockCookie;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;
import org.springframework.test.context.web.WebAppConfiguration;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * Security/contract test through the real prediction security chain without a
 * database: anonymous 401, ordinary user 403, forged role headers ignored,
 * administrator 200, exact query gates and no reason/result content.
 */
@WebAppConfiguration @SpringJUnitConfig(ModelAuditHttpTest.Config.class)
class ModelAuditHttpTest {
    static final String SERVICE="private-model-test";
    private static final UUID EVENT=UUID.fromString("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa");
    private static final UUID OPERATION=UUID.fromString("bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb");
    private static final UUID MODEL=UUID.fromString("cccccccc-cccc-cccc-cccc-cccccccccccc");
    private static final UUID ACTOR=UUID.fromString("11111111-1111-1111-1111-111111111111");
    @Configuration @EnableWebSecurity @org.springframework.web.servlet.config.annotation.EnableWebMvc
    @Import({PredictionSecurityConfiguration.class,ModelAuditController.class,ApiExceptionHandler.class})
    static class Config {
        @Bean ModelRepository repo(){return mock(ModelRepository.class);}
        @Bean SessionIdentityClient identity(){
            return (input,token)->ApiResponse.success(new SessionIdentityClient.Identity(
                    UUID.nameUUIDFromBytes(input.token().getBytes(StandardCharsets.UTF_8)),
                    input.token().equals("admin-session")?"ADMIN":"USER",false,0),"test");
        }
        @Bean static org.springframework.context.support.PropertySourcesPlaceholderConfigurer properties(){
            var p=new org.springframework.context.support.PropertySourcesPlaceholderConfigurer();
            var props=new java.util.Properties();props.setProperty("aistock.internal.token",SERVICE);p.setProperties(props);return p;
        }
    }
    @Autowired WebApplicationContext context;
    @Autowired ModelRepository repo;
    @Autowired ObjectMapper mapper;
    private final ObjectMapper json=new ObjectMapper().findAndRegisterModules();

    @BeforeEach void clean(){reset(repo);}
    private MockMvc mvc(){return MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();}
    private MockCookie cookie(String token){return new MockCookie("AISTOCK_SESSION",token);}

    @Test void anonymousAndOrdinaryUsersCannotReadModelAudits()throws Exception{
        mvc().perform(get("/api/v1/admin/model-audits")).andExpect(status().isUnauthorized());
        mvc().perform(get("/api/v1/admin/model-audits").cookie(cookie("user-session")).header("X-Role","ADMIN")).andExpect(status().isForbidden());
        verifyNoInteractions(repo);
    }

    @Test void administratorReadsOnlyWhitelistedFieldsWithoutReasonOrResultJson()throws Exception{
        when(repo.audits("op-1",20)).thenReturn(List.of(new ModelAudit(EVENT,OPERATION,MODEL,ACTOR,"PUBLISH",Instant.parse("2026-12-16T01:02:03Z"),"MODEL")));
        var response=mvc().perform(get("/api/v1/admin/model-audits").cookie(cookie("admin-session")).param("traceId","op-1"))
                .andExpect(status().isOk()).andExpect(header().string("Cache-Control","no-store"))
                .andExpect(jsonPath("$.data.length()").value(1))
                .andExpect(jsonPath("$.data[0].eventId").value(EVENT.toString()))
                .andExpect(jsonPath("$.data[0].operationId").value(OPERATION.toString()))
                .andExpect(jsonPath("$.data[0].traceId").value(OPERATION.toString()))
                .andExpect(jsonPath("$.data[0].modelId").value(MODEL.toString()))
                .andExpect(jsonPath("$.data[0].actorId").value(ACTOR.toString()))
                .andExpect(jsonPath("$.data[0].actionCode").value("PUBLISH"))
                .andExpect(jsonPath("$.data[0].occurredAt").exists())
                .andExpect(jsonPath("$.data[0].source").value("MODEL"))
                .andExpect(jsonPath("$.data[0].reason").doesNotExist())
                .andExpect(jsonPath("$.data[0].resultJson").doesNotExist())
                .andReturn();
        var body=response.getResponse().getContentAsString();
        var item=json.readTree(body).path("data").get(0);
        var keys=new TreeSet<String>();item.fieldNames().forEachRemaining(keys::add);
        assertEquals(Set.of("eventId","operationId","traceId","modelId","actorId","actionCode","occurredAt","source"),keys);
        for(var forbidden:List.of("reason","resultjson","requesthash","manifest","审核理由"))assertFalse(body.contains(forbidden),forbidden);
        verify(repo).audits("op-1",20);
    }

    @Test void emptyResultAndRequestTraceEchoAreKept()throws Exception{
        when(repo.audits(null,20)).thenReturn(List.of());
        mvc().perform(get("/api/v1/admin/model-audits").cookie(cookie("admin-session")).header("X-Trace-Id","trace-req-0001"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.traceId").value("trace-req-0001"))
                .andExpect(jsonPath("$.data").isArray()).andExpect(jsonPath("$.data.length()").value(0));
        verify(repo).audits(null,20);
    }

    @Test void invalidQueriesAreRejectedBeforeTheRepository()throws Exception{
        for(var request:List.of(
                get("/api/v1/admin/model-audits").cookie(cookie("admin-session")).param("limit","0"),
                get("/api/v1/admin/model-audits").cookie(cookie("admin-session")).param("limit","51"),
                get("/api/v1/admin/model-audits").cookie(cookie("admin-session")).param("limit","abc"),
                get("/api/v1/admin/model-audits").cookie(cookie("admin-session")).param("foo","1"),
                get("/api/v1/admin/model-audits").cookie(cookie("admin-session")).param("traceId","a","b"),
                get("/api/v1/admin/model-audits").cookie(cookie("admin-session")).param("traceId","a".repeat(65)),
                get("/api/v1/admin/model-audits").cookie(cookie("admin-session")).param("traceId","bad\ntrace"))){
            mvc().perform(request).andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        }
        verifyNoInteractions(repo);
    }

    @Test void onlyGetIsAcceptedThroughSecurity()throws Exception{
        var csrf=new MockCookie("XSRF-TOKEN","known-csrf");
        var postToReadOnly=post("/api/v1/admin/model-audits").cookie(cookie("admin-session"),csrf)
                .header("Origin","http://127.0.0.1:15173").header("X-XSRF-TOKEN",csrf.getValue())
                .contentType("application/json").content("{}");
        mvc().perform(postToReadOnly).andExpect(status().isMethodNotAllowed()).andExpect(jsonPath("$.code").value("METHOD_NOT_ALLOWED"));
        mvc().perform(post("/api/v1/admin/model-audits").cookie(cookie("admin-session")).contentType("application/json").content("{}"))
                .andExpect(status().isForbidden());
        verifyNoInteractions(repo);
    }
}
