package com.aistock.market.comparison;
import com.aistock.common.*;
import com.aistock.market.marketlifecycle.MarketEvidenceGate;
import jakarta.annotation.PreDestroy;
import java.util.*;
import java.util.concurrent.*;
import java.time.*;
import org.springframework.web.bind.annotation.*;

@RestController
public class DemandPreparation {
 public record Input(List<String> ids,String period){}
 private final ComparisonEvidenceService evidence;
 private final ComparisonCollector collector;
 private final Clock clock;
 private final MarketEvidenceGate gate;
 private final ThreadPoolExecutor pool=new ThreadPoolExecutor(1,1,30,TimeUnit.SECONDS,new ArrayBlockingQueue<>(8));
 private final Map<String,Instant> recent=new HashMap<>();
 private final Set<String> active=ConcurrentHashMap.newKeySet();
 private final Map<String,String> failures=new ConcurrentHashMap<>();
 public DemandPreparation(ComparisonEvidenceService evidence,ComparisonCollector collector,Clock clock,MarketEvidenceGate gate){
  this.evidence=evidence;this.collector=collector;this.clock=clock;this.gate=gate;
 }
 @PreDestroy void stop(){pool.shutdownNow();}
 static LocalDate end(List<LocalDate> dates){
  if(dates.stream().anyMatch(Objects::isNull))return null;
  return dates.stream().min(LocalDate::compareTo).orElse(null);
 }
 @PostMapping("/internal/v1/market/comparison-prepare")
 public ApiResponse<?> prepare(@RequestBody Input in,@RequestHeader(value="X-Trace-Id",required=false)String trace){
  ComparisonEvidenceOptions.validate(in.ids(),in.period());
  return ApiResponse.success(Map.of("state",state(in)),TraceIds.normalize(trace));
 }
 private String state(Input in){
  if(gate.enabled())return "MANAGED";
  var options=evidence.options(in.ids(),in.period());
  var to=end(options.stocks().stream().map(ComparisonEvidenceOptions.Stock::rawHeadDate).toList());
  if(to==null)return "MISSING_RAW";
  if(options.available()&&!options.to().isBefore(to))return "READY";
  var from=ComparisonEvidenceOptions.start(to,in.period());
  String status="CHECK_WINDOW";
  for(var stock:options.stocks()){
   if(stock.sourceFrom()!=null&&!stock.sourceFrom().isAfter(from)&&!stock.sourceTo().isBefore(to))continue;
   var next=enqueue(stock.instrumentId(),from,to);
   if(next.equals("PREPARING"))status=next;
   else if(!status.equals("PREPARING"))status=next;
  }
  return status;
 }
 private synchronized String enqueue(String id,LocalDate from,LocalDate to){
  String key=id+":"+from+":"+to;
  var now=clock.instant();
  recent.entrySet().removeIf(e->!active.contains(e.getKey())&&e.getValue().plusSeconds(120).isBefore(now));
  failures.keySet().retainAll(recent.keySet());
  if(active.contains(key))return "PREPARING";
  if(recent.containsKey(key))return failures.getOrDefault(key,"CHECK_WINDOW");
  if(recent.size()>=18)return "BUSY";
  active.add(key);recent.put(key,now);
  try{pool.execute(()->{
   try{collect(id,from,to);}
   catch(BusinessException e){failures.put(key,"WINDOW_UNAVAILABLE");}
   catch(RuntimeException e){failures.put(key,"SOURCE_FAILED");}
   finally{active.remove(key);}
  });}catch(RejectedExecutionException ex){active.remove(key);recent.remove(key);return "BUSY";}
  return "PREPARING";
 }
 private void collect(String id,LocalDate from,LocalDate to){
  var raw=evidence.rawWindow(id,from,to);
  var op=UUID.randomUUID();
  var req=new ComparisonUpdateRecords.Request(op,id,raw.rawVersionId(),raw.rawContentHash(),from,to,
    ComparisonEvidenceValidator.DEFINITION,clock.instant().plusSeconds(60));
  var data=collector.collect(req);
  var c=data.candidate();
  if(!"AVAILABLE".equals(data.state())||c==null||!op.toString().equals(c.operationId())||!id.equals(c.instrumentId())
    ||!raw.rawVersionId().equals(c.rawVersionId())||!from.equals(c.from())||!to.equals(c.to()))
    throw new IllegalStateException("Invalid source window");
  evidence.publish(c);
 }
}
