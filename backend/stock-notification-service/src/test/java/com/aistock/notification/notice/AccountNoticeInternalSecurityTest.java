package com.aistock.notification.notice;

import com.aistock.common.ApiExceptionHandler;
import com.aistock.notification.alert.AlertEvaluationTokenFilter;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class AccountNoticeInternalSecurityTest {
    private static final ObjectMapper MAPPER=new ObjectMapper();
    private static final String TOKEN="internal-token-fixture";
    private AccountNoticeService service;
    private MockMvc mvc;
    private final UUID noticeId=UUID.randomUUID();
    private final String body="{\"noticeKey\":\"prediction:"+UUID.randomUUID()+":completed\"}";

    @BeforeEach void setup(){
        service=mock(AccountNoticeService.class);
        mvc=MockMvcBuilders.standaloneSetup(new AccountNoticeInternalController(service))
                .setControllerAdvice(new ApiExceptionHandler())
                .addFilters(new AlertEvaluationTokenFilter(TOKEN,MAPPER)).build();
    }

    private org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder request(String token){
        var builder=post("/internal/v1/account-notices").contentType("application/json").content(body);
        return token==null?builder:builder.header("X-Service-Token",token);
    }

    @Test void requiresTheServiceToken() throws Exception {
        mvc.perform(request(null)).andExpect(status().isUnauthorized());
        mvc.perform(request("wrong")).andExpect(status().isUnauthorized());
        verifyNoInteractions(service);
    }

    @Test void createsAndReplaysIdempotently() throws Exception {
        when(service.create(any())).thenReturn(new AccountNoticeRecords.CreateResult(noticeId,true),new AccountNoticeRecords.CreateResult(noticeId,false));
        mvc.perform(request(TOKEN)).andExpect(status().isCreated()).andExpect(jsonPath("$.code").value("OK"))
                .andExpect(jsonPath("$.data.noticeId").value(noticeId.toString())).andExpect(jsonPath("$.data.created").value(true));
        mvc.perform(request(TOKEN)).andExpect(status().isOk()).andExpect(jsonPath("$.data.created").value(false));
    }

    @Test void rejectsOversizedPayloads() throws Exception {
        mvc.perform(post("/internal/v1/account-notices").header("X-Service-Token",TOKEN).contentType("application/json").content("x".repeat(4097)))
                .andExpect(status().isPayloadTooLarge());
        verifyNoInteractions(service);
    }
}
