package com.aistock.notification.alert;
import org.junit.jupiter.api.Test;
import com.fasterxml.jackson.databind.ObjectMapper;
import static org.junit.jupiter.api.Assertions.*;
class TechnicalSignalsTest {
 @Test void bothAndMissing()throws Exception{
  var list=new ObjectMapper().createArrayNode();
  for(int i=0;i<6;i++)list.addObject().put("tradeStatus",1).put("ma5",i==5?"11":"10").put("ma20","10").put("volumeShares",i==5?"200":"100");
  assertEquals("UP_VOLUME",TechnicalSignals.evaluate(list));
  ((com.fasterxml.jackson.databind.node.ObjectNode)list.get(5)).put("tradeStatus",0);
  assertEquals("INCOMPLETE",TechnicalSignals.evaluate(list));
  assertEquals("INCOMPLETE",TechnicalSignals.evaluate(list.removeAll()));
 }
}
