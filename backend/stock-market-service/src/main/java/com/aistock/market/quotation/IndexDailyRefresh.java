package com.aistock.market.quotation;

import com.aistock.common.BusinessException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

@Configuration(proxyBeanMethods = false)
@EnableScheduling
@ConditionalOnProperty(name = "aistock.market.index-refresh-enabled", havingValue = "true")
public class IndexDailyRefresh {
    private static final Logger LOG = LoggerFactory.getLogger(IndexDailyRefresh.class);
    private final IndexOverviewService service;

    public IndexDailyRefresh(IndexOverviewService service) {
        this.service = service;
    }

    @Scheduled(cron = "0 10,30,50 20 * * *", zone = IndexOverviewService.ZONE)
    public void refresh() {
        try {
            if (service.refreshDue()) LOG.info("Market index snapshot updated");
        } catch (BusinessException failure) {
            LOG.warn("Market index refresh did not complete, {}", failure.code());
        } catch (RuntimeException failure) {
            LOG.warn("Market index refresh did not complete, {}", failure.getClass().getSimpleName());
        }
    }
}
