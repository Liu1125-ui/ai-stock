package com.aistock.user.admin;

import com.aistock.common.ApiResponse;
import com.aistock.common.BusinessException;
import com.aistock.common.TraceIds;
import com.aistock.user.account.ProfileController;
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

/** Administrator-only, read-only operation audit query. */
@RestController
public class AdminAuditController {
    private final AdminUserService admins;
    public AdminAuditController(AdminUserService admins){this.admins=admins;}

    @GetMapping("/api/v1/admin/audits")
    public ApiResponse<List<AuditView>> audits(Authentication auth,
            @RequestParam MultiValueMap<String,String> query,HttpServletRequest request,HttpServletResponse response){
        response.setHeader("Cache-Control","no-store");
        var filter=AdminAuditQuery.parse(query,request);
        var owner=ProfileController.owner(auth);
        var rows=filter.targetId()==null
                ? admins.audits(owner,filter.traceId(),filter.limit())
                : admins.audits(owner,filter.traceId(),filter.targetId(),filter.limit());
        return ApiResponse.success(rows,
                TraceIds.normalize(request.getHeader("X-Trace-Id")));
    }

    /** Non-GET methods are rejected explicitly instead of falling through to a generic error. */
    @RequestMapping(value="/api/v1/admin/audits",method={RequestMethod.POST,RequestMethod.PUT,RequestMethod.PATCH,RequestMethod.DELETE})
    public ApiResponse<Void> readOnly(){
        throw new BusinessException("METHOD_NOT_ALLOWED","操作审计仅支持 GET 查询",HttpStatus.METHOD_NOT_ALLOWED);
    }
}
