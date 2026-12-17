package com.aistock.user.alert;
import com.aistock.common.*;
import java.util.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.jdbc.core.JdbcTemplate;
@RestController
public class DigestWatchlist {
 private final JdbcTemplate db;
 public DigestWatchlist(JdbcTemplate db){this.db=db;}
 @GetMapping("/internal/v1/users/{owner}/closing-watchlist")
 public ApiResponse<?> stocks(@PathVariable UUID owner){
  var ids=db.queryForList("SELECT w.instrument_id FROM watchlist w JOIN user_account a ON w.user_id=a.user_id WHERE w.user_id=? AND a.status='ENABLED' AND w.instrument_id REGEXP '^(SH|SZ)[0-9]{6}$' ORDER BY w.instrument_id",String.class,owner.toString());
  return ApiResponse.success(Map.of("ids",ids),TraceIds.normalize(null));
 }
}
