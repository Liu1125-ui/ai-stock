package com.aistock.market.quotation;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
class HkWindowTest {
 @Test void holiday(){
  assertEquals("[2026-12-21, 2026-12-22, 2026-12-23, 2026-12-24, 2026-12-28]",HkWindow.targets(java.time.LocalDate.parse("2026-12-18")).toString());
  assertFalse(HkWindow.ready(null,null));
 }
}