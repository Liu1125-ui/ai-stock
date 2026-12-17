package com.aistock.prediction.modelcatalog;

import com.aistock.common.ApiExceptionHandler;
import com.aistock.prediction.modelcatalog.ModelRecords.Actor;
import com.aistock.prediction.modelcatalog.ModelRecords.ModelAudit;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.core.MethodParameter;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.support.WebDataBinderFactory;
import org.springframework.web.context.request.NativeWebRequest;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.method.support.ModelAndViewContainer;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class ModelAuditControllerTest {
    private static final ObjectMapper JSON=new ObjectMapper().findAndRegisterModules().disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
    private static final UUID ACTOR=UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID EVENT=UUID.fromString("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa");
    private static final UUID OPERATION=UUID.fromString("bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb");
    private static final UUID MODEL=UUID.fromString("cccccccc-cccc-cccc-cccc-cccccccccccc");
    private final Actor admin=new Actor(ACTOR,"ADMIN");
    private final UsernamePasswordAuthenticationToken adminToken=new UsernamePasswordAuthenticationToken(admin,null,List.of());
    private final UsernamePasswordAuthenticationToken userToken=new UsernamePasswordAuthenticationToken(new Actor(UUID.randomUUID(),"USER"),null,List.of());
    private ModelRepository repo;
    private MockMvc mvc;

    @BeforeEach void setup(){
        repo=mock(ModelRepository.class);
        mvc=MockMvcBuilders.standaloneSetup(new ModelAuditController(repo)).setControllerAdvice(new ApiExceptionHandler())
                .setMessageConverters(new MappingJackson2HttpMessageConverter(JSON))
                .setCustomArgumentResolvers(new HandlerMethodArgumentResolver(){
                    @Override public boolean supportsParameter(MethodParameter parameter){return Authentication.class.isAssignableFrom(parameter.getParameterType());}
                    @Override public Object resolveArgument(MethodParameter parameter,ModelAndViewContainer container,NativeWebRequest request,WebDataBinderFactory binder){return request.getUserPrincipal();}
                }).build();
    }

    @Test void administratorReceivesOnlyWhitelistedModelAuditFields()throws Exception{
        var view=new ModelAudit(EVENT,OPERATION,MODEL,ACTOR,"PUBLISH",Instant.parse("2026-12-16T01:02:03Z"),"MODEL");
        when(repo.audits("op-1",20)).thenReturn(List.of(view));
        var response=mvc.perform(get("/api/v1/admin/model-audits").principal(adminToken).header("X-Trace-Id","trace-request-1")
                        .param("traceId","op-1"))
                .andExpect(status().isOk()).andExpect(header().string("Cache-Control","no-store"))
                .andExpect(jsonPath("$.traceId").value("trace-request-1"))
                .andExpect(jsonPath("$.data[0].eventId").value(EVENT.toString()))
                .andExpect(jsonPath("$.data[0].operationId").value(OPERATION.toString()))
                .andExpect(jsonPath("$.data[0].traceId").value(OPERATION.toString()))
                .andExpect(jsonPath("$.data[0].modelId").value(MODEL.toString()))
                .andExpect(jsonPath("$.data[0].actorId").value(ACTOR.toString()))
                .andExpect(jsonPath("$.data[0].actionCode").value("PUBLISH"))
                .andExpect(jsonPath("$.data[0].occurredAt").value("2026-12-16T01:02:03Z"))
                .andExpect(jsonPath("$.data[0].source").value("MODEL"))
                .andExpect(jsonPath("$.data[0].reason").doesNotExist())
                .andExpect(jsonPath("$.data[0].resultJson").doesNotExist()).andReturn();
        var item=JSON.readTree(response.getResponse().getContentAsString()).path("data").get(0);
        var keys=new TreeSet<String>();item.fieldNames().forEachRemaining(keys::add);
        assertEquals(Set.of("eventId","operationId","traceId","modelId","actorId","actionCode","occurredAt","source"),keys);
        var body=response.getResponse().getContentAsString();
        for(var forbidden:List.of("reason","resultjson","requesthash","manifest","review","审核"))assertFalse(body.contains(forbidden),forbidden);
        verify(repo).audits("op-1",20);
    }

    @Test void emptyResultIsAnEmptyListAndLimitDefaultsToTwenty()throws Exception{
        when(repo.audits(null,20)).thenReturn(List.of());
        mvc.perform(get("/api/v1/admin/model-audits").principal(adminToken))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data").isArray()).andExpect(jsonPath("$.data.length()").value(0));
        verify(repo).audits(null,20);
    }

    @Test void ordinaryUsersAndAnonymousRequestsAreRejectedBeforeAnyRead()throws Exception{
        mvc.perform(get("/api/v1/admin/model-audits").principal(userToken)).andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
        mvc.perform(get("/api/v1/admin/model-audits")).andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("AUTH_REQUIRED"));
        verifyNoInteractions(repo);
    }

    @Test void invalidQueriesNeverReachTheRepository()throws Exception{
        for(var request:List.of(
                get("/api/v1/admin/model-audits").principal(adminToken).param("limit","0"),
                get("/api/v1/admin/model-audits").principal(adminToken).param("limit","51"),
                get("/api/v1/admin/model-audits").principal(adminToken).param("limit","abc"),
                get("/api/v1/admin/model-audits").principal(adminToken).param("foo","1"),
                get("/api/v1/admin/model-audits").principal(adminToken).param("traceId","a","b"),
                get("/api/v1/admin/model-audits").principal(adminToken).param("traceId","a".repeat(65)),
                get("/api/v1/admin/model-audits").principal(adminToken).param("traceId","bad\ntrace"),
                get("/api/v1/admin/model-audits").principal(adminToken).contentType("application/json").content("{}"))){
            mvc.perform(request).andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        }
        verifyNoInteractions(repo);
    }

    @Test void nonGetMethodsAreRejectedWithoutReadingData()throws Exception{
        for(var request:List.of(
                post("/api/v1/admin/model-audits").principal(adminToken).contentType("application/json").content("{}"),
                put("/api/v1/admin/model-audits").principal(adminToken).contentType("application/json").content("{}"),
                patch("/api/v1/admin/model-audits").principal(adminToken).contentType("application/json").content("{}"),
                delete("/api/v1/admin/model-audits").principal(adminToken))){
            mvc.perform(request).andExpect(status().isMethodNotAllowed()).andExpect(jsonPath("$.code").value("METHOD_NOT_ALLOWED"));
        }
        verifyNoInteractions(repo);
    }
}
