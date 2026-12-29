package com.aistock.market.quotation;
import com.aistock.market.indicator.ExtendedIndicators.ExtendedPoint;
import com.fasterxml.jackson.annotation.JsonInclude;
import java.math.BigDecimal;
public final class MarketResponseMapper {
 private MarketResponseMapper(){}
 public record DailyPoint(
   String date,String open,String high,String low,String close,String volumeShares,String amountYuan,int tradeStatus,
   String ma5,String ma10,String ma20,String dif,String dea,String macd,String rsi14,
   @JsonInclude(JsonInclude.Include.NON_NULL) String ma30,
   @JsonInclude(JsonInclude.Include.NON_NULL) String ma60,
   @JsonInclude(JsonInclude.Include.NON_NULL) String ma120,
   @JsonInclude(JsonInclude.Include.NON_NULL) String ma250,
   @JsonInclude(JsonInclude.Include.NON_NULL) String bollMid,
   @JsonInclude(JsonInclude.Include.NON_NULL) String bollUpper,
   @JsonInclude(JsonInclude.Include.NON_NULL) String bollLower,
   @JsonInclude(JsonInclude.Include.NON_NULL) String kdjK,
   @JsonInclude(JsonInclude.Include.NON_NULL) String kdjD,
   @JsonInclude(JsonInclude.Include.NON_NULL) String kdjJ){
  public DailyPoint(String date,String open,String high,String low,String close,String volumeShares,String amountYuan,int tradeStatus,
    String ma5,String ma10,String ma20,String dif,String dea,String macd,String rsi14){
   this(date,open,high,low,close,volumeShares,amountYuan,tradeStatus,ma5,ma10,ma20,dif,dea,macd,rsi14,
     null,null,null,null,null,null,null,null,null,null);
  }
 }
 public static String decimal(BigDecimal n){return n==null?null:n.toPlainString();}
 public static DailyPoint point(RawBar b,IndicatorPoint i){
  return new DailyPoint(b.date().toString(),decimal(b.open()),decimal(b.high()),decimal(b.low()),decimal(b.close()),
    decimal(b.volumeShares()),decimal(b.amountYuan()),b.tradeStatus(),decimal(i.ma5()),decimal(i.ma10()),decimal(i.ma20()),
    decimal(i.dif()),decimal(i.dea()),decimal(i.macd()),decimal(i.rsi14()));
 }
 public static DailyPoint point(RawBar b,IndicatorPoint i,ExtendedPoint e){
  if(e==null)return point(b,i);
  return new DailyPoint(b.date().toString(),decimal(b.open()),decimal(b.high()),decimal(b.low()),decimal(b.close()),
    decimal(b.volumeShares()),decimal(b.amountYuan()),b.tradeStatus(),decimal(i.ma5()),decimal(i.ma10()),decimal(i.ma20()),
    decimal(i.dif()),decimal(i.dea()),decimal(i.macd()),decimal(i.rsi14()),
    decimal(e.ma30()),decimal(e.ma60()),decimal(e.ma120()),decimal(e.ma250()),
    decimal(e.bollMid()),decimal(e.bollUpper()),decimal(e.bollLower()),
    decimal(e.kdjK()),decimal(e.kdjD()),decimal(e.kdjJ()));
 }
}
