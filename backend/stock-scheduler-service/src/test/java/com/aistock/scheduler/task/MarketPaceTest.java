package com.aistock.scheduler.task;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
class MarketPaceTest {
 @Test void backsOffAndRecovers(){
  var p=new MarketPace();
  assertEquals(200,p.delay());
  for(int i=0;i<40;i++)p.record(true,null);
  assertEquals(10,p.delay());
  p.record(false,"SOURCE_TIMEOUT");
  assertEquals(1000,p.delay());
  p.record(false,"SOURCE_BUSY");
  assertEquals(5000,p.delay());
  for(int i=0;i<10;i++)p.record(false,"SOURCE_UNAVAILABLE");
  assertEquals(60000,p.delay());
  for(int i=0;i<104;i++)p.record(true,null);
  assertEquals(10,p.delay());
 }
 @Test void invalidDataBreaksSuccessStreak(){
  var p=new MarketPace();
  for(int i=0;i<7;i++)p.record(true,null);
  p.record(false,"SOURCE_INVALID");
  p.record(true,null);
  assertEquals(200,p.delay());
 }
}