package com.aistock.prediction.modelcatalog;
import com.aistock.common.BusinessException;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.*;
import org.springframework.http.HttpStatus;
public final class ModelRecords {
    private ModelRecords(){}
    public static final String SCOPE="TRANSFORMER_60_5_V1";
    public static final String ID="transformer-s3-2023-seed(42|43|44)(?:-[a-f0-9]{16})?";
    public record Evaluation(String sourceHash,String scope,int seed,int validationYear,String validationMae,String validationBaselineMae,String mae2025,String mae2026,String direction2026){}
    public record PublicationDescriptor(UUID modelId,String artifactId,String manifestHash,String checkpointHash,long publicationRevision){}
    public record Registration(String artifactId,String manifestHash,Evaluation evaluation){}
    public record Version(UUID modelId,String artifactId,String manifestHash,String checkpointHash,String state,long revision,boolean everPublished,String registrationHash,JsonNode manifest,Evaluation evaluation,Instant createdAt){}
    public record Head(String scope,UUID currentModelId,long revision){}
    public record Actor(UUID userId,String role){}
    public record ActionInput(UUID operationId,Long expectedRevision,Long expectedHeadRevision,String reason,Boolean researchLimitationsAcknowledged){}
    public record ActionResult(Version model,Head head,UUID eventId){}
    public record Event(UUID eventId,UUID operationId,UUID actorId,UUID modelId,String action,String reason,Instant createdAt){}
    public record Operation(UUID actorId,String requestHash,ActionResult result){}
    public static BusinessException invalid(){return new BusinessException("MODEL_REGISTRATION_INVALID","模型登记参数不正确",HttpStatus.BAD_REQUEST);}
    public static BusinessException conflict(String code){return new BusinessException(code,"模型或推荐状态已变化，请刷新后重试",HttpStatus.CONFLICT);}
    public static void validate(Registration r){
        if(r==null||r.artifactId()==null||!r.artifactId().matches(ID)||!hash(r.manifestHash())||r.evaluation()==null)throw invalid();
        var e=r.evaluation();if(!hash(e.sourceHash())||!"RETROSPECTIVE_DEVELOPMENT".equals(e.scope())||e.validationYear()!=2024||!r.artifactId().startsWith("transformer-s3-2023-seed"+e.seed())||!Set.of(42,43,44).contains(e.seed()))throw invalid();
        for(var n:Arrays.asList(e.validationMae(),e.validationBaselineMae(),e.mae2025(),e.mae2026()))metric(n,10);
        if(metric(e.validationBaselineMae(),10).signum()==0)throw invalid();metric(e.direction2026(),1);
    }
    private static BigDecimal metric(String v,int max){
        if(v==null||v.length()>18||!v.matches("[0-9]+(?:\\.[0-9]{1,12})?"))throw invalid();
        var n=new BigDecimal(v);if(n.compareTo(BigDecimal.valueOf(max))>0)throw invalid();return n;
    }
    public static boolean hash(String h){return h!=null&&h.matches("[a-f0-9]{64}");}
    public static void checkManifest(String id,JsonNode m){
        var expected=new ObjectMapper().valueToTree(List.of("SH600030","SH600276","SZ000002"));
        var features=new ObjectMapper().valueToTree(List.of("open","high","low","close","vwap","volume"));
        boolean valid=m!=null&&m.isObject()&&m.path("schemaVersion").asInt()==1&&id.equals(m.path("artifactId").asText())&&"CANDIDATE".equals(m.path("status").asText())&&hash(m.path("checkpointHash").asText())&&m.path("config").path("seq_len").asInt()==60&&m.path("config").path("label_len").asInt()==30&&m.path("config").path("pred_len").asInt()==5&&m.path("config").path("enc_in").asInt()==6&&m.path("config").path("dec_in").asInt()==6&&m.path("config").path("c_out").asInt()==1&&expected.equals(m.path("instruments"))&&features.equals(m.path("features"))&&"2023-12-31".equals(m.path("trainingCutoff").asText())&&"baostock-six-price-volume-v1".equals(m.path("featureDefinition").asText())&&"baostock-backward-close-over-raw-v1".equals(m.path("sourceDefinition").asText())&&"adjusted-close-relative-origin-v1".equals(m.path("targetDefinition").asText());
        if(!valid)throw new BusinessException("MODEL_ARTIFACT_INCOMPATIBLE","模型制品或特征契约不匹配",HttpStatus.CONFLICT);
    }
    private static JsonNode sorted(JsonNode n){
        if(n.isObject()){var out=JsonNodeFactory.instance.objectNode();var keys=new TreeSet<String>();n.fieldNames().forEachRemaining(keys::add);keys.forEach(k->out.set(k,sorted(n.get(k))));return out;}
        if(n.isArray()){var out=JsonNodeFactory.instance.arrayNode();n.forEach(v->out.add(sorted(v)));return out;}return n;
    }
    public static String json(ObjectMapper mapper,Object value){try{return mapper.writeValueAsString(sorted(mapper.valueToTree(value)));}catch(Exception e){throw new BusinessException("MODEL_METADATA_INVALID","模型记录暂不可用",HttpStatus.INTERNAL_SERVER_ERROR);}}
    public static String digest(ObjectMapper mapper,Object value){try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(json(mapper,value).getBytes(StandardCharsets.UTF_8)));}catch(java.security.NoSuchAlgorithmException e){throw new IllegalStateException(e);}}
}
