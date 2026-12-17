package com.aistock.market.quotation;
import com.aistock.market.quotation.MarketResponseMapper.DailyPoint;
import java.util.*;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.nio.file.*;

final class IndustryReview {
 record Member(String id,String date,String name,String standard){}
 record Group(String name,int count,int up,int previousUp){}
 record Report(String date,String previous,String standard,int excluded,List<Group> groups){}
 private record Move(String date,String previous,int up,int prior){}
 private final Map<String,Member> members=new HashMap<>();
 private final Map<String,Move> moves=new HashMap<>();
 private String standard="",latest="";
 IndustryReview(List<Member> input){
  for(var m:input){
   LocalDate.parse(m.date());
   if(m.standard().isBlank()||(!standard.isEmpty()&&!standard.equals(m.standard()))||members.put(m.id(),m)!=null)
    throw new IllegalArgumentException();
   standard=m.standard();
  }
 }
 static IndustryReview load(String source){
  if(source.isBlank())return new IndustryReview(List.of());
  try(var lines=Files.lines(Path.of(source))){
   return new IndustryReview(lines.map(line->{
    var a=line.split("\t",-1);
    return new Member(a[0],a[1],a[2],a[3]);
   }).toList());
  }catch(Exception invalid){return new IndustryReview(List.of());}
 }
 /** 当前分类快照日期：成员日期最大值；未配置/缺失/损坏时为空。 */
 String snapshotDate(){return members.values().stream().map(Member::date).max(String::compareTo).orElse(null);}
 /** 当前分类标准；未配置/缺失/损坏时为空。 */
 String standard(){return standard.isBlank()?null:standard;}
 /** 按证券代码读取当前快照成员；未知代码返回 null，不推断归属。 */
 Member member(String id){return members.get(id);}
 void accept(String id,List<DailyPoint> bars){
  if(members.isEmpty()||bars.size()<3)return;
  var n=bars.size();
  var a=bars.get(n-3);var b=bars.get(n-2);var c=bars.get(n-1);
  if(c.date().compareTo(latest)>0)latest=c.date();
  if(a.tradeStatus()!=1||b.tradeStatus()!=1||c.tradeStatus()!=1)return;
  var x=new BigDecimal(a.close());var y=new BigDecimal(b.close());var z=new BigDecimal(c.close());
  moves.put(id,new Move(c.date(),b.date(),z.compareTo(y)>0?1:0,y.compareTo(x)>0?1:0));
 }
 Report finish(){
  if(latest.isEmpty())return null;
  var previous=moves.values().stream().filter(m->m.date().equals(latest)).map(Move::previous).max(String::compareTo).orElse("");
  var groups=new HashMap<String,Group>();
  for(var entry:moves.entrySet()){
   var m=entry.getValue();var member=members.get(entry.getKey());
   if(!m.date().equals(latest)||!m.previous().equals(previous)||member==null||member.name().isBlank()
      ||member.date().compareTo(previous)>0||LocalDate.parse(member.date()).plusDays(7).isBefore(LocalDate.parse(latest)))continue;
   groups.merge(member.name(),new Group(member.name(),1,m.up(),m.prior()),
    (a,b)->new Group(a.name(),a.count()+1,a.up()+b.up(),a.previousUp()+b.previousUp()));
  }
  var sorted=groups.values().stream().sorted(Comparator.comparingDouble((Group g)->(g.up()-g.previousUp())/(double)g.count()).reversed().thenComparing(Group::name)).toList();
  return new Report(latest,previous,standard,moves.size()-sorted.stream().mapToInt(Group::count).sum(),sorted);
 }
}
