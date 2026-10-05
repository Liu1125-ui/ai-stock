package com.aistock.prediction.verification;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
public final class VerificationRecords {
 private VerificationRecords(){}
 public static final String RULE="origin-share-close-v1";
 public enum PointState {WAITING,VERIFIED,MISSING,SUSPENDED,CALENDAR_CHANGED}
 public record ObservedDay(LocalDate date,PointState state,BigDecimal rawClose,BigDecimal backwardClose){}
 public record Evidence(String versionId,String instrumentId,String provider,String definition,LocalDate originDate,List<LocalDate> targetDates,LocalDate dueThrough,BigDecimal originRawClose,BigDecimal originBackwardClose,List<ObservedDay> observations){
  public Evidence {if(targetDates!=null)targetDates=List.copyOf(targetDates);if(observations!=null)observations=List.copyOf(observations);}
 }
 public record Point(int step,LocalDate targetDate,PointState state,BigDecimal referencePrice,BigDecimal actualPrice,BigDecimal absoluteError,BigDecimal normalizedAbsoluteError,Integer predictedDirection,Integer actualDirection,Boolean directionHit,BigDecimal baselineNormalizedAbsoluteError){}
 public record Metrics(BigDecimal priceMae,BigDecimal priceRmse,BigDecimal ratioMae,BigDecimal ratioRmse,BigDecimal directionAccuracy,BigDecimal baselineRatioMae,BigDecimal baselineRatioRmse,BigDecimal relativeMaeImprovement){}
 public record Result(String ruleVersion,String evidenceVersionId,String state,int dueCount,int verifiedCount,int missingCount,boolean originRawRevised,List<Point> points,Metrics metrics){public Result {points=List.copyOf(points);}}
}
