package com.aistock.prediction.verification;

import com.aistock.common.ApiExceptionHandler;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * 预测库真实 MySQL 集成：仅本人未隐藏成功预测、仅当日有目标点的预测参与分类；
 * 保留 count 与原口径一致，新增 fullCount/partialCount/unverifiedCount；不写库。
 * 需要隔离测试库 PREDICTION_TEST_DB_URL/PASSWORD（见 scripts/start-auth-test-db.ps1）。
 */
@Tag("mysql")
class DigestVerificationsMysqlTest {
 private static final UUID OWNER = UUID.fromString("77777777-7777-7777-7777-777777777777");
 private static final UUID OTHER = UUID.fromString("88888888-8888-8888-8888-888888888888");
 private static final List<String> TARGETS = List.of("2026-09-22", "2026-09-23", "2026-09-24", "2026-09-25", "2026-09-28");
 private static final List<String> LATER = List.of("2026-09-29", "2026-09-30", "2026-10-01", "2026-10-02", "2026-10-05");
 private static final ObjectMapper MAPPER = new ObjectMapper();
 private final VerificationDatabaseFixture f = new VerificationDatabaseFixture();
 private MockMvc mvc;

 @BeforeEach void setup() {
  mvc = MockMvcBuilders.standaloneSetup(new DigestVerifications(f.jdbc))
      .setControllerAdvice(new ApiExceptionHandler()).build();
 }

 private UUID prediction(UUID user, String state, boolean hidden, String[] pointStates, List<String> targets, boolean withVersion) {
  var id = UUID.randomUUID();
  f.jdbc.update("""
    INSERT INTO forecast_request(prediction_id,user_id,operation_id,request_hash,model_id,instrument_id,horizon,state,model_json,snapshot_json,hidden,created_at,expires_at)
    VALUES(?,?,?,?,?,'SH600030',5,?,'{}',?,?,CURRENT_TIMESTAMP(6),CURRENT_TIMESTAMP(6))
    """, id.toString(), user.toString(), UUID.randomUUID().toString(), "a".repeat(64), UUID.randomUUID().toString(),
      state, "SUCCEEDED".equals(state) ? "{}" : null, hidden);
  if (withVersion) {
   var versionId = UUID.randomUUID();
   var points = new StringBuilder();
   for (int i = 0; i < pointStates.length; i++) {
    if (i > 0) points.append(',');
    points.append("{\"step\":").append(i + 1).append(",\"targetDate\":\"").append(targets.get(i))
        .append("\",\"state\":\"").append(pointStates[i]).append("\"}");
   }
   var evaluation = "{\"ruleVersion\":\"origin-share-close-v1\",\"state\":\"PARTIAL\",\"dueCount\":0,\"verifiedCount\":0,"
       + "\"missingCount\":0,\"originRawRevised\":false,\"points\":[" + points + "],\"metrics\":{}}";
   f.jdbc.update("INSERT INTO forecast_verification_head(prediction_id,current_version_id,due_through,last_sequence) VALUES(?,?,?,1)",
       id.toString(), versionId.toString(), java.sql.Date.valueOf(TARGETS.get(4)));
   f.jdbc.update("""
     INSERT INTO forecast_verification_version(version_id,prediction_id,realization_version_id,rule_version,due_through,content_hash,evidence_json,evaluation_json,created_at)
     VALUES(?,?,?,?,?,?,?,?,CURRENT_TIMESTAMP(6))
     """, versionId.toString(), id.toString(), UUID.randomUUID().toString(), "origin-share-close-v1",
       java.sql.Date.valueOf(TARGETS.get(4)), "b".repeat(64), "{}", evaluation);
  }
  return id;
 }

 private UUID prediction(UUID user, String state, boolean hidden, String... pointStates) {
  return prediction(user, state, hidden, pointStates, TARGETS, true);
 }

 private JsonNode data(UUID owner, String day) throws Exception {
  var response = mvc.perform(get("/internal/v1/prediction-verifications/closing/" + owner + "/" + day))
      .andExpect(status().isOk()).andReturn().getResponse();
  return MAPPER.readTree(response.getContentAsString(StandardCharsets.UTF_8)).path("data");
 }

 /** 旧口径：当日已核验目标点数（保留字段 count 必须与之一致）。 */
 private long legacyCount(UUID owner, String day) {
  return f.jdbc.queryForObject("""
    SELECT COUNT(*) FROM forecast_request f
    JOIN forecast_verification_head h ON h.prediction_id=f.prediction_id
    JOIN forecast_verification_version v ON v.prediction_id=f.prediction_id AND v.version_id=h.current_version_id
    JOIN JSON_TABLE(v.evaluation_json,'$.points[*]' COLUMNS(dt DATE PATH '$.targetDate', st VARCHAR(32) PATH '$.state')) AS point_data ON TRUE
    WHERE f.user_id=? AND f.hidden=false AND f.state='SUCCEEDED' AND point_data.dt=? AND point_data.st='VERIFIED'
    """, Long.class, owner.toString(), java.sql.Date.valueOf(day));
 }

