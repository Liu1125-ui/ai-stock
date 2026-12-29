package com.aistock.user.watchlist;

import com.aistock.common.ApiResponse;
import com.aistock.common.BusinessException;
import com.aistock.user.watchlist.PersonalStorage.Trade;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class SimulationMarketGateTest {
 private final RawDailyClient client=mock(RawDailyClient.class);
 private final SimulationMarketGate gate=new SimulationMarketGate(client,"token");
 private static Trade buy(String id,LocalDate date,int price){return new Trade(id,date,100,price,0);}
 private static ApiResponse<RawDailyClient.RawDaily> reply(String id,String state,RawDailyClient.Bar... bars){
  return ApiResponse.success(new RawDailyClient.RawDaily(id,state,"v1",List.of(bars)),"trace");
 }
 private static RawDailyClient.Bar bar(String date,String low,String high,int status){return new RawDailyClient.Bar(date,"10.00",high,low,"10.00",status);}
 @Test void validatesBarStatusAndPriceInclusiveBoundsByInstrumentRange(){
  var first=buy("SH600030",LocalDate.of(2026,12,1),950);
  var second=buy("SH600030",LocalDate.of(2026,12,2),1100);
  when(client.rawDaily("SH600030","2026-12-01","2026-12-02","token"))
   .thenReturn(reply("SH600030","AVAILABLE",bar("2026-12-01","9.50","11.00",1),bar("2026-12-02","9.50","11.00",1)));
  assertDoesNotThrow(()->gate.validate(List.of(first,second)));
  verify(client,times(1)).rawDaily("SH600030","2026-12-01","2026-12-02","token");
 }
 @Test void rejectsMissingSuspendedAndOutOfRangeBars(){
  when(client.rawDaily("SH600030","2026-12-02","2026-12-02","token")).thenReturn(reply("SH600030","EMPTY"));
  var missing=assertThrows(BusinessException.class,()->gate.validate(List.of(buy("SH600030",LocalDate.of(2026,12,2),1000))));
  assertEquals("SIMULATION_MARKET_RULE_VIOLATION",missing.code());
  when(client.rawDaily("SH600004","2026-12-01","2026-12-01","token")).thenReturn(reply("SH600004","AVAILABLE",bar("2026-12-01","9.50","11.00",0)));
  var suspended=assertThrows(BusinessException.class,()->gate.validate(List.of(buy("SH600004",LocalDate.of(2026,12,1),1000))));
  assertEquals("SIMULATION_MARKET_RULE_VIOLATION",suspended.code());
  when(client.rawDaily("SH600005","2026-12-01","2026-12-01","token")).thenReturn(reply("SH600005","AVAILABLE",bar("2026-12-01","9.50","11.00",1)));
  var high=assertThrows(BusinessException.class,()->gate.validate(List.of(buy("SH600005",LocalDate.of(2026,12,1),1101))));
  assertEquals("SIMULATION_MARKET_RULE_VIOLATION",high.code());
  when(client.rawDaily("SH600006","2026-12-01","2026-12-01","token")).thenReturn(reply("SH600006","NO_DATA"));
  assertEquals("SIMULATION_MARKET_RULE_VIOLATION",assertThrows(BusinessException.class,()->gate.validate(List.of(buy("SH600006",LocalDate.of(2026,12,1),1000)))).code());
 }
 @Test void upstreamFailuresAndMissingTokenFailClosedAsUnavailable(){
  when(client.rawDaily("SH600030","2026-12-01","2026-12-01","token")).thenThrow(new RuntimeException("network"));
  var error=assertThrows(BusinessException.class,()->gate.validate(List.of(buy("SH600030",LocalDate.of(2026,12,1),1000))));
  assertEquals("MARKET_SERVICE_UNAVAILABLE",error.code());
  var unconfigured=new SimulationMarketGate(client,"");
  assertEquals("MARKET_SERVICE_UNAVAILABLE",assertThrows(BusinessException.class,()->unconfigured.validate(List.of(buy("SH600030",LocalDate.of(2026,12,1),1000)))).code());
  when(client.rawDaily("SH600004","2026-12-01","2026-12-01","token")).thenReturn(new ApiResponse<>("SOURCE_UNAVAILABLE","down",null,"trace"));
  assertEquals("MARKET_SERVICE_UNAVAILABLE",assertThrows(BusinessException.class,()->gate.validate(List.of(buy("SH600004",LocalDate.of(2026,12,1),1000)))).code());
  when(client.rawDaily("SH600005","2026-12-01","2026-12-01","token")).thenReturn(reply("SH600030","AVAILABLE",bar("2026-12-01","9.50","11.00",1)));
  assertEquals("MARKET_SERVICE_UNAVAILABLE",assertThrows(BusinessException.class,()->gate.validate(List.of(buy("SH600005",LocalDate.of(2026,12,1),1000)))).code());
  assertDoesNotThrow(()->gate.validate(List.of()));
 }
}
