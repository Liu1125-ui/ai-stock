package com.aistock.user.watchlist;

import feign.FeignException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** 结算时读取目标交易日 RAW 开盘价；缺失、停牌、未发布与价格异常分别返回，不使用旧价格。 */
@Component
public class SimulationOrderMarket {
 public enum Kind{READY,SUSPENDED,NOT_PUBLISHED,DATA_MISSING,PRICE_INVALID,UNAVAILABLE}
 public record Check(Kind kind,Integer openFen,String detail,String versionId){
  public Check(Kind kind,Integer openFen,String detail){this(kind,openFen,detail,null);}
 }
 private final RawDailyClient raw;
 private final String token;
 public SimulationOrderMarket(RawDailyClient raw,@Value("${aistock.internal.token:}")String token){this.raw=raw;this.token=token;}

 public Check check(String instrumentId,LocalDate targetDate,LocalDate today){
  if(token==null||token.isBlank())return new Check(Kind.UNAVAILABLE,null,"行情服务令牌未配置");
  RawDailyClient.RawDaily data;
  try{
   var reply=raw.rawDaily(instrumentId,targetDate.toString(),targetDate.toString(),token);
   if(reply==null||!"OK".equals(reply.code())||reply.data()==null||!instrumentId.equals(reply.data().instrumentId()))
    return new Check(Kind.UNAVAILABLE,null,"行情服务返回异常");
   data=reply.data();
  }catch(FeignException error){return new Check(Kind.UNAVAILABLE,null,"行情服务不可用");}
  catch(RuntimeException error){return new Check(Kind.UNAVAILABLE,null,"行情服务不可用");}
  RawDailyClient.Bar bar=null;
  if(data.bars()!=null)for(var candidate:data.bars()){
   if(candidate!=null&&targetDate.toString().equals(candidate.date())){bar=candidate;break;}
  }
  String version=data.versionId();
  if(bar==null){
   if(today.equals(targetDate))return new Check(Kind.NOT_PUBLISHED,null,"目标日行情尚未发布",version);
   return new Check(Kind.DATA_MISSING,null,"目标日缺少已发布 RAW 行情",version);
  }
  if(bar.tradeStatus()!=1)return new Check(Kind.SUSPENDED,null,"目标日停牌或无正常交易",version);
  try{
   BigDecimal open=price(bar.open()),high=price(bar.high()),low=price(bar.low());
   if(open==null||high==null||low==null||open.signum()<=0||high.compareTo(low)<=0||open.compareTo(low)<0||open.compareTo(high)>0)
    return new Check(Kind.PRICE_INVALID,null,"目标日开盘价缺失或不在当日价格区间",version);
   BigDecimal fen=open.movePointRight(2).setScale(0,RoundingMode.HALF_UP);
   if(fen.signum()<=0||fen.compareTo(BigDecimal.valueOf(Integer.MAX_VALUE))>0)
    return new Check(Kind.PRICE_INVALID,null,"目标日开盘价超出支持范围",version);
   return new Check(Kind.READY,fen.intValueExact(),null,version);
  }catch(RuntimeException error){return new Check(Kind.PRICE_INVALID,null,"目标日开盘价缺失或异常",version);}
 }

 private static BigDecimal price(String value){
  if(value==null||value.isBlank())return null;
  try{return new BigDecimal(value.trim());}catch(NumberFormatException error){throw error;}
 }
}
