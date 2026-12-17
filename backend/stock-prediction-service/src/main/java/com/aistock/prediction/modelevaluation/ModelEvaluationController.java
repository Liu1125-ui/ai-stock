package com.aistock.prediction.modelevaluation;

import com.aistock.common.ApiResponse;
import com.aistock.common.BusinessException;
import com.aistock.common.TraceIds;
import com.aistock.prediction.modelcatalog.ModelRecords;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** F 批 29/32 模型对照与适用范围：登录会话、只读、无 query。 */
@RestController
public class ModelEvaluationController {
    private final ModelEvaluationService service;

    public ModelEvaluationController(ModelEvaluationService service){this.service=service;}

    @GetMapping("/api/v1/model-evaluation/comparison")
    public ApiResponse<ModelEvaluationRecords.ComparisonView> comparison(Authentication auth,HttpServletRequest request){
        actor(auth);noQuery(request);
        return ok(service.comparison(),request);
    }

    @GetMapping("/api/v1/model-evaluation/applicability")
    public ApiResponse<ModelEvaluationRecords.ApplicabilityView> applicability(Authentication auth,HttpServletRequest request){
        actor(auth);noQuery(request);
        return ok(service.applicability(),request);
    }

    private static void actor(Authentication auth){
        if(auth==null||!auth.isAuthenticated()||!(auth.getPrincipal() instanceof ModelRecords.Actor))
            throw new BusinessException("AUTH_REQUIRED","请先登录",HttpStatus.UNAUTHORIZED);
    }
    private static void noQuery(HttpServletRequest request){
        if(!request.getParameterMap().isEmpty())
            throw new BusinessException("VALIDATION_FAILED","模型研究接口不接受查询参数",HttpStatus.BAD_REQUEST);
    }
    private static <T> ApiResponse<T> ok(T data,HttpServletRequest request){
        return ApiResponse.success(data,TraceIds.normalize(request.getHeader("X-Trace-Id")));
    }
}
