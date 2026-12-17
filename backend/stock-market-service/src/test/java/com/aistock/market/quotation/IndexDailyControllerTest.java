package com.aistock.market.quotation;

import com.aistock.common.ApiExceptionHandler;
import com.aistock.market.ingestion.CandidateRequestFilter;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class IndexDailyControllerTest {
 private IndexDailyService service;
 private MockMvc mvc;
 @BeforeEach void setup(){
  service=mock(IndexDailyService.class);
  mvc=MockMvcBuilders.standaloneSetup(new IndexDailyController(service)).setControllerAdvice(new ApiExceptionHandler())
   .addFilters(new CandidateRequestFilter("private",4096)).build();
 }
 @Test void requiresTokenAndExactQuery()throws Exception{
  var result=new IndexDailyService.IndexDaily("CSI_300","AVAILABLE","expanded_daily",List.of(new IndexDailyService.Point("2025-10-31","100")));
  when(service.indexDaily("CSI_300",LocalDate.of(2025,10,31),LocalDate.of(2025,12,1))).thenReturn(result);
  mvc.perform(get("/internal/v1/market/index-daily").param("indexId","CSI_300").param("from","2025-10-31").param("to","2025-12-01"))
   .andExpect(status().isUnauthorized());
  mvc.perform(get("/internal/v1/market/index-daily").header("X-Service-Token","private").param("indexId","CSI_300").param("from","2025-10-31"))
   .andExpect(status().isBadRequest());
  mvc.perform(get("/internal/v1/market/index-daily").header("X-Service-Token","private").param("indexId","CSI_300").param("from","2025-10-31").param("to","2025-12-01").param("extra","x"))
   .andExpect(status().isBadRequest());
  verifyNoInteractions(service);
  mvc.perform(get("/internal/v1/market/index-daily").header("X-Service-Token","private").param("indexId","CSI_300").param("from","2025-10-31").param("to","2025-12-01"))
   .andExpect(status().isOk()).andExpect(jsonPath("$.data.state").value("AVAILABLE"))
   .andExpect(jsonPath("$.data.points[0].close").value("100"));
  verify(service).indexDaily("CSI_300",LocalDate.of(2025,10,31),LocalDate.of(2025,12,1));
 }
}
