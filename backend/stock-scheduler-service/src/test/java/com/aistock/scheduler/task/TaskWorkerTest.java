package com.aistock.scheduler.task;
import static org.mockito.Mockito.*;import java.time.*;import java.util.*;import org.junit.jupiter.api.Test;
class TaskWorkerTest {
 @Test void unknownTaskTypeCannotDispatchMarketOrPrediction(){var r=mock(TaskRepository.class);var m=mock(MarketRefreshClient.class);var reads=mock(MarketReceiptClient.class);var p=mock(PredictionTaskClient.class);var c=new TaskRepository.Claim(UUID.randomUUID().toString(),UUID.randomUUID().toString(),"SH600030",LocalDate.of(2026,10,9),Instant.now().plusSeconds(120),"UNKNOWN",null,null);when(r.pendingReceipts(anySet())).thenReturn(List.of());when(r.claim(any(),anySet())).thenReturn(c);new TaskWorker(r,m,reads,p,"test",false).runOnce();verifyNoInteractions(m,reads,p);verify(r).finish(eq(c),argThat(x->"FAILED".equals(x.state())&&"TASK_TYPE_UNSUPPORTED".equals(x.errorCode())),any());}
 @Test void unknownPendingTypeCannotReadMarketReceipt(){var r=mock(TaskRepository.class);var m=mock(MarketRefreshClient.class);var reads=mock(MarketReceiptClient.class);var p=mock(PredictionTaskClient.class);var c=new TaskRepository.Claim(UUID.randomUUID().toString(),UUID.randomUUID().toString(),"SH600030",LocalDate.of(2026,10,9),Instant.now().plusSeconds(120),"UNKNOWN",null,null);when(r.pendingReceipts(anySet())).thenReturn(List.of(c));new TaskWorker(r,m,reads,p,"test",false).runOnce();verifyNoInteractions(m,reads,p);verify(r).reconcile(eq(c),argThat(x->"TASK_TYPE_UNSUPPORTED".equals(x.errorCode())),any());}

 @Test void sendsIncrementModeForDailyTaskIndependentlyOfAkshare() {
  var repository=mock(TaskRepository.class);
  var market=mock(MarketRefreshClient.class);
  var now=Instant.parse("2026-12-03T13:00:00Z");
  var target=LocalDate.of(2026,12,3);
  var claim=new TaskRepository.Claim("task","attempt","SZ002216",target,now.plusSeconds(60),"MARKET_REFRESH",null,null);
  when(repository.claim(any(),anySet())).thenReturn(claim);
  when(repository.automaticPreparationKey(claim)).thenReturn("daily-SZ002216-2026-12-03");
  var worker=new TaskWorker(repository,market,mock(MarketReceiptClient.class),mock(PredictionTaskClient.class),
    null,Clock.fixed(now,ZoneOffset.UTC),"internal-test",true,false,false,true);
  worker.runOnce();
  verify(market).refresh(eq(new MarketRefreshClient.Request("attempt","SZ002216",target,
    claim.leaseUntil(),null,null,true)),eq("internal-test"));
 }
}
