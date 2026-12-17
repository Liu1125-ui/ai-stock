package com.aistock.user.admin;

import com.aistock.common.ApiExceptionHandler;
import com.aistock.common.BusinessException;
import com.aistock.user.session.Identity;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.core.MethodParameter;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.support.WebDataBinderFactory;
import org.springframework.web.context.request.NativeWebRequest;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.method.support.ModelAndViewContainer;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class AdminAuditControllerTest {
    private static final ObjectMapper JSON=new ObjectMapper().findAndRegisterModules().disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
    private final UUID operator=UUID.randomUUID();
    private final UUID target=UUID.randomUUID();
    private final Identity identity=new Identity(operator,"ADMIN",false,1);
    private final UsernamePasswordAuthenticationToken token=new UsernamePasswordAuthenticationToken(identity,null,List.of());
    private AdminUserService admins;
    private MockMvc mvc;

    @BeforeEach void setup(){
        admins=mock(AdminUserService.class);
        mvc=MockMvcBuilders.standaloneSetup(new AdminAuditController(admins)).setControllerAdvice(new ApiExceptionHandler())
                .setMessageConverters(new MappingJackson2HttpMessageConverter(JSON))
                .setCustomArgumentResolvers(new HandlerMethodArgumentResolver(){
                    @Override public boolean supportsParameter(MethodParameter parameter){return Authentication.class.isAssignableFrom(parameter.getParameterType());}
                    @Override public Object resolveArgument(MethodParameter parameter,ModelAndViewContainer container,NativeWebRequest request,WebDataBinderFactory binder){return request.getUserPrincipal();}
                }).build();
    }
    private UsernamePasswordAuthenticationToken auth(){return token;}

    @Test void returnsOnlyWhitelistedAuditFieldsAndPassesExactFilters()throws Exception{
        var view=new AuditView("audit-1",operator.toString(),target.toString(),"SIMULATION_LEDGER_RESET","SUCCESS","trace-a",Instant.parse("2026-12-16T01:02:03Z"));
        when(admins.audits(operator,"trace-a",5)).thenReturn(List.of(view));
        var response=mvc.perform(get("/api/v1/admin/audits").principal(auth()).header("X-Trace-Id","trace-request-1")
                        .param("traceId","trace-a").param("limit","5"))
                .andExpect(status().isOk()).andExpect(header().string("Cache-Control","no-store"))
                .andExpect(jsonPath("$.traceId").value("trace-request-1"))
                .andExpect(jsonPath("$.data[0].auditId").value("audit-1"))
                .andExpect(jsonPath("$.data[0].operatorId").value(operator.toString()))
                .andExpect(jsonPath("$.data[0].targetId").value(target.toString()))
                .andExpect(jsonPath("$.data[0].action").value("SIMULATION_LEDGER_RESET"))
                .andExpect(jsonPath("$.data[0].result").value("SUCCESS"))
                .andExpect(jsonPath("$.data[0].traceId").value("trace-a"))
                .andExpect(jsonPath("$.data[0].occurredAt").value("2026-12-16T01:02:03Z"))
                .andExpect(jsonPath("$.data[0].source").value("USER")).andReturn();
        var item=JSON.readTree(response.getResponse().getContentAsString()).path("data").get(0);
        var keys=new TreeSet<String>();item.fieldNames().forEachRemaining(keys::add);
        assertEquals(Set.of("auditId","operatorId","targetId","action","result","traceId","occurredAt","source"),keys);
        var body=response.getResponse().getContentAsString();
        for(var forbidden:List.of("email","password","token","requestBody","responseBody","credential"))assertFalse(body.toLowerCase().contains(forbidden),forbidden);
        verify(admins).audits(operator,"trace-a",5);
    }
    @Test void targetIdFilterCallsUserAuditWithExactTarget()throws Exception{
        var view=new AuditView("audit-9",operator.toString(),"announcement-1","ANNOUNCEMENT_PUBLISH","SUCCESS","trace-publish",Instant.parse("2026-12-17T01:02:03Z"));
        when(admins.audits(operator,"trace-publish","announcement-1",5)).thenReturn(List.of(view));
        mvc.perform(get("/api/v1/admin/audits").principal(auth())
                        .param("traceId"," trace-publish ").param("targetId"," announcement-1 ").param("limit","5"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data[0].targetId").value("announcement-1"))
                .andExpect(jsonPath("$.data[0].action").value("ANNOUNCEMENT_PUBLISH"));
        verify(admins).audits(operator,"trace-publish","announcement-1",5);
    }
    @Test void emptyResultIsAnEmptyListAndDefaultsApply()throws Exception{
        when(admins.audits(operator,null,20)).thenReturn(List.of());
        mvc.perform(get("/api/v1/admin/audits").principal(auth()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data").isArray()).andExpect(jsonPath("$.data.length()").value(0));
        verify(admins).audits(operator,null,20);
        when(admins.audits(operator,null,20)).thenReturn(List.of());
        mvc.perform(get("/api/v1/admin/audits").principal(auth()).param("traceId",""))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.length()").value(0));
    }
    @Test void invalidQueriesNeverReachTheService()throws Exception{
        var calls=new ArrayList<String>();
        for(var request:List.of(
                get("/api/v1/admin/audits").principal(auth()).param("limit","0"),
                get("/api/v1/admin/audits").principal(auth()).param("limit","51"),
                get("/api/v1/admin/audits").principal(auth()).param("limit","abc"),
                get("/api/v1/admin/audits").principal(auth()).param("limit","01"),
                get("/api/v1/admin/audits").principal(auth()).param("foo","1"),
                get("/api/v1/admin/audits").principal(auth()).param("traceId","a").param("traceId","b"),
                get("/api/v1/admin/audits").principal(auth()).param("traceId","a".repeat(65)),
                get("/api/v1/admin/audits").principal(auth()).param("traceId","bad\ntrace"),
                get("/api/v1/admin/audits").principal(auth()).param("targetId","a".repeat(65)),
                get("/api/v1/admin/audits").principal(auth()).param("targetId","bad\ntarget"),
                get("/api/v1/admin/audits").principal(auth()).param("targetId","a").param("targetId","b"),
                get("/api/v1/admin/audits").principal(auth()).contentType("application/json").content("{}"))){
            mvc.perform(request).andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        }
        verifyNoInteractions(admins);
    }
    @Test void serviceDenialIsPropagatedAsForbidden()throws Exception{
        when(admins.audits(any(),any(),anyInt())).thenThrow(new BusinessException("ACCESS_DENIED","需要管理员权限",HttpStatus.FORBIDDEN));
        mvc.perform(get("/api/v1/admin/audits").principal(auth()))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
    }
    @Test void nonGetMethodsAreRejectedWithoutReadingData()throws Exception{
        for(var request:List.of(
                post("/api/v1/admin/audits").principal(auth()).contentType("application/json").content("{}"),
                put("/api/v1/admin/audits").principal(auth()).contentType("application/json").content("{}"),
                patch("/api/v1/admin/audits").principal(auth()).contentType("application/json").content("{}"),
                delete("/api/v1/admin/audits").principal(auth()))){
            mvc.perform(request).andExpect(status().isMethodNotAllowed()).andExpect(jsonPath("$.code").value("METHOD_NOT_ALLOWED"));
        }
        verifyNoInteractions(admins);
    }
}
