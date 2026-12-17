package com.aistock.gateway;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
class MarketScreenPolicyTest {
 @Test void readOnly(){
  for(String kind: new String[]{"notices","fund-flow"}){
   assertTrue(ProxyHeaderPolicy.allowed("GET","/api/v1/instruments/SH600519/"+kind));
   assertFalse(ProxyHeaderPolicy.allowed("POST","/api/v1/instruments/SH600519/"+kind));
   assertFalse(ProxyHeaderPolicy.allowed("GET","/api/v1/instruments/HK00700/"+kind));
  }
  String path="/api/v1/instruments/screen";
  assertTrue(ProxyHeaderPolicy.allowed("GET",path));
  assertFalse(ProxyHeaderPolicy.allowed("POST",path));
  assertFalse(ProxyHeaderPolicy.allowed("GET",path+"/all"));
 }
}
