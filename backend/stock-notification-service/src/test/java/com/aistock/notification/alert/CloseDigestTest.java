package com.aistock.notification.alert;

import com.aistock.common.BusinessException;
import java.time.*;
import static org.junit.jupiter.api.Assertions.*;
import org.junit.jupiter.api.Test;

class CloseDigestTest {
 @Test void shanghaiNightAndCatchUp() {
  assertEquals(LocalDate.parse("2026-12-11"), CloseDigest.day(Instant.parse("2026-12-11T12:00:00Z")));
  assertEquals(LocalDate.parse("2026-12-11"), CloseDigest.day(Instant.parse("2026-12-11T23:59:00Z")));
  assertNull(CloseDigest.day(Instant.parse("2026-12-12T01:00:00Z")));
 }
 @Test void mailOnlyOnceComplete() {
  assertFalse(CloseDigest.sendable(false, true, 10, 10));
  assertFalse(CloseDigest.sendable(true, true, 9, 10));
  assertFalse(CloseDigest.sendable(true, true, 0, 0));
  assertTrue(CloseDigest.sendable(true, true, 2, 2));
 }

 private static CloseDigest.Choice choice(String body) {
  return CloseDigest.choice(ClosingDigestTestSupport.json(body));
 }
 private static void rejected(String body) {
  assertThrows(BusinessException.class, () -> choice(body), body);
 }

 @Test void requestBodyRequiresBooleansAndNewTogglesOnlyWhenEnabled() {
  var enabled = choice("{\"enabled\":true,\"mail\":false,\"simulation\":false,\"verification\":true}");
  assertTrue(enabled.enabled());
  assertFalse(enabled.mail());
  assertFalse(enabled.simulation());
  assertTrue(enabled.verification());
  // enabled=false 不要求 simulation/verification；旧请求形态保持可用。
  var disabled = choice("{\"enabled\":false,\"mail\":false}");
  assertFalse(disabled.enabled());
  assertNull(disabled.simulation());
  assertNull(disabled.verification());
  var explicit = choice("{\"enabled\":false,\"mail\":false,\"simulation\":true,\"verification\":false}");
  assertTrue(explicit.simulation());
  assertFalse(explicit.verification());
  rejected("{}");
  rejected("{\"enabled\":true,\"mail\":false}"); // enabled=true 时缺少 simulation/verification
  rejected("{\"enabled\":true,\"mail\":false,\"simulation\":true}");
  rejected("{\"enabled\":true,\"mail\":true}"); // 旧开关形态不再足以开启邮件
  rejected("{\"enabled\":false,\"mail\":true,\"simulation\":false,\"verification\":true}"); // mail 要求 enabled
  rejected("{\"enabled\":true,\"mail\":false,\"simulation\":\"true\",\"verification\":true}"); // 字符串不算布尔
  rejected("{\"enabled\":true,\"mail\":false,\"simulation\":1,\"verification\":true}");
  rejected("{\"enabled\":\"true\",\"mail\":false}");
  rejected("{\"enabled\":false,\"mail\":false,\"simulation\":\"x\"}");
  rejected("{\"enabled\":false,\"mail\":false,\"owner\":\"forged\"}"); // 未知字段
  rejected("[]");
  rejected("null");
 }

 @Test void bodyKeepsExistingFieldsAndOnlyAddsEnabledSections() {
  var day = LocalDate.parse("2026-12-15");
  var base = CloseDigest.body(day, 2, 2, 1, 1, 0, 2, null, null);
  assertEquals("2026-12-15 沪深自选已覆盖 2/2 只，上涨 1 只，下跌 1 只，平盘 0 只。价格及涨跌幅预警触发 2 条。", base);
  assertFalse(base.contains("核验"));
  assertFalse(base.contains("模拟"));

  var verification = new CloseDigest.Verification("AVAILABLE", 3, 1, 2, 1);
  var simulation = new CloseDigest.Simulation("AVAILABLE", 101000L, 1.0, 500L, 0L, "");
  var full = CloseDigest.body(day, 2, 2, 1, 1, 0, 2, verification, simulation);
  assertTrue(full.contains("当日目标已核验 3 个预测点，其中 5/5 完整 1 条、部分 2 条、未核验 1 条"));
  assertTrue(full.contains("模拟表现：总资产 1010.00 元，总收益率 1.00%，已实现盈亏 5.00 元。"));
  assertTrue(full.startsWith("2026-12-15 沪深自选已覆盖 2/2 只"));

  var unavailable = new CloseDigest.Simulation("NO_INITIAL_CASH", null, null, null, null, "尚未设置模拟初始资金");
  var degraded = CloseDigest.body(day, 2, 2, 1, 1, 0, 0, new CloseDigest.Verification("UNAVAILABLE", null, null, null, null), unavailable);
  assertTrue(degraded.contains("当日预测核验暂不可用，未纳入本次统计"));
  assertTrue(degraded.contains("模拟表现暂不可用：尚未设置模拟初始资金。"));
  assertFalse(degraded.contains("0.00%"));
  assertFalse(degraded.contains("总资产"));
  assertFalse(degraded.contains("已核验"));
 }

 @Test void amountsAndPercentAreRenderedAsYuanAndTwoDecimals() {
  assertEquals("1010.00", CloseDigest.yuan(101000));
  assertEquals("0.05", CloseDigest.yuan(5));
  assertEquals("-12.30", CloseDigest.yuan(-1230));
  assertEquals("1.00%", CloseDigest.percent(1.0));
  assertEquals("-0.33%", CloseDigest.percent(-0.3333));
  assertEquals("21.00%", CloseDigest.percent(21.0));
 }
}
