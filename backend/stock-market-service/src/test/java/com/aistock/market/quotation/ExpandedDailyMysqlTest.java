package com.aistock.market.quotation;

import com.aistock.market.indicator.TechnicalIndicators;
import com.aistock.market.instrument.InstrumentQueryService;
import com.aistock.market.support.MarketDatabaseFixture;
import com.aistock.market.version.MarketVersionRepository;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;

import static org.junit.jupiter.api.Assertions.*;

@Tag("mysql")
class ExpandedDailyMysqlTest {
    @Test void publishesAndKeepsVersionOnFailureAndRegression() {
        var jdbc = new MarketDatabaseFixture().jdbc();
        var seed = new ResourceDatabasePopulator(new ClassPathResource("db/migration/V23__expanded_market_catalogue.sql"));
        seed.setSqlScriptEncoding("UTF-8");
        seed.execute(jdbc.getDataSource());
        var clock = Clock.fixed(Instant.parse("2026-12-01T10:00:00Z"), ZoneOffset.UTC);
        var store = new ExpandedDailyStore(jdbc);
        var versions = new MarketVersionRepository(jdbc);
        var query = new MarketQueryService(versions, new InstrumentQueryService(jdbc), new TechnicalIndicators(), clock,
                12, 20, new com.aistock.market.forecast.ForecastInputService(versions, clock, 20), store);
        String id = "HK09988";
        assertEquals("NO_DATA", query.daily(id, null, null, "RAW", null).state());
        var bars = List.of(bar("2026-11-27", "20"), bar("2026-11-30", "22"));
        store.publish(id, bars, clock.instant(), clock.instant());
        var original = query.daily(id, null, null, "RAW", null);
        assertEquals("akshare-sina", original.provider());
        assertEquals("UNKNOWN", original.freshness());
        assertEquals("22", original.bars().get(1).close());
        assertNull(original.bars().get(1).amountYuan());
        assertEquals("22", query.instrument(id).summary().close());
        assertEquals("UNAVAILABLE", query.summaries(List.of(id)).get(0).forecastReadiness());
        store.publish(id, bars, clock.instant(), clock.instant());
        assertEquals(original.versionId(), query.daily(id, null, null, "RAW", null).versionId());
        store.fail(id, "SOURCE_TIMEOUT", clock.instant().plusSeconds(5));
        assertFalse(store.publish(id, bars.subList(0, 1), clock.instant(), clock.instant().plusSeconds(6)));
        var retained = query.daily(id, null, null, "RAW", null);
        assertEquals(original.versionId(), retained.versionId());
        assertEquals(original.bars(), retained.bars());
        assertEquals("SOURCE_TIMEOUT", retained.lastUpdateError());
        var revised = List.of(bar("2026-11-27", "20"), bar("2026-11-30", "23"));
        store.publish(id, revised, clock.instant().plusSeconds(7), clock.instant().plusSeconds(7));
        assertNotEquals(original.versionId(), query.daily(id, null, null, "RAW", null).versionId());
        assertEquals(original.bars(), query.daily(id, null, null, "RAW", original.versionId()).bars());
        assertNull(query.daily(id, null, null, "RAW", null).lastUpdateError());
    }

    private static RawBar bar(String day, String close) {
        return new RawBar(LocalDate.parse(day), BigDecimal.TEN, new BigDecimal("25"), BigDecimal.TEN,
                new BigDecimal(close), null, null, 1, null);
    }
}
