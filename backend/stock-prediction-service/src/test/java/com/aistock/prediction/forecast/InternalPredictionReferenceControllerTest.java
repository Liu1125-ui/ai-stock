package com.aistock.prediction.forecast;

import com.aistock.common.ApiExceptionHandler;
import com.aistock.prediction.security.ModelRequestFilter;
import com.aistock.prediction.security.SecurityErrorWriter;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class InternalPredictionReferenceControllerTest {
 private static final String TOKEN="private-test";
 private static final String USER="11111111-1111-1111-1111-111111111111";
 private static final UUID PREDICTION=UUID.fromString("33333333-3333-3333-3333-333333333333");
 private static final UUID MODEL=UUID.fromString("44444444-4444-4444-4444-444444444444");
 private final ForecastRepository records=mock(ForecastRepository.class);
 private final ObjectMapper mapper=new ObjectMapper().findAndRegisterModules();
 private MockMvc mvc;

 @BeforeEach void setup(){
  mvc=MockMvcBuilders.standaloneSetup(new InternalPredictionReferenceController(records))
    .setControllerAdvice(new ApiExceptionHandler())
    .addFilters(new ModelRequestFilter(TOKEN,new SecurityErrorWriter(mapper))).build();
 }
 private ForecastRecords.Record record(String state,boolean hidden,String snapshotJson){
  try{
   var model=mapper.readTree("{\"artifactId\":\"transformer-s3-test\"}");
   var snapshot=snapshotJson==null?null:mapper.readTree(snapshotJson);
   return new ForecastRecords.Record(PREDICTION,UUID.randomUUID(),MODEL,"SH600030",5,state,state.equals("FAILED")?"MODEL_INPUT_INCOMPATIBLE":null,
     model,snapshot,hidden,Instant.parse("2026-12-16T01:30:00Z"),Instant.parse("2026-12-16T01:33:00Z"));
  }catch(java.io.IOException error){throw new RuntimeException(error);}
 }
 private static String snapshot(){
  var points=new StringBuilder();
  for(int i=1;i<=5;i++){
   if(i>1)points.append(',');
   points.append("{\"step\":").append(i).append(",\"targetDate\":\"2026-12-").append(15+i).append("\",\"ratio\":\"1.01\",\"referencePrice\":\"10.10").append(i).append("\"}");
  }
  return "{\"input\":{\"instrumentId\":\"SH600030\",\"originDate\":\"2026-12-15\",\"originRawClose\":\"10.000000\"},\"prediction\":{\"points\":["+points+"]}}";
 }
 @Test void requiresServiceTokenBeforeReading()throws Exception{
  mvc.perform(get("/internal/v1/predictions/"+PREDICTION).param("userId",USER))
    .andExpect(status().isUnauthorized());
  verifyNoInteractions(records);
 }
 @Test void returnsOwnerScopedReferenceWithOriginAndPoints()throws Exception{
  when(records.findOwnedForReference(UUID.fromString(USER),PREDICTION)).thenReturn(Optional.of(record("SUCCEEDED",false,snapshot())));
  mvc.perform(get("/internal/v1/predictions/"+PREDICTION).param("userId",USER).header("X-Service-Token",TOKEN))
    .andExpect(status().isOk())
    .andExpect(jsonPath("$.code").value("OK"))
    .andExpect(jsonPath("$.data.predictionId").value(PREDICTION.toString()))
    .andExpect(jsonPath("$.data.instrumentId").value("SH600030"))
    .andExpect(jsonPath("$.data.state").value("SUCCEEDED"))
    .andExpect(jsonPath("$.data.hidden").value(false))
    .andExpect(jsonPath("$.data.createdAt").value("2026-12-16T01:30:00Z"))
    .andExpect(jsonPath("$.data.modelId").value(MODEL.toString()))
    .andExpect(jsonPath("$.data.modelArtifactId").value("transformer-s3-test"))
    .andExpect(jsonPath("$.data.originDate").value("2026-12-15"))
    .andExpect(jsonPath("$.data.originRawClose").value("10.000000"))
    .andExpect(jsonPath("$.data.points.length()").value(5))
    .andExpect(jsonPath("$.data.points[0].step").value(1))
    .andExpect(jsonPath("$.data.points[0].targetDate").value("2026-12-16"))
    .andExpect(jsonPath("$.data.points[0].referencePrice").value("10.101"));
  verify(records).findOwnedForReference(UUID.fromString(USER),PREDICTION);
  verifyNoMoreInteractions(records);
 }
 @Test void otherUsersOrMissingRecordsAreNotFound()throws Exception{
  when(records.findOwnedForReference(UUID.fromString(USER),PREDICTION)).thenReturn(Optional.empty());
  mvc.perform(get("/internal/v1/predictions/"+PREDICTION).param("userId",USER).header("X-Service-Token",TOKEN))
    .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));
 }
 @Test void rejectsBadParametersWithoutQuerying()throws Exception{
  mvc.perform(get("/internal/v1/predictions/not-a-uuid").param("userId",USER).header("X-Service-Token",TOKEN)).andExpect(status().isBadRequest());
  mvc.perform(get("/internal/v1/predictions/"+PREDICTION).param("userId","x").header("X-Service-Token",TOKEN)).andExpect(status().isBadRequest());
  mvc.perform(get("/internal/v1/predictions/"+PREDICTION).header("X-Service-Token",TOKEN)).andExpect(status().isBadRequest());
  mvc.perform(get("/internal/v1/predictions/"+PREDICTION).param("userId",USER).param("extra","1").header("X-Service-Token",TOKEN)).andExpect(status().isBadRequest());
  mvc.perform(get("/internal/v1/predictions/"+PREDICTION).param("userId",USER).param("userId",USER).header("X-Service-Token",TOKEN)).andExpect(status().isBadRequest());
  verifyNoInteractions(records);
 }
 @Test void runningOrMalformedSnapshotsExposeNoReferenceData()throws Exception{
  when(records.findOwnedForReference(UUID.fromString(USER),PREDICTION)).thenReturn(Optional.of(record("RUNNING",false,null)));
  mvc.perform(get("/internal/v1/predictions/"+PREDICTION).param("userId",USER).header("X-Service-Token",TOKEN))
    .andExpect(status().isOk())
    .andExpect(jsonPath("$.data.state").value("RUNNING"))
    .andExpect(jsonPath("$.data.originDate").doesNotExist())
    .andExpect(jsonPath("$.data.points.length()").value(0));
  when(records.findOwnedForReference(UUID.fromString(USER),PREDICTION)).thenReturn(Optional.of(record("SUCCEEDED",false,"{\"input\":{\"originDate\":\"bad\"}}")));
  mvc.perform(get("/internal/v1/predictions/"+PREDICTION).param("userId",USER).header("X-Service-Token",TOKEN))
    .andExpect(status().isOk())
    .andExpect(jsonPath("$.data.state").value("SUCCEEDED"))
    .andExpect(jsonPath("$.data.originDate").doesNotExist())
    .andExpect(jsonPath("$.data.points.length()").value(0));
 }
 @Test void hiddenFlagIsReportedForUserServiceDecision()throws Exception{
  when(records.findOwnedForReference(UUID.fromString(USER),PREDICTION)).thenReturn(Optional.of(record("SUCCEEDED",true,snapshot())));
  mvc.perform(get("/internal/v1/predictions/"+PREDICTION).param("userId",USER).header("X-Service-Token",TOKEN))
    .andExpect(status().isOk()).andExpect(jsonPath("$.data.hidden").value(true));
 }
}
