package com.aistock.prediction.modelcatalog;

import com.aistock.common.ApiResponse;
import com.aistock.common.BusinessException;
import com.aistock.common.TraceIds;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import static com.aistock.prediction.modelcatalog.ModelRecords.ModelAudit;

/** Administrator-only, read-only model release audit query. */
@RestController
public class ModelAuditController {
    private final ModelRepository repo;
    public ModelAuditController(ModelRepository repo){this.repo=repo;}

    @GetMapping("/api/v1/admin/model-audits")
    public ApiResponse<List<ModelAudit>> audits(Authentication auth,
            @RequestParam MultiValueMap<String,String> query,HttpServletRequest request,HttpServletResponse response){
        response.setHeader("Cache-Control","no-store");
        var actor=actor(auth);
        ModelReleaseService.requireAdmin(actor);
        var filter=ModelAuditQuery.parse(query,request);
        return ApiResponse.success(repo.audits(filter.traceId(),filter.limit()),
                TraceIds.normalize(request.getHeader("X-Trace-Id")));
    }

    /** Non-GET methods are rejected explicitly instead of falling through to a generic error. */
    @RequestMapping(value="/api/v1/admin/model-audits",method={RequestMethod.POST,RequestMethod.PUT,RequestMethod.PATCH,RequestMethod.DELETE})
    public ApiResponse<Void> readOnly(){
        throw new BusinessException("METHOD_NOT_ALLOWED","模型审计仅支持 GET 查询",HttpStatus.METHOD_NOT_ALLOWED);
    }

    private ModelRecords.Actor actor(Authentication auth){
        if(auth==null||!auth.isAuthenticated()||!(auth.getPrincipal() instanceof ModelRecords.Actor actor))
            throw new BusinessException("AUTH_REQUIRED","请先登录",HttpStatus.UNAUTHORIZED);
        return actor;
    }
}
