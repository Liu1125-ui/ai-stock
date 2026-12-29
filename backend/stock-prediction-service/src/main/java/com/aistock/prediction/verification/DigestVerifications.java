package com.aistock.prediction.verification;

import com.aistock.common.*;
import java.time.LocalDate;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;

/**
 * 内部只读接口（G 批 34）：收盘复盘读取本人未隐藏成功预测在指定日的核验摘要。
 * 保留 count（当日已核验目标点数），新增 fullCount（5/5 完整）、partialCount（1–4/5 部分）、
 * unverifiedCount（当日目标未核验）；仅本人未隐藏成功预测，不写库。
 */
@RestController
public class DigestVerifications {
 private final JdbcTemplate db;
 public DigestVerifications(JdbcTemplate db) { this.db = db; }
 /** 单条预测：当日目标状态与该预测当前版本已核验点数（5 个目标点合计）。 */
 public record Prediction(long verified, String dayState) {}
 public record Counts(long count, long fullCount, long partialCount, long unverifiedCount) {}

 /**
  * 分类口径：对当日有目标点的每条预测，当日目标已核验的按整条预测已核验点数分为 5/5 完整或 1–4/5 部分；
  * 当日目标未核验（WAITING/MISSING/SUSPENDED/CALENDAR_CHANGED 等）计入未核验。count = fullCount + partialCount。
  */
 static Counts classify(List<Prediction> predictions) {
  long full = 0, partial = 0, unverified = 0;
  for (var row : predictions) {
   var verified = row == null ? 0 : row.verified();
   if (row != null && "VERIFIED".equals(row.dayState()) && verified >= 1) {
    if (verified >= 5) full++;
    else partial++;
   } else {
    unverified++;
   }
  }
  return new Counts(full + partial, full, partial, unverified);
 }

 @GetMapping("/internal/v1/prediction-verifications/closing/{owner}/{day}")
 public ApiResponse<?> verified(@PathVariable UUID owner, @PathVariable LocalDate day) {
  var dayValue = java.sql.Date.valueOf(day);
  var rows = db.query("""
    SELECT MAX(CASE WHEN p.dt=? THEN p.st END) AS day_state,
           COALESCE(SUM(CASE WHEN p.st='VERIFIED' THEN 1 ELSE 0 END),0) AS verified
    FROM forecast_request f
    JOIN forecast_verification_head h ON h.prediction_id=f.prediction_id
    JOIN forecast_verification_version v ON v.prediction_id=f.prediction_id AND v.version_id=h.current_version_id
    JOIN JSON_TABLE(v.evaluation_json,'$.points[*]' COLUMNS(dt DATE PATH '$.targetDate', st VARCHAR(32) PATH '$.state')) AS p ON TRUE
    WHERE f.user_id=? AND f.hidden=false AND f.state='SUCCEEDED'
    GROUP BY f.prediction_id
    HAVING MAX(CASE WHEN p.dt=? THEN 1 ELSE 0 END)=1
    """, (r, n) -> new Prediction(r.getLong("verified"), r.getString("day_state")), dayValue, owner.toString(), dayValue);
  var counts = classify(rows);
  return ApiResponse.success(Map.of("count", counts.count(), "fullCount", counts.fullCount(),
      "partialCount", counts.partialCount(), "unverifiedCount", counts.unverifiedCount()), TraceIds.normalize(null));
 }
}
