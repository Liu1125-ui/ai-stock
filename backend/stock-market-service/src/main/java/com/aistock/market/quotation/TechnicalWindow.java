package com.aistock.market.quotation;
import com.aistock.common.*;
import java.util.*;
import org.springframework.web.bind.annotation.*;

@RestController
public class TechnicalWindow {
 private final MarketQueryService service;
 public TechnicalWindow(MarketQueryService service){this.service=service;}
 @GetMapping("/internal/v1/market/technical-window/{id}")
 public ApiResponse<?> window(@PathVariable String id){
  if(!id.matches("(SH|SZ)[0-9]{6}"))throw new BusinessException("VALIDATION_FAILED","不支持的股票",org.springframework.http.HttpStatus.BAD_REQUEST);
  var data=service.daily(id,null,null,"RAW",null);
  var points=data.bars().stream().sorted(Comparator.comparing(MarketResponseMapper.DailyPoint::date)).toList();
  boolean ok="AVAILABLE".equals(data.state())&&data.missingTradingDates().isEmpty()&&points.size()>=6&&
   points.get(points.size()-1).date().equals(data.lastTradeDate())&&data.versionId()!=null;
  return ApiResponse.success(Map.of("id",id,"version",Objects.toString(data.versionId(),""),
   "bars",ok?points.subList(points.size()-6,points.size()):List.of()),TraceIds.normalize(null));
 }
}
