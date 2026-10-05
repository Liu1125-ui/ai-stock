package com.aistock.scheduler.task;
import java.time.Clock;import com.fasterxml.jackson.databind.ObjectMapper;import org.springframework.context.annotation.*;import org.springframework.beans.factory.annotation.Value;
@Configuration public class TaskConfiguration {
 @Bean Clock schedulerClock(){return Clock.systemUTC();}
 @Bean PredictionTaskClient predictionTaskClient(@Value("${aistock.prediction.url:http://127.0.0.1:18083}")String base,@Value("${aistock.internal.token:}")String token,ObjectMapper mapper){return new HttpPredictionTaskClient(base,token,mapper);}
}
