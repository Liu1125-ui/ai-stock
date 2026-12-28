package com.aistock.market.quotation;
import com.aistock.common.BusinessException;import com.aistock.market.instrument.InstrumentQueryService;import com.aistock.market.indicator.ExtendedIndicators;import com.aistock.market.indicator.TechnicalIndicators;import com.aistock.market.version.MarketVersionRepository;
import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.*;import java.util.*;import org.springframework.http.HttpStatus;import org.springframework.stereotype.Service;import org.springframework.beans.factory.annotation.Value;
@Service public class MarketQueryService {
 public record Range(String from,String to){}
 public record Summary(String instrumentId,String state,String versionId,String provider,String priceBasis,String lastTradeDate,String close,String freshness,String lastUpdateError,String displayName,boolean displayNameVerified,String listingStatus,String dailyChangePercent,String forecastReadiness){
  public Summary(String instrumentId,String state,String versionId,String provider,String priceBasis,String lastTradeDate,String close,String freshness,String lastUpdateError){
   this(instrumentId,state,versionId,provider,priceBasis,lastTradeDate,close,freshness,lastUpdateError,null,false,"UNKNOWN",null,null);
  }
 }
 public record InstrumentDetail(String instrumentId,String ticker,String displayName,boolean displayNameVerified,String listingStatus,String forecastCapability,String forecastReason,Summary summary,String market,String category,String code,String priceUnit){}
 public record Page(List<InstrumentDetail> items,int page,int size,long total){}
 public record DailyResponse(String instrumentId,String state,String versionId,String provider,String priceBasis,String lastTradeDate,String fetchedAt,String checkedThrough,Range requestedRange,Range actualRange,String quality,String freshness,String lastUpdateError,String formulaVersion,List<String> missingTradingDates,String explanation,List<MarketResponseMapper.DailyPoint> bars,@JsonInclude(JsonInclude.Include.NON_NULL) String extFormulaVersion){
  public DailyResponse(String instrumentId,String state,String versionId,String provider,String priceBasis,String lastTradeDate,String fetchedAt,String checkedThrough,Range requestedRange,Range actualRange,String quality,String freshness,String lastUpdateError,String formulaVersion,List<String> missingTradingDates,String explanation,List<MarketResponseMapper.DailyPoint> bars){
   this(instrumentId,state,versionId,provider,priceBasis,lastTradeDate,fetchedAt,checkedThrough,requestedRange,actualRange,quality,freshness,lastUpdateError,formulaVersion,missingTradingDates,explanation,bars,null);
  }
 }
 private final ExtendedIndicators extendedIndicators = new ExtendedIndicators();
 private final MarketVersionRepository repository;private final InstrumentQueryService instruments;private final TechnicalIndicators indicators;private final Clock clock;private final int maxMonths,updateHour;private final com.aistock.market.forecast.ForecastInputService forecast;
 private final ExpandedDailyStore expanded;
 private final java.util.function.Predicate<String> tushareAccess;
 public MarketQueryService(MarketVersionRepository repository,InstrumentQueryService instruments,TechnicalIndicators indicators,Clock clock,int maxMonths,int updateHour){
  this(repository,instruments,indicators,clock,maxMonths,updateHour,new com.aistock.market.forecast.ForecastInputService(repository,clock,updateHour));
 }
 public MarketQueryService(MarketVersionRepository repository,InstrumentQueryService instruments,TechnicalIndicators indicators,Clock clock,
   int maxMonths,int updateHour,com.aistock.market.forecast.ForecastInputService forecast){
  this(repository,instruments,indicators,clock,maxMonths,updateHour,forecast,null);
 }
 public MarketQueryService(MarketVersionRepository repository,InstrumentQueryService instruments,TechnicalIndicators indicators,Clock clock,
   int maxMonths,int updateHour,com.aistock.market.forecast.ForecastInputService forecast,ExpandedDailyStore expanded){
  this(repository,instruments,indicators,clock,maxMonths,updateHour,forecast,expanded,false);
 }
 public MarketQueryService(MarketVersionRepository repository,InstrumentQueryService instruments,TechnicalIndicators indicators,Clock clock,
   int maxMonths,int updateHour,com.aistock.market.forecast.ForecastInputService forecast,
   ExpandedDailyStore expanded,boolean tushareReadEnabled){
  this(repository,instruments,indicators,clock,maxMonths,updateHour,forecast,expanded,id->tushareReadEnabled);
 }
 @org.springframework.beans.factory.annotation.Autowired
 public MarketQueryService(MarketVersionRepository repository,InstrumentQueryService instruments,TechnicalIndicators indicators,Clock clock,
   @Value("${aistock.market.max-query-months:12}")int maxMonths,@Value("${aistock.market.update-hour:20}")int updateHour,
   com.aistock.market.forecast.ForecastInputService forecast,ExpandedDailyStore expanded,
   @Value("${MARKET_TUSHARE_READ_ENABLED:false}")boolean enabled,
   @Value("${MARKET_TUSHARE_READ_CANARY:}")String allowed){
  this(repository,instruments,indicators,clock,maxMonths,updateHour,forecast,expanded,restrictedTushareAccess(enabled,allowed));
 }
 private MarketQueryService(MarketVersionRepository repository,InstrumentQueryService instruments,TechnicalIndicators indicators,Clock clock,
   int maxMonths,int updateHour,com.aistock.market.forecast.ForecastInputService forecast,
   ExpandedDailyStore expanded,java.util.function.Predicate<String> tushareAccess){
  this.repository=repository;this.instruments=instruments;this.indicators=indicators;this.clock=clock;
  this.maxMonths=maxMonths;this.updateHour=updateHour;this.forecast=forecast;this.expanded=expanded;this.tushareAccess=tushareAccess;
 }
 private static java.util.function.Predicate<String> restrictedTushareAccess(boolean enabled,String allowlist){
  if(!enabled||allowlist.isBlank())return id->false;
  var ids=Arrays.stream(allowlist.split(",")).map(String::strip).collect(java.util.stream.Collectors.toUnmodifiableSet());
  if(ids.stream().anyMatch(id->!id.matches("(SH|SZ)[0-9]{6}")))throw new IllegalArgumentException("Invalid Tushare display scope");
  return ids::contains;
 }
 public Page search(String q,int page,int size){var p=instruments.search(q,page,size);return new Page(p.items().stream().map(this::detail).toList(),page,size,p.total());}
 public Page search(String q,int page,int size,String market,String category){var p=instruments.search(q,page,size,market,category);return new Page(p.items().stream().map(this::detail).toList(),page,size,p.total());}
 public InstrumentDetail instrument(String id){return detail(instruments.get(id));}
 private InstrumentDetail detail(InstrumentQueryService.Instrument i){boolean forecastSupported=i.equityForecast();
  String priceUnit=i.category().equals("INDEX")?"POINTS":i.market().equals("HK")?"HKD":"CNY";
  var quote=summary(i.instrumentId());
  if(i.market().equals("HK"))forecastSupported="READY".equals(quote.forecastReadiness());
  if("tushare".equals(quote.provider()))quote=withForecastReadiness(quote);
  return new InstrumentDetail(i.instrumentId(),i.ticker(),i.displayName(),i.displayNameVerified(),i.listingStatus(),
      forecastSupported?"NOT_EVALUATED":"UNAVAILABLE",
      forecastSupported?"预测能力以已发布模型目录和输入检查结果为准":"该标的暂不支持五日预测",quote,i.market(),i.category(),i.code(),priceUnit);}
 public List<Summary> summaries(List<String> ids){if(ids==null||ids.size()>100)throw InstrumentQueryService.invalid();return new LinkedHashSet<>(ids).stream().map(id->{InstrumentQueryService.validateId(id);try{return summaryWithForecastReadiness(id);}catch(BusinessException e){if(e.status()!=HttpStatus.NOT_FOUND)throw e;return emptySummary(id,"UNAVAILABLE");}}).toList();}
 private Summary summaryWithForecastReadiness(String id){
  return withForecastReadiness(summary(id));
 }
 private Summary withForecastReadiness(Summary s){
  var id=s.instrumentId();
  if(id.startsWith("HK"))return s;
  var readiness=ExpandedDailyStore.PILOT.contains(id)?"UNAVAILABLE":"AVAILABLE".equals(s.state())?forecast.readiness(id):s.state();
  return new Summary(s.instrumentId(),s.state(),s.versionId(),s.provider(),s.priceBasis(),s.lastTradeDate(),s.close(),
      s.freshness(),s.lastUpdateError(),s.displayName(),s.displayNameVerified(),s.listingStatus(),s.dailyChangePercent(),readiness);
 }
 private Summary emptySummary(String id,String state){return new Summary(id,state,null,null,"RAW",null,null,"UNKNOWN",null);}
 private Map<String,Object> head(String id){
  var primary=sourceHead(id,"baostock");
  if(!tushareAccess.test(id)||!id.matches("(SH|SZ)[0-9]{6}"))return primary;
  var alternative=sourceHead(id,"tushare");
  if(alternative==null||!"AVAILABLE".equals(alternative.get("status")))return primary;
  if(primary==null||!"AVAILABLE".equals(primary.get("status")))return alternative;
  // Dates are ISO values. A newer source must retain at least the existing historical range.
  boolean newer=alternative.get("coverage_end").toString().compareTo(primary.get("coverage_end").toString())>0;
  boolean retainsHistory=alternative.get("coverage_start").toString().compareTo(primary.get("coverage_start").toString())<=0;
  if(!newer||!retainsHistory)return primary;
  Boolean missingHistoricalDay=repository.jdbc().queryForObject("""
   SELECT EXISTS (
    SELECT 1 FROM market_daily_bar existing WHERE existing.version_id=?
     AND NOT EXISTS (SELECT 1 FROM market_daily_bar candidate
                     WHERE candidate.version_id=? AND candidate.trade_date=existing.trade_date)
   )
   """,Boolean.class,primary.get("version_id"),alternative.get("version_id"));
  return Boolean.FALSE.equals(missingHistoricalDay)?alternative:primary;
 }
 private Map<String,Object> sourceHead(String id,String provider){
  return repository.jdbc().queryForList("""
   SELECT v.*,h.last_error_code FROM instrument_data_head h
   JOIN market_data_version v ON v.version_id=h.version_id
   WHERE h.instrument_id=? AND h.provider=? AND h.price_basis='RAW'
   """,id,provider).stream().findFirst().orElse(null);
 }
 private Summary summary(String id){
  var i=instruments.get(id);var s=priceSummary(id);
  return new Summary(s.instrumentId(),s.state(),s.versionId(),s.provider(),s.priceBasis(),s.lastTradeDate(),s.close(),s.freshness(),s.lastUpdateError(),i.displayName(),i.displayNameVerified(),i.listingStatus(),s.dailyChangePercent(),id.startsWith("HK")&&expanded!=null&&s.versionId()!=null&&expanded.hkListed(id)!=null?(HkWindow.ready(expanded.snapshot(id,s.versionId()),FutuDaily.target(FutuDaily.cutoff(clock)))?"READY":"INSUFFICIENT_HISTORY"):null);
 }
 private Summary priceSummary(String id){
  if(expanded!=null&&(id.startsWith("HK")||ExpandedDailyStore.PILOT.contains(id))){
   var head=expanded.head(id);
   if(head==null)return emptySummary(id,"NO_DATA");
   return new Summary(id,head.version()==null?"NO_DATA":"AVAILABLE",head.version(),head.provider(),"RAW",
           head.last()==null?null:head.last().toString(),head.close()==null?null:head.close().stripTrailingZeros().toPlainString(),head.version()==null?"UNKNOWN":recent(id,expanded.snapshot(id,head.version())).state(),head.error());
  }
  var v=head(id);if(v==null)return emptySummary(id,"NO_DATA");String version=(String)v.get("version_id");if(!"AVAILABLE".equals(v.get("status")))return emptySummary(id,"UNAVAILABLE");var bars=repository.bars(version);if(bars.isEmpty())return emptySummary(id,"NO_DATA");var last=bars.get(bars.size()-1);var calendar=repository.calendar(version);return new Summary(id,"AVAILABLE",version,(String)v.get("provider"),"RAW",last.date().toString(),MarketResponseMapper.decimal(last.close()),freshness(bars,calendar).state(),(String)v.get("last_error_code"),null,false,"UNKNOWN",dailyChange(bars,calendar),null);}
 static String dailyChange(List<RawBar> bars,List<TradingDay> calendar) {
  if(bars.size()<2)return null;
  var current=bars.get(bars.size()-1);var previous=bars.get(bars.size()-2);
  if(current.tradeStatus()!=1||previous.tradeStatus()!=1||previous.close().signum()<=0)return null;
  var span=calendar.stream().filter(d->!d.date().isBefore(previous.date())&&!d.date().isAfter(current.date())).toList();
  long days=java.time.temporal.ChronoUnit.DAYS.between(previous.date(),current.date())+1;
  if(span.size()!=days||span.size()<2||!span.get(0).open()||!span.get(span.size()-1).open()
      ||span.stream().filter(TradingDay::open).count()!=2)return null;
  return current.close().subtract(previous.close()).movePointRight(2)
          .divide(previous.close(),4,java.math.RoundingMode.HALF_UP).toPlainString();
 }
 public DailyResponse daily(String id,String from,String to,String basis,String versionId){return daily(id,from,to,basis,versionId,false);}
 public DailyResponse daily(String id,String from,String to,String basis,String versionId,boolean includeExt){return com.aistock.market.marketlifecycle.MarketEvidenceGate.local(()->{instruments.get(id);if(!"RAW".equals(basis))throw InstrumentQueryService.invalid();var today=LocalDate.now(clock.withZone(ZoneId.of("Asia/Shanghai")));LocalDate end=parse(to,today),start=parse(from,end.minusMonths(3));if(start.isAfter(end)||end.isAfter(today)||start.isBefore(end.minusMonths(maxMonths)))throw InstrumentQueryService.invalid();var requested=new Range(start.toString(),end.toString());
  if(expanded!=null&&(id.startsWith("HK")||ExpandedDailyStore.PILOT.contains(id)))return expandedDaily(id,start,end,requested,versionId,includeExt);
  Map<String,Object> v;
  if(versionId==null||versionId.isBlank())v=head(id);else {if(!versionId.matches("[a-fA-F0-9-]{36}"))throw InstrumentQueryService.invalid();v=repository.jdbc().queryForList("SELECT v.*,h.last_error_code FROM market_data_version v LEFT JOIN instrument_data_head h ON h.version_id=v.version_id WHERE v.version_id=? AND v.instrument_id=? AND v.price_basis='RAW'",versionId,id).stream().findFirst().orElseThrow(()->new BusinessException("RESOURCE_NOT_FOUND","版本不存在",HttpStatus.NOT_FOUND));}
  if(v!=null&&!tushareAccess.test(id)&&"tushare".equals(v.get("provider")))throw new BusinessException("RESOURCE_NOT_FOUND","版本不存在",HttpStatus.NOT_FOUND);
  if(v==null)return new DailyResponse(id,"NO_DATA",null,null,"RAW",null,null,null,requested,null,"NO_DATA","UNKNOWN",null,"tech-v1",List.of(),"尚无已发布行情",List.of(),includeExt?ExtendedIndicators.FORMULA_VERSION:null);
  if(!"AVAILABLE".equals(v.get("status")))throw new BusinessException("MARKET_VERSION_UNAVAILABLE","该行情版本不可用",HttpStatus.UNPROCESSABLE_ENTITY);
  String version=(String)v.get("version_id");com.aistock.market.marketlifecycle.MarketEvidenceGate.raw(version);var bars=repository.bars(version);var points=indicators.calculate(bars);var ext=includeExt?extendedIndicators.calculate(bars):null;var visible=new ArrayList<MarketResponseMapper.DailyPoint>();for(int i=0;i<bars.size();i++){var b=bars.get(i);if(!b.date().isBefore(start)&&!b.date().isAfter(end))visible.add(ext==null?MarketResponseMapper.point(b,points.get(i)):MarketResponseMapper.point(b,points.get(i),ext.get(i)));}
  var fresh=freshness(bars,repository.calendar(version));String last=bars.isEmpty()?null:bars.get(bars.size()-1).date().toString();var actual=visible.isEmpty()?null:new Range(visible.get(0).date(),visible.get(visible.size()-1).date());return new DailyResponse(id,visible.isEmpty()?"EMPTY":"AVAILABLE",version,(String)v.get("provider"),"RAW",last,((java.time.LocalDateTime)v.get("fetched_at")).toInstant(ZoneOffset.UTC).toString(),fresh.expected()==null?null:fresh.expected().toString(),requested,actual,(String)v.get("quality"),fresh.state(),(String)v.get("last_error_code"),"tech-v1",fresh.missing(),fresh.state().equals("UNKNOWN")?"交易日历未覆盖当前检查范围，无法确认新鲜度":"按交易日历及每日更新时点核验",List.copyOf(visible),includeExt?ExtendedIndicators.FORMULA_VERSION:null);
 });}
 private DailyResponse expandedDaily(String id,LocalDate start,LocalDate end,Range requested,String versionId,boolean includeExt){
  if(versionId!=null&&versionId.isBlank())versionId=null;
  if(versionId!=null&&!versionId.matches("[a-fA-F0-9-]{36}"))throw InstrumentQueryService.invalid();
  var snapshot=expanded.snapshot(id,versionId);
  if(snapshot==null){
   if(versionId!=null)throw new BusinessException("RESOURCE_NOT_FOUND","版本不存在",HttpStatus.NOT_FOUND);
   var head=expanded.head(id);
   return new DailyResponse(id,"NO_DATA",null,null,"RAW",null,null,null,requested,null,"NO_DATA","UNKNOWN",
           head==null?null:head.error(),"tech-v1",List.of(),"尚无已发布日线",List.of(),includeExt?ExtendedIndicators.FORMULA_VERSION:null);
  }
  com.aistock.market.marketlifecycle.MarketEvidenceGate.raw(snapshot.version());
  var fresh=recent(id,snapshot);
  var values=indicators.calculate(snapshot.bars());
  var ext=includeExt?extendedIndicators.calculate(snapshot.bars()):null;
  var visible=new ArrayList<MarketResponseMapper.DailyPoint>();
  for(int index=0;index<snapshot.bars().size();index++){
   var bar=snapshot.bars().get(index);
   if(!bar.date().isBefore(start)&&!bar.date().isAfter(end))visible.add(ext==null?MarketResponseMapper.point(bar,values.get(index)):MarketResponseMapper.point(bar,values.get(index),ext.get(index)));
  }
  var actual=visible.isEmpty()?null:new Range(visible.get(0).date(),visible.get(visible.size()-1).date());
  return new DailyResponse(id,visible.isEmpty()?"EMPTY":"AVAILABLE",snapshot.version(),snapshot.provider(),"RAW",
          snapshot.last().toString(),snapshot.fetchedAt().toString(),fresh.expected()==null?null:fresh.expected().toString(),requested,actual,"OHLC_VALIDATED",fresh.state(),
          snapshot.error(),"tech-v1",fresh.missing(),"UNKNOWN".equals(fresh.state())?"未复权日线，近期交易日覆盖尚待核验":(id.startsWith("HK")?"按香港证券市场日历":"按沪深交易日历")+"核对更新截止日及此前29个自然日的未复权日线",List.copyOf(visible),includeExt?ExtendedIndicators.FORMULA_VERSION:null);
 }
 private LocalDate parse(String value,LocalDate fallback){try{return value==null?fallback:LocalDate.parse(value);}catch(java.time.format.DateTimeParseException e){throw InstrumentQueryService.invalid();}}
 static Freshness checkRecent(Set<LocalDate> dates,List<TradingDay> calendar,LocalDate end){
  var unknown=new Freshness("UNKNOWN",null,List.of());
  if(dates.isEmpty()||calendar.size()!=30)return unknown;
  var missing=new ArrayList<String>();
  LocalDate expected=null;
  for(int i=0;i<30;i++){
   var day=calendar.get(i);
   if(!day.date().equals(end.minusDays(29-i)))return unknown;
   if(day.open()){
    expected=day.date();
    if(!dates.contains(expected))missing.add(expected.toString());
   }
  }
  return expected==null?unknown:new Freshness(missing.isEmpty()?"FRESH":"STALE",expected,List.copyOf(missing));
 }
 private Freshness recent(String id,ExpandedDailyStore.Snapshot snapshot){
  if(snapshot==null)return new Freshness("UNKNOWN",null,List.of());
  var now=ZonedDateTime.now(clock.withZone(ZoneId.of("Asia/Shanghai")));
  var end=id.startsWith("HK")?FutuDaily.cutoff(clock):now.toLocalDate().minusDays(now.getHour()<updateHour?1:0);
  var dates=new HashSet<LocalDate>();
  for(var bar:snapshot.bars())dates.add(bar.date());
  if(id.startsWith("HK"))FutuDaily.excludePreListing(dates,end,expanded.hkListed(id));
  return checkRecent(dates,id.startsWith("HK")?HongKongSessions.through(end):expanded.mainlandCalendar(end),end);
 }
 record Freshness(String state,LocalDate expected,List<String> missing){}

