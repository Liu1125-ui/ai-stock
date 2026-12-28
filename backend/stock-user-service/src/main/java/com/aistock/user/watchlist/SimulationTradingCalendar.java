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
   LocalDate previous=null;
   LocalDate firstMatch=null;
   boolean coveredStart=false;
   boolean coveredEnd=false;
   for(var day:candidate.days()){
    if(day==null||day.date()==null||day.open()==null)return Optional.empty();
    LocalDate date=LocalDate.parse(day.date());
    if(previous!=null&&!previous.plusDays(1).equals(date))return Optional.empty();
    previous=date;
    if(date.equals(start))coveredStart=true;
    if(date.equals(today))coveredEnd=true;
    if(!date.isBefore(start)&&!date.isAfter(today)&&firstMatch==null&&Boolean.TRUE.equals(day.open())){
     firstMatch=date;
    }
   }
   if(!coveredStart||!coveredEnd)return Optional.empty();
   return Optional.ofNullable(firstMatch);
  }catch(FeignException error){return Optional.empty();}
  catch(RuntimeException error){return Optional.empty();}
 }

 /** 读取 [start, end] 范围内连续已确认的开市交易日列表；日历覆盖不足或不可用时返回空，不按工作日猜测。 */
 public Optional<List<LocalDate>> fetchConfirmedOpenDates(LocalDate start,LocalDate end){
  if(start==null||end==null||end.isBefore(start))return Optional.empty();
  if(ChronoUnit.DAYS.between(start,end)>399)return Optional.empty();
  if(token==null||token.isBlank())return Optional.empty();
  try{
   var reply=client.calendar(start.toString(),end.toString(),token);
   if(reply==null||!"OK".equals(reply.code())||reply.data()==null)return Optional.empty();
   var candidate=reply.data().candidate();
   if(candidate==null||candidate.days()==null||candidate.days().isEmpty())return Optional.empty();
   LocalDate previous=null;
   boolean coveredStart=false;
   boolean coveredEnd=false;
   var openDates=new java.util.ArrayList<LocalDate>();
   for(var day:candidate.days()){
    if(day==null||day.date()==null||day.open()==null)return Optional.empty();
    LocalDate date=LocalDate.parse(day.date());
    if(previous!=null&&!previous.plusDays(1).equals(date))return Optional.empty();
    previous=date;
    if(date.equals(start))coveredStart=true;
    if(date.equals(end))coveredEnd=true;
    if(!date.isBefore(start)&&!date.isAfter(end)&&Boolean.TRUE.equals(day.open()))openDates.add(date);
   }
   if(!coveredStart||!coveredEnd)return Optional.empty();
   return Optional.of(List.copyOf(openDates));
  }catch(FeignException error){return Optional.empty();}
  catch(RuntimeException error){return Optional.empty();}
 }
}
