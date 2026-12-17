package com.aistock.user.watchlist;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class SimulationOrderFeeTest {
 @Test void chargesMinimumCommissionAndTransferOnBuy(){
  var fee=SimulationOrderFee.fee(1,100,1_000);
  assertEquals(500,fee.commissionFen());
  assertEquals(0,fee.stampFen());
  assertEquals(1,fee.transferFen());
  assertEquals(501,fee.totalFen());
 }
 @Test void chargesStampDutyOnlyOnSell(){
  var buy=SimulationOrderFee.fee(1,100,1_000);
  var sell=SimulationOrderFee.fee(-1,100,1_000);
  assertEquals(50,sell.stampFen());
  assertEquals(buy.totalFen()+50,sell.totalFen());
 }
 @Test void roundsEachComponentHalfUpToFen(){
  var buy=SimulationOrderFee.fee(1,100,20_100);
  assertEquals(503,buy.commissionFen());
  assertEquals(20,buy.transferFen());
  assertEquals(523,buy.totalFen());
  var sell=SimulationOrderFee.fee(-1,100,20_100);
  assertEquals(503,sell.commissionFen());
  assertEquals(1_005,sell.stampFen());
  assertEquals(20,sell.transferFen());
  assertEquals(1_528,sell.totalFen());
 }
 @Test void commissionBoundaryAtExactMinimumAndJustBelow(){
  assertEquals(500,SimulationOrderFee.fee(1,100,10_000).commissionFen());
  assertEquals(500,SimulationOrderFee.fee(1,100,20_000).commissionFen());
  assertEquals(500,SimulationOrderFee.fee(1,100,20_010).commissionFen());
  assertEquals(501,SimulationOrderFee.fee(1,100,20_020).commissionFen());
 }
 @Test void rejectsInvalidInputsAndOverflow(){
  assertThrows(IllegalArgumentException.class,()->SimulationOrderFee.fee(0,100,1_000));
  assertThrows(IllegalArgumentException.class,()->SimulationOrderFee.fee(1,0,1_000));
  assertThrows(IllegalArgumentException.class,()->SimulationOrderFee.fee(1,100,0));
  assertThrows(IllegalArgumentException.class,()->SimulationOrderFee.fee(1,Integer.MAX_VALUE,Integer.MAX_VALUE));
  assertThrows(IllegalArgumentException.class,()->SimulationOrderFee.fee(1,1_000_000_000,100_000_000));
 }
}
