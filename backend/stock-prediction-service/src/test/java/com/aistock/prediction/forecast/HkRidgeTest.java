package com.aistock.prediction.forecast;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
class HkRidgeTest {
 @Test void flatAndTrend(){
  double[] x=new double[60];
  java.util.Arrays.fill(x,100);
  assertEquals(1,HkRidge.fit(x,5).ratio(),1e-10);
  for(int i=0;i<x.length;i++) x[i]=100*Math.exp(i*.001);
  assertEquals(Math.exp(.005),HkRidge.fit(x,5).ratio(),1e-9);
  x[4]=0;
  assertThrows(IllegalArgumentException.class,()->HkRidge.fit(x,1));
 }
}