package com.aistock.market.adminquery;

import static com.aistock.market.adminquery.AdminMarketRecords.*;
import com.aistock.common.*;
import com.aistock.common.adminmarket.AdminMarketQuery.QualityFilter;
import com.aistock.market.security.SessionIdentityClient;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import jakarta.servlet.http.Cookie;
import java.math.BigDecimal;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.test.web.servlet.*;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import static org.hamcrest.Matchers.nullValue;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** 38 数据质量 HTTP 契约：仅管理员、仅 GET、精确 query、400/401/403/503 与空市场不伪造 100%。 */
class AdminMarketQualityHttpTest {
    private static final Instant NOW=Instant.parse("2026-10-22T04:00:00Z");
    private static final String URL="/api/v1/admin/market-data/quality";
    private static final String ADMIN_ID="00000000-0000-0000-0000-000000000001";
    SessionIdentityClient identity;AdminMarketReadRepository repo;MockMvc mvc;
    ObjectMapper mapper=new ObjectMapper().findAndRegisterModules().disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
    Cookie cookie=new Cookie("AISTOCK_SESSION","admin");
    @BeforeEach void init() {
        identity=mock(SessionIdentityClient.class);repo=mock(AdminMarketReadRepository.class);
        when(identity.resolve(any(),anyString())).thenReturn(ApiResponse.success(new SessionIdentityClient.Identity(ADMIN_ID,"ADMIN",false,0),"test"));
        when(repo.quality(any(),any())).thenAnswer(call->report(call.getArgument(0),call.getArgument(1)));
        mvc=MockMvcBuilders.standaloneSetup(new AdminMarketReadController(repo,Clock.fixed(NOW,ZoneOffset.UTC)))
            .setMessageConverters(new MappingJackson2HttpMessageConverter(mapper))
            .setControllerAdvice(new ApiExceptionHandler())
            .addFilters(new AdminMarketDataAccessFilter(identity,"server-test",mapper)).build();
    }
    private static QualityReport report(QualityFilter f,Instant now) {
        var failed=MarketDataQuality.failedTasks(f.date());
        return new QualityReport(now,MarketDataQuality.DEFINITION,f.market(),f.date(),3,2,1,new BigDecimal("66.67"),
            List.of(new AdminMarketRecords.QualityReason(MarketDataQuality.NO_BAR,1,List.of("SH600276"))),
            List.of(new AdminMarketRecords.QualityMissing("SH600276",MarketDataQuality.NO_BAR)),500,false,failed);
    }
    private void role(String role) {when(identity.resolve(any(),anyString())).thenReturn(ApiResponse.success(new SessionIdentityClient.Identity(ADMIN_ID,role,false,0),"test"));}
    private static MockHttpServletRequestBuilder valid(){return get(URL).param("market","SH").param("date","2026-10-22");}
    @Test void returnsQualityReportForAdminAndCapturesExactFilter() throws Exception {
        mvc.perform(valid().cookie(cookie).header("X-Trace-Id","trace-quality-1"))
            .andExpect(status().isOk())
            .andExpect(header().string("Cache-Control","no-store"))
            .andExpect(jsonPath("$.code").value("OK"))
            .andExpect(jsonPath("$.data.definitionVersion").value("admin-market-quality-v1"))
            .andExpect(jsonPath("$.data.market").value("SH"))
            .andExpect(jsonPath("$.data.date").value("2026-10-22"))
            .andExpect(jsonPath("$.data.expectedCount").value(3))
            .andExpect(jsonPath("$.data.coveredCount").value(2))
            .andExpect(jsonPath("$.data.missingCount").value(1))
            .andExpect(jsonPath("$.data.coveragePercent").value(66.67))
            .andExpect(jsonPath("$.data.detailLimit").value(500))
            .andExpect(jsonPath("$.data.detailTruncated").value(false))
            .andExpect(jsonPath("$.data.reasons[0].code").value("NO_BAR"))
            .andExpect(jsonPath("$.data.reasons[0].count").value(1))
            .andExpect(jsonPath("$.data.reasons[0].samples[0]").value("SH600276"))
            .andExpect(jsonPath("$.data.missing[0].instrumentId").value("SH600276"))
            .andExpect(jsonPath("$.data.missing[0].reason").value("NO_BAR"))
            .andExpect(jsonPath("$.data.failedTasks.type").value("MARKET_REFRESH"))
            .andExpect(jsonPath("$.data.failedTasks.state").value("FAILED"))
            .andExpect(jsonPath("$.data.failedTasks.createdFrom").value("2026-10-22"))
            .andExpect(jsonPath("$.data.failedTasks.createdTo").value("2026-10-22"))
            .andExpect(jsonPath("$.data.failedTasks.path").value("/admin/tasks"))
            .andExpect(jsonPath("$.data.failedTasks.query").value("type=MARKET_REFRESH&state=FAILED&createdFrom=2026-10-22&createdTo=2026-10-22"))
            .andExpect(jsonPath("$.data.failedTasks.link").value("/admin/tasks?type=MARKET_REFRESH&state=FAILED&createdFrom=2026-10-22&createdTo=2026-10-22"));
        verify(repo).quality(new QualityFilter("SH",LocalDate.of(2026,10,22)),NOW);
        verifyNoMoreInteractions(repo);
    }
    @Test void requiresSingleAdminSessionAndRejectsNonGet() throws Exception {
        mvc.perform(valid()).andExpect(status().isUnauthorized()).andExpect(header().string("Cache-Control","no-store")).andExpect(jsonPath("$.code").value("AUTH_REQUIRED"));
        mvc.perform(valid().cookie(cookie,cookie)).andExpect(status().isUnauthorized());
        role("USER");
        mvc.perform(valid().cookie(cookie).header("X-Role","ADMIN").header("X-Service-Token","forged")).andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
        verifyNoInteractions(repo);
        role("ADMIN");
        mvc.perform(post(URL).cookie(cookie).param("market","SH").param("date","2026-10-22")).andExpect(status().isNotFound());
        mvc.perform(put(URL).cookie(cookie).param("market","SH").param("date","2026-10-22")).andExpect(status().isNotFound());
        mvc.perform(delete(URL).cookie(cookie).param("market","SH").param("date","2026-10-22")).andExpect(status().isNotFound());
        mvc.perform(get(URL+"/extra").cookie(cookie)).andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/admin/market-data/qualityx").cookie(cookie)).andExpect(status().isNotFound());
        verifyNoInteractions(repo);
    }
    @Test void adminLookupFailureIsServiceUnavailableWithoutLeakingDetails() throws Exception {
        when(identity.resolve(any(),anyString())).thenThrow(new IllegalStateException("secret-internal-detail"));
        mvc.perform(valid().cookie(cookie)).andExpect(status().isServiceUnavailable()).andExpect(jsonPath("$.code").value("USER_SERVICE_UNAVAILABLE"));
        verifyNoInteractions(repo);
    }
    @Test void rejectsNonExactMalformedAndFutureQueriesBeforeTouchingTheRepository() throws Exception {
        var badRequests=List.<MockHttpServletRequestBuilder>of(
            get(URL).cookie(cookie),
            get(URL).cookie(cookie).param("market","SH"),
            get(URL).cookie(cookie).param("date","2026-10-22"),
            get(URL).cookie(cookie).param("market","SH").param("date","2026-10-22").param("extra","1"),
            get(URL).cookie(cookie).param("market","SH").param("market","SZ").param("date","2026-10-22"),
            get(URL).cookie(cookie).param("market","SH").param("date","2026-10-22").param("date","2026-10-22"),
            get(URL).cookie(cookie).param("market","US").param("date","2026-10-22"),
            get(URL).cookie(cookie).param("market","sh").param("date","2026-10-22"),
            get(URL).cookie(cookie).param("market","SH").param("date","2026-10-23"),
            get(URL).cookie(cookie).param("market","SH").param("date","2026-02-30"),
            get(URL).cookie(cookie).param("market","SH").param("date","2026-10-22T00:00:00"),
            get(URL).cookie(cookie).param("market","SH").param("date","0999-12-31"),
            valid().cookie(cookie).contentType(MediaType.APPLICATION_JSON).content("{}"));
        for(var request:badRequests) {
            mvc.perform(request).andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("MARKET_ADMIN_QUERY_INVALID"));
        }
        verifyNoInteractions(repo);
    }
    @Test void acceptsAllMarketsAndTodayInShanghai() throws Exception {
        for(var market:List.of("SH","SZ","HK")) {
            mvc.perform(get(URL).cookie(cookie).param("market",market).param("date","2026-10-22")).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.market").value(market));
        }
        // 2026-10-21T16:30Z 已是上海 2026-10-22：日期 2026-10-22 允许、2026-10-23 仍是未来。
        var clock=Clock.fixed(Instant.parse("2026-10-21T16:30:00Z"),ZoneOffset.UTC);
        var mvcAt=MockMvcBuilders.standaloneSetup(new AdminMarketReadController(repo,clock))
            .setMessageConverters(new MappingJackson2HttpMessageConverter(mapper))
            .setControllerAdvice(new ApiExceptionHandler())
            .addFilters(new AdminMarketDataAccessFilter(identity,"server-test",mapper)).build();
        mvcAt.perform(get(URL).cookie(cookie).param("market","SH").param("date","2026-10-22")).andExpect(status().isOk());
        mvcAt.perform(get(URL).cookie(cookie).param("market","SH").param("date","2026-10-23")).andExpect(status().isBadRequest());
        verify(repo,times(4)).quality(any(),any());
    }
    @Test void returnsEmptyMarketWithoutFakingHundredPercentCoverage() throws Exception {
        doAnswer(call->{
            var f=(QualityFilter)call.getArgument(0);
            return new QualityReport(NOW,MarketDataQuality.DEFINITION,f.market(),f.date(),0,0,0,null,List.of(),List.of(),500,false,MarketDataQuality.failedTasks(f.date()));
        }).when(repo).quality(any(),any());
        mvc.perform(valid().cookie(cookie)).andExpect(status().isOk())
            .andExpect(jsonPath("$.data.expectedCount").value(0))
            .andExpect(jsonPath("$.data.coveredCount").value(0))
            .andExpect(jsonPath("$.data.missingCount").value(0))
            .andExpect(jsonPath("$.data.coveragePercent").value(nullValue()))
            .andExpect(jsonPath("$.data.reasons").isEmpty())
            .andExpect(jsonPath("$.data.missing").isEmpty())
            .andExpect(jsonPath("$.data.detailTruncated").value(false));
    }
    @Test void mapsRepositoryUnavailableTo503WithoutClaimingCoverage() throws Exception {
        doThrow(new BusinessException("MARKET_ADMIN_UNAVAILABLE","行情管理数据暂不可用，请稍后重试",HttpStatus.SERVICE_UNAVAILABLE)).when(repo).quality(any(),any());
        mvc.perform(valid().cookie(cookie)).andExpect(status().isServiceUnavailable())
            .andExpect(jsonPath("$.code").value("MARKET_ADMIN_UNAVAILABLE"))
            .andExpect(jsonPath("$.data").value(nullValue()));
    }
}
