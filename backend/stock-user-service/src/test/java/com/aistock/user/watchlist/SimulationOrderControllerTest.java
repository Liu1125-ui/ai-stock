package com.aistock.user.watchlist;

import com.aistock.common.ApiExceptionHandler;
import com.aistock.user.session.Identity;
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

class SimulationOrderControllerTest {
 private final ObjectMapper json=new ObjectMapper().findAndRegisterModules().disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
 private final Identity identity=new Identity(UUID.fromString("11111111-1111-1111-1111-111111111111"),"USER",false,1);
 private final UsernamePasswordAuthenticationToken token=new UsernamePasswordAuthenticationToken(identity,null,List.of());
 private final UUID orderId=UUID.fromString("22222222-2222-2222-2222-222222222222");
 private SimulationOrders orders;
 private MockMvc mvc;

 private SimulationOrders.Order order(){
  return new SimulationOrders.Order(orderId.toString(),"SH600030",1,100,1000,501,100_501L,"PENDING","WAITING_CALENDAR","等待交易日历确认下一交易日",
    LocalDate.of(2026,12,16),null,null,null,null,null,Instant.parse("2026-12-16T02:00:00Z"),Instant.parse("2026-12-16T02:00:00Z"));
 }
 @BeforeEach void setup(){
  orders=mock(SimulationOrders.class);
  mvc=MockMvcBuilders.standaloneSetup(new SimulationOrderController(orders,json))
    .setControllerAdvice(new ApiExceptionHandler())
    .setMessageConverters(new MappingJackson2HttpMessageConverter(json))
    .setCustomArgumentResolvers(new HandlerMethodArgumentResolver(){
     @Override public boolean supportsParameter(MethodParameter parameter){return Authentication.class.isAssignableFrom(parameter.getParameterType());}
     @Override public Object resolveArgument(MethodParameter parameter,ModelAndViewContainer container,NativeWebRequest request,WebDataBinderFactory binder){return request.getUserPrincipal();}
    }).build();
 }
 @Test void listsOwnOrdersWithStableFields()throws Exception{
  doReturn(List.of(order())).when(orders).list(any());
  mvc.perform(get("/api/v1/users/me/simulation-orders").principal(token))
    .andExpect(status().isOk())
    .andExpect(jsonPath("$.data[0].orderId").value(orderId.toString()))
    .andExpect(jsonPath("$.data[0].instrumentId").value("SH600030"))
    .andExpect(jsonPath("$.data[0].status").value("PENDING"))
    .andExpect(jsonPath("$.data[0].targetDate").value(org.hamcrest.Matchers.nullValue()))
    .andExpect(jsonPath("$.data[0].submittedDate").value("2026-12-16"))
    .andExpect(jsonPath("$.data[0].reserveCashFen").value(100501))
    .andExpect(jsonPath("$.data[0].createdAt").value("2026-12-16T02:00:00Z"));
  mvc.perform(get("/api/v1/users/me/simulation-orders")).andExpect(status().isUnauthorized());
 }
 @Test void submitsOrderWithStrictBody()throws Exception{
  doReturn(order()).when(orders).submit(eq(token),any());
  var body="{\"orderId\":\""+orderId+"\",\"instrumentId\":\"SH600030\",\"side\":1,\"qty\":100,\"limitPriceFen\":1000}";
  mvc.perform(post("/api/v1/users/me/simulation-orders").principal(token).contentType(MediaType.APPLICATION_JSON).content(body))
    .andExpect(status().isOk()).andExpect(jsonPath("$.data.orderId").value(orderId.toString()));
  var captor=ArgumentCaptor.forClass(SimulationOrders.OrderInput.class);
  verify(orders).submit(eq(token),captor.capture());
  assertEquals(new SimulationOrders.OrderInput(orderId,"SH600030",1,100,1000),captor.getValue());
 }
 @Test void acceptsOptionalPredictionLinkOnOrderSubmit()throws Exception{
  String predId="33333333-3333-3333-3333-333333333333";
  doReturn(order()).when(orders).submit(eq(token),any());
  var body="{\"orderId\":\""+orderId+"\",\"instrumentId\":\"SH600030\",\"side\":1,\"qty\":100,\"limitPriceFen\":1000,\"predictionId\":\""+predId+"\",\"predictionReason\":\"参考五日预测\"}";
  mvc.perform(post("/api/v1/users/me/simulation-orders").principal(token).contentType(MediaType.APPLICATION_JSON).content(body))
    .andExpect(status().isOk());
  var captor=ArgumentCaptor.forClass(SimulationOrders.OrderInput.class);
  verify(orders).submit(eq(token),captor.capture());
  assertEquals(new SimulationOrders.OrderInput(orderId,"SH600030",1,100,1000,predId,"参考五日预测"),captor.getValue());
 }
 @Test void rejectsMalformedOrUnexpectedFieldsWithoutCallingService()throws Exception{
  String valid="\"orderId\":\""+orderId+"\",\"instrumentId\":\"SH600030\",\"side\":1,\"qty\":100,\"limitPriceFen\":1000";
  for(String body:List.of(
    "{"+valid+",\"extra\":1}",
    "{\"orderId\":\""+orderId+"\",\"instrumentId\":\"SH600030\",\"side\":0,\"qty\":100,\"limitPriceFen\":1000}",
    "{\"orderId\":\""+orderId+"\",\"instrumentId\":\"SH600030\",\"side\":1,\"qty\":0,\"limitPriceFen\":1000}",
    "{\"orderId\":\""+orderId+"\",\"instrumentId\":\"SH600030\",\"side\":1,\"qty\":100,\"limitPriceFen\":0}",
    "{\"orderId\":\"bad\",\"instrumentId\":\"SH600030\",\"side\":1,\"qty\":100,\"limitPriceFen\":1000}",
    "{"+valid+"} trailing",
    "{"+valid+","+valid+"}")){
   mvc.perform(post("/api/v1/users/me/simulation-orders").principal(token).contentType(MediaType.APPLICATION_JSON).content(body))
     .andExpect(status().isBadRequest());
  }
  mvc.perform(post("/api/v1/users/me/simulation-orders").principal(token).queryParam("userId","x").contentType(MediaType.APPLICATION_JSON).content("{"+valid+"}"))
    .andExpect(status().isBadRequest());
  verify(orders,never()).submit(any(),any());
 }
 @Test void cancelsAndSettlesOwnOrders()throws Exception{
  var cancelled=new SimulationOrders.Order(orderId.toString(),"SH600030",1,100,1000,501,100_501L,"CANCELLED","USER_CANCELLED","用户撤销，冻结金额或股份已释放",
    LocalDate.of(2026,12,16),null,null,null,null,null,Instant.parse("2026-12-16T02:00:00Z"),Instant.parse("2026-12-16T02:05:00Z"));
  doReturn(cancelled).when(orders).cancel(eq(token),eq(orderId));
  mvc.perform(post("/api/v1/users/me/simulation-orders/cancel").principal(token).contentType(MediaType.APPLICATION_JSON).content("{\"orderId\":\""+orderId+"\"}"))
    .andExpect(status().isOk()).andExpect(jsonPath("$.data.status").value("CANCELLED"));
  mvc.perform(post("/api/v1/users/me/simulation-orders/cancel").principal(token).contentType(MediaType.APPLICATION_JSON).content("{}"))
    .andExpect(status().isBadRequest());
  doReturn(List.of(cancelled)).when(orders).settleMine(token);
  mvc.perform(post("/api/v1/users/me/simulation-orders/settle").principal(token))
    .andExpect(status().isOk()).andExpect(jsonPath("$.data[0].status").value("CANCELLED"));
  mvc.perform(post("/api/v1/users/me/simulation-orders/settle").principal(token).queryParam("x","1"))
    .andExpect(status().isBadRequest());
  var converted=new SimulationOrders.Order(orderId.toString(),"SH600030",1,100,1000,501,100_501L,"PENDING","INTRADAY_WAITING_QUOTE","已由次日开盘委托转为盘中买入，等待转换后的有效卖一报价",
    LocalDate.of(2026,12,15),LocalDate.of(2026,12,16),null,null,null,null,Instant.parse("2026-12-15T14:00:00Z"),Instant.parse("2026-12-16T05:10:00Z"),
    Instant.parse("2026-12-16T07:00:00Z"),BoardLotRules.RULE_VERSION_V2,null,null,null,null,null,null,null,null,null,null,
    true,"NEXT_OPEN",Instant.parse("2026-12-16T05:10:00Z"));
  doReturn(converted).when(orders).convertToIntraday(eq(token),eq(orderId));
  mvc.perform(post("/api/v1/users/me/simulation-orders/convert-intraday").principal(token).contentType(MediaType.APPLICATION_JSON).content("{\"orderId\":\""+orderId+"\"}"))
    .andExpect(status().isOk())
    .andExpect(jsonPath("$.data.intradayOrder").value(true))
    .andExpect(jsonPath("$.data.convertedFromMode").value("NEXT_OPEN"))
    .andExpect(jsonPath("$.data.convertedToIntradayAt").value("2026-12-16T05:10:00Z"));
  mvc.perform(post("/api/v1/users/me/simulation-orders/convert-intraday").principal(token).contentType(MediaType.APPLICATION_JSON).content("{}"))
    .andExpect(status().isBadRequest());
  mvc.perform(post("/api/v1/users/me/simulation-orders/convert-intraday").contentType(MediaType.APPLICATION_JSON).content("{\"orderId\":\""+orderId+"\"}"))
    .andExpect(status().isUnauthorized());
 }
}
