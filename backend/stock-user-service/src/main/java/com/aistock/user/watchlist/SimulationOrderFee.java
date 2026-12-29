package com.aistock.user.watchlist;

import java.math.BigDecimal;
import java.math.RoundingMode;

/** 模拟委托费用：佣金万分之 2.5（最低 5 元）、卖出印花税万分之 5、过户费万分之 0.1；分项按分 HALF_UP 后相加。 */
public final class SimulationOrderFee {
 public static final int COMMISSION_RATE_WAN=25_000;
 public static final int MIN_COMMISSION_FEN=500;
 public static final int STAMP_RATE_WAN=50_000;
 public static final int TRANSFER_RATE_WAN=1_000;
 private static final BigDecimal DENOMINATOR=BigDecimal.valueOf(100_000_000L);
 public record Fee(int commissionFen,int stampFen,int transferFen,int totalFen){}

 private SimulationOrderFee(){}

 public static Fee fee(int side,int qty,int priceFen){
  if(side!=1&&side!=-1)throw new IllegalArgumentException("Invalid side");
  if(qty<=0||priceFen<=0)throw new IllegalArgumentException("Invalid quantity or price");
  long amount=Math.multiplyExact((long)qty,(long)priceFen);
  long commission=Math.max(round(amount,COMMISSION_RATE_WAN),MIN_COMMISSION_FEN);
  long stamp=side<0?round(amount,STAMP_RATE_WAN):0;
  long transfer=round(amount,TRANSFER_RATE_WAN);
  long total=Math.addExact(Math.addExact(commission,stamp),transfer);
  if(commission>Integer.MAX_VALUE||stamp>Integer.MAX_VALUE||transfer>Integer.MAX_VALUE||total>Integer.MAX_VALUE)
   throw new IllegalArgumentException("Fee amount too large");
  return new Fee((int)commission,(int)stamp,(int)transfer,(int)total);
 }

 private static long round(long amount,int rateWan){
  return BigDecimal.valueOf(amount).multiply(BigDecimal.valueOf(rateWan)).divide(DENOMINATOR,0,RoundingMode.HALF_UP).longValueExact();
 }
}
