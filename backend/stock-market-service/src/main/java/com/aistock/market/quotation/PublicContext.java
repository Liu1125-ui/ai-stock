package com.aistock.market.quotation;

import com.aistock.common.*;
import com.aistock.market.instrument.InstrumentQueryService;
import com.fasterxml.jackson.databind.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.http.HttpStatus;
import java.math.*;
import java.net.URI;
import java.net.http.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.Semaphore;

@RestController
public class PublicContext {
 public record Article(String date,String title,String articleId){}
 public record Flow(String date,String amount){}
 public record Snapshot(String instrumentId,String fetchedAt,List<?> items){}
 private final InstrumentQueryService directory;
 private final ObjectMapper json;
 private final HttpClient client=HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();
 private final Map<String,Snapshot> cache=Collections.synchronizedMap(new LinkedHashMap<>(){
  protected boolean removeEldestEntry(Map.Entry<String,Snapshot> e){return size()>256;}
 });
 private final Semaphore limit=new Semaphore(3);
 public PublicContext(InstrumentQueryService directory,ObjectMapper json){this.directory=directory;this.json=json;}
 private static String market(String id){return id.startsWith("SH")?"1":"0";}

 @GetMapping("/api/v1/instruments/{id:SH[0-9]{6}|SZ[0-9]{6}}/{kind:notices|fund-flow}")
 public ApiResponse<?> context(@PathVariable String id,@PathVariable String kind,
    @RequestHeader(value="X-Trace-Id",required=false) String trace){
  if(!directory.get(id).equityForecast())throw InstrumentQueryService.invalid();
  String key=id+kind;
  var cached=cache.get(key);
  if(cached!=null&&Instant.parse(cached.fetchedAt()).plusSeconds(600).isAfter(Instant.now()))
    return ApiResponse.success(cached,TraceIds.normalize(trace));
  boolean news=kind.equals("notices");
  if(!limit.tryAcquire())throw unavailable(news);
  try{
   var result=fetch(id,news);
   cache.put(key,result);
   return ApiResponse.success(result,TraceIds.normalize(trace));
  }catch(InterruptedException e){Thread.currentThread().interrupt();throw unavailable(news);}
  catch(Exception e){throw unavailable(news);}
  finally{limit.release();}
 }
 private BusinessException unavailable(boolean news){
  return new BusinessException("MARKET_CONTEXT_UNAVAILABLE",news?"外部公告接口暂时无法连接，请稍后重试":"外部资金流向接口暂时无法连接（上游中断连接），请稍后重试",HttpStatus.SERVICE_UNAVAILABLE);
 }
 Snapshot fetch(String id,boolean news) throws Exception {
  String code=id.substring(2);
  String url=news?"https://np-anotice-stock.eastmoney.com/api/security/ann?sr=-1&page_size=10&page_index=1&ann_type=A&stock_list="+code:
    "https://push2his.eastmoney.com/api/qt/stock/fflow/daykline/get?secid="+market(id)+"."+code+"&fields1=f1,f2,f3&fields2=f51,f52,f53,f54,f55,f56&klt=101&lmt=5";
  var request=HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(6))
    .header("User-Agent","Mozilla/5.0").header("Accept","application/json").GET().build();
  var response=client.send(request,HttpResponse.BodyHandlers.ofByteArray());
  if(response.statusCode()!=200||response.body().length>1000000)throw new IllegalArgumentException();
  var data=json.readTree(response.body()).path("data");
  return new Snapshot(id,Instant.now().toString(),news?notices(data,id):flows(data,id));
 }
 static List<Article> notices(JsonNode data,String id){
  if(!data.path("list").isArray())throw new IllegalArgumentException();
  var out=new LinkedHashMap<String,Article>();
  for(var item:data.path("list")){
   boolean exact=false;
   for(var c:item.path("codes"))if(c.path("stock_code").asText().equals(id.substring(2))&&c.path("market_code").asText().equals(market(id)))exact=true;
   String article=item.path("art_code").asText(""),title=item.path("title").asText("").strip();
   String date=item.path("notice_date").asText("");
   if(!exact||!article.matches("AN[0-9]{12,24}")||title.isBlank()||date.length()<10)continue;
   out.putIfAbsent(article,new Article(LocalDate.parse(date.substring(0,10)).toString(),title,article));
  }
  if(out.isEmpty()&&!data.path("list").isEmpty())throw new IllegalArgumentException();
  return List.copyOf(out.values());
 }
 static List<Flow> flows(JsonNode data,String id){
  if(!data.path("klines").isArray()||!data.path("market").asText().equals(market(id))||
     !data.path("code").asText().equals(id.substring(2)))throw new IllegalArgumentException();
  var out=new TreeMap<String,Flow>(Comparator.reverseOrder());
  for(var line:data.path("klines")){
   var fields=line.asText().split(",",-1);
   if(fields.length!=6)continue;
   try{
    var date=LocalDate.parse(fields[0]).toString();
    var main=new BigDecimal(fields[1]);
    var sum=new BigDecimal(fields[4]).add(new BigDecimal(fields[5]));
    if(main.subtract(sum).abs().compareTo(BigDecimal.ONE)>0)continue;
    out.put(date,new Flow(date,main.movePointLeft(4).setScale(4,RoundingMode.HALF_UP).toPlainString()));
   }catch(NumberFormatException|java.time.format.DateTimeParseException ignored){}
  }
  if(out.isEmpty()&&!data.path("klines").isEmpty())throw new IllegalArgumentException();
  return List.copyOf(out.values());
 }
}
