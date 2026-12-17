package com.aistock.prediction.notice;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

public final class HttpPredictionNoticeTransport implements PredictionNoticeDispatcher.Transport {
 private final String endpoint;
 private final String token;
 private final HttpClient client=HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).followRedirects(HttpClient.Redirect.NEVER).build();
 public HttpPredictionNoticeTransport(String baseUrl,String token){
  this.endpoint=baseUrl==null?"":baseUrl.replaceAll("/+$","")+"/internal/v1/account-notices";
  this.token=token==null?"":token;
 }
 @Override public void deliver(String requestJson)throws Exception{
  if(endpoint.isBlank())throw new IllegalStateException("notification url is empty");
  var request=HttpRequest.newBuilder(URI.create(endpoint)).timeout(Duration.ofSeconds(10))
      .header("Content-Type","application/json").header("X-Service-Token",token)
      .POST(HttpRequest.BodyPublishers.ofString(requestJson)).build();
  HttpResponse<String> response=client.send(request,HttpResponse.BodyHandlers.ofString());
  if(response.statusCode()!=200&&response.statusCode()!=201)
   throw new IllegalStateException("notification status "+response.statusCode());
 }
}
