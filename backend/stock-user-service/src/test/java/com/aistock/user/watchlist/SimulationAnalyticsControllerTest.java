package com.aistock.user.watchlist;

import com.aistock.common.ApiExceptionHandler;
import com.aistock.user.session.Identity;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.core.MethodParameter;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.support.WebDataBinderFactory;
import org.springframework.web.context.request.NativeWebRequest;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.method.support.ModelAndViewContainer;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class SimulationAnalyticsControllerTest {
 private final Identity identity=new Identity(UUID.randomUUID(),"USER",false,1);
 private final UsernamePasswordAuthenticationToken token=new UsernamePasswordAuthenticationToken(identity,null,List.of());
 private SimulationMarketHistoryService service;
 private MockMvc mvc;
 @BeforeEach void setup(){
  service=mock(SimulationMarketHistoryService.class);
  mvc=MockMvcBuilders.standaloneSetup(new SimulationAnalyticsController(service)).setControllerAdvice(new ApiExceptionHandler())
   .setCustomArgumentResolvers(new HandlerMethodArgumentResolver(){
    @Override public boolean supportsParameter(MethodParameter parameter){return Authentication.class.isAssignableFrom(parameter.getParameterType());}
    @Override public Object resolveArgument(MethodParameter parameter,ModelAndViewContainer container,NativeWebRequest request,WebDataBinderFactory binder){return request.getUserPrincipal();}
   }).build();
 }
 @Test void returnsOwnerHistoryAndRejectsQueriesAndMissingAuth()throws Exception{
  var history=new SimulationMarketHistoryService.MarketHistory("2025-05-07","2026-12-16",Map.of(),
   new SimulationMarketHistoryService.BenchmarkSeries("CSI_300","NO_DATA","none",List.of()),List.of());
  when(service.history(token)).thenReturn(history);
  mvc.perform(get("/api/v1/users/me/simulation-market-history").principal(token))
   .andExpect(status().isOk()).andExpect(jsonPath("$.data.from").value("2025-05-07"));
  verify(service).history(token);
  mvc.perform(get("/api/v1/users/me/simulation-market-history").principal(token).param("from","2020-01-01")).andExpect(status().isBadRequest());
  mvc.perform(get("/api/v1/users/me/simulation-market-history")).andExpect(status().isUnauthorized());
  verifyNoMoreInteractions(service);
 }
}
