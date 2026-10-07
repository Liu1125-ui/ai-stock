package com.aistock.prediction.explanation;
import com.fasterxml.jackson.databind.JsonNode;import java.util.Map;
public interface MaasClient {boolean enabled();String model();JsonNode generate(Map<String,String> facts);default JsonNode generateAnalysis(Map<String,String> facts){throw new com.aistock.common.BusinessException("AI_NOT_CONFIGURED","AI分析调用尚未配置",org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE);}}
