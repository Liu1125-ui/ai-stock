package com.aistock.user.watchlist;
import com.aistock.common.ApiResponse;
import com.aistock.common.TraceIds;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;
@RestController
public class HkWatchScope {
 private final JdbcTemplate jdbc;
 public HkWatchScope(JdbcTemplate jdbc){this.jdbc=jdbc;}
 @GetMapping("/internal/v1/users/hk-watch-codes")
 public ApiResponse<List<String>> codes(){
  return ApiResponse.success(jdbc.queryForList("""
   SELECT DISTINCT w.instrument_id FROM watchlist w JOIN user_account a ON w.user_id=a.user_id
   WHERE a.status='ENABLED' AND w.instrument_id REGEXP '^HK[0-9]{5}$' ORDER BY w.instrument_id
   """,String.class),TraceIds.normalize(null));
 }
}