package com.aistock.market.quotation;

import com.aistock.common.ApiExceptionHandler;
import com.aistock.market.ingestion.CandidateRequestFilter;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class RawDailyControllerTest {
 private RawDailyService service;
 private MockMvc mvc;
 @BeforeEach void setup(){
  service=mock(RawDailyService.class);
  mvc=MockMvcBuilders.standaloneSetup(new RawDailyController(service)).setControllerAdvice(new ApiExceptionHandler())
   .addFilters(new CandidateRequestFilter("private",4096)).build();
 }
 @Test void requiresServiceTokenAndExactQueryThenReturnsRawBars()throws Exception{
  var result=new RawDailyService.RawDaily("SH600030","AVAILABLE","v1",List.of(new RawDailyService.Bar("2026-06-17","10","10.5","9.8","10.2",1)));
  when(service.rawDaily("SH600030",LocalDate.of(2026,6,17),LocalDate.of(2026,6,17))).thenReturn(result);
  mvc.perform(get("/internal/v1/market/raw-daily").param("instrumentId","SH600030").param("from","2026-06-17").param("to","2026-06-17"))
   .andExpect(status().isUnauthorized());
  mvc.perform(get("/internal/v1/market/raw-daily").header("X-Service-Token","wrong").param("instrumentId","SH600030").param("from","2026-06-17").param("to","2026-06-17"))
   .andExpect(status().isUnauthorized());
  mvc.perform(get("/internal/v1/market/raw-daily").header("X-Service-Token","private").param("instrumentId","SH600030").param("from","2026-06-17").param("to","2026-06-17").param("extra","1"))
   .andExpect(status().isBadRequest());
  mvc.perform(get("/internal/v1/market/raw-daily").header("X-Service-Token","private").param("instrumentId","SH600030").param("from","2026-06-17"))
   .andExpect(status().isBadRequest());
  mvc.perform(get("/internal/v1/market/raw-daily").header("X-Service-Token","private").param("instrumentId","SH600030").param("from","not-a-date").param("to","2026-06-17"))
   .andExpect(status().isBadRequest());
  verifyNoInteractions(service);
  mvc.perform(get("/internal/v1/market/raw-daily").header("X-Service-Token","private").param("instrumentId","SH600030").param("from","2026-06-17").param("to","2026-06-17"))
   .andExpect(status().isOk()).andExpect(jsonPath("$.data.state").value("AVAILABLE"))
   .andExpect(jsonPath("$.data.bars[0].date").value("2026-06-17")).andExpect(jsonPath("$.data.bars[0].tradeStatus").value(1));
  verify(service).rawDaily("SH600030",LocalDate.of(2026,6,17),LocalDate.of(2026,6,17));
 }
 @Test void getOnlyAndServiceErrorsAreControlled()throws Exception{
  when(service.rawDaily(any(),any(),any())).thenThrow(new com.aistock.common.BusinessException("VALIDATION_FAILED","bad",org.springframework.http.HttpStatus.BAD_REQUEST));
  mvc.perform(get("/internal/v1/market/raw-daily").header("X-Service-Token","private").param("instrumentId","SH600030").param("from","2026-06-17").param("to","2026-06-17"))
   .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
 }
}
