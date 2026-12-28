package com.aistock.notification.alert;
import java.time.*;import java.util.*;
public final class AlertRecords {
 private AlertRecords(){}
 public record Create(UUID requestId,String instrumentId,String condition,String threshold,String referencePrice){
  public Create(UUID requestId,String instrumentId,String condition,String threshold){this(requestId,instrumentId,condition,threshold,null);}
 }
 public record Patch(Long revision,String condition,String threshold,Boolean enabled,String referencePrice){
  public Patch(Long revision,String condition,String threshold,Boolean enabled){this(revision,condition,threshold,enabled,null);}
 }
 public record Boundary(String instrumentId,String provider,UUID rawVersionId,LocalDate latestPublishedTradeDate,LocalDate expectedCompletedTradeDate,LocalDate effectiveAfterTradeDate,String calendarHash,Instant asOf,String definition){}
 public record Rule(UUID id,String instrumentId,String condition,String threshold,boolean enabled,long revision,LocalDate effectiveAfterTradeDate,UUID boundaryRawVersionId,Instant createdAt,Instant updatedAt,String evaluationAvailability,String referencePrice){
  public Rule(UUID id,String instrumentId,String condition,String threshold,boolean enabled,long revision,LocalDate effectiveAfterTradeDate,UUID boundaryRawVersionId,Instant createdAt,Instant updatedAt,String evaluationAvailability){
   this(id,instrumentId,condition,threshold,enabled,revision,effectiveAfterTradeDate,boundaryRawVersionId,createdAt,updatedAt,evaluationAvailability,null);
  }
 }
 public record Check(String state,Instant checkedAt,LocalDate tradeDate){}
 public record Page(List<Rule> items,int page,int size,long total,Map<UUID,Check> recentChecks){
  public Page(List<Rule> items,int page,int size,long total){this(items,page,size,total,Map.of());}
 }
 public record Preference(boolean emailEnabled,long revision,String deliveryAvailability){}
}
