package com.aistock.prediction.forecast;

import com.aistock.prediction.modelcatalog.ModelRecords;
import com.fasterxml.jackson.databind.*;
import java.math.*;
import java.time.LocalDate;
import java.util.*;

final class HkRidge {
 static final String ID="14aa93c7-9f0e-4b34-ace5-0bd4b3a143cd";
 static ModelRecords.Version version(ObjectMapper mapper){
  var spec=mapper.createObjectNode().put("algorithm","hk-raw-ridge-v1").put("window",60)
   .put("feature","log(C[t]/C[t-5])").put("label","log(C[t+h]/C[t])").put("penalty",0.01);
  return new ModelRecords.Version(UUID.fromString(ID),"hk-raw-ridge-v1",null,null,"EXPERIMENTAL",1,false,null,spec,null,null);
 }
 record Fit(double slope,double intercept,double ratio){}
 static Fit fit(double[] x,int h){
  if(x.length!=60||h<1||h>5)throw new IllegalArgumentException();
  for(double v:x)if(!Double.isFinite(v)||v<=0)throw new IllegalArgumentException();
  double sx=0,sy=0,xx=0,xy=0;
  int n=55-h;
  for(int t=5;t+h<x.length;t++){
   double a=Math.log(x[t]/x[t-5]),b=Math.log(x[t+h]/x[t]);
   sx+=a;sy+=b;xx+=a*a;xy+=a*b;
  }
  double slope=(xy-sx*sy/n)/(xx-sx*sx/n+0.01);
  double intercept=(sy-slope*sx)/n;
  double ratio=Math.exp(intercept+slope*Math.log(x[59]/x[54]));
  if(!Double.isFinite(ratio)||ratio<=0)throw new IllegalArgumentException();
  return new Fit(slope,intercept,ratio);
 }
 static JsonNode predict(ObjectMapper mapper,String stock,JsonNode input){
  if(!stock.equals(input.path("instrumentId").asText())||!"futu-opend".equals(input.path("provider").asText())
    ||!"RAW".equals(input.path("priceBasis").asText())||input.path("closes").size()!=60||input.path("dates").size()!=60
    ||input.path("targetDates").size()!=5)throw new IllegalArgumentException();
  double[] prices=new double[60];
  LocalDate previous=LocalDate.MIN;
  for(int i=0;i<60;i++){
   var date=LocalDate.parse(input.get("dates").get(i).asText());
   if(!date.isAfter(previous))throw new IllegalArgumentException();
   previous=date;
   prices[i]=input.get("closes").get(i).asDouble();
  }
  if(!previous.toString().equals(input.path("originDate").asText())||prices[59]!=input.path("originRawClose").asDouble())throw new IllegalArgumentException();
  var result=mapper.createObjectNode();
  result.set("input",input);
  var points=result.putObject("prediction").put("referenceBasis","RAW_HKD").putArray("points");
  for(int h=1;h<=5;h++){
   var date=LocalDate.parse(input.get("targetDates").get(h-1).asText());
   if(!date.isAfter(previous))throw new IllegalArgumentException();
   previous=date;
   var fit=fit(prices,h);
   points.addObject().put("step",h).put("targetDate",date.toString()).put("slope",fit.slope()).put("intercept",fit.intercept())
    .put("ratio",Double.toString(fit.ratio())).put("referencePrice",BigDecimal.valueOf(prices[59]*fit.ratio()).setScale(4,RoundingMode.HALF_UP).toPlainString());
  }
  return result;
 }
}