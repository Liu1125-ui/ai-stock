package com.aistock.market.quotation;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import org.junit.jupiter.api.Test;
class IndustryReviewTest {
 static MarketResponseMapper.DailyPoint point(String d,String price){
  return new MarketResponseMapper.DailyPoint(d,null,null,null,price,null,null,1,null,null,null,null,null,null,null);
 }
 @Test void alignsDatesAndAvoidsFutureMembership(){
  var review=new IndustryReview(List.of(new IndustryReview.Member("SH600000","2026-12-14","bank","A"),
    new IndustryReview.Member("SH600004","2026-12-15","air","A")));
  var bars=List.of(point("2026-12-11","10"),point("2026-12-14","9"),point("2026-12-15","11"));
  review.accept("SH600000",bars);
  review.accept("SH600004",bars);
  review.accept("SZ000001",bars);
  var result=review.finish();
  assertEquals(1,result.groups().size());
  assertEquals(1,result.groups().get(0).up());
  assertEquals(0,result.groups().get(0).previousUp());
  assertEquals(2,result.excluded());
 }
}
