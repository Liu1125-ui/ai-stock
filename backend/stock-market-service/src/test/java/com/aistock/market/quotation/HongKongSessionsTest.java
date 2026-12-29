package com.aistock.market.quotation;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
class HongKongSessionsTest {
 @Test void holidaysHalfDaysAndBounds(){
  var days=HongKongSessions.through(LocalDate.parse("2027-01-01"));
  assertEquals(30,days.size());
  assertFalse(days.get(29).open());
  assertTrue(days.get(28).open());
  assertFalse(days.get(22).open());
  assertTrue(days.get(21).open());
  assertFalse(days.get(17).open());
  assertTrue(HongKongSessions.through(LocalDate.parse("2026-10-02")).get(29).open());
  assertTrue(HongKongSessions.through(LocalDate.parse("2028-01-01")).isEmpty());
 }
}