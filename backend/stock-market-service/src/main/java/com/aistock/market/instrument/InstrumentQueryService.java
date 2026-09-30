package com.aistock.market.instrument;
import com.aistock.common.BusinessException;import java.util.*;import org.springframework.http.HttpStatus;import org.springframework.jdbc.core.JdbcTemplate;import org.springframework.stereotype.Service;
@Service public class InstrumentQueryService {
 public record Instrument(String instrumentId,String ticker,String displayName,boolean displayNameVerified,String listingStatus){}
 public record Page(List<Instrument> items,int page,int size,long total){}
 private final JdbcTemplate jdbc;public InstrumentQueryService(JdbcTemplate jdbc){this.jdbc=jdbc;}
 public Page search(String q,int page,int size){if(page<1||size<1||size>100||page>100000)throw invalid();q=q==null?"":q.strip();if(q.codePointCount(0,q.length())>64)throw invalid();String term="%"+q.replace("!","!!").replace("%","!%").replace("_","!_")+"%";String condition=" demo_only=false AND (ticker LIKE ? ESCAPE '!' OR display_name LIKE ? ESCAPE '!')";var total=jdbc.queryForObject("SELECT COUNT(*) FROM instrument WHERE"+condition,Long.class,term,term);var items=jdbc.query("SELECT * FROM instrument WHERE"+condition+" ORDER BY instrument_id LIMIT ? OFFSET ?",(rs,n)->map(rs),term,term,size,(page-1)*size);return new Page(items,page,size,total);}
 public Instrument get(String id){validateId(id);return jdbc.query("SELECT * FROM instrument WHERE instrument_id=? AND demo_only=false",(rs,n)->map(rs),id).stream().findFirst().orElseThrow(()->new BusinessException("RESOURCE_NOT_FOUND","证券不存在",HttpStatus.NOT_FOUND));}
 private Instrument map(java.sql.ResultSet rs)throws java.sql.SQLException{return new Instrument(rs.getString("instrument_id"),rs.getString("ticker"),rs.getString("display_name"),rs.getBoolean("name_verified"),rs.getString("listing_status"));}
 public static void validateId(String id){if(id==null||!id.matches("(SH|SZ)[0-9]{6}"))throw invalid();}
 public static BusinessException invalid(){return new BusinessException("VALIDATION_FAILED","请求参数不正确",HttpStatus.BAD_REQUEST);}
}
