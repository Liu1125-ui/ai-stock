package com.aistock.user.alert;

import com.aistock.common.ApiExceptionHandler;
import com.aistock.user.alert.ClosingSimulationService.Snapshot;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.LocalDate;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** 内部只读接口契约：令牌认证、精确 query、字段白名单、无缓存与数据库失败不泄露。 */
class ClosingSimulationControllerTest {
 private static final UUID OWNER = UUID.fromString("11111111-1111-1111-1111-111111111111");
 private static final String DAY = "2026-12-15";
 private ClosingSimulationService service;
 private MockMvc mvc;

 @BeforeEach void setup() {
  service = mock(ClosingSimulationService.class);
  mvc = MockMvcBuilders.standaloneSetup(new ClosingSimulation(service))
      .setControllerAdvice(new ApiExceptionHandler())
      .addFilters(new AlertAccountTokenFilter("fixture-token", new ObjectMapper().findAndRegisterModules()))
      .build();
 }

 private String path(String owner) { return "/internal/v1/users/" + owner + "/closing-simulation"; }

 @Test void returnsSnapshotForOwnerAndDayWithNoStoreAndTrace() throws Exception {
  when(service.snapshot(OWNER.toString(), LocalDate.parse(DAY)))
      .thenReturn(new Snapshot("AVAILABLE", 1_029_980L, 609_980L, 420_000L, 2.998, 9_990L, 0L, ""));
  mvc.perform(get(path(OWNER.toString())).param("day", DAY)
        .header("X-Service-Token", "fixture-token").header("X-Trace-Id", "trace-0001"))
      .andExpect(status().isOk())
      .andExpect(header().string("Cache-Control", "no-store"))
      .andExpect(jsonPath("$.code").value("OK"))
      .andExpect(jsonPath("$.traceId").value("trace-0001"))
      .andExpect(jsonPath("$.data.state").value("AVAILABLE"))
      .andExpect(jsonPath("$.data.equityFen").value(1029980))
      .andExpect(jsonPath("$.data.cashFen").value(609980))
      .andExpect(jsonPath("$.data.marketValueFen").value(420000))
      .andExpect(jsonPath("$.data.returnPercent").value(2.998))
      .andExpect(jsonPath("$.data.realizedFen").value(9990))
      .andExpect(jsonPath("$.data.netFlowFen").value(0))
      .andExpect(jsonPath("$.data.reason").value(""));
  verify(service, times(1)).snapshot(OWNER.toString(), LocalDate.parse(DAY));
 }

 @Test void normalizesUppercaseOwnerBeforeQuerying() throws Exception {
  when(service.snapshot(OWNER.toString(), LocalDate.parse(DAY)))
      .thenReturn(new Snapshot("NO_INITIAL_CASH", null, null, null, null, null, 0L, "尚未设置模拟初始资金"));
  mvc.perform(get(path(OWNER.toString().toUpperCase())).param("day", DAY).header("X-Service-Token", "fixture-token"))
      .andExpect(status().isOk())
      .andExpect(jsonPath("$.data.state").value("NO_INITIAL_CASH"))
      .andExpect(jsonPath("$.data.equityFen").doesNotExist())
      .andExpect(jsonPath("$.data.reason").value("尚未设置模拟初始资金"));
  verify(service, times(1)).snapshot(OWNER.toString(), LocalDate.parse(DAY));
 }

 @Test void tokenIsRequiredBeforeValidationAndDuplicateHeadersAreRejected() throws Exception {
  for (var suffix : new String[]{"/closing-simulation?day=" + DAY, "/closing-simulation"}) {
   mvc.perform(get("/internal/v1/users/" + OWNER + suffix)).andExpect(status().isUnauthorized());
   mvc.perform(get("/internal/v1/users/" + OWNER + suffix).header("X-Service-Token", "fixture-token", "fixture-token"))
       .andExpect(status().isUnauthorized());
   mvc.perform(get("/internal/v1/users/" + OWNER + suffix).header("X-Service-Token", "wrong"))
       .andExpect(status().isUnauthorized());
  }
  mvc.perform(get("/internal/v1/users/bad/closing-simulation?day=" + DAY)).andExpect(status().isUnauthorized());
  verifyNoInteractions(service);
 }

 @Test void invalidOwnerOrDayFailsClosedWithoutCallingService() throws Exception {
  for (var url : new String[]{
      "/internal/v1/users/bad/closing-simulation?day=" + DAY,
      "/internal/v1/users/" + OWNER + "/closing-simulation",
      "/internal/v1/users/" + OWNER + "/closing-simulation?day=",
      "/internal/v1/users/" + OWNER + "/closing-simulation?day=2026-1-1",
      "/internal/v1/users/" + OWNER + "/closing-simulation?day=2026-02-30",
      "/internal/v1/users/" + OWNER + "/closing-simulation?day=2026-12-15&day=2026-12-16",
      "/internal/v1/users/" + OWNER + "/closing-simulation?day=" + DAY + "&owner=forged",
      "/internal/v1/users/" + OWNER + "/closing-simulation?day=" + DAY + "&extra=1"}) {
   mvc.perform(get(url).header("X-Service-Token", "fixture-token"))
       .andExpect(status().isBadRequest())
       .andExpect(header().string("Cache-Control", "no-store"))
       .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
  }
  verifyNoInteractions(service);
 }

 @Test void databaseFailureReturns503WithoutLeakingDetails() throws Exception {
  when(service.snapshot(OWNER.toString(), LocalDate.parse(DAY)))
      .thenThrow(new DataAccessResourceFailureException("private sql and holdings"));
  mvc.perform(get(path(OWNER.toString())).param("day", DAY).header("X-Service-Token", "fixture-token"))
      .andExpect(status().isServiceUnavailable())
      .andExpect(header().string("Cache-Control", "no-store"))
      .andExpect(jsonPath("$.code").value("CLOSING_SIMULATION_UNAVAILABLE"))
      .andExpect(content().string(not(containsString("private sql"))))
      .andExpect(content().string(not(containsString("holdings"))));
 }
}
