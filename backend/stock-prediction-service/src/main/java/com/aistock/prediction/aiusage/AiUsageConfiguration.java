package com.aistock.prediction.aiusage;

import java.time.Clock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;

@Configuration
public class AiUsageConfiguration {
    @Bean
    AiUsageRepository aiUsageRepository(JdbcTemplate jdbc) {
        return new AiUsageRepository(jdbc);
    }

    @Bean
    AiUsageRecorder aiUsageRecorder(AiUsageRepository repository, Clock clock) {
        return new AiUsageRecorder(repository, clock);
    }
}
