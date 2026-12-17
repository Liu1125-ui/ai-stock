package com.aistock.user.watchlist;

import com.aistock.common.BusinessException;
import com.aistock.user.watchlist.PersonalStorage.Trade;
import feign.FeignException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

/** 模拟账本新增行的行情规则校验；只读调用行情服务 raw-daily，失败关闭。 */
@Component
public class SimulationMarketGate {
 private final RawDailyClient market;
 private final String token;
 public SimulationMarketGate(RawDailyClient market,@Value("${aistock.internal.token:}")String token){this.market=market;this.token=token;}
 public void validate(List<Trade> rows){
  if(rows==null||rows.isEmpty())return;
  if(token==null||token.isBlank())throw unavailable();
  var ranges=new LinkedHashMap<String,LocalDate[]>();
  for(Trade row:rows){
   var range=ranges.get(row.id());
   if(range==null)ranges.put(row.id(),new LocalDate[]{row.date(),row.date()});
   else{if(row.date().isBefore(range[0]))range[0]=row.date();if(row.date().isAfter(range[1]))range[1]=row.date();}
  }
  var cache=new HashMap<String,Map<LocalDate,RawDailyClient.Bar>>();
  for(Trade row:rows){
   var bars=cache.get(row.id());
   if(bars==null){bars=fetch(row.id(),ranges.get(row.id())[0],ranges.get(row.id())[1]);cache.put(row.id(),bars);}
   var bar=bars.get(row.date());
   if(bar==null)throw rule("缺少 "+row.id()+" 在 "+row.date()+" 的已发布 RAW 日线（可能为非交易日、停牌或行情尚未发布），未保存模拟流水");
   if(bar.tradeStatus()!=1)throw rule(row.id()+" 在 "+row.date()+" 停牌或无正常交易，不能登记模拟成交");
   BigDecimal price=BigDecimal.valueOf(row.price(),2);
   try{
    BigDecimal low=new BigDecimal(bar.low()),high=new BigDecimal(bar.high());
    if(price.compareTo(low)<0||price.compareTo(high)>0)
     throw rule(row.id()+" 在 "+row.date()+" 的成交价 "+price.toPlainString()+" 元不在当日价格区间 ["+bar.low()+", "+bar.high()+"] 内");
   }catch(BusinessException error){throw error;}
   catch(RuntimeException error){throw unavailable();}
  }
 }
 private Map<LocalDate,RawDailyClient.Bar> fetch(String instrumentId,LocalDate from,LocalDate to){
  try{
   var reply=market.rawDaily(instrumentId,from.toString(),to.toString(),token);
   if(reply==null||!"OK".equals(reply.code())||reply.data()==null||!instrumentId.equals(reply.data().instrumentId()))throw unavailable();
   var bars=new HashMap<LocalDate,RawDailyClient.Bar>();
   if(reply.data().bars()!=null)for(var bar:reply.data().bars()){
    try{bars.put(LocalDate.parse(bar.date()),bar);}catch(RuntimeException error){throw unavailable();}
   }
   return bars;
  }catch(BusinessException error){throw error;}
  catch(FeignException error){throw unavailable();}
  catch(RuntimeException error){throw unavailable();}
 }
 private static BusinessException rule(String message){return new BusinessException("SIMULATION_MARKET_RULE_VIOLATION",message,HttpStatus.UNPROCESSABLE_ENTITY);}
 private static BusinessException unavailable(){return new BusinessException("MARKET_SERVICE_UNAVAILABLE","行情校验暂不可用，模拟流水未保存，请稍后重试",HttpStatus.SERVICE_UNAVAILABLE);}
}
