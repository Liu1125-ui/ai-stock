package com.aistock.user.position;

import com.aistock.common.ApiExceptionHandler;
import com.aistock.common.BusinessException;
import com.aistock.user.session.Identity;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.core.MethodParameter;
import org.springframework.http.MediaType;
import org.springframework.security.core.Authentication;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.support.WebDataBinderFactory;
import org.springframework.web.context.request.NativeWebRequest;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.method.support.ModelAndViewContainer;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class PositionImportControllerTest {
    private static final ObjectMapper JSON=new ObjectMapper();
    private final Identity identity=new Identity(UUID.randomUUID(),"USER",false,1);
    private final UUID request=UUID.randomUUID();
    private final UUID position=UUID.randomUUID();
    private PositionImportService service;
    private MockMvc mvc;

    @BeforeEach void setup(){
        service=mock(PositionImportService.class);
        mvc=MockMvcBuilders.standaloneSetup(new PositionImportController(service,JSON)).setControllerAdvice(new ApiExceptionHandler())
                .setCustomArgumentResolvers(new HandlerMethodArgumentResolver(){
                    @Override public boolean supportsParameter(MethodParameter parameter){return Authentication.class.isAssignableFrom(parameter.getParameterType());}
                    @Override public Object resolveArgument(MethodParameter parameter,ModelAndViewContainer container,NativeWebRequest request,WebDataBinderFactory binder){return request.getUserPrincipal();}
                }).build();
    }
    private UsernamePasswordAuthenticationToken auth(){return new UsernamePasswordAuthenticationToken(identity,null,List.of());}
    private String json(Object value)throws Exception{return JSON.writeValueAsString(value);}
    private PositionImportRecords.Receipt receipt(){
        return new PositionImportRecords.Receipt(request,"IMPORTED","持仓导入已保存","0","0","1",1,0,0,0,Instant.parse("2026-12-16T00:00:00Z"));
    }

    @Test void authenticatedPreflightAndApplyPassVerifiedOwnerAndBodyToService()throws Exception{
        var preview=new PositionImportRecords.Preview("3",true,List.of(),List.of(),List.of(),0,0,0,0);
        when(service.preflight(identity,"instrumentId,quantity,averageCost\nSH600030,1,20")).thenReturn(preview);
        mvc.perform(post("/api/v1/users/me/positions/imports/preflight").principal(auth()).contentType(MediaType.APPLICATION_JSON)
                .content(json(Map.of("csv","instrumentId,quantity,averageCost\nSH600030,1,20"))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.valid").value(true));
        when(service.apply(identity,request,3L,"csv")).thenReturn(receipt());
        mvc.perform(post("/api/v1/users/me/positions/imports").principal(auth()).contentType(MediaType.APPLICATION_JSON)
                .content(json(Map.of("requestId",request.toString(),"expectedBookRevision","3","csv","csv"))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.state").value("IMPORTED"))
                .andExpect(jsonPath("$.data.bookRevision").value("1"));
        verify(service).preflight(identity,"instrumentId,quantity,averageCost\nSH600030,1,20");
        verify(service).apply(identity,request,3L,"csv");
    }

    @Test void operationReceiptUsesOwnerAndRejectsMalformedIdsOrQuery()throws Exception{
        when(service.operation(identity,request)).thenReturn(receipt());
        mvc.perform(get("/api/v1/users/me/positions/imports/operations/"+request).principal(auth()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.requestId").value(request.toString()));
        mvc.perform(get("/api/v1/users/me/positions/imports/operations/not-a-uuid").principal(auth())).andExpect(status().isBadRequest());
        mvc.perform(get("/api/v1/users/me/positions/imports/operations/"+request).principal(auth()).param("ownerId","forged")).andExpect(status().isBadRequest());
        verify(service).operation(identity,request);
    }

    @Test void missingOrForgedAuthenticationIsRejectedBeforeServiceOrWrites()throws Exception{
        mvc.perform(post("/api/v1/users/me/positions/imports/preflight").contentType(MediaType.APPLICATION_JSON)
                .content(json(Map.of("csv","csv")))).andExpect(status().isUnauthorized());
        var forged=new UsernamePasswordAuthenticationToken("forged",null,List.of());
        mvc.perform(post("/api/v1/users/me/positions/imports/preflight").principal(forged).contentType(MediaType.APPLICATION_JSON)
                .content(json(Map.of("csv","csv")))).andExpect(status().isUnauthorized());
        verifyNoInteractions(service);
    }

    @Test void strictJsonQueryRevisionAndBodyLimitsAreRejected()throws Exception{
        for(Object body:List.of(Map.of("csv","a","extra",1),Map.of("csv",1),Map.of("requestId",request.toString(),"expectedBookRevision","01","csv","a"))){
            mvc.perform(post("/api/v1/users/me/positions/imports").principal(auth()).contentType(MediaType.APPLICATION_JSON).content(json(body)))
                    .andExpect(status().isBadRequest());
        }
        mvc.perform(post("/api/v1/users/me/positions/imports/preflight").principal(auth()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"csv\":\"a\",\"csv\":\"b\"}")).andExpect(status().isBadRequest());
        mvc.perform(post("/api/v1/users/me/positions/imports/preflight").principal(auth()).contentType(MediaType.APPLICATION_JSON)
                .content(json(Map.of("csv","a"))).param("ownerId","forged")).andExpect(status().isBadRequest());
        mvc.perform(post("/api/v1/users/me/positions/imports").principal(auth()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"requestId\":\""+request+"\",\"expectedBookRevision\":\"0\",\"csv\":\""+"x".repeat(131073)+"\"}"))
                .andExpect(status().isPayloadTooLarge());
        verifyNoInteractions(service);
    }
}
