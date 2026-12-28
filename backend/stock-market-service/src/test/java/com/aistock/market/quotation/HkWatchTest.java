package com.aistock.market.quotation;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.Test;
class HkWatchTest {
 @Test void mergedScope(){
  var store=mock(ExpandedDailyStore.class);
  var client=mock(HkWatchClient.class);
  when(client.codes("service")).thenReturn(com.aistock.common.ApiResponse.success(List.of("HK00700","HK01810","HK01810","SH600030"),"test"));
  when(store.hkListed("HK01810")).thenReturn(LocalDate.parse("2018-07-09"));
  var api=new FutuDaily(store,Clock.fixed(Instant.parse("2026-12-20T10:00:00Z"),ZoneOffset.UTC),"test",client,"service");
  assertEquals(List.of("HK00700","HK09988","HK01810"),api.plan("test").getBody().pending());
  assertEquals(400,api.publish("test",new FutuDaily.Batch("HK01234","RAW",LocalDate.parse("2026-12-18"),List.of())).getStatusCode().value());
 }
}