package com.aistock.market.marketlifecycle;

import com.aistock.common.ApiResponse;
import com.aistock.common.BusinessException;
import com.aistock.common.TraceIds;
import com.aistock.common.marketlifecycle.MarketLifecycleContract;
import com.aistock.market.adminquery.AdminMarketDataAccessFilter;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import com.aistock.common.marketlifecycle.MarketLifecycleAdminQuery;
import org.springframework.http.HttpStatus;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping(MarketLifecycleAdminQuery.STATE)
public final class MarketLifecycleAdminReadController {
    private final MarketLifecycleService lifecycle;

    public MarketLifecycleAdminReadController(MarketLifecycleService lifecycle) {
        this.lifecycle=lifecycle;
    }

    public record State(String instrumentId,String versionId,String useState,String revision,String cycleId,
                        long activeUses,boolean currentHead,boolean actionsReady) {}

    @GetMapping
    public ApiResponse<State> state(@PathVariable String instrumentId,@PathVariable String versionId,
        @RequestParam MultiValueMap<String,String> query,HttpServletRequest request,HttpServletResponse response) throws IOException {
        guard(instrumentId,versionId,request,response);
        MarketLifecycleAdminQuery.parse(query,false);
        var snapshot=lifecycle.snapshot(instrumentId,versionId);
        return ApiResponse.success(new State(snapshot.instrumentId(),snapshot.versionId(),snapshot.useState(),
            snapshot.revision(),snapshot.cycleId(),snapshot.activeUses(),snapshot.currentHead(),false),trace(request));
    }

    @GetMapping("/history")
    public ApiResponse<MarketLifecycleRecords.History> history(@PathVariable String instrumentId,@PathVariable String versionId,
        @RequestParam MultiValueMap<String,String> query,HttpServletRequest request,HttpServletResponse response) throws IOException {
        guard(instrumentId,versionId,request,response);
        var page=MarketLifecycleAdminQuery.parse(query,true);
        return ApiResponse.success(lifecycle.history(instrumentId,versionId,page.cursor(),page.limit()),trace(request));
    }

    private static void guard(String stock,String version,
        HttpServletRequest request,HttpServletResponse response) throws IOException {
        response.setHeader("Cache-Control","no-store");
        if(!Boolean.TRUE.equals(request.getAttribute(AdminMarketDataAccessFilter.ADMIN)))
            throw new BusinessException("ACCESS_DENIED","仅管理员可以查看版本使用状态",HttpStatus.FORBIDDEN);
        MarketLifecycleContract.instrument(stock);
        MarketLifecycleContract.id(version);
        if(request.getInputStream().read()!=-1)throw MarketLifecycleContract.invalid();
    }

    private static String trace(HttpServletRequest request) {
        return TraceIds.normalize(request.getHeader("X-Trace-Id"));
    }
}
