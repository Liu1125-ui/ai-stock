package com.aistock.notification.alert;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
class TechnicalSignalsTest {
 private static final ObjectMapper JSON=new ObjectMapper();
 private static ArrayNode base(){
  var list=JSON.createArrayNode();
  for(int i=0;i<21;i++){
   var bar=list.addObject();
   bar.put("date",LocalDate.of(2026,11,1).plusDays(i).toString());
   bar.put("tradeStatus",1);bar.put("open","10.00");bar.put("high","10.50");bar.put("low","9.50");bar.put("close","10.00");
   bar.put("volumeShares","100");bar.put("ma5","10.00");bar.put("ma20","10.00");
  }
  return list;
 }
 private static ObjectNode bar(ArrayNode list,int index){return (ObjectNode)list.get(index);}
 private static void closes(ArrayNode list,int from,double... values){
  for(int i=0;i<values.length;i++)bar(list,from+i).put("close",String.format(java.util.Locale.ROOT,"%.2f",values[i]));
 }
 private static void lows(ArrayNode list,double value){
  for(int i=0;i<21;i++)bar(list,i).put("low",String.format(java.util.Locale.ROOT,"%.2f",value));
 }

 @Test void preservesLegacyCodesAndBoundaries(){
  assertEquals("NONE",TechnicalSignals.evaluate(base()));
  var up=base();bar(up,20).put("ma5","11.00");
  assertEquals("UP",TechnicalSignals.evaluate(up));
  var down=base();bar(down,20).put("ma5","9.00");
  assertEquals("DOWN",TechnicalSignals.evaluate(down));
  var volume=base();bar(volume,20).put("volumeShares","200");
  assertEquals("VOLUME",TechnicalSignals.evaluate(volume));
  var upVolume=base();bar(upVolume,20).put("ma5","11.00").put("volumeShares","200");
  assertEquals("UP_VOLUME",TechnicalSignals.evaluate(upVolume));
  bar(upVolume,20).put("volumeShares","199");
  assertEquals("UP",TechnicalSignals.evaluate(upVolume));
  var downVolume=base();bar(downVolume,20).put("ma5","9.00").put("volumeShares","200");
  assertEquals("DOWN_VOLUME",TechnicalSignals.evaluate(downVolume));
  // 均线在 20 日前已同向不构成穿越。
  var alreadyAbove=base();bar(alreadyAbove,19).put("ma5","11.00");bar(alreadyAbove,20).put("ma5","12.00");
  assertEquals("NONE",TechnicalSignals.evaluate(alreadyAbove));
 }

 @Test void volumeWindowExcludesTodayAndBarsBeforePreviousFive()throws Exception{
  var oldSpike=base();bar(oldSpike,14).put("volumeShares","99999");
  assertEquals("NONE",TechnicalSignals.evaluate(oldSpike));
  bar(oldSpike,20).put("volumeShares","200");
  assertEquals("VOLUME",TechnicalSignals.evaluate(oldSpike));
  // 当日成交量计入“当日”一侧，但不计入前五日均量；前五根中任何一根变化会影响阈值。
  var previous=base();bar(previous,15).put("volumeShares","300");bar(previous,20).put("volumeShares","200");
  assertEquals("NONE",TechnicalSignals.evaluate(previous));
  bar(previous,20).put("volumeShares","280");
  assertEquals("VOLUME",TechnicalSignals.evaluate(previous));
 }

 @Test void detectsConsecutiveRiseFallAndBreakouts(){
  var rising=base();closes(rising,16,9.00,9.20,9.40,9.60,9.80);
  assertEquals("RISE3",TechnicalSignals.evaluate(rising));
  var twoDays=base();closes(twoDays,16,10.00,10.20,10.40,10.40,10.40);
  assertEquals("NONE",TechnicalSignals.evaluate(twoDays));

  var falling=base();closes(falling,16,11.00,10.80,10.60,10.40,10.20);
  assertEquals("FALL3",TechnicalSignals.evaluate(falling));

  var breakoutUp=base();bar(breakoutUp,20).put("close","10.80").put("high","100.00").put("low","10.00");
  assertEquals("BRKUP",TechnicalSignals.evaluate(breakoutUp));
  // 当日最高价 100 不参与“前 20 日最高价”比较；前 20 日内某根最高价抬高则不再突破。
  bar(breakoutUp,19).put("high","11.00");
  assertEquals("NONE",TechnicalSignals.evaluate(breakoutUp));

  var breakoutDown=base();bar(breakoutDown,20).put("close","9.20").put("low","0.10").put("high","9.50");
  assertEquals("BRKDOWN",TechnicalSignals.evaluate(breakoutDown));
  // 相等不算突破。
  var equalHigh=base();bar(equalHigh,20).put("close","10.50").put("high","10.60");
  assertEquals("NONE",TechnicalSignals.evaluate(equalHigh));
 }

