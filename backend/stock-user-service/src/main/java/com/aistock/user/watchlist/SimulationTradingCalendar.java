package com.aistock.user.watchlist;

import feign.FeignException;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** 解析“提交日之后的第一个交易日”。日历覆盖不足、不连续、不可用时一律返回空，不按工作日猜测。 */
@Component
public class SimulationTradingCalendar {
 private final MarketCalendarClient client;
 private final String token;
 public SimulationTradingCalendar(MarketCalendarClient client,@Value("${aistock.internal.token:}")String token){this.client=client;this.token=token;}

 public Optional<LocalDate> resolveNextTradingDay(LocalDate submittedDate,LocalDate today){
  if(submittedDate==null||today==null||!today.isAfter(submittedDate))return Optional.empty();
  LocalDate start=submittedDate.plusDays(1);
  if(ChronoUnit.DAYS.between(start,today)>399)return Optional.empty();
  if(token==null||token.isBlank())return Optional.empty();
  try{
   var reply=client.calendar(start.toString(),today.toString(),token);
   if(reply==null||!"OK".equals(reply.code())||reply.data()==null)return Optional.empty();
   var candidate=reply.data().candidate();
   if(candidate==null||candidate.days()==null||candidate.days().isEmpty())return Optional.empty();
   long expectedCount=ChronoUnit.DAYS.between(start,today)+1;
   if(candidate.days().size()!=expectedCount)return Optional.empty();
   var expected=start;
   for(var day:candidate.days()){
    if(day==null||day.date()==null||day.open()==null)return Optional.empty();
    if(!expected.equals(LocalDate.parse(day.date())))return Optional.empty();
    if(Boolean.TRUE.equals(day.open()))return Optional.of(expected);
    expected=expected.plusDays(1);
   }
   return Optional.empty();
  }catch(FeignException error){return Optional.empty();}
  catch(RuntimeException error){return Optional.empty();}
 }
}
