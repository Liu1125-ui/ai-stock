package com.aistock.scheduler.task;
import java.time.Instant;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
@Component public class TaskWorker {
    private final TaskRepository repository;private final MarketRefreshClient market;private final MarketReceiptClient receipts;private final String token;private final boolean enabled;
    public TaskWorker(TaskRepository repository,MarketRefreshClient market,MarketReceiptClient receipts,@Value("${aistock.internal.token:}")String token,@Value("${aistock.scheduler.worker-enabled:false}")boolean enabled){this.repository=repository;this.market=market;this.receipts=receipts;this.token=token;this.enabled=enabled;}
    @Scheduled(fixedDelayString="${aistock.scheduler.poll-ms:1000}")
    public synchronized void tick(){if(enabled&&!token.isBlank())runOnce();}
    public void runOnce(){
        // Reconcile old executions before creating another operation ID.
        for(var pending:repository.pendingReceipts())recover(pending);
        var claim=repository.claim(Instant.now());if(claim==null)return;
        try {
            var response=market.refresh(new MarketRefreshClient.Request(claim.attemptId(),claim.instrumentId(),claim.targetDate(),claim.leaseUntil()),token);
            if(response!=null && "OK".equals(response.code()) && response.data()!=null)
                repository.finish(claim,response.data(),Instant.now());
            else recover(claim);
        } catch(Exception e){recover(claim);}
    }
    private void recover(TaskRepository.Claim claim) {
        try {
            var response=receipts.get(claim.attemptId(),token);
            if(response!=null && "OK".equals(response.code()) && response.data()!=null)
                repository.reconcile(claim,response.data(),Instant.now());
        } catch(feign.FeignException e) {
            // A confirmed missing receipt after expiry cannot publish later.
            if(e.status()==404 && !Instant.now().isBefore(claim.leaseUntil()))
                repository.reconcile(claim,new MarketRefreshClient.Result(claim.attemptId(),"FAILED",null,"ATTEMPT_EXPIRED"),Instant.now());
        } catch(Exception e){/* Unknown outcome stays visible; do not manufacture a failed execution. */}
    }
}
