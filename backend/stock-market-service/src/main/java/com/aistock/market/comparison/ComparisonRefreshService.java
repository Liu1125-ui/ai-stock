package com.aistock.market.comparison;
import com.aistock.common.BusinessException;
import java.time.Clock;
import static com.aistock.market.comparison.ComparisonUpdateRecords.*;
public final class ComparisonRefreshService {
 private final ComparisonRefreshRepository records;private final ComparisonUpdateQuery query;private final ComparisonCollector collector;private final Clock clock;
 public ComparisonRefreshService(ComparisonRefreshRepository records,ComparisonUpdateQuery query,ComparisonCollector collector,Clock clock){
  this.records=records;this.query=query;this.collector=collector;this.clock=clock;
 }
 public Result refresh(Request r){
  ComparisonRefreshRepository.validate(r);var old=records.replay(r);if(old!=null)return old;
  if(!clock.instant().isBefore(r.leaseUntil())||r.leaseUntil().isAfter(clock.instant().plusSeconds(120)))throw ComparisonEvidenceValidator.invalid("COMPARISON_REQUEST_INVALID");
  query.fixedWindow(r);var claim=records.begin(r);if(!claim.execute())return claim.receipt();
  ComparisonCollector.Collected source;
  com.aistock.market.marketlifecycle.MarketEvidenceGate.checkpoint();try{source=collector.collect(r);}catch(Exception e){return records.complete(r,null,"SOURCE_UNAVAILABLE");}
  if(source==null)return records.complete(r,null,"SOURCE_INVALID");
  if(!"AVAILABLE".equals(source.state())){
   var code=java.util.Set.of("SOURCE_BUSY","SOURCE_TIMEOUT","SOURCE_UNAVAILABLE","SOURCE_INVALID").contains(source.state())?source.state():"SOURCE_INVALID";
   return records.complete(r,null,code);
  }
  try{return records.complete(r,source.candidate(),null);}
  catch(BusinessException e){return records.complete(r,null,e.code());}
  // Database/transaction errors remain unknown; do not pretend a failure receipt was saved.
 }
}
