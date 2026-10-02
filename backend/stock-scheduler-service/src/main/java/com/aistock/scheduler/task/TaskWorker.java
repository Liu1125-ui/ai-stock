package com.aistock.scheduler.task;
import java.time.Instant;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
@Component public class TaskWorker {
    private final TaskRepository repository;private final MarketRefreshClient market;private final String token;private final boolean enabled;
    public TaskWorker(TaskRepository repository,MarketRefreshClient market,@Value("${aistock.internal.token:}")String token,@Value("${aistock.scheduler.worker-enabled:false}")boolean enabled){this.repository=repository;this.market=market;this.token=token;this.enabled=enabled;}
    @Scheduled(fixedDelayString="${aistock.scheduler.poll-ms:1000}")
    public synchronized void tick(){if(enabled&&!token.isBlank())runOnce();}
    public void runOnce(){
        var claim=repository.claim(Instant.now());if(claim==null)return;
        MarketRefreshClient.Result result;
        try {
            var response=market.refresh(new MarketRefreshClient.Request(claim.attemptId(),claim.instrumentId(),claim.targetDate(),claim.leaseUntil()),token);
            result=response!=null&&"OK".equals(response.code())?response.data():new MarketRefreshClient.Result(claim.attemptId(),"FAILED",null,"SOURCE_UNAVAILABLE");
        } catch(feign.FeignException e) {
            var code=e.status()==409?"REFRESH_RUNNING":e.status()<0||e.status()>=500?"SOURCE_UNAVAILABLE":"SOURCE_INVALID";
            result=new MarketRefreshClient.Result(claim.attemptId(),"FAILED",null,code);
        } catch(Exception e){result=new MarketRefreshClient.Result(claim.attemptId(),"FAILED",null,"SOURCE_UNAVAILABLE");}
        repository.finish(claim,result,Instant.now());
    }
}