 static List<TradingDay> extendCalendar(List<TradingDay> raw,List<TradingDay> reference,LocalDate cutoff){
  if(raw.isEmpty())return raw;
  var result=new ArrayList<>(raw);
  var original=new HashMap<LocalDate,Boolean>();
  for(var d:raw)original.put(d.date(),d.open());
  var last=raw.get(raw.size()-1).date();
  var next=last.plusDays(1);
  for(var d:reference){
   if(!d.date().isAfter(last)){
    if(original.containsKey(d.date()) && original.get(d.date())!=d.open())return raw;
    continue;
   }
   if(!next.equals(d.date())||next.isAfter(cutoff))return raw;
   result.add(d);
   next=next.plusDays(1);
  }
  return next.equals(cutoff.plusDays(1))?result:raw;
 }
 private Freshness freshness(List<RawBar> bars,List<TradingDay> calendar){var now=ZonedDateTime.now(clock.withZone(ZoneId.of("Asia/Shanghai")));var cutoff=now.getHour()<updateHour?now.toLocalDate().minusDays(1):now.toLocalDate();if(calendar.isEmpty()||bars.isEmpty())return new Freshness("UNKNOWN",null,List.of());
  if(expanded!=null && calendar.get(calendar.size()-1).date().isBefore(cutoff)){
   try{
    calendar=extendCalendar(calendar,expanded.mainlandCalendar(cutoff),cutoff);
   }catch(org.springframework.dao.DataAccessException unavailable){
    return new Freshness("UNKNOWN",null,List.of());
   }
  }
  var first=calendar.get(0).date();if(first.isAfter(bars.get(0).date())||calendar.get(calendar.size()-1).date().isBefore(cutoff))return new Freshness("UNKNOWN",null,List.of());var days=new HashMap<LocalDate,Boolean>();for(var d:calendar)days.put(d.date(),d.open());LocalDate expected=null;var known=new HashSet<LocalDate>();for(var b:bars)known.add(b.date());var missing=new ArrayList<String>();for(var date=first;!date.isAfter(cutoff);date=date.plusDays(1)){if(!days.containsKey(date))return new Freshness("UNKNOWN",null,List.of());if(days.get(date)){expected=date;if(!known.contains(date))missing.add(date.toString());}}
  if(expected==null)return new Freshness("UNKNOWN",null,List.of());return new Freshness(missing.isEmpty()?"FRESH":"STALE",expected,List.copyOf(missing));}
}
