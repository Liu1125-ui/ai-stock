package com.aistock.gateway;

import feign.Client;
import feign.hc5.ApacheHttp5Client;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Apache HTTP transport supports PATCH and preserves multiple response headers. */
@Configuration
public class GatewayHttpConfiguration {
    @Bean public Client userHttpClient(){return new ApacheHttp5Client();}
}
