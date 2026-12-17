package com.aistock.market.quotation;

import com.aistock.market.forecast.ForecastInputService;
import com.aistock.market.indicator.TechnicalIndicators;
import com.aistock.market.instrument.InstrumentQueryService;
import com.aistock.market.version.MarketVersionRepository;
import java.time.Clock;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ForecastCapabilitySemanticsTest {
    @Test void detailAndSearchDoNotClaimPublishedModelsAreDisconnected() {
        var repository = mock(MarketVersionRepository.class);
        when(repository.jdbc()).thenReturn(mock(JdbcTemplate.class));
        var instruments = mock(InstrumentQueryService.class);
        var instrument = new InstrumentQueryService.Instrument("SH600030", "600030", "中信证券", true, "ACTIVE");
        when(instruments.get("SH600030")).thenReturn(instrument);
        when(instruments.search("600030",1,10)).thenReturn(new InstrumentQueryService.Page(List.of(instrument),1,10,1));
        var service = new MarketQueryService(repository, instruments, new TechnicalIndicators(),
            Clock.systemUTC(), 12, 20, mock(ForecastInputService.class));
        for (var detail : List.of(service.instrument("SH600030"),service.search("600030",1,10).items().get(0))) {
            assertEquals("NOT_EVALUATED",detail.forecastCapability());
            assertEquals("预测能力以已发布模型目录和输入检查结果为准",detail.forecastReason());
            assertEquals("NO_DATA",detail.summary().state());
        }
    }

    @Test void newerTushareVersionCannotReplaceAHistoryWithMissingDates() {
        String stock = "SH600030";
        var repository = mock(MarketVersionRepository.class);
        var jdbc = mock(JdbcTemplate.class);
        when(repository.jdbc()).thenReturn(jdbc);
        var instruments = mock(InstrumentQueryService.class);
        when(instruments.get(stock)).thenReturn(new InstrumentQueryService.Instrument(stock, stock, "中信证券", true, "ACTIVE"));
        when(jdbc.queryForList(anyString(), eq(stock), eq("baostock")))
                .thenReturn(List.of(head("bao", "baostock", "2026-11-03", "2026-12-02")));
        when(jdbc.queryForList(anyString(), eq(stock), eq("tushare")))
                .thenReturn(List.of(head("ts", "tushare", "2026-11-03", "2026-12-03")));
        when(jdbc.queryForObject(anyString(), eq(Boolean.class), eq("bao"), eq("ts")))
                .thenReturn(true, false);
        when(repository.bars("bao")).thenReturn(List.of(bar("2026-12-02")));
        when(repository.bars("ts")).thenReturn(List.of(bar("2026-12-03")));
        var query = new MarketQueryService(repository, instruments, new TechnicalIndicators(), Clock.systemUTC(),
                12, 20, mock(ForecastInputService.class), null, true);
        assertEquals("baostock", query.instrument(stock).summary().provider());
        assertEquals("tushare", query.instrument(stock).summary().provider());
    }

    private java.util.Map<String, Object> head(String version, String provider, String from, String to) {
        return java.util.Map.of("version_id", version, "status", "AVAILABLE", "provider", provider,
                "coverage_start", from, "coverage_end", to);
    }

    private RawBar bar(String date) {
        var price = java.math.BigDecimal.TEN;
        return new RawBar(java.time.LocalDate.parse(date), price, price, price, price, price, price, 1, null);
    }

    @Test void canaryRestrictsSearchAndExplicitDailyVersion() {
        String enabled = "SZ000001", excluded = "SZ000002";
        String version = "e30ff60c-3a68-4344-95c1-c997b5e5d4a5";
        var repository = mock(MarketVersionRepository.class);
        var jdbc = mock(JdbcTemplate.class);
        when(repository.jdbc()).thenReturn(jdbc);
        var instruments = mock(InstrumentQueryService.class);
        for (var code : List.of(enabled, excluded)) {
            when(instruments.get(code)).thenReturn(new InstrumentQueryService.Instrument(code, code, code, true, "ACTIVE"));
            when(jdbc.queryForList(anyString(), eq(code), eq("tushare")))
                    .thenReturn(List.of(head(version, "tushare", "2026-11-03", "2026-12-03")));
        }
        when(jdbc.queryForList(contains("WHERE v.version_id=?"), eq(version), eq(excluded)))
                .thenReturn(List.of(head(version, "tushare", "2026-11-03", "2026-12-03")));
        when(repository.bars(version)).thenReturn(List.of(bar("2026-12-03")));
        var service = new MarketQueryService(repository, instruments, new TechnicalIndicators(),
                Clock.systemUTC(), 12, 20, mock(ForecastInputService.class), null, true, enabled);
        assertEquals("tushare", service.instrument(enabled).summary().provider());
        assertEquals("NO_DATA", service.instrument(excluded).summary().state());
        var failure = assertThrows(com.aistock.common.BusinessException.class,
                () -> service.daily(excluded, null, null, "RAW", version));
        assertEquals("RESOURCE_NOT_FOUND", failure.code());
    }
}