 @Test void combinesSignalsInFixedOrder(){
  var allUp=base();closes(allUp,16,8.00,9.00,10.00,11.00,12.00);
  bar(allUp,20).put("ma5","11.00").put("volumeShares","200").put("high","12.20");
  assertEquals("UP_VOLUME_RISE3_BRKUP",TechnicalSignals.evaluate(allUp));

  var allDown=base();lows(allDown,7.00);
  closes(allDown,16,12.00,11.00,10.00,9.00,6.50);
  bar(allDown,20).put("ma5","9.00").put("volumeShares","200").put("low","6.20");
  assertEquals("DOWN_VOLUME_FALL3_BRKDOWN",TechnicalSignals.evaluate(allDown));

  var upRise=base();closes(upRise,16,9.00,9.20,9.40,9.60,9.80);
  bar(upRise,20).put("ma5","11.00");
  assertEquals("UP_RISE3",TechnicalSignals.evaluate(upRise));
 }

 @Test void incompleteWhenWindowOrFieldsInvalid()throws Exception{
  assertEquals("INCOMPLETE",TechnicalSignals.evaluate(null));
  assertEquals("INCOMPLETE",TechnicalSignals.evaluate(base().remove(20)));
  assertEquals("INCOMPLETE",TechnicalSignals.evaluate(base().addObject().put("tradeStatus",1)));
  var suspended=base();bar(suspended,3).put("tradeStatus",0);
  assertEquals("INCOMPLETE",TechnicalSignals.evaluate(suspended));
  var lastSuspended=base();bar(lastSuspended,20).put("tradeStatus",0);
  assertEquals("INCOMPLETE",TechnicalSignals.evaluate(lastSuspended));
  var zeroVolume=base();bar(zeroVolume,5).put("volumeShares","0");
  assertEquals("INCOMPLETE",TechnicalSignals.evaluate(zeroVolume));
  var decimalVolume=base();bar(decimalVolume,20).put("volumeShares","1.5");
  assertEquals("INCOMPLETE",TechnicalSignals.evaluate(decimalVolume));
  var textVolume=base();bar(textVolume,20).put("volumeShares","abc");
  assertEquals("INCOMPLETE",TechnicalSignals.evaluate(textVolume));
  var missingMa=base();bar(missingMa,20).remove("ma5");
  assertEquals("INCOMPLETE",TechnicalSignals.evaluate(missingMa));
  var invalidMa=base();bar(invalidMa,19).put("ma20","x");
  assertEquals("INCOMPLETE",TechnicalSignals.evaluate(invalidMa));
  var negativeMa=base();bar(negativeMa,20).put("ma20","0");
  assertEquals("INCOMPLETE",TechnicalSignals.evaluate(negativeMa));
  var missingHigh=base();bar(missingHigh,2).remove("high");
  assertEquals("INCOMPLETE",TechnicalSignals.evaluate(missingHigh));
  var invalidClose=base();bar(invalidClose,16).put("close","NaN");
  assertEquals("INCOMPLETE",TechnicalSignals.evaluate(invalidClose));
  var missingLow=base();bar(missingLow,10).remove("low");
  assertEquals("INCOMPLETE",TechnicalSignals.evaluate(missingLow));
  var badNode=JSON.createArrayNode();for(int i=0;i<20;i++)badNode.addObject().put("tradeStatus",1);badNode.add("bad");
  assertEquals("INCOMPLETE",TechnicalSignals.evaluate(badNode));

  assertFalse(TechnicalSignals.signal("NONE"));
  assertFalse(TechnicalSignals.signal("INCOMPLETE"));
  assertFalse(TechnicalSignals.signal("WAITING"));
  assertFalse(TechnicalSignals.signal("FAILED"));
  assertFalse(TechnicalSignals.signal(null));
  assertTrue(TechnicalSignals.signal("UP"));
  assertTrue(TechnicalSignals.signal("UP_VOLUME_RISE3_BRKUP"));
  assertTrue(TechnicalSignals.signal("DOWN_VOLUME_FALL3_BRKDOWN"));
 }

 @Test void describesSignalTokensInChinese(){
  assertEquals("MA5 上穿 MA20、成交量达到前五日均量的两倍",
   TechnicalMail.describe("UP_VOLUME"));
  assertEquals("MA5 下穿 MA20、成交量达到前五日均量的两倍、连续 3 个交易日收盘下跌、收盘跌破前 20 日最低价",
   TechnicalMail.describe("DOWN_VOLUME_FALL3_BRKDOWN"));
  assertEquals("连续 3 个交易日收盘上涨、收盘突破前 20 日最高价",TechnicalMail.describe("RISE3_BRKUP"));
  assertEquals("未命中技术条件",TechnicalMail.describe("NONE"));
  assertTrue(TechnicalMail.describe("UP_UNKNOWN_TOKEN").contains("其他技术条件"));
 }
}
