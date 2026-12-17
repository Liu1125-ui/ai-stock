package com.aistock.user.position;

import java.util.ArrayList;
import java.util.List;

public final class PositionCsvParser {
 private PositionCsvParser(){}
 public record CsvRow(int line,List<String> fields){}
 public record Parsed(List<CsvRow> rows,List<String> errors){}
 private record RawRecord(int line,List<String> fields){}

 public static Parsed parse(String text){
  if(text==null||text.strip().isEmpty())return new Parsed(List.of(),List.of("CSV 内容为空"));
  if(text.charAt(0)=='\uFEFF')text=text.substring(1);
  if(text.strip().isEmpty())return new Parsed(List.of(),List.of("CSV 内容为空"));
  var records=new ArrayList<RawRecord>();
  var errors=new ArrayList<String>();
  readRecords(text,records,errors);
  if(!errors.isEmpty())return new Parsed(List.of(),List.copyOf(errors));
  records.removeIf(r->r.fields().size()==1&&r.fields().get(0).trim().isEmpty());
  if(records.isEmpty())return new Parsed(List.of(),List.of("CSV 内容为空"));
  var header=records.get(0).fields();
  if(header.size()!=3||!header.get(0).trim().equals("instrumentId")||!header.get(1).trim().equals("quantity")||!header.get(2).trim().equals("averageCost"))
   return new Parsed(List.of(),List.of("表头必须为 instrumentId,quantity,averageCost"));
  if(records.size()==1)return new Parsed(List.of(),List.of("CSV 至少需要一行持仓记录"));
  var rows=records.subList(1,records.size()).stream().map(r->new CsvRow(r.line(),r.fields())).toList();
  return new Parsed(rows,List.of());
 }

 private static void readRecords(String text,List<RawRecord> records,List<String> errors){
  var fields=new ArrayList<String>();
  var field=new StringBuilder();
  boolean inQuotes=false,quoteClosed=false;
  int line=1,recordLine=1,i=0,n=text.length();
  while(i<n){
   char c=text.charAt(i);
   if(inQuotes){
    if(c=='"'){
     if(i+1<n&&text.charAt(i+1)=='"'){field.append('"');i+=2;continue;}
     inQuotes=false;quoteClosed=true;i++;continue;
    }
    if(c=='\r'||c=='\n'){
     if(c=='\r'&&i+1<n&&text.charAt(i+1)=='\n')i+=2;else i++;
     field.append('\n');line++;continue;
    }
    field.append(c);i++;continue;
   }
   if(c=='"'){
    if(field.length()==0&&!quoteClosed){inQuotes=true;i++;continue;}
    errors.add("第 "+line+" 行引号格式不正确");return;
   }
   if(quoteClosed){
    if(c==','){fields.add(field.toString());field.setLength(0);quoteClosed=false;i++;continue;}
    if(c=='\r'||c=='\n'){
     fields.add(field.toString());records.add(new RawRecord(recordLine,List.copyOf(fields)));
     fields=new ArrayList<>();field.setLength(0);quoteClosed=false;
     if(c=='\r'&&i+1<n&&text.charAt(i+1)=='\n')i+=2;else i++;
     line++;recordLine=line;continue;
    }
    if(c==' '||c=='\t'){i++;continue;}
    errors.add("第 "+line+" 行引号后存在多余内容");return;
   }
   if(c==','){fields.add(field.toString());field.setLength(0);i++;continue;}
   if(c=='\r'||c=='\n'){
    fields.add(field.toString());records.add(new RawRecord(recordLine,List.copyOf(fields)));
    fields=new ArrayList<>();field.setLength(0);
    if(c=='\r'&&i+1<n&&text.charAt(i+1)=='\n')i+=2;else i++;
    line++;recordLine=line;continue;
   }
   field.append(c);i++;
  }
  if(inQuotes){errors.add("第 "+recordLine+" 行引号未闭合");return;}
  if(field.length()>0||!fields.isEmpty()||quoteClosed){
   fields.add(field.toString());records.add(new RawRecord(recordLine,List.copyOf(fields)));
  }
 }
}
