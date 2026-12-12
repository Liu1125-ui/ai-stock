package com.aistock.user.watchlist;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static com.aistock.user.watchlist.PersonalStorage.*;
class PersonalStorageTest {
 Trade t(int n){return new Trade("SH600030",LocalDate.of(2025,1,2),n,5500,500);}
 @Test void noShortSales(){
  validate(List.of(t(100),t(-100)));
  assertThrows(RuntimeException.class,()->validate(List.of(t(1),t(-2))));
  assertThrows(RuntimeException.class,()->validate(List.of(t(0))));
  assertThrows(RuntimeException.class,()->validate(List.of(t(-1),t(2))));
 }
 @Test void isolation(){
  assertThrows(RuntimeException.class,()->validate(List.of(t(100),new Trade("SH600004",t(1).date(),-1,100,0))));
  assertThrows(RuntimeException.class,()->validate(List.of(new Trade("SH600004",LocalDate.now().plusDays(3),1,100,0))));
 }
}
