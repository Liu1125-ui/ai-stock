package com.aistock.prediction.explanation;
import com.fasterxml.jackson.databind.JsonNode;import java.util.Map;
public interface MaasClient {boolean enabled();String model();JsonNode generate(Map<String,String> facts);}
