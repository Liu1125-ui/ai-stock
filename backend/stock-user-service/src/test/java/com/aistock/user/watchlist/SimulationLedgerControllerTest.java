package com.aistock.user.watchlist;

import com.aistock.common.ApiExceptionHandler;
import com.aistock.user.session.Identity;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.core.MethodParameter;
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

class SimulationLedgerControllerTest {
    private static final ObjectMapper JSON=new ObjectMapper().findAndRegisterModules();
    private final Identity identity=new Identity(UUID.randomUUID(),"USER",false,1);
    private final UsernamePasswordAuthenticationToken token=new UsernamePasswordAuthenticationToken(identity,null,List.of());
    private PersonalStorage store;
    private MockMvc mvc;
    private final UUID requestId=UUID.randomUUID();
    private final UUID archiveId=UUID.randomUUID();
    private final PersonalStorage.Trade trade=new PersonalStorage.Trade(1,"SH600030",LocalDate.of(2025,5,7),100,1000,500,"备注",false);
    private final PersonalStorage.ArchiveSummary archive=new PersonalStorage.ArchiveSummary(archiveId,Instant.parse("2026-12-16T03:00:00Z"),100000L,2,1);
    private final PersonalStorage.ImportReceipt receipt=new PersonalStorage.ImportReceipt(requestId,"IMPORTED","CSV 回导已保存",1L,1L,100000L,0,1,1,Instant.parse("2026-12-16T03:00:00Z"));
    private final PersonalStorage.ImportPreview preview=new PersonalStorage.ImportPreview(true,List.of(),1,0,1L,100000L,List.of(trade));

    @BeforeEach void setup(){
        store=mock(PersonalStorage.class);
        mvc=MockMvcBuilders.standaloneSetup(new SimulationLedgerController(store,JSON)).setControllerAdvice(new ApiExceptionHandler())
                .setCustomArgumentResolvers(new HandlerMethodArgumentResolver(){
                    @Override public boolean supportsParameter(MethodParameter parameter){return Authentication.class.isAssignableFrom(parameter.getParameterType());}
                    @Override public Object resolveArgument(MethodParameter parameter,ModelAndViewContainer container,NativeWebRequest request,WebDataBinderFactory binder){return request.getUserPrincipal();}
                }).build();
    }
    private UsernamePasswordAuthenticationToken auth(){return token;}

    @Test void voidAndResetAcceptStrictBodiesAndPassOwner()throws Exception{
        when(store.voidTrade(auth(),requestId,2)).thenReturn(List.of(trade));
        mvc.perform(post("/api/v1/users/me/simulation-trades/void").principal(auth()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"requestId\":\""+requestId+"\",\"seq\":2}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data[0].seq").value(1));
        verify(store).voidTrade(auth(),requestId,2);
        when(store.reset(auth(),new PersonalStorage.ResetInput(requestId,2,1),null)).thenReturn(archive);
        mvc.perform(post("/api/v1/users/me/simulation-ledger/reset").principal(auth()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"requestId\":\""+requestId+"\",\"expectedRows\":2,\"expectedAccountRevision\":1}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.archiveId").value(archiveId.toString()))
                .andExpect(jsonPath("$.data.tradeCount").value(2));
        verify(store).reset(auth(),new PersonalStorage.ResetInput(requestId,2,1),null);
    }

