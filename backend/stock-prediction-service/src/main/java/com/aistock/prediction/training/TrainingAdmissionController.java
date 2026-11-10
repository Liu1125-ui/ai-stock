package com.aistock.prediction.training;

import com.aistock.common.ApiResponse;
import com.aistock.common.BusinessException;
import com.aistock.common.TraceIds;
import com.aistock.common.training.TrainingSubmission;
import com.aistock.prediction.modelcatalog.ModelRecords.Actor;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.util.List;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/training-submissions")
@ConditionalOnProperty(name="aistock.training.admission-enabled",havingValue="true")
public final class TrainingAdmissionController {
    public static final String EXPERIMENT_AUTHORITY="EXPERIMENT_SUBMIT";
    private final TrainingAdmissionRepository repository;
    private final TrainingConfigurationCatalog catalog;

    public TrainingAdmissionController(TrainingAdmissionRepository repository,TrainingConfigurationCatalog catalog) {
        this.repository=repository;
        this.catalog=catalog;
    }

    public record Receipt(String requestId,List<TrainingAdmissionRepository.Item> items) {}

    @PostMapping(consumes=MediaType.APPLICATION_JSON_VALUE)
    public ApiResponse<Receipt> submit(Authentication authentication,HttpServletRequest request) throws IOException {
        var owner=actor(authentication);
        if(authentication.getAuthorities().stream().noneMatch(a->EXPERIMENT_AUTHORITY.equals(a.getAuthority())))
            throw new BusinessException("EXPERIMENT_ACCESS_DENIED","当前账号没有训练实验权限",HttpStatus.FORBIDDEN);
        if(!request.getParameterMap().isEmpty())throw invalid();
        var submission=TrainingSubmission.parse(request.getInputStream().readNBytes(2049));
        var items=repository.admit(owner.userId(),submission,catalog::find);
        return response(request,submission.requestId(),items);
    }

    @GetMapping("/{requestId}")
    public ApiResponse<Receipt> receipt(@PathVariable String requestId,Authentication authentication,
        HttpServletRequest request) throws IOException {
        var owner=actor(authentication);
        if(!request.getParameterMap().isEmpty()||request.getInputStream().read()!=-1)throw invalid();
        return response(request,requestId,repository.receipt(owner.userId(),requestId));
    }

    private static Actor actor(Authentication authentication) {
        if(authentication==null||!(authentication.getPrincipal() instanceof Actor actor)||actor.userId()==null)
            throw new BusinessException("AUTH_REQUIRED","请先登录",HttpStatus.UNAUTHORIZED);
        return actor;
    }

    private static ApiResponse<Receipt> response(HttpServletRequest request,String id,List<TrainingAdmissionRepository.Item> items) {
        return ApiResponse.success(new Receipt(id,items),TraceIds.normalize(request.getHeader("X-Trace-Id")));
    }

    private static BusinessException invalid() {
        return new BusinessException("TRAINING_REQUEST_INVALID","训练请求格式不正确",HttpStatus.BAD_REQUEST);
    }
}
