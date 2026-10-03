package com.aistock.prediction.modelcatalog;
import com.aistock.common.BusinessException;
import com.fasterxml.jackson.databind.*;
import java.net.URI;
import java.net.http.*;
import java.time.Duration;
import java.util.Map;
import org.springframework.http.HttpStatus;
public final class AlgorithmArtifactInspector implements ArtifactInspector {
    private final HttpClient client=HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();
    private final URI endpoint;private final String token;private final ObjectMapper mapper;
    public AlgorithmArtifactInspector(String url,String token,ObjectMapper mapper){this.endpoint=URI.create(url).resolve("/internal/v1/model-artifacts/inspect");this.token=token;this.mapper=mapper;}
    public JsonNode inspect(String id,String hash){
        if(token.isBlank())throw unavailable();
        try{
            var request=HttpRequest.newBuilder(endpoint).timeout(Duration.ofSeconds(15)).header("X-Service-Token",token).header("Content-Type","application/json").POST(HttpRequest.BodyPublishers.ofString(ModelRecords.json(mapper,Map.of("artifactId",id,"manifestHash",hash)))).build();
            var response=client.send(request,HttpResponse.BodyHandlers.ofInputStream());
            try(var stream=response.body()){
                var bytes=stream.readNBytes(131073);if(response.statusCode()!=200||bytes.length>131072)throw unavailable();
                var body=mapper.readTree(bytes);var result=body.path("result");var manifest=result.path("manifest");
                if(!"AVAILABLE".equals(body.path("state").asText())||!result.path("inspectionOnly").asBoolean()||!id.equals(result.path("artifactId").asText())||!hash.equals(result.path("manifestHash").asText())||!manifest.path("checkpointHash").equals(result.path("checkpointHash"))||result.has("points"))throw unavailable();
                ModelRecords.checkManifest(id,manifest);return manifest;
            }
        }catch(BusinessException e){throw e;}catch(InterruptedException e){Thread.currentThread().interrupt();throw unavailable();}catch(Exception e){throw unavailable();}
    }
    private BusinessException unavailable(){return new BusinessException("MODEL_ARTIFACT_UNAVAILABLE","模型检查暂不可用，已有发布状态保留",HttpStatus.SERVICE_UNAVAILABLE);}
}
