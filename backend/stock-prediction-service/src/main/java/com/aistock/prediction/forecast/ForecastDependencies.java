package com.aistock.prediction.forecast;
import com.aistock.prediction.modelcatalog.ModelRecords.Version;
import com.fasterxml.jackson.databind.JsonNode;import java.util.UUID;
public interface ForecastDependencies {
 JsonNode prepare(String instrumentId,UUID operationId);
 default JsonNode prepare(Version model,String instrumentId,UUID operationId) {
  throw BoundedForecastHttp.error("MODEL_INPUT_INCOMPATIBLE");
 }
 default String registerAkshare(String instrumentId, UUID operationId, ForecastRecords.AkshareInputReference reference) {
  throw BoundedForecastHttp.error("MODEL_INPUT_INCOMPATIBLE");
 }
 JsonNode infer(Version model,JsonNode window);
}
