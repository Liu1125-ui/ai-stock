package com.aistock.user.watchlist;

import com.aistock.common.ApiResponse;
import java.util.List;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.*;

/** 只读调用预测服务内部接口核验本人预测引用；不写预测库。 */
@FeignClient(name="stock-prediction-service",contextId="simulationPredictionReferenceClient",url="${aistock.prediction.url:}")
public interface PredictionReferenceClient {
 record Point(int step,String targetDate,String referencePrice){}
 record Reference(String predictionId,String instrumentId,int horizon,String state,boolean hidden,String createdAt,
   String modelId,String modelArtifactId,String originDate,String originRawClose,List<Point> points){}
 @GetMapping("/internal/v1/predictions/{predictionId}")
 ApiResponse<Reference> reference(@PathVariable("predictionId")String predictionId,@RequestParam("userId")String userId,@RequestHeader("X-Service-Token")String token);
}
