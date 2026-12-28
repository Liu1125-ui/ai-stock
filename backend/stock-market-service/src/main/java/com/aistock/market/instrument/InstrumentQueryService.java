package com.aistock.market.instrument;
import com.aistock.common.BusinessException;import java.util.*;import org.springframework.http.HttpStatus;import org.springframework.jdbc.core.JdbcTemplate;import org.springframework.stereotype.Service;
@Service public class InstrumentQueryService {
 public record Instrument(String instrumentId,String ticker,String displayName,boolean displayNameVerified,String listingStatus){
  public String market(){return instrumentId.substring(0,2);}
  public String category(){return switch(instrumentId.charAt(2)){case 'E' -> "ETF";case 'I' -> "INDEX";default -> "STOCK";};}
  public String code(){return instrumentId.substring(category().equals("STOCK")?2:3);}
  public boolean equityForecast(){return category().equals("STOCK")&&!market().equals("HK");}
 }
 public record Page(List<Instrument> items,int page,int size,long total){}
 private final JdbcTemplate jdbc;public InstrumentQueryService(JdbcTemplate jdbc){this.jdbc=jdbc;}
 public Page search(String q,int page,int size){return search(q,page,size,null,null);}
 public Page search(String q,int page,int size,String market,String category){
  if(market!=null&&!Set.of("SH","SZ","HK").contains(market))throw invalid();
  if(category!=null&&!Set.of("STOCK","ETF","INDEX").contains(category))throw invalid();
  if(page<1||size<1||size>100||page>100000)throw invalid();
  String query=q==null?"":q.strip();
  if(query.codePointCount(0,query.length())>64)throw invalid();
  String code=query.toUpperCase(Locale.ROOT);
  if(code.matches("HK\\.[0-9]{5}"))code="HK"+code.substring(3);
  if(code.matches("[0-9]{5}\\.HK"))code="HK"+code.substring(0,5);
  String codePrefix=escapeLike(code)+"%";
  String namePrefix=escapeLike(query)+"%";
  String codeContains="%"+codePrefix;
  String nameContains="%"+namePrefix;
  String condition=" demo_only=false AND (instrument_id LIKE ? ESCAPE '!' OR ticker LIKE ? ESCAPE '!' OR display_name LIKE ? ESCAPE '!')";
  var parameters=new ArrayList<Object>(List.of(codeContains,codeContains,nameContains));
  if(market!=null){condition+=" AND LEFT(instrument_id,2)=?";parameters.add(market);}
  if(category!=null){condition+=" AND CASE SUBSTRING(instrument_id,3,1) WHEN 'E' THEN 'ETF' WHEN 'I' THEN 'INDEX' ELSE 'STOCK' END=?";parameters.add(category);}
  var total=jdbc.queryForObject("SELECT COUNT(*) FROM instrument WHERE"+condition,Long.class,parameters.toArray());
  String order="""
       ORDER BY CASE
           WHEN instrument_id=? OR ticker=? OR CASE WHEN SUBSTRING(instrument_id,3,1) IN ('E','I') THEN SUBSTRING(instrument_id,4) ELSE SUBSTRING(instrument_id,3) END=? OR display_name=? THEN 0
           WHEN instrument_id LIKE ? ESCAPE '!' OR ticker LIKE ? ESCAPE '!' OR CASE WHEN SUBSTRING(instrument_id,3,1) IN ('E','I') THEN SUBSTRING(instrument_id,4) ELSE SUBSTRING(instrument_id,3) END LIKE ? ESCAPE '!' OR display_name LIKE ? ESCAPE '!' THEN 1
           ELSE 2
       END, CASE WHEN market='HK' AND metadata_source='futu-opend' THEN 1 ELSE 0 END, instrument_id LIMIT ? OFFSET ?
       """;
  parameters.addAll(List.of(code,code,code,query,codePrefix,codePrefix,codePrefix,namePrefix,size,(page-1)*size));
  var items=jdbc.query("SELECT * FROM instrument WHERE"+condition+order,(rs,n)->map(rs),parameters.toArray());
  return new Page(items,page,size,total);
 }
 private String escapeLike(String value){return value.replace("!","!!").replace("%","!%").replace("_","!_");}
 public Instrument get(String id){validateId(id);return jdbc.query("SELECT * FROM instrument WHERE instrument_id=? AND demo_only=false",(rs,n)->map(rs),id).stream().findFirst().orElseThrow(()->new BusinessException("RESOURCE_NOT_FOUND","证券不存在",HttpStatus.NOT_FOUND));}
 private Instrument map(java.sql.ResultSet rs)throws java.sql.SQLException{return new Instrument(rs.getString("instrument_id"),rs.getString("ticker"),rs.getString("display_name"),rs.getBoolean("name_verified"),rs.getString("listing_status"));}
 public static void validateId(String id){if(id==null||!id.matches("(?:SH|SZ)[EI]?[0-9]{6}|HK[0-9]{5}"))throw invalid();}
 public static BusinessException invalid(){return new BusinessException("VALIDATION_FAILED","请求参数不正确",HttpStatus.BAD_REQUEST);}
}
