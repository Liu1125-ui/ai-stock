package com.aistock.gateway;

import com.sun.net.httpserver.HttpServer;
import feign.Request;
import feign.RequestTemplate;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class GatewayHttpTransportTest {
    @Test void configuredTransportSendsPatchBodyToActualHttpServer() throws Exception {
        var server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        server.createContext("/api/v1/users/me",exchange->{
            String received=exchange.getRequestMethod()+":"+new String(exchange.getRequestBody().readAllBytes(),StandardCharsets.UTF_8);
            byte[] response=received.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Set-Cookie","first=one; Path=/");
            exchange.getResponseHeaders().add("Set-Cookie","second=two; Path=/");
            exchange.sendResponseHeaders(200,response.length);
            exchange.getResponseBody().write(response);exchange.close();
        });
        server.start();
        try {
            var request=Request.create(Request.HttpMethod.PATCH,"http://127.0.0.1:"+server.getAddress().getPort()+"/api/v1/users/me",
                    Map.of("Content-Type",List.of("application/json")),"{\"nickname\":\"member\"}".getBytes(StandardCharsets.UTF_8),StandardCharsets.UTF_8,new RequestTemplate());
            try(var response=new GatewayHttpConfiguration().userHttpClient().execute(request,new Request.Options())) {
                assertEquals(200,response.status());
                assertEquals("PATCH:{\"nickname\":\"member\"}",new String(response.body().asInputStream().readAllBytes(),StandardCharsets.UTF_8));
                assertEquals(2,response.headers().entrySet().stream().filter(e->e.getKey().equalsIgnoreCase("Set-Cookie")).findFirst().orElseThrow().getValue().size());
            }
        } finally {server.stop(0);}
    }
}
