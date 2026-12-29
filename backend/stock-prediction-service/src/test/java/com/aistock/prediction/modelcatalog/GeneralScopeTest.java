package com.aistock.prediction.modelcatalog;
import org.junit.jupiter.api.Test;
import java.util.Set;
import static org.junit.jupiter.api.Assertions.*;
class GeneralScopeTest {
 @Test void exactBindingAndUniverse(){
  assertFalse(GeneralScope.accept("other",GeneralScope.HASH,Set.of("SH600004"),"SH600004"));
  assertFalse(GeneralScope.accept(GeneralScope.ID,"wrong",Set.of("SH600004"),"SH600004"));
  assertFalse(GeneralScope.accept(GeneralScope.ID,GeneralScope.HASH,Set.of(),"SH600004"));
  assertFalse(GeneralScope.accept(GeneralScope.ID,GeneralScope.HASH,Set.of("HK00700"),"HK00700"));
  assertTrue(GeneralScope.accept(GeneralScope.ID,GeneralScope.HASH,Set.of("SH600004"),"SH600004"));
 }
}