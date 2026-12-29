package com.aistock.market.quotation;

import com.aistock.common.*;
import com.aistock.market.instrument.InstrumentQueryService;
import com.aistock.market.marketlifecycle.MarketEvidenceGate;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import java.time.*;
import java.util.*;

@RestController
public class HkWindow {
 private final ExpandedDailyStore store;
 private final Clock clock;
 public HkWindow(ExpandedDailyStore store,Clock clock){this.store=store;this.clock=clock;}

 static List<LocalDate> targets(LocalDate origin){
  return HongKongSessions.through(origin.plusDays(20)).stream()
    .filter(t->t.open()&&t.date().isAfter(origin)).limit(5).map(TradingDay::date).toList();
 }
 static boolean ready(ExpandedDailyStore.Snapshot s,LocalDate day){
  if(s==null||day==null||!day.equals(s.last())||!"futu-opend".equals(s.provider())
      ||s.bars().size()<60||targets(day).size()!=5)return false;
  int n=0;
  for(int offset=0;offset<120;offset+=30){
   var dates=HongKongSessions.through(day.minusDays(offset));
   for(int i=dates.size()-1;i>=0;i--){
    if(!dates.get(i).open())continue;
    var b=s.bars().get(s.bars().size()-1-n);
    if(!dates.get(i).date().equals(b.date())||b.tradeStatus()!=1||b.close()==null||b.close().signum()<=0)return false;
    if(++n==60)return true;
   }
  }
  return false;
 }
 @GetMapping("/internal/v1/market/hk-forecast-window")
 public ApiResponse<Map<String,Object>> window(@RequestParam String instrumentId,@RequestHeader(value="X-Trace-Id",required=false)String trace){
  return MarketEvidenceGate.local(()->{
   if(!instrumentId.matches("HK[0-9]{5}")||store.hkListed(instrumentId)==null)throw InstrumentQueryService.invalid();
   var s=store.snapshot(instrumentId,null);
   if(!ready(s,FutuDaily.target(FutuDaily.cutoff(clock))))throw new BusinessException("FORECAST_WINDOW_INCOMPLETE","请等待港股日线和交易日历补齐",HttpStatus.CONFLICT);
   MarketEvidenceGate.raw(s.version());
   var bars=s.bars().subList(s.bars().size()-60,s.bars().size());
   Map<String,Object> data=Map.of("instrumentId",instrumentId,"provider",s.provider(),"rawVersionId",s.version(),
    "originDate",s.last(),"originRawClose",bars.get(59).close().toPlainString(),"targetDates",targets(s.last()),
    "dates",bars.stream().map(RawBar::date).toList(),"closes",bars.stream().map(b->b.close().toPlainString()).toList(),"priceBasis","RAW");
   return ApiResponse.success(data,TraceIds.normalize(trace));
  });
 }
}