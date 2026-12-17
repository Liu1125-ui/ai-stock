package com.aistock.market.quotation;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
class PublicContextTest {
 private final ObjectMapper json=new ObjectMapper();
 @org.junit.jupiter.api.condition.EnabledIfSystemProperty(named="live.market.context",matches="true")
 @org.junit.jupiter.params.ParameterizedTest
 @org.junit.jupiter.params.provider.ValueSource(booleans={true,false})
 void live(boolean news)throws Exception{
  var value=new PublicContext(null,json).fetch("SH600519",news);
  System.out.println("live "+(news?"notices":"flow")+" rows="+value.items().size());
  assertFalse(value.items().isEmpty());
 }
 @Test void matchesMarketAndCode() throws Exception {
  var data=json.readTree("""
    {"list":[{"codes":[{"stock_code":"000001","market_code":"0"}],"art_code":"AN123456789012345678","notice_date":"2026-12-14 00:00:00","title":"A"}]}
    """);
  assertEquals(1,PublicContext.notices(data,"SZ000001").size());
  assertThrows(IllegalArgumentException.class,()->PublicContext.notices(data,"SH000001"));
 }
 @Test void ignoresMissingAndChecksMainSum() throws Exception {
  var data=json.readTree("""
    {"market":1,"code":"600519","klines":["2026-12-11,-20000,0,20000,-30000,10000","2026-12-10,-,0,0,0,0","2026-12-09,5,0,0,1,2"]}
    """);
  var rows=PublicContext.flows(data,"SH600519");
  assertEquals(1,rows.size());
  assertEquals("-2.0000",rows.get(0).amount());
  assertThrows(IllegalArgumentException.class,()->PublicContext.flows(data,"SZ600519"));
 }
}
