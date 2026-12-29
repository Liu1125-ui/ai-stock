package com.aistock.prediction.comparisonai;
import com.aistock.prediction.modelcatalog.*;
import com.aistock.prediction.explanation.MaasClient;
import com.fasterxml.jackson.databind.*;
import java.time.LocalDate;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import static org.mockito.Mockito.*;
import static org.junit.jupiter.api.Assertions.*;
import static com.aistock.prediction.comparisonai.QuickComparisonController.*;

@Tag("mysql") class QuickComparisonMysqlTest {
 @Test void savesAndReplaysWithoutCallingTwice(){
  var db=StatisticsPredictionFixture.fresh();
  var json=new ObjectMapper().findAndRegisterModules().disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
  var ai=mock(MaasClient.class);
  when(ai.enabled()).thenReturn(true);
  when(ai.model()).thenReturn("mock");
  var api=new QuickComparisonController(db,json,ai,true);
  var user=new UsernamePasswordAuthenticationToken(new ModelRecords.Actor(UUID.randomUUID(),"USER"),null,List.of());
  var other=new UsernamePasswordAuthenticationToken(new ModelRecords.Actor(UUID.randomUUID(),"USER"),null,List.of());
  var s=new Snapshot(UUID.randomUUID(),"3M",List.of(LocalDate.parse("2025-12-01"),LocalDate.parse("2025-12-02")),
    List.of(new Series("HK00700","futu-opend","v1",List.of(10.,11.)),new Series("SH600030","baostock","v2",List.of(20.,18.))));
  var raw=json.createObjectNode();var parts=raw.putArray("paragraphs");
  for(var k:List.of("overview","readout","risk")){
   var keys=ComparisonAiTemplate.required(k,facts(s));
   parts.addObject().put("kind",k).put("template",String.join("。",keys.stream().map(x->"{{"+x+"}}").toList())).set("refs",json.valueToTree(keys));
  }
  when(ai.generateComparison(anyMap())).thenReturn(raw);
  api.save(user,s);api.save(user,s);
  var input=new Explain(s.ticket());
  assertThrows(com.aistock.common.BusinessException.class,()->api.explain(other,input));
  api.explain(user,input);api.explain(user,input);
  verify(ai,times(1)).generateComparison(anyMap());
  var history=json.valueToTree(api.history(user)).path("data").path("items");
  assertEquals(1,history.size());
  assertTrue(history.get(0).path("answer").toString().contains("-10.00%"));
  assertFalse(json.valueToTree(api.history(other)).toString().contains(s.ticket().toString()));
 }
}
