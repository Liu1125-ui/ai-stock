package com.aistock.prediction.forecast;
import static org.junit.jupiter.api.Assertions.*;
import org.junit.jupiter.api.Test;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.LocalDate;

class ScorecardTest {
 @Test void groupsCurrentPointsWithoutCountingFutureOrInvalidRows() {
  var mapper=new ObjectMapper();
  var card=new Scorecard(mapper,LocalDate.parse("2026-12-03"));
  var snapshot=mapper.createObjectNode();
  snapshot.putObject("input").put("originRawClose","100");
  var targets=snapshot.putObject("prediction").putArray("points");
  for(int i=1;i<=5;i++)targets.addObject().put("step",i).put("targetDate","2026-12-0"+i);
  var model="{\"artifactId\":\"test\",\"revision\":1}";
  var point=mapper.createObjectNode().put("step",1).put("targetDate","2026-12-01")
    .put("state","VERIFIED").put("referencePrice","109").put("actualPrice","110").put("directionHit",true);
  var result=mapper.createObjectNode();
  result.putArray("points").add(point).add(point);
  for(int i=0;i<60;i++)card.add("SH600030","m",model,snapshot.toString(),result.toString());
  card.add("SH600030","m",model,snapshot.toString(),"bad");
  var view=card.view();
  assertEquals(61,view.scanned());assertEquals(1,view.failed());
  assertEquals(3,view.groups().size());
  var first=view.groups().get(0).totals();
  assertEquals(60,first.count);assertEquals(60,first.hits);assertEquals(60,first.wins);
  assertEquals(.6,first.modelSum,1e-8);assertEquals(6,first.baseSum,1e-8);
  assertEquals(60,view.groups().get(1).totals().pending);
 }
}
