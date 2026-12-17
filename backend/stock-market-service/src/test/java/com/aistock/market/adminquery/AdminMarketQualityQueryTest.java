package com.aistock.market.adminquery;

import com.aistock.common.BusinessException;
import com.aistock.common.adminmarket.AdminMarketQuery;
import com.aistock.common.adminmarket.AdminMarketQuery.QualityFilter;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import static org.junit.jupiter.api.Assertions.*;

/** 38 数据质量查询参数与路径契约：精确 query、市场枚举、合法日期、不晚于上海今天。 */
class AdminMarketQualityQueryTest {
    private static final Clock CLOCK=Clock.fixed(Instant.parse("2026-10-22T04:00:00Z"),ZoneOffset.UTC);
    private static MultiValueMap<String,String> q(String... pairs) {
        var map=new LinkedMultiValueMap<String,String>();
        for(int i=0;i<pairs.length;i+=2)map.add(pairs[i],pairs[i+1]);
        return map;
    }
    private static void invalid(MultiValueMap<String,String> query,Clock clock) {
        var error=assertThrows(BusinessException.class,()->AdminMarketQuery.quality(query,clock));
        assertEquals("MARKET_ADMIN_QUERY_INVALID",error.code());
        assertEquals(400,error.status().value());
        assertEquals("查询条件不正确，请核对后重试",error.getMessage());
    }
    @Test void parsesExactQueryAcrossMarketsAndShanghaiTodayBoundary() {
        for(var market:List.of("SH","SZ","HK")) {
            var f=AdminMarketQuery.quality(q("market",market,"date","2026-10-22"),CLOCK);
            assertEquals(new QualityFilter(market,LocalDate.of(2026,10,22)),f);
        }
        // 2026-10-21T16:30Z 已是上海 2026-10-22 00:30；2026-10-22T15:59:59Z 仍是上海 2026-10-22。
        for(var clock:List.of(Clock.fixed(Instant.parse("2026-10-21T16:30:00Z"),ZoneOffset.UTC),Clock.fixed(Instant.parse("2026-10-22T15:59:59Z"),ZoneOffset.UTC))) {
            assertEquals(LocalDate.of(2026,10,22),AdminMarketQuery.quality(q("market","SH","date","2026-10-22"),clock).date());
            invalid(q("market","SH","date","2026-10-23"),clock);
        }
        // 上海 2026-10-23 00:00 起才允许 2026-10-23。
        assertEquals(LocalDate.of(2026,10,23),AdminMarketQuery.quality(q("market","HK","date","2026-10-23"),Clock.fixed(Instant.parse("2026-10-22T16:00:00Z"),ZoneOffset.UTC)).date());
        // MySQL DATE 可表示的最早年份 1000 允许，更早拒绝。
        assertEquals(LocalDate.of(1000,1,1),AdminMarketQuery.quality(q("market","SH","date","1000-01-01"),CLOCK).date());
        invalid(q("market","SH","date","0999-12-31"),CLOCK);
    }
    @Test void rejectsMissingDuplicateUnknownAndMalformedParameters() {
        invalid(q("market","SH"),CLOCK);
        invalid(q("date","2026-10-22"),CLOCK);
        invalid(q(),CLOCK);
        invalid(null,CLOCK);
        invalid(q("market","SH","date","2026-10-22","extra","1"),CLOCK);
        invalid(q("market","SH","market","SZ","date","2026-10-22"),CLOCK);
        invalid(q("market","SH","date","2026-10-22","date","2026-10-22"),CLOCK);
        for(var market:List.of("","US","sh","Sh","SHK","SH,SZ"," SH","HKG"))invalid(q("market",market,"date","2026-10-22"),CLOCK);
        for(var date:List.of("","2026-2-3","2026-10-22T00:00:00","2026-02-30","2026-13-01","2026-00-10","2026-10-32","not-a-date","20261022","2026-10-23","9999-12-31"))
            invalid(q("market","SH","date",date),CLOCK);
    }
    @Test void readPathOnlyAllowsTheExactQualityPath() {
        assertTrue(AdminMarketQuery.readPath(AdminMarketQuery.BASE));
        assertTrue(AdminMarketQuery.readPath(AdminMarketQuery.QUALITY));
        assertTrue(AdminMarketQuery.readPath(AdminMarketQuery.BASE+"/quality"));
        assertTrue(AdminMarketQuery.readPath(AdminMarketQuery.BASE+"/SH600030/versions"));
        assertTrue(AdminMarketQuery.readPath(AdminMarketQuery.BASE+"/SH600030/versions/00000000-0000-0000-0000-000000000001"));
        for(var path:Arrays.asList(null,"","/api/v1/admin/market-data/quality/","/api/v1/admin/market-data/quality/x","/api/v1/admin/market-data/QUALITY","/api/v1/admin/market-data/quality?market=SH","/api/v1/admin/market-data/quality/versions","/api/v1/admin/market-data/SH600030/versions/quality","/api/v1/admin/market-data/SH600030/quality"))
            assertFalse(AdminMarketQuery.readPath(path),String.valueOf(path));
        var required=assertThrows(IllegalArgumentException.class,()->AdminMarketQuery.quality(q("market","SH","date","2026-10-22"),null));
        assertEquals("Clock is required",required.getMessage());
    }
}
