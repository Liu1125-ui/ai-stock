package com.aistock.market.security;
import com.fasterxml.jackson.databind.ObjectMapper;import com.fasterxml.jackson.databind.SerializationFeature;import java.time.Clock;import org.springframework.context.annotation.*;import org.springframework.beans.factory.annotation.Value;import org.springframework.boot.web.servlet.FilterRegistrationBean;
@Configuration public class MarketSecurityConfiguration {
 @Bean Clock marketClock(){return Clock.systemUTC();}
 @Bean ObjectMapper marketMapper(){return new ObjectMapper().findAndRegisterModules().disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);}
 @Bean FilterRegistrationBean<MarketAccessFilter> marketAccess(SessionIdentityClient client,@Value("${aistock.internal.token:}")String token,ObjectMapper mapper){var bean=new FilterRegistrationBean<>(new MarketAccessFilter(client,token,mapper));bean.setOrder(-90);bean.addUrlPatterns("/api/v1/instruments","/api/v1/instruments/*");return bean;}
}
