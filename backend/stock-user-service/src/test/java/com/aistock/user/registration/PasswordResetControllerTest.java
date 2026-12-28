package com.aistock.user.registration;

import com.aistock.common.ApiExceptionHandler;
import com.aistock.user.support.AuthDatabaseFixture;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

@Tag("mysql")
class PasswordResetControllerTest {
    @Test void acceptsAnyValidEmailAndDoesNotExposeTheCode() throws Exception {
        var db=new AuthDatabaseFixture();
        byte[] key="0123456789abcdef0123456789abcdef".getBytes(StandardCharsets.US_ASCII);
        var service=new PasswordResetService(db.jdbc(),key,new RegistrationPayloadCodec(key),db.clock(),new RateLimitService(db.jdbc(),key));
        var mvc=MockMvcBuilders.standaloneSetup(new PasswordResetController(service)).setControllerAdvice(new ApiExceptionHandler()).build();
        mvc.perform(post("/api/v1/auth/password-reset-challenges").contentType("application/json").content("{\"email\":\"member@example.com\"}"))
                .andExpect(status().isAccepted()).andExpect(jsonPath("$.code").value("OK"))
                .andExpect(jsonPath("$.data.challengeId").exists()).andExpect(jsonPath("$.data.email").doesNotExist())
                .andExpect(jsonPath("$.data.code").doesNotExist());
        mvc.perform(post("/api/v1/auth/password-reset-challenges").contentType("application/json").content("{\"email\":\"bad-address\"}"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
    }

    @Test void confirmsWithTheIssuedCode() throws Exception {
        var db=new AuthDatabaseFixture();
        byte[] key="0123456789abcdef0123456789abcdef".getBytes(StandardCharsets.US_ASCII);
        var codec=new RegistrationPayloadCodec(key);
        var service=new PasswordResetService(db.jdbc(),key,codec,db.clock(),new RateLimitService(db.jdbc(),key));
        String email=UUID.randomUUID()+"@example.com";
        var users=new com.aistock.user.account.UserRepository(db.jdbc());
        UUID id=UUID.randomUUID();
        users.insertVerifiedOrdinaryUser(id,email,new com.aistock.user.account.PasswordHasher().encode("Fixture-password-7"),"测试用户",db.clock().instant());
        var mvc=MockMvcBuilders.standaloneSetup(new PasswordResetController(service)).setControllerAdvice(new ApiExceptionHandler()).build();
        var result=mvc.perform(post("/api/v1/auth/password-reset-challenges").contentType("application/json").content("{\"email\":\""+email+"\"}"))
                .andExpect(status().isAccepted()).andReturn();
        String body=result.getResponse().getContentAsString();
        UUID challengeId=UUID.fromString(new com.fasterxml.jackson.databind.ObjectMapper().readTree(body).path("data").path("challengeId").asText());
        String code=RegistrationTestMail.read(db.jdbc(),challengeId,codec).code();
        mvc.perform(post("/api/v1/auth/password-reset").contentType("application/json")
                        .content("{\"challengeId\":\""+challengeId+"\",\"code\":\""+code+"\",\"password\":\"Fresh-password-8\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.code").value("OK"));
    }
}
