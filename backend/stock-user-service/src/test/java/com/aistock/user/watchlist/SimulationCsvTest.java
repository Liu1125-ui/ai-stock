package com.aistock.user.watchlist;

import java.time.LocalDate;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class SimulationCsvTest {
 @Test void parsesBomSixColumnQuotedNotesAndOldFiveColumnHeader(){
  String six="\uFEFF日期,股票,股数(负数为卖出),成交价(元),费用(元),备注\r\n"
   +"2025-05-07,SH600030,100,10.00,5.00,\"突破,买入 \"\"A\"\"\"\r\n"
   +"2025-05-08,SH600004,-100,11.50,0,回调";
  var parsed=SimulationCsv.parse(six);
  assertTrue(parsed.errors().isEmpty(),()->parsed.errors().toString());
  assertEquals(2,parsed.rows().size());
  assertEquals("突破,买入 \"A\"",parsed.rows().get(0).note());
  assertEquals(-100,parsed.rows().get(1).qty());
  String five="日期,股票,股数(负数为卖出),成交价(元),费用(元)\n2025-05-09,SH600030,100,10.00,5.00";
  var old=SimulationCsv.parse(five);
  assertTrue(old.errors().isEmpty()); assertEquals("",old.rows().get(0).note());
 }
 @Test void reportsRowAndGlobalErrorsWithoutAcceptingBadRows(){
  String bad="日期,股票,股数(负数为卖出),成交价(元),费用(元),备注\n"
   +"2025-13-40,SZ000001,0,-1.234,0,\"未闭合\n"
   +"2025-05-07,SH600030,100,10.00,5.00,正常";
  var parsed=SimulationCsv.parse(bad);
  assertFalse(parsed.errors().isEmpty()); assertEquals(1,parsed.rows().size());
  assertEquals("正常",parsed.rows().get(0).note());
  var wrongHeader=SimulationCsv.parse("date,stock,qty,price,fee\n2025-05-07,SH600030,100,10.00,5.00");
  assertFalse(wrongHeader.errors().isEmpty()); assertTrue(wrongHeader.rows().isEmpty());
  var noData=SimulationCsv.parse("日期,股票,股数(负数为卖出),成交价(元),费用(元)\n");
  assertFalse(noData.errors().isEmpty());
 }
 @Test void rejectsOver300RowsAndControlCharactersInNotes(){
  var lines=new StringBuilder("日期,股票,股数(负数为卖出),成交价(元),费用(元),备注\n");
  for(int i=0;i<301;i++)lines.append("2025-05-07,SH600030,100,10.00,5.00,行").append(i).append('\n');
  var parsed=SimulationCsv.parse(lines.toString());
  assertTrue(parsed.errors().stream().anyMatch(e->e.message().contains("300")));
  assertEquals(300,parsed.rows().size());
  assertThrows(com.aistock.common.BusinessException.class,()->PersonalStorage.cleanNote("a\nb"));
  assertThrows(com.aistock.common.BusinessException.class,()->PersonalStorage.cleanNote("x".repeat(201)));
  assertEquals("",PersonalStorage.cleanNote("   "));
  assertEquals("中文😀",PersonalStorage.cleanNote(" 中文😀 "));
 }
}
