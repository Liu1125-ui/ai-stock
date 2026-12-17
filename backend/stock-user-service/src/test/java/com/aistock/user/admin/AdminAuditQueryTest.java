package com.aistock.user.admin;

import com.aistock.common.BusinessException;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import static org.junit.jupiter.api.Assertions.*;

class AdminAuditQueryTest {
    private static MultiValueMap<String,String> query(String... pairs){
        var map=new LinkedMultiValueMap<String,String>();
        for(int i=0;i<pairs.length;i+=2)map.add(pairs[i],pairs[i+1]);
        return map;
    }
    private static AdminAuditQuery parse(MultiValueMap<String,String> query){
        return AdminAuditQuery.parse(query,new MockHttpServletRequest());
    }
    private static void rejected(MultiValueMap<String,String> query){
        var error=assertThrows(BusinessException.class,()->parse(query));
        assertEquals("VALIDATION_FAILED",error.code());
        assertEquals(400,error.status().value());
    }
    @Test void defaultsToNoTraceFilterAndTwentyRows(){
        var parsed=parse(query());
        assertNull(parsed.traceId());
        assertNull(parsed.targetId());
        assertEquals(20,parsed.limit());
        assertEquals(20,AdminAuditQuery.DEFAULT_LIMIT);
    }
    @Test void acceptsOptionalTraceAndBoundedLimit(){
        var parsed=parse(query("traceId","trace-12345678","limit","50"));
        assertEquals("trace-12345678",parsed.traceId());
        assertEquals(50,parsed.limit());
        assertEquals("trace-1",parse(query("traceId"," trace-1 ")).traceId());
        assertEquals(1,parse(query("limit","1")).limit());
    }
    @Test void blankTraceMeansNoFilter(){
        assertNull(parse(query("traceId","")).traceId());
        assertNull(parse(query("traceId","   ")).traceId());
        assertNull(parse(query("targetId","")).targetId());
        assertNull(parse(query("targetId","   ")).targetId());
    }
    @Test void acceptsOptionalTargetFilterAndCombinesWithTrace(){
        var parsed=parse(query("targetId"," 00000000-0000-0000-0000-000000000001 ","limit","5"));
        assertEquals("00000000-0000-0000-0000-000000000001",parsed.targetId());
        assertNull(parsed.traceId());
        assertEquals(5,parsed.limit());
        var both=parse(query("traceId","trace-1","targetId","00000000-0000-0000-0000-000000000001"));
        assertEquals("trace-1",both.traceId());
        assertEquals("00000000-0000-0000-0000-000000000001",both.targetId());
    }
    @Test void rejectsUnknownDuplicatedAndMalformedQueries(){
        rejected(query("foo","1"));
        rejected(query("traceId","a","traceId","b"));
        rejected(query("limit","1","limit","2"));
        rejected(query("limit","0"));
        rejected(query("limit","51"));
        rejected(query("limit","-1"));
        rejected(query("limit","abc"));
        rejected(query("limit","01"));
        rejected(query("limit",""));
        rejected(query("traceId","a".repeat(65)));
        rejected(query("traceId","bad\ntrace"));
        rejected(query("traceId","bad\u0000trace"));
        rejected(query("traceId","bad\ttrace"));
        rejected(query("targetId","a".repeat(65)));
        rejected(query("targetId","bad\ntarget"));
        rejected(query("targetId","a","targetId","b"));
    }
    @Test void rejectsNonEmptyRequestBody(){
        var request=new MockHttpServletRequest();
        request.setContent("{}".getBytes(StandardCharsets.UTF_8));
        assertThrows(BusinessException.class,()->AdminAuditQuery.parse(query(),request));
    }
}
