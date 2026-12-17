package com.aistock.user.watchlist;

import com.aistock.common.ApiExceptionHandler;
import com.aistock.user.session.Identity;
import com.aistock.user.watchlist.PersonalStorage.Batch;
import com.aistock.user.watchlist.PersonalStorage.PredictionRef;
import com.aistock.user.watchlist.PersonalStorage.Trade;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.core.MethodParameter;
import org.springframework.http.MediaType;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.support.WebDataBinderFactory;
import org.springframework.web.context.request.NativeWebRequest;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.method.support.ModelAndViewContainer;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class PersonalStorageControllerTest {
 private final ObjectMapper json=new ObjectMapper().findAndRegisterModules().disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
 private final Identity identity=new Identity(UUID.randomUUID(),"USER",false,1);
 private final UsernamePasswordAuthenticationToken token=new UsernamePasswordAuthenticationToken(identity,null,List.of());
 private final UUID predictionId=UUID.fromString("33333333-3333-3333-3333-333333333333");
 private final String modelId="44444444-4444-4444-4444-444444444444";
 private PersonalStorage store;
 private MockMvc mvc;

 @BeforeEach void setup(){
  store=mock(PersonalStorage.class);
  mvc=MockMvcBuilders.standaloneSetup(new PersonalStorageController(store))
    .setControllerAdvice(new ApiExceptionHandler())
    .setMessageConverters(new MappingJackson2HttpMessageConverter(json))
    .setCustomArgumentResolvers(new HandlerMethodArgumentResolver(){
     @Override public boolean supportsParameter(MethodParameter parameter){return Authentication.class.isAssignableFrom(parameter.getParameterType());}
     @Override public Object resolveArgument(MethodParameter parameter,ModelAndViewContainer container,NativeWebRequest request,WebDataBinderFactory binder){return request.getUserPrincipal();}
    }).build();
 }

 @Test void tradesExposeOptionalPredictionReferenceAndNullForUnlinkedRows()throws Exception{
  var linked=new Trade(1,"SH600030",LocalDate.of(2026,12,16),100,1010,500,"首笔",false,
    new PredictionRef(predictionId.toString(),LocalDate.of(2026,12,15),modelId,"看好后续走势",Instant.parse("2026-12-16T02:15:00Z")));
  var plain=new Trade(2,"SH600004",LocalDate.of(2026,12,16),100,1010,500,"",false);
  doReturn(List.of(linked,plain)).when(store).trades(any());
  mvc.perform(get("/api/v1/users/me/simulation-trades").principal(token))
    .andExpect(status().isOk())
    .andExpect(jsonPath("$.data[0].prediction.predictionId").value(predictionId.toString()))
    .andExpect(jsonPath("$.data[0].prediction.originDate").value("2026-12-15"))
    .andExpect(jsonPath("$.data[0].prediction.modelVersionId").value(modelId))
    .andExpect(jsonPath("$.data[0].prediction.reason").value("看好后续走势"))
    .andExpect(jsonPath("$.data[0].prediction.recordedAt").value("2026-12-16T02:15:00Z"))
    .andExpect(jsonPath("$.data[1].prediction").value(org.hamcrest.Matchers.nullValue()));
 }

 @Test void postAcceptsNestedPredictionInputAndPassesRowsToStorage()throws Exception{
  var rows=List.of(new Trade(0,"SH600030",LocalDate.of(2026,12,16),100,1010,500,"",false,
    new PredictionRef(predictionId.toString(),null,null,"看好后续走势",null)));
  doReturn(rows).when(store).append(eq(token),any());
  var body="{\"requestId\":\""+UUID.randomUUID()+"\",\"expected\":0,\"rows\":[{\"id\":\"SH600030\",\"date\":\"2026-12-16\",\"qty\":100,"
    +"\"price\":1010,\"fee\":500,\"note\":\"\",\"prediction\":{\"predictionId\":\""+predictionId+"\",\"reason\":\"看好后续走势\"}}]}";
  mvc.perform(post("/api/v1/users/me/simulation-trades").principal(token).contentType(MediaType.APPLICATION_JSON).content(body))
    .andExpect(status().isOk());
  var captor=ArgumentCaptor.forClass(Batch.class);
  verify(store).append(eq(token),captor.capture());
  var row=captor.getValue().rows().get(0);
  assertNotNull(row.prediction());
  assertEquals(predictionId.toString(),row.prediction().predictionId());
  assertEquals("看好后续走势",row.prediction().reason());
  assertNull(row.prediction().originDate());
  assertNull(row.prediction().recordedAt());
 }
}
