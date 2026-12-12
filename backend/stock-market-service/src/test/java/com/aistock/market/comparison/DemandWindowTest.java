package com.aistock.market.comparison;
import org.junit.jupiter.api.Test;
import static org.mockito.Mockito.*;
import com.aistock.market.marketlifecycle.MarketEvidenceGate;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.time.LocalDate;
import static org.junit.jupiter.api.Assertions.*;
class DemandWindowTest {
 @Test void usesLastCommonPublishedDate(){
 var a=LocalDate.parse("2026-12-04");
 assertEquals(a, DemandPreparation.end(java.util.List.of(a.plusDays(7),a)));
 assertNull(DemandPreparation.end(java.util.Arrays.asList(a,null)));
 assertEquals(LocalDate.parse("2026-09-04"),ComparisonEvidenceOptions.start(a,"3M"));
 }

 @Test void blocksMissingDataAndDeduplicatesWhileRunning() throws Exception {
  var evidence=mock(ComparisonEvidenceService.class);
  var collector=mock(ComparisonCollector.class);
  var gate=mock(MarketEvidenceGate.class);
  var service=new DemandPreparation(evidence,collector,Clock.systemUTC(),gate);
  var ids=List.of("SH600004","SH600007");
  var input=new DemandPreparation.Input(ids,"3M");
  var to=LocalDate.parse("2026-12-04");
  var from=to.minusMonths(3);
  var one=new ComparisonEvidenceOptions.Stock(ids.get(0),null,null,null,null,to,null);
  var missing=new ComparisonEvidenceOptions.Stock(ids.get(1),null,null,null,null,null,null);
  var covered=new ComparisonEvidenceOptions.Stock(ids.get(1),UUID.randomUUID(),from,to,Instant.now(),to,null);
  when(evidence.options(ids,"3M")).thenReturn(
    new ComparisonEvidenceOptions.Options(false,"3M",null,null,List.of(one,missing)),
    new ComparisonEvidenceOptions.Options(false,"3M",from,to,List.of(one,covered)));
  var raw=mock(ComparisonEvidenceService.RawWindow.class);
  when(raw.rawVersionId()).thenReturn(UUID.randomUUID());
  when(evidence.rawWindow(ids.get(0),from,to)).thenReturn(raw);
  var latch=new CountDownLatch(1);
  when(collector.collect(any())).thenAnswer(i->{latch.await(4,TimeUnit.SECONDS);return new ComparisonCollector.Collected("FAILED",null,"SOURCE_UNAVAILABLE");});
  try{
   assertTrue(service.prepare(input,null).toString().contains("MISSING_RAW"));
   verifyNoInteractions(collector);
   assertTrue(service.prepare(input,null).toString().contains("PREPARING"));
   assertTrue(service.prepare(input,null).toString().contains("PREPARING"));
   verify(collector,timeout(2500).times(1)).collect(any());
   verify(evidence,never()).publish(any());
  }finally{latch.countDown();service.stop();}
 }
}
