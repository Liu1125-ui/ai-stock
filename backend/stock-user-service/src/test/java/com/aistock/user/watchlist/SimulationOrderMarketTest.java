package com.aistock.user.watchlist;

import com.aistock.common.ApiResponse;
import feign.FeignException;
import feign.Request;
import feign.Response;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class SimulationOrderMarketTest {
 private static final String TOKEN="service-token";
 private static final String INSTRUMENT="SH600030";
 private final RawDailyClient raw=mock(RawDailyClient.class);
 private final SimulationOrderMarket market=new SimulationOrderMarket(raw,TOKEN);
 private static final LocalDate TARGET=LocalDate.parse("2025-05-08");
 private static final LocalDate TODAY=TARGET;

 private static final LocalDate LOOKBACK=TARGET.minusDays(20);
 private void stub(String state,RawDailyClient.Bar... bars){
  doReturn(ApiResponse.success(new RawDailyClient.RawDaily(INSTRUMENT,state,"v1",List.of(bars)),"trace"))
    .when(raw).rawDaily(INSTRUMENT,LOOKBACK.toString(),TARGET.toString(),TOKEN);
 }
 private static RawDailyClient.Bar bar(String date,String open,String high,String low,int status){
  return new RawDailyClient.Bar(date,open,high,low,"10.00",status);
 }
 @Test void readsTargetDayOpenPriceAndRoundsToFen(){
  stub("AVAILABLE",bar("2025-05-07","10.00","10.00","10.00",1),bar("2025-05-08","10.50","11.00","10.00",1));
  var check=market.check(INSTRUMENT,TARGET,TODAY);
  assertEquals(SimulationOrderMarket.Kind.READY,check.kind());
  assertEquals(1050,check.openFen());
  assertEquals(1100,check.highFen());
  assertEquals(1000,check.lowFen());
  assertEquals(1000,check.prevCloseFen());
  verify(raw).rawDaily(INSTRUMENT,LOOKBACK.toString(),"2025-05-08",TOKEN);
  stub("AVAILABLE",bar("2025-05-08","10.123456","11.00","10.00",1));
  assertEquals(1012,market.check(INSTRUMENT,TARGET,TODAY).openFen());
 }
 @Test void distinguishesSuspendedMissingAndUnpublishedWithoutUsingOldPrice(){
  stub("AVAILABLE",bar("2025-05-08","10.50","11.00","10.00",0));
  assertEquals(SimulationOrderMarket.Kind.SUSPENDED,market.check(INSTRUMENT,TARGET,TODAY).kind());
  stub("EMPTY");
  assertEquals(SimulationOrderMarket.Kind.NOT_PUBLISHED,market.check(INSTRUMENT,TARGET,TARGET).kind());
  assertEquals(SimulationOrderMarket.Kind.DATA_MISSING,market.check(INSTRUMENT,TARGET,TARGET.plusDays(1)).kind());
  stub("NO_DATA");
  assertEquals(SimulationOrderMarket.Kind.DATA_MISSING,market.check(INSTRUMENT,TARGET,TARGET.plusDays(1)).kind());
  stub("AVAILABLE",bar("2025-05-07","10.00","11.00","9.00",1));
  assertEquals(SimulationOrderMarket.Kind.NOT_PUBLISHED,market.check(INSTRUMENT,TARGET,TARGET).kind());
  assertEquals(SimulationOrderMarket.Kind.DATA_MISSING,market.check(INSTRUMENT,TARGET,TARGET.plusDays(1)).kind());
 }
 @Test void rejectsMissingOrAbnormalOpenPrice(){
  stub("AVAILABLE",bar("2025-05-08",null,"11.00","10.00",1));
  assertEquals(SimulationOrderMarket.Kind.PRICE_INVALID,market.check(INSTRUMENT,TARGET,TODAY).kind());
  stub("AVAILABLE",bar("2025-05-08","0","11.00","0",1));
  assertEquals(SimulationOrderMarket.Kind.PRICE_INVALID,market.check(INSTRUMENT,TARGET,TODAY).kind());
  stub("AVAILABLE",bar("2025-05-08","12.00","11.00","10.00",1));
  assertEquals(SimulationOrderMarket.Kind.PRICE_INVALID,market.check(INSTRUMENT,TARGET,TODAY).kind());
  stub("AVAILABLE",bar("2025-05-08","10.50",null,"10.00",1));
  assertEquals(SimulationOrderMarket.Kind.PRICE_INVALID,market.check(INSTRUMENT,TARGET,TODAY).kind());
  stub("AVAILABLE",bar("2025-05-08","abc","11.00","10.00",1));
  assertEquals(SimulationOrderMarket.Kind.PRICE_INVALID,market.check(INSTRUMENT,TARGET,TODAY).kind());
  // One-word limit board (open == high == low) must be accepted as READY for P2-5 seal checking.
  stub("AVAILABLE",bar("2025-05-07","10.00","10.00","10.00",1),bar("2025-05-08","11.00","11.00","11.00",1));
  var sealed=market.check(INSTRUMENT,TARGET,TODAY);
  assertEquals(SimulationOrderMarket.Kind.READY,sealed.kind());
  assertEquals(1100,sealed.openFen());
  assertEquals(1100,sealed.highFen());
  assertEquals(1100,sealed.lowFen());
  assertEquals(1000,sealed.prevCloseFen());
 }
 @Test void treatsServiceFailureAndMissingTokenAsUnavailable(){
  doThrow(new RuntimeException("network")).when(raw).rawDaily(anyString(),anyString(),anyString(),anyString());
  assertEquals(SimulationOrderMarket.Kind.UNAVAILABLE,market.check(INSTRUMENT,TARGET,TODAY).kind());
  var request=Request.create(Request.HttpMethod.GET,"/internal/v1/market/raw-daily",Map.of(),null,StandardCharsets.UTF_8);
  var response=Response.builder().status(503).reason("down").request(request).headers(Map.of()).build();
  doThrow(FeignException.errorStatus("raw",response)).when(raw).rawDaily(anyString(),anyString(),anyString(),anyString());
  assertEquals(SimulationOrderMarket.Kind.UNAVAILABLE,market.check(INSTRUMENT,TARGET,TODAY).kind());
  var blank=new SimulationOrderMarket(raw,"");
  assertEquals(SimulationOrderMarket.Kind.UNAVAILABLE,blank.check(INSTRUMENT,TARGET,TODAY).kind());
 }
}
