package com.aistock.market.marketlifecycle;

import java.time.*;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.EnableScheduling;

@Configuration(proxyBeanMethods=false)
public class MarketUseConfiguration {
    @Bean MarketLifecycleService marketLifecycleService(JdbcTemplate jdbc,Clock clock,@Value("${aistock.market.lifecycle.enforced:false}")boolean enforced) {
        if(enforced)throw new IllegalStateException("All owner completion fences are not integrated; enforcement cannot be enabled in this build");
        return new MarketLifecycleService(jdbc,clock,()->false);
    }
    @Bean MarketEvidenceGate marketEvidenceGate(MarketLifecycleService service,@Value("${aistock.market.lifecycle.evidence-gates-enabled:false}")boolean enabled){return new MarketEvidenceGate(service,enabled);}
    @Bean MarketUseProofClient marketUseProofClient(
        @Value("${aistock.references.prediction-url:http://127.0.0.1:18083}")String prediction,
        @Value("${aistock.references.notification-url:http://127.0.0.1:18085}")String notification,
        @Value("${server.port:8082}")int port,@Value("${aistock.internal.token:}")String token) {
        return new MarketUseProofClient(Map.of("prediction",prediction,"notification",notification,"market","http://127.0.0.1:"+port),token,Duration.ofSeconds(4));
    }
    @Bean MarketUseReconciler marketUseReconciler(MarketLifecycleService service,MarketUseProofClient client,
        @Value("${aistock.market.lifecycle.protocol-enabled:false}")boolean protocol,
        @Value("${aistock.market.lifecycle.reconcile-enabled:false}")boolean reconcile) {
        return new MarketUseReconciler(service,client,protocol&&reconcile);
    }
    @Configuration(proxyBeanMethods=false)
    @ConditionalOnProperty(name="aistock.market.lifecycle.reconcile-enabled",havingValue="true")
    @EnableScheduling
    static class UseScheduling {}
}
