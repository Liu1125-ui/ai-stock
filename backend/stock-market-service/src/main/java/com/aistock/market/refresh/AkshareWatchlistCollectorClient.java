package com.aistock.market.refresh;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.time.LocalDate;
import java.util.Map;
import java.util.Set;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public class AkshareWatchlistCollectorClient implements AkshareWatchlistCollector {
    private static final Set<String> ERRORS=Set.of("SOURCE_TIMEOUT","SOURCE_BUSY","SOURCE_UNAVAILABLE",
            "SOURCE_INVALID","FORECAST_WINDOW_INCOMPLETE","FORECAST_CALENDAR_INVALID");
    private final HttpClient http=HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();
    private final ObjectMapper mapper;
    private final URI endpoint;
    private final String token;

    public AkshareWatchlistCollectorClient(ObjectMapper mapper,
            @Value("${aistock.algorithm.url:http://127.0.0.1:18090}") String base,
            @Value("${aistock.internal.token:}") String token) {
        this.mapper=mapper;
        this.endpoint=URI.create(base+"/internal/v1/market/collect");
        this.token=token;
    }

    @Override
    public Result prepare(String operation, String instrument, LocalDate start, LocalDate target) {
        if(token.isBlank())return new Result("SOURCE_UNAVAILABLE",null);
        try {
            var json=mapper.writeValueAsString(Map.of("operationId",operation,"provider","akshare-forecast-pilot",
                    "instrumentId",instrument,"start",start.toString(),"end",target.toString()));
            var request=HttpRequest.newBuilder(endpoint).timeout(Duration.ofSeconds(30))
                    .header("X-Service-Token",token).header("Content-Type","application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(json)).build();
            var response=http.send(request,info->new AlgorithmCollectorClient.LimitedBody(131072));
            if(response.statusCode()!=200)return new Result("SOURCE_UNAVAILABLE",null);
            var body=mapper.readTree(response.body());
            if(body==null||!operation.equals(body.path("operationId").asText()))
                return new Result("SOURCE_INVALID",null);
            var state=body.path("state").asText();
            if("AVAILABLE".equals(state)&&body.path("candidate").isObject()&&body.path("errorCode").isNull())
                return new Result(state,body.path("candidate"));
            if(ERRORS.contains(state)&&body.path("candidate").isNull()&&state.equals(body.path("errorCode").asText()))
                return new Result(state,null);
            return new Result("SOURCE_INVALID",null);
        } catch(HttpTimeoutException error) {
            return new Result("SOURCE_TIMEOUT",null);
        } catch(com.fasterxml.jackson.core.JsonProcessingException error) {
            return new Result("SOURCE_INVALID",null);
        } catch(InterruptedException error) {
            Thread.currentThread().interrupt();
            return new Result("SOURCE_UNAVAILABLE",null);
        } catch(IOException error) {
            return new Result("SOURCE_UNAVAILABLE",null);
        }
    }
}
