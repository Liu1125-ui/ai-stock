package com.aistock.notification.alert;
import java.math.BigDecimal;
/** Strict comparisons on exact prices; never round displayed percentages before comparison. */
public final class AlertComparator {
 private static final BigDecimal HUNDRED = new BigDecimal("100");
 private AlertComparator(){}
 public static boolean matches(String condition,BigDecimal threshold,BigDecimal raw,BigDecimal previous,BigDecimal current){
  if(condition==null||threshold==null||threshold.signum()<=0)throw AlertRemoteHttp.invalid();
  return switch(condition){
   case "PRICE_ABOVE" -> positive(raw).compareTo(threshold)>0;
   case "PRICE_BELOW" -> positive(raw).compareTo(threshold)<0;
   case "DAILY_RISE" -> positive(current).subtract(positive(previous)).multiply(HUNDRED).compareTo(threshold.multiply(previous))>0;
   case "DAILY_FALL" -> positive(current).subtract(positive(previous)).multiply(HUNDRED).compareTo(threshold.multiply(previous).negate())<0;
   default -> throw AlertRemoteHttp.invalid();
  };
 }
 /** Extended P2-4 comparisons for MA cross/buffer, amount surge, and cost-basis gain/loss %. */
 public static boolean matchesExtended(String condition,BigDecimal threshold,BigDecimal rawClose,BigDecimal ma20,BigDecimal ma60,
   BigDecimal amountYuan,BigDecimal avgAmount5Yuan,BigDecimal referencePrice){
  if(condition==null||threshold==null||threshold.signum()<=0)throw AlertRemoteHttp.invalid();
  return switch(condition){
   case "ABOVE_MA20" -> positive(rawClose).compareTo(positive(ma20).multiply(threshold))>0;
   case "BELOW_MA20" -> positive(rawClose).compareTo(positive(ma20).multiply(threshold))<0;
   case "ABOVE_MA60" -> positive(rawClose).compareTo(positive(ma60).multiply(threshold))>0;
   case "BELOW_MA60" -> positive(rawClose).compareTo(positive(ma60).multiply(threshold))<0;
   case "AMOUNT_SURGE" -> positive(amountYuan).compareTo(positive(avgAmount5Yuan).multiply(threshold))>=0;
   case "COST_GAIN_PCT" -> positive(rawClose).subtract(positive(referencePrice)).multiply(HUNDRED).compareTo(threshold.multiply(referencePrice))>=0;
   case "COST_LOSS_PCT" -> positive(rawClose).subtract(positive(referencePrice)).multiply(HUNDRED).compareTo(threshold.multiply(referencePrice).negate())<=0;
   default -> throw AlertRemoteHttp.invalid();
  };
 }
 private static BigDecimal positive(BigDecimal value){if(value==null||value.signum()<=0)throw AlertRemoteHttp.invalid();return value;}
}
