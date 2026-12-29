package com.aistock.user.portfolio;

import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** 为已启用组合账本的账号按日补齐最近交易日估值；已有同内容估值时幂等复用，失败仅记录日志。 */
@Component
public class PortfolioValuationJob {
    private static final Logger log=LoggerFactory.getLogger(PortfolioValuationJob.class);
    private final PortfolioValuationService valuations;
    private final JdbcTemplate db;
    private final boolean active;

    public PortfolioValuationJob(PortfolioValuationService valuations,JdbcTemplate db,
                                 @Value("${aistock.portfolio.valuation.enabled:true}")boolean active){
        this.valuations=valuations;this.db=db;this.active=active;
    }

    @Scheduled(fixedDelayString="${aistock.portfolio.valuation.poll-ms:3600000}",
               initialDelayString="${aistock.portfolio.valuation.initial-delay-ms:120000}")
    public void poll(){
        if(!active)return;
        List<String> owners;
        try{owners=db.queryForList("SELECT user_id FROM portfolio_ledger ORDER BY user_id",String.class);}
        catch(RuntimeException error){log.warn("Portfolio valuation poll skipped: {}",error.getClass().getSimpleName());return;}
        for(String owner:owners){
            try{valuations.save(UUID.fromString(owner),null);}
            catch(RuntimeException error){log.warn("Portfolio valuation skipped for one account: {}",error.getClass().getSimpleName());}
        }
    }
}
