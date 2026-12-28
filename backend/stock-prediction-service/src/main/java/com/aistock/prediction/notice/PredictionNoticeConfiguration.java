package com.aistock.prediction.notice;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Clock;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.EnableScheduling;

@Configuration(proxyBeanMethods=false)
public class PredictionNoticeConfiguration {
 @Bean PredictionNoticeDispatcher predictionNoticeDispatcher(JdbcTemplate jdbc,Clock clock,
     @Value("${aistock.notification.url:}")String url,
     @Value("${aistock.notification.enabled:true}")boolean enabled,
     @Value("${aistock.internal.token:}")String token,
     @Value("${aistock.notification.lease-seconds:30}")int leaseSeconds,
     @Value("${aistock.notification.retry-base-seconds:10}")int retryBaseSeconds,
     @Value("${aistock.notification.retry-max-seconds:300}")int retryMaxSeconds){
  var transport=new HttpPredictionNoticeTransport(url,token);
  return new PredictionNoticeDispatcher(jdbc,clock,transport,
      new PredictionNoticeDispatcher.Settings(enabled&&!url.isBlank(),leaseSeconds,retryBaseSeconds,retryMaxSeconds));
 }
 @Configuration(proxyBeanMethods=false)
 @EnableScheduling
 @ConditionalOnProperty(name="aistock.notification.enabled",havingValue="true",matchIfMissing=true)
 static class Scheduling{}
}
