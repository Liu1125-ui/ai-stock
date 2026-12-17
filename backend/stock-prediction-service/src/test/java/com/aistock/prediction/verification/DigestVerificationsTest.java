package com.aistock.prediction.verification;

import com.aistock.common.ApiResponse;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** 34 核验摘要分类与响应字段：保留 count，新增 full/partial/unverified；不写库、不补造。 */
class DigestVerificationsTest {
 private static final UUID OWNER = UUID.fromString("77777777-7777-7777-7777-777777777777");
 private static final LocalDate DAY = LocalDate.parse("2026-09-22");

 @Test void classifiesCompletePartialAndUnverifiedTargets() {
  var counts = DigestVerifications.classify(List.of(
      new DigestVerifications.Prediction(5, "VERIFIED"),   // 5/5 完整
      new DigestVerifications.Prediction(1, "VERIFIED"),   // 1/5 部分
      new DigestVerifications.Prediction(4, "VERIFIED"),   // 4/5 部分
      new DigestVerifications.Prediction(0, "WAITING"),    // 当日目标未核验
      new DigestVerifications.Prediction(2, "MISSING"),    // 当日目标未核验
      new DigestVerifications.Prediction(5, null)));       // 缺当日目标状态 → 未核验
  assertEquals(3, counts.count(), "count = 当日已核验目标点数 = full + partial");
  assertEquals(1, counts.fullCount());
  assertEquals(2, counts.partialCount());
  assertEquals(3, counts.unverifiedCount());
  assertEquals(counts.count(), counts.fullCount() + counts.partialCount());
 }

 @Test void emptyPredictionsYieldZeros() {
  var counts = DigestVerifications.classify(List.of());
  assertEquals(0, counts.count());
  assertEquals(0, counts.fullCount());
  assertEquals(0, counts.partialCount());
  assertEquals(0, counts.unverifiedCount());
 }

 @Test void responseKeepsCountAndAddsBreakdownCounts() {
  var db = mock(JdbcTemplate.class);
  when(db.query(anyString(), org.mockito.ArgumentMatchers.<RowMapper<DigestVerifications.Prediction>>any(),
      any(java.sql.Date.class), anyString(), any(java.sql.Date.class)))
      .thenReturn(List.of(new DigestVerifications.Prediction(5, "VERIFIED"),
          new DigestVerifications.Prediction(2, "VERIFIED"),
          new DigestVerifications.Prediction(2, "MISSING")));
  ApiResponse<?> response = new DigestVerifications(db).verified(OWNER, DAY);
  assertEquals("OK", response.code());
  var data = (Map<?, ?>) response.data();
  assertEquals(2L, data.get("count"));
  assertEquals(1L, data.get("fullCount"));
  assertEquals(1L, data.get("partialCount"));
  assertEquals(1L, data.get("unverifiedCount"));
  assertEquals(4, data.size(), "只暴露约定的四个计数字段");
 }

 @Test void noPredictionsReturnsAllZeros() {
  var db = mock(JdbcTemplate.class);
  when(db.query(anyString(), org.mockito.ArgumentMatchers.<RowMapper<DigestVerifications.Prediction>>any(),
      any(java.sql.Date.class), anyString(), any(java.sql.Date.class)))
      .thenReturn(List.of());
  var data = (Map<?, ?>) new DigestVerifications(db).verified(OWNER, DAY).data();
  assertEquals(0L, data.get("count"));
  assertEquals(0L, data.get("fullCount"));
  assertEquals(0L, data.get("partialCount"));
  assertEquals(0L, data.get("unverifiedCount"));
 }
}
