package com.aistock.market.quotation;
import com.aistock.common.*;
import java.util.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.jdbc.core.JdbcTemplate;
@RestController
public class DigestQuotes {
 private final MarketQueryService market;
 public DigestQuotes(MarketQueryService market){this.market=market;}
 @GetMapping("/internal/v1/market/closing/{day}")
 public ApiResponse<?> quotes(@PathVariable java.time.LocalDate day,@RequestParam List<String> ids){
  int up=0,down=0,flat=0;
  for(var q:market.summaries(ids)){
   if(!"AVAILABLE".equals(q.state())||!day.toString().equals(q.lastTradeDate())||q.dailyChangePercent()==null)continue;
   int sign=new java.math.BigDecimal(q.dailyChangePercent().toString()).signum();
   if(sign>0)up++;else if(sign<0)down++;else flat++;
  }
  return ApiResponse.success(Map.of("up",up,"down",down,"flat",flat),TraceIds.normalize(null));
 }
}
