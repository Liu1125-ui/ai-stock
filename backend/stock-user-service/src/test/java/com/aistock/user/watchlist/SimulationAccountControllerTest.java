package com.aistock.user.watchlist;

import com.aistock.common.ApiExceptionHandler;
import com.aistock.common.BusinessException;
import com.aistock.user.session.Identity;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.core.MethodParameter;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.support.WebDataBinderFactory;
import org.springframework.web.context.request.NativeWebRequest;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.method.support.ModelAndViewContainer;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class SimulationAccountControllerTest {
    private static final ObjectMapper JSON=new ObjectMapper();
    private final Identity identity=new Identity(UUID.randomUUID(),"USER",false,1);
    private final UsernamePasswordAuthenticationToken token=new UsernamePasswordAuthenticationToken(identity,null,List.of());
    private PersonalStorage store;
    private MockMvc mvc;

    @BeforeEach void setup(){
        store=mock(PersonalStorage.class);
        mvc=MockMvcBuilders.standaloneSetup(new SimulationAccountController(store,JSON)).setControllerAdvice(new ApiExceptionHandler())
                .setCustomArgumentResolvers(new HandlerMethodArgumentResolver(){
                    @Override public boolean supportsParameter(MethodParameter parameter){return Authentication.class.isAssignableFrom(parameter.getParameterType());}
                    @Override public Object resolveArgument(MethodParameter parameter,ModelAndViewContainer container,NativeWebRequest request,WebDataBinderFactory binder){return request.getUserPrincipal();}
                }).build();
    }
    private UsernamePasswordAuthenticationToken auth(){return token;}
    private PersonalStorage.Account account(){return new PersonalStorage.Account(10_000_000L,1L,0,true,PersonalStorage.MAX_INITIAL_CASH_FEN);}

    @Test void getAccountRequiresAuthenticationAndReturnsOwnerView()throws Exception{
        when(store.account(auth())).thenReturn(account());
        mvc.perform(get("/api/v1/users/me/simulation-account").principal(auth()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.initialCashFen").value(10_000_000))
                .andExpect(jsonPath("$.data.revision").value(1)).andExpect(jsonPath("$.data.tradeCount").value(0))
                .andExpect(jsonPath("$.data.initialCashEditable").value(true));
        verify(store).account(auth());
        mvc.perform(get("/api/v1/users/me/simulation-account")).andExpect(status().isUnauthorized());
        verifyNoMoreInteractions(store);
    }

    @Test void putAccountParsesStrictFieldsAndPassesOwnerUpdate()throws Exception{
        when(store.setAccount(auth(),new PersonalStorage.AccountUpdate(10_000_000L,0L))).thenReturn(account());
        mvc.perform(put("/api/v1/users/me/simulation-account").principal(auth()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"initialCashFen\":10000000,\"expectedRevision\":0}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.revision").value(1));
        verify(store).setAccount(auth(),new PersonalStorage.AccountUpdate(10_000_000L,0L));
        when(store.setAccount(auth(),new PersonalStorage.AccountUpdate(null,3L))).thenReturn(new PersonalStorage.Account(null,4L,0,true,PersonalStorage.MAX_INITIAL_CASH_FEN));
        mvc.perform(put("/api/v1/users/me/simulation-account").principal(auth()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"initialCashFen\":null,\"expectedRevision\":3}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.initialCashFen").value(org.hamcrest.Matchers.nullValue()));
        verify(store).setAccount(auth(),new PersonalStorage.AccountUpdate(null,3L));
    }

    @Test void malformedAccountBodiesAndQueryParametersNeverReachService()throws Exception{
        String[] badBodies={
                "{\"initialCashFen\":10000000}",
                "{\"initialCashFen\":10000000,\"expectedRevision\":0,\"userId\":\"forged\"}",
                "{\"initialCashFen\":10000000,\"initialCashFen\":10000001,\"expectedRevision\":0}",
                "{\"initialCashFen\":\"10000000\",\"expectedRevision\":0}",
                "{\"initialCashFen\":10000000.5,\"expectedRevision\":0}",
                "{\"initialCashFen\":true,\"expectedRevision\":0}",
                "{\"initialCashFen\":10000000,\"expectedRevision\":null}",
                "{\"initialCashFen\":10000000,\"expectedRevision\":-1}",
                "{\"initialCashFen\":0,\"expectedRevision\":0}",
                "{\"initialCashFen\":-1,\"expectedRevision\":0}",
                "{\"initialCashFen\":"+(PersonalStorage.MAX_INITIAL_CASH_FEN+1)+",\"expectedRevision\":0}",
                "{\"initialCashFen\":9223372036854775808,\"expectedRevision\":0}",
                "[]",
                "not-json"
        };
        for(String bad:badBodies){
            mvc.perform(put("/api/v1/users/me/simulation-account").principal(auth()).contentType(MediaType.APPLICATION_JSON).content(bad))
                    .andExpect(status().isBadRequest());
        }
        mvc.perform(put("/api/v1/users/me/simulation-account").principal(auth()).contentType(MediaType.APPLICATION_JSON).param("userId","forged")
                .content("{\"initialCashFen\":10000000,\"expectedRevision\":0}")).andExpect(status().isBadRequest());
        mvc.perform(put("/api/v1/users/me/simulation-account").principal(auth()).contentType(MediaType.APPLICATION_JSON).content("x".repeat(4097)))
                .andExpect(status().isPayloadTooLarge());
        verifyNoInteractions(store);
    }

    @Test void businessErrorsKeepTheirStatusAndCodes()throws Exception{
        when(store.setAccount(auth(),new PersonalStorage.AccountUpdate(10_000_000L,0L))).thenThrow(PersonalStorage.accountLocked());
        mvc.perform(put("/api/v1/users/me/simulation-account").principal(auth()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"initialCashFen\":10000000,\"expectedRevision\":0}"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("SIMULATION_ACCOUNT_LOCKED"));
        when(store.account(auth())).thenThrow(new BusinessException("VALIDATION_FAILED","读取失败",HttpStatus.INTERNAL_SERVER_ERROR));
        mvc.perform(get("/api/v1/users/me/simulation-account").principal(auth())).andExpect(status().isInternalServerError());
    }
}
