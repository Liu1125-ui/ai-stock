package com.aistock.user.watchlist;

import feign.FeignException;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;

/** 为模拟账本复盘提供只读行情历史（股票 RAW 收盘 + 沪深300），不写库。 */
@Service
public class SimulationMarketHistoryService {
 private final PersonalStorage store;
 private final RawDailyClient raw;
 private final IndexDailyClient index;
 private final String token;
 private final Clock clock;
 public record BarPoint(String date,String close,int tradeStatus){}
 public record ClosePoint(String date,String close){}
 public record StockSeries(String state,List<BarPoint> points){}
 public record BenchmarkSeries(String indexId,String state,String source,List<ClosePoint> points){}
 public record MarketHistory(String from,String to,Map<String,StockSeries> stocks,BenchmarkSeries benchmark,List<String> warnings){}
 public SimulationMarketHistoryService(PersonalStorage store,RawDailyClient raw,IndexDailyClient index,
      @Value("${aistock.internal.token:}")String token,Clock clock){
  this.store=store;this.raw=raw;this.index=index;this.token=token;this.clock=clock;
 }
 public MarketHistory history(Authentication auth){
  var active=store.trades(auth).stream().filter(t->!t.voided()).toList();
  if(active.isEmpty())return new MarketHistory(null,null,Map.of(),new BenchmarkSeries("CSI_300","NO_DATA","none",List.of()),List.of());
  String from=active.stream().map(t->t.date().toString()).min(String::compareTo).orElseThrow();
  String to=clock.instant().atZone(ZoneId.of("Asia/Shanghai")).toLocalDate().toString();
  var warnings=new ArrayList<String>();
  var stockIds=new TreeSet<String>();
  for(var trade:active)stockIds.add(trade.id());
  var stocks=new LinkedHashMap<String,StockSeries>();
  for(String id:stockIds){
   try{
    var reply=raw.rawDaily(id,from,to,token);
    if(reply==null||!"OK".equals(reply.code())||reply.data()==null){stocks.put(id,unavailableStock());warnings.add(id+" 行情暂不可用");continue;}
    var data=reply.data();
    var points=new ArrayList<BarPoint>();
    if(data.bars()!=null)for(var bar:data.bars())points.add(new BarPoint(bar.date(),bar.close(),bar.tradeStatus()));
    points.sort(Comparator.comparing(BarPoint::date));
    String state=points.isEmpty()?(data.state()==null?"EMPTY":data.state()):"AVAILABLE";
    if(!"AVAILABLE".equals(state)&&!"EMPTY".equals(state)&&!"NO_DATA".equals(state))state="UNAVAILABLE";
    stocks.put(id,new StockSeries(state,List.copyOf(points)));
    if("UNAVAILABLE".equals(state))warnings.add(id+" 行情暂不可用");
   }catch(FeignException error){stocks.put(id,unavailableStock());warnings.add(id+" 行情暂不可用");}
   catch(RuntimeException error){stocks.put(id,unavailableStock());warnings.add(id+" 行情暂不可用");}
  }
  BenchmarkSeries benchmark;
  try{
   var reply=index.indexDaily("CSI_300",from,to,token);
   if(reply==null||!"OK".equals(reply.code())||reply.data()==null){benchmark=unavailableBenchmark();warnings.add("沪深300历史暂不可用");}
   else{
    var data=reply.data();
    var points=new ArrayList<ClosePoint>();
    if(data.points()!=null)for(var point:data.points())points.add(new ClosePoint(point.date(),point.close()));
    points.sort(Comparator.comparing(ClosePoint::date));
    String state=!points.isEmpty()?"AVAILABLE":(data.state()==null?"EMPTY":data.state());
    if(!"AVAILABLE".equals(state)&&!"EMPTY".equals(state)&&!"NO_DATA".equals(state))state="UNAVAILABLE";
    benchmark=new BenchmarkSeries("CSI_300",state,data.source()==null?"none":data.source(),List.copyOf(points));
    if(!"AVAILABLE".equals(state))warnings.add("沪深300历史覆盖不足或暂不可用");
   }
  }catch(RuntimeException error){benchmark=unavailableBenchmark();warnings.add("沪深300历史暂不可用");}
  return new MarketHistory(from,to,stocks,benchmark,List.copyOf(warnings));
 }
 private static StockSeries unavailableStock(){return new StockSeries("UNAVAILABLE",List.of());}
 private static BenchmarkSeries unavailableBenchmark(){return new BenchmarkSeries("CSI_300","UNAVAILABLE","none",List.of());}
}
