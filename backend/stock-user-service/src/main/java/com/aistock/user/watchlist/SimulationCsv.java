package com.aistock.user.watchlist;

import com.aistock.common.BusinessException;
import com.aistock.user.watchlist.PersonalStorage.Trade;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** 模拟流水 CSV 解析；只做格式与单行校验，跨行校验由 PersonalStorage 负责。 */
final class SimulationCsv {
 record Error(int line,String message){}
 record Parsed(List<Trade> rows,List<Error> errors,int dataRows){}
 private static final String[] BASE={"日期","股票","股数(负数为卖出)","成交价(元)","费用(元)"};
 private SimulationCsv(){}

 static Parsed parse(String csv){
  var rows=new ArrayList<Trade>();
  var errors=new ArrayList<Error>();
  if(csv==null||csv.isBlank())return new Parsed(rows,List.of(new Error(0,"请输入 CSV 内容")),0);
  String content=csv.startsWith("\uFEFF")?csv.substring(1):csv;
  String[] lines=content.split("\\r?\\n",-1);
  int headerIndex=-1;
  for(int i=0;i<lines.length;i++){if(!lines[i].isBlank()){headerIndex=i;break;}}
  if(headerIndex<0)return new Parsed(rows,List.of(new Error(0,"请输入 CSV 内容")),0);
  String[] expectedHeader=null;
  try{
   var header=fields(lines[headerIndex]);
   if(header.size()==6&&trimmed(header).subList(0,5).equals(List.of(BASE))&&trimmed(header).get(5).equals("备注"))expectedHeader=new String[]{"日期","股票","股数(负数为卖出)","成交价(元)","费用(元)","备注"};
   else if(trimmed(header).equals(List.of(BASE)))expectedHeader=BASE;
   else return new Parsed(rows,List.of(new Error(headerIndex+1,"表头须为 日期,股票,股数(负数为卖出),成交价(元),费用(元)，可附加 备注 列")),0);
  }catch(RuntimeException error){
   return new Parsed(rows,List.of(new Error(headerIndex+1,"CSV 表头无法解析")),0);
  }
  int dataRows=0;
  for(int i=headerIndex+1;i<lines.length;i++){
   if(lines[i].isBlank())continue;
   dataRows++;
   if(dataRows>300){
    errors.add(new Error(0,"最多导入 300 条模拟流水"));
    break;
   }
   int line=i+1;
   var rowErrors=new ArrayList<String>();
   List<String> values;
   try{values=fields(lines[i]);}catch(RuntimeException error){
    errors.add(new Error(line,String.valueOf(error.getMessage())));continue;
   }
   if(values.size()!=expectedHeader.length){errors.add(new Error(line,"列数应为 "+expectedHeader.length+" 列"));continue;}
   var v=trimmed(values);
   LocalDate date=null;
   try{
    if(!v.get(0).matches("[0-9]{4}-[0-9]{2}-[0-9]{2}"))throw new IllegalArgumentException("日期须为 YYYY-MM-DD");
    date=LocalDate.parse(v.get(0));
   }catch(RuntimeException error){rowErrors.add("日期须为有效的 YYYY-MM-DD");}
   String stock=v.get(1).toUpperCase(Locale.ROOT);
   if(!stock.matches("(SH|SZ)[0-9]{6}"))rowErrors.add("股票须为 SH/SZ 加 6 位数字");
   Integer qty=null;
   try{
    if(!v.get(2).matches("-?[1-9][0-9]*"))throw new IllegalArgumentException();
    long parsed=Long.parseLong(v.get(2));
    if(parsed<Integer.MIN_VALUE||parsed>Integer.MAX_VALUE)throw new IllegalArgumentException();
    qty=(int)parsed;
   }catch(RuntimeException error){rowErrors.add("股数须为非零整数（负数为卖出）");}
   Integer price=null,fee=null;
   try{price=cents(v.get(3));if(price<=0)throw new IllegalArgumentException();}catch(RuntimeException error){rowErrors.add("成交价须为正数，最多两位小数");}
   try{fee=cents(v.get(4));if(fee<0)throw new IllegalArgumentException();}catch(RuntimeException error){rowErrors.add("费用须为非负数，最多两位小数");}
   String note="";
   if(expectedHeader.length==6){
    try{note=PersonalStorage.cleanNote(v.get(5));}catch(BusinessException error){rowErrors.add("备注最多 200 字且不能包含控制字符");}
   }
   if(!rowErrors.isEmpty()){errors.add(new Error(line,String.join("；",rowErrors)));continue;}
   rows.add(new Trade(0,stock,date,qty,price,fee,note,false));
  }
  if(dataRows==0)errors.add(new Error(headerIndex+1,"CSV 没有数据行"));
  return new Parsed(rows,errors,dataRows);
 }

 private static List<String> trimmed(List<String> values){
  var out=new ArrayList<String>(values.size());
  for(String value:values)out.add(value.strip());
  return out;
 }

 private static int cents(String text){
  if(!text.matches("[0-9]{1,9}(\\.[0-9]{1,2})?"))throw new IllegalArgumentException();
  String[] parts=text.split("\\.",-1);
  long cents=Long.parseLong(parts[0])*100+(parts.length==2?Long.parseLong((parts[1]+"00").substring(0,2)):0);
  if(cents>Integer.MAX_VALUE)throw new IllegalArgumentException();
  return (int)cents;
 }

 private static List<String> fields(String line){
  var out=new ArrayList<String>();
  var current=new StringBuilder();
  boolean quoted=false;
  for(int i=0;i<line.length();i++){
   char c=line.charAt(i);
   if(quoted){
    if(c=='"'){
     if(i+1<line.length()&&line.charAt(i+1)=='"'){current.append('"');i++;}
     else quoted=false;
    }else current.append(c);
   }else if(c=='"'){
    if(current.length()==0)quoted=true;else current.append(c);
   }else if(c==','){
    out.add(current.toString());current.setLength(0);
   }else current.append(c);
  }
  if(quoted)throw new IllegalArgumentException("CSV 引号未闭合");
  out.add(current.toString());
  return out;
 }
}