    @Test void resetForwardsRequestTraceHeaderForAudit()throws Exception{
        var traceId="trace-reset-20261216";
        when(store.reset(auth(),new PersonalStorage.ResetInput(requestId,2,1),traceId)).thenReturn(archive);
        mvc.perform(post("/api/v1/users/me/simulation-ledger/reset").principal(auth())
                        .header("X-Trace-Id",traceId).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"requestId\":\""+requestId+"\",\"expectedRows\":2,\"expectedAccountRevision\":1}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.traceId").value(traceId));
        verify(store).reset(auth(),new PersonalStorage.ResetInput(requestId,2,1),traceId);
    }

    @Test void archivesPreflightImportAndOperationReadsReturnOwnerData()throws Exception{
        when(store.archives(auth())).thenReturn(List.of(archive));
        mvc.perform(get("/api/v1/users/me/simulation-archives").principal(auth()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data[0].archiveId").value(archiveId.toString()));
        when(store.archive(auth(),archiveId)).thenReturn(new PersonalStorage.ArchiveDetail(archiveId,archive.archivedAt(),archive.initialCashFen(),List.of(trade)));
        mvc.perform(get("/api/v1/users/me/simulation-archives/"+archiveId).principal(auth()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.trades[0].note").value("备注"));
        String csv="日期,股票,股数(负数为卖出),成交价(元),费用(元),备注\n2025-05-07,SH600030,100,10.00,5.00,备注";
        when(store.previewImport(auth(),csv)).thenReturn(preview);
        mvc.perform(post("/api/v1/users/me/simulation-trades/imports/preflight").principal(auth()).contentType(MediaType.APPLICATION_JSON)
                .content(JSON.writeValueAsString(java.util.Map.of("csv",csv))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.valid").value(true));
        when(store.importTrades(auth(),new PersonalStorage.ImportInput(requestId,0,1L,csv))).thenReturn(receipt);
        mvc.perform(post("/api/v1/users/me/simulation-trades/imports").principal(auth()).contentType(MediaType.APPLICATION_JSON)
                .content(JSON.writeValueAsString(java.util.Map.of("requestId",requestId.toString(),"expectedRows",0,"expectedAccountRevision",1,"csv",csv))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.state").value("IMPORTED"));
        when(store.importOperation(auth(),requestId)).thenReturn(receipt);
        mvc.perform(get("/api/v1/users/me/simulation-trades/imports/operations/"+requestId).principal(auth()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.requestId").value(requestId.toString()));
        verify(store).archives(auth()); verify(store).archive(auth(),archiveId); verify(store).previewImport(auth(),csv);
        verify(store).importTrades(auth(),new PersonalStorage.ImportInput(requestId,0,1L,csv)); verify(store).importOperation(auth(),requestId);
    }

    @Test void malformedStrictBodiesAndQueriesNeverReachService()throws Exception{
        mvc.perform(post("/api/v1/users/me/simulation-trades/void").principal(auth()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"requestId\":\""+requestId+"\",\"seq\":\"2\"}")).andExpect(status().isBadRequest());
        mvc.perform(post("/api/v1/users/me/simulation-trades/void").principal(auth()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"requestId\":\""+requestId+"\",\"seq\":2,\"extra\":1}")).andExpect(status().isBadRequest());
        mvc.perform(post("/api/v1/users/me/simulation-trades/void").principal(auth()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"requestId\":\"not-a-uuid\",\"seq\":2}")).andExpect(status().isBadRequest());
        mvc.perform(post("/api/v1/users/me/simulation-trades/void").principal(auth()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"requestId\":\""+requestId+"\",\"seq\":0}")).andExpect(status().isBadRequest());
        mvc.perform(post("/api/v1/users/me/simulation-ledger/reset").principal(auth()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"requestId\":\""+requestId+"\",\"expectedRows\":-1,\"expectedAccountRevision\":0}")).andExpect(status().isBadRequest());
        mvc.perform(post("/api/v1/users/me/simulation-trades/imports/preflight").principal(auth()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"csv\":\"x\"}").param("userId","forged")).andExpect(status().isBadRequest());
        mvc.perform(post("/api/v1/users/me/simulation-trades/imports").principal(auth()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"requestId\":\""+requestId+"\",\"expectedRows\":0,\"expectedAccountRevision\":1}")).andExpect(status().isBadRequest());
        mvc.perform(get("/api/v1/users/me/simulation-archives/not-a-uuid").principal(auth())).andExpect(status().isBadRequest());
        mvc.perform(get("/api/v1/users/me/simulation-archives").principal(auth()).param("userId","forged")).andExpect(status().isBadRequest());
        mvc.perform(post("/api/v1/users/me/simulation-trades/void").principal(auth()).contentType(MediaType.APPLICATION_JSON).content("x".repeat(4097)))
                .andExpect(status().isPayloadTooLarge());
        mvc.perform(get("/api/v1/users/me/simulation-archives")).andExpect(status().isUnauthorized());
        verifyNoInteractions(store);
    }

    @Test void serviceConflictsAndNotFoundKeepCodes()throws Exception{
        when(store.voidTrade(auth(),requestId,2)).thenThrow(PersonalStorage.voidConflict());
        mvc.perform(post("/api/v1/users/me/simulation-trades/void").principal(auth()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"requestId\":\""+requestId+"\",\"seq\":2}"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("REVISION_CONFLICT"));
        when(store.archive(auth(),archiveId)).thenThrow(PersonalStorage.notFound());
        mvc.perform(get("/api/v1/users/me/simulation-archives/"+archiveId).principal(auth()))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));
    }
}
