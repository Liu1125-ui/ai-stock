package com.aistock.prediction.statistics;
import com.aistock.common.*;
import com.aistock.common.statistics.*;
import com.aistock.prediction.modelcatalog.ModelRecords.Actor;
import jakarta.servlet.http.HttpServletRequest;
import java.time.Clock;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.*;
/** Admin-only read of AI usage metadata. Window validation and default (30 days) match the other admin statistics. */
@RestController public class AiUsageStatisticsController {
    private static final int DEFAULT_DAYS = 30;
    private final AiUsageStatisticsRepository repository;private final Clock clock;
    public AiUsageStatisticsController(AiUsageStatisticsRepository repository,Clock clock){this.repository=repository;this.clock=clock;}
    @GetMapping("/api/v1/admin/statistics/ai-usage") public ApiResponse<AiUsageStatisticsRecords.AiUsageSummary> summary(@RequestParam MultiValueMap<String,String> q,Authentication auth,HttpServletRequest r){
        if(auth==null||!(auth.getPrincipal() instanceof Actor actor))throw new BusinessException("AUTH_REQUIRED","请先登录",HttpStatus.UNAUTHORIZED);
        if(!"ADMIN".equals(actor.role()))throw new BusinessException("ACCESS_DENIED","仅管理员可以查看统计",HttpStatus.FORBIDDEN);
        return ApiResponse.success(repository.summary(window(q),clock.instant()),TraceIds.normalize(r.getHeader("X-Trace-Id")));
    }
    private StatisticsWindow window(MultiValueMap<String,String> q){
        if(q==null)throw StatisticsQuery.invalid();
        if(!q.containsKey("from")&&!q.containsKey("to")){
            if(!q.isEmpty())throw StatisticsQuery.invalid();
            var today=clock.instant().atZone(StatisticsWindow.ZONE).toLocalDate();
            var defaults=new LinkedMultiValueMap<String,String>();
            defaults.add("from",today.minusDays(DEFAULT_DAYS-1).toString());defaults.add("to",today.toString());
            return StatisticsWindow.parse(defaults,clock);
        }
        return StatisticsWindow.parse(q,clock);
    }
}
