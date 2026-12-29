package com.aistock.user.watchlist;
import com.aistock.common.BusinessException;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static com.aistock.user.watchlist.PersonalStorage.*;
class PersonalStorageTest {
 Trade t(int n){return new Trade("SH600030",LocalDate.of(2025,1,2),n,5500,500);}
 @Test void noShortSales(){
  validate(List.of(t(100),new Trade("SH600030",LocalDate.of(2025,1,3),-100,5500,500)));
  assertThrows(RuntimeException.class,()->validate(List.of(t(1),t(-2))));
  assertThrows(RuntimeException.class,()->validate(List.of(t(0))));
  assertThrows(RuntimeException.class,()->validate(List.of(t(-1),t(2))));
 }
 @Test void isolation(){
  assertThrows(RuntimeException.class,()->validate(List.of(t(100),new Trade("SH600004",t(1).date(),-1,100,0))));
  assertThrows(RuntimeException.class,()->validate(List.of(new Trade("SH600004",LocalDate.now().plusDays(3),1,100,0))));
 }
 @Test void cashValidationFollowsLedgerOrderIncludingFeesAndSaleProceeds(){
  var buy=new Trade("SH600030",LocalDate.of(2025,1,2),100,1000,500);
  validate(List.of(buy),100500L);
  var error=assertThrows(BusinessException.class,()->validate(List.of(buy),100499L));
  assertEquals("SIMULATION_CASH_INSUFFICIENT",error.code());
  assertTrue(error.getMessage().contains("第 1 笔"));
  assertTrue(error.getMessage().contains("SH600030"));
  var sale=new Trade("SH600030",LocalDate.of(2025,1,3),-100,1100,600);
  validate(List.of(buy,sale),100500L);
  var laterBuy=new Trade("SH600004",LocalDate.of(2025,1,6),100,1100,0);
  var secondError=assertThrows(BusinessException.class,()->validate(List.of(buy,sale,laterBuy),100500L));
  assertEquals("SIMULATION_CASH_INSUFFICIENT",secondError.code());
  assertTrue(secondError.getMessage().contains("第 3 笔"));
 }
 @Test void cashIsOptionalAndBoundsAreEnforced(){
  var buy=t(100);
  validate(List.of(buy));
  assertThrows(BusinessException.class,()->validate(List.of(buy),0L));
  assertThrows(BusinessException.class,()->validate(List.of(buy),-1L));
  assertThrows(BusinessException.class,()->validate(List.of(buy),MAX_INITIAL_CASH_FEN+1));
 }
 @Test void newTradesEnforceLotAndT1WhileLegacyHistoryIsNotRetroactivelyRejected(){
  var buy=new Trade("SH600030",LocalDate.of(2025,1,2),100,1000,0);
  var oddLot=assertThrows(BusinessException.class,()->validate(List.of(new Trade("SH600030",LocalDate.of(2025,1,2),150,1000,0))));
  assertEquals("SIMULATION_RULE_VIOLATION",oddLot.code());
  var sameDay=assertThrows(BusinessException.class,()->validate(List.of(buy,new Trade("SH600030",LocalDate.of(2025,1,2),-100,1000,0))));
  assertEquals("SIMULATION_RULE_VIOLATION",sameDay.code());
  assertDoesNotThrow(()->validate(List.of(buy,new Trade("SH600030",LocalDate.of(2025,1,3),-100,1000,0))));
  validateAppend(List.of(buy),List.of(new Trade("SH600030",LocalDate.of(2025,1,3),-40,1000,0)),null);
  var nextDaySell=assertThrows(BusinessException.class,()->validateAppend(List.of(buy),List.of(new Trade("SH600030",LocalDate.of(2025,1,2),-100,1000,0)),null));
  assertEquals("SIMULATION_RULE_VIOLATION",nextDaySell.code());
  var legacyBuy=new Trade("SH600004",LocalDate.of(2025,1,2),150,1000,0);
  var legacySell=new Trade("SH600004",LocalDate.of(2025,1,2),-50,1000,0);
  assertDoesNotThrow(()->validateAppend(List.of(legacyBuy,legacySell),List.of(new Trade("SH600030",LocalDate.of(2025,1,3),100,1000,0)),null));
 }
 @Test void starBoardEnforces200MinAndOneShareIncrementInLedgerValidation(){
  var starTooSmall=assertThrows(BusinessException.class,()->validate(List.of(new Trade("SH688651",LocalDate.of(2025,1,2),150,3318,0))));
  assertEquals("SIMULATION_RULE_VIOLATION",starTooSmall.code());
  assertTrue(starTooSmall.getMessage().contains("科创板"));
  var starValid=new Trade("SH688651",LocalDate.of(2025,1,2),253,3318,500);
  assertDoesNotThrow(()->validate(List.of(starValid,new Trade("SH688651",LocalDate.of(2025,1,3),-253,3400,600))));
  var mainOdd=assertThrows(BusinessException.class,()->validate(List.of(new Trade("SH600030",LocalDate.of(2025,1,2),253,2500,0))));
  assertEquals("SIMULATION_RULE_VIOLATION",mainOdd.code());
 }
}