 private void seed() {
  prediction(OWNER, "SUCCEEDED", false, "VERIFIED", "VERIFIED", "VERIFIED", "VERIFIED", "VERIFIED"); // 完整
  prediction(OWNER, "SUCCEEDED", false, "VERIFIED", "WAITING", "WAITING", "WAITING", "WAITING");     // 部分
  prediction(OWNER, "SUCCEEDED", false, "MISSING", "VERIFIED", "VERIFIED", "WAITING", "WAITING");    // 当日未核验
  prediction(OWNER, "SUCCEEDED", true, "VERIFIED", "VERIFIED", "VERIFIED", "VERIFIED", "VERIFIED");  // 隐藏 → 排除
  prediction(OWNER, "FAILED", false, "VERIFIED", "VERIFIED", "VERIFIED", "VERIFIED", "VERIFIED");    // 非成功 → 排除
  prediction(OTHER, "SUCCEEDED", false, "VERIFIED", "VERIFIED", "VERIFIED", "VERIFIED", "VERIFIED"); // 他人 → 排除
  prediction(OWNER, "SUCCEEDED", false, new String[]{"VERIFIED", "VERIFIED", "VERIFIED", "VERIFIED", "VERIFIED"}, LATER, true); // 当日无目标 → 排除
  prediction(OWNER, "SUCCEEDED", false, new String[]{"VERIFIED", "VERIFIED", "VERIFIED", "VERIFIED", "VERIFIED"}, TARGETS, false); // 无核验版本 → 排除
 }

 @Test void classifiesOnlyOwnVisibleSuccessfulPredictionsWithTargetOnDay() throws Exception {
  seed();
  var before = f.jdbc.queryForObject("SELECT COUNT(*) FROM forecast_verification_version", Integer.class);
  var day22 = data(OWNER, "2026-09-22");
  assertEquals(2, day22.path("count").asInt(), "当日已核验目标点：P1+P2");
  assertEquals(1, day22.path("fullCount").asInt());
  assertEquals(1, day22.path("partialCount").asInt());
  assertEquals(1, day22.path("unverifiedCount").asInt(), "P3 当日目标 MISSING");
  assertEquals(4, day22.size(), "响应仅包含四个计数字段");
  assertEquals(legacyCount(OWNER, "2026-09-22"), day22.path("count").asLong(), "count 与原口径一致");
  assertEquals(day22.path("count").asLong(), day22.path("fullCount").asLong() + day22.path("partialCount").asLong());
  assertEquals(before, f.jdbc.queryForObject("SELECT COUNT(*) FROM forecast_verification_version", Integer.class), "不写库");

  var day23 = data(OWNER, "2026-09-23");
  assertEquals(2, day23.path("count").asInt());
  assertEquals(1, day23.path("fullCount").asInt());
  assertEquals(1, day23.path("partialCount").asInt(), "P3 当日已核验且共 2/5");
  assertEquals(1, day23.path("unverifiedCount").asInt(), "P2 当日目标 WAITING");
  assertEquals(legacyCount(OWNER, "2026-09-23"), day23.path("count").asLong());

  var day24 = data(OWNER, "2026-09-24");
  assertEquals(2, day24.path("count").asInt());
  assertEquals(1, day24.path("fullCount").asInt());
  assertEquals(1, day24.path("partialCount").asInt());
  assertEquals(1, day24.path("unverifiedCount").asInt());
  assertEquals(legacyCount(OWNER, "2026-09-24"), day24.path("count").asLong());
 }

 @Test void laterTargetsAreCountedOnlyOnTheirOwnDayAndEmptyDaysReturnZeros() throws Exception {
  seed();
  // 2026-09-29 只有 LATER 那条第 1 个目标点，整条预测 5/5 完整。
  var day29 = data(OWNER, "2026-09-29");
  assertEquals(1, day29.path("count").asInt());
  assertEquals(1, day29.path("fullCount").asInt());
  assertEquals(0, day29.path("partialCount").asInt());
  assertEquals(0, day29.path("unverifiedCount").asInt());
  assertEquals(legacyCount(OWNER, "2026-09-29"), day29.path("count").asLong());

  var empty = data(OWNER, "2026-09-21");
  assertEquals(0, empty.path("count").asInt());
  assertEquals(0, empty.path("fullCount").asInt());
  assertEquals(0, empty.path("partialCount").asInt());
  assertEquals(0, empty.path("unverifiedCount").asInt());

  var stranger = data(UUID.randomUUID(), "2026-09-22");
  assertEquals(0, stranger.path("count").asInt());
  assertEquals(0, stranger.path("unverifiedCount").asInt());
 }

 @Test void invalidDayIsRejectedAsBadRequest() throws Exception {
  mvc.perform(get("/internal/v1/prediction-verifications/closing/" + OWNER + "/not-a-day"))
      .andExpect(status().isBadRequest());
  mvc.perform(get("/internal/v1/prediction-verifications/closing/not-a-uuid/2026-09-22"))
      .andExpect(status().isBadRequest());
 }
}
