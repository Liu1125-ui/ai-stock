package com.aistock.market.ingestion;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import static org.junit.jupiter.api.Assertions.*;
class CandidateRequestFilterTest {
    @Test void deniesUnauthenticatedBodyBeforeDispatch() throws Exception {
        var filter=new CandidateRequestFilter("private-service",64);
        var request=new MockHttpServletRequest("POST","/internal/v1/market/versions");
        request.setContent(new byte[100]);var response=new MockHttpServletResponse();var called=new AtomicBoolean();
        filter.doFilter(request,response,(req,res)->called.set(true));
        assertEquals(401,response.getStatus());assertFalse(called.get());
        assertTrue(response.getContentAsString().contains("INTERNAL_AUTH_REQUIRED"));
    }
    @Test void boundsAuthenticatedPayloadAndPreservesValidBody() throws Exception {
        var filter=new CandidateRequestFilter("private-service",64);
        var request=new MockHttpServletRequest("POST","/internal/v1/market/versions");request.addHeader("X-Service-Token","private-service");
        request.setContent(new byte[65]);var response=new MockHttpServletResponse();var called=new AtomicBoolean();
        filter.doFilter(request,response,(req,res)->called.set(true));
        assertEquals(413,response.getStatus());assertFalse(called.get());
        var small=new MockHttpServletRequest("POST","/internal/v1/market/versions");small.addHeader("X-Service-Token","private-service");small.setContent("{}".getBytes());
        var success=new MockHttpServletResponse();
        filter.doFilter(small,success,(req,res)->assertEquals("{}",new String(req.getInputStream().readAllBytes())));
        assertEquals(200,success.getStatus());
    }
}
