package com.aistock.prediction.training;

import java.time.Clock;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.EnableScheduling;

@Configuration(proxyBeanMethods=false)
@EnableScheduling
@ConditionalOnProperty(name="aistock.training.dispatch-enabled",havingValue="true")
public class TrainingDispatchConfiguration {
    @Bean TrainingDispatchWorker trainingDispatchWorker(JdbcTemplate jdbc,Clock clock,
        @Value("${aistock.training.scheduler-url:http://127.0.0.1:18084}") String scheduler,
        @Value("${aistock.internal.token:}") String token) {
        return new TrainingDispatchWorker(new TrainingDispatchStore(jdbc,clock),
            new TrainingSchedulerClient(scheduler,token,Duration.ofSeconds(4)));
    }
}
