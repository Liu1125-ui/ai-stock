package com.aistock.market.marketlifecycle;

import com.aistock.common.ApiResponse;
import com.aistock.common.BusinessException;
import com.aistock.common.TraceIds;
import com.aistock.common.marketlifecycle.MarketLifecycleContract;
import com.aistock.market.adminquery.AdminMarketDataAccessFilter;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Set;
import java.util.regex.Pattern;
import org.springframework.http.HttpStatus;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/admin/market-data/{instrumentId}/versions/{versionId}/lifecycle")
public final class MarketLifecycleAdminReadController {
    private static final Pattern READ_PATH=Pattern.compile(
        "/api/v1/admin/market-data/(SH|SZ)[0-9]{6}/versions/[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}/lifecycle(?:/history)?");
    private final MarketLifecycleService lifecycle;

    public MarketLifecycleAdminReadController(MarketLifecycleService lifecycle) {
        this.lifecycle=lifecycle;
    }

    public static boolean readPath(String path) {
        return path!=null&&READ_PATH.matcher(path).matches();
    }

    public record State(String instrumentId,String versionId,String useState,String revision,String cycleId,
                        long activeUses,boolean currentHead,boolean actionsReady) {}

    @GetMapping
    public ApiResponse<State> state(@PathVariable String instrumentId,@PathVariable String versionId,
        @RequestParam MultiValueMap<String,String> query,HttpServletRequest request,HttpServletResponse response) throws IOException {
        guard(instrumentId,versionId,query,Set.of(),request,response);
        var snapshot=lifecycle.snapshot(instrumentId,versionId);
        return ApiResponse.success(new State(snapshot.instrumentId(),snapshot.versionId(),snapshot.useState(),
            snapshot.revision(),snapshot.cycleId(),snapshot.activeUses(),snapshot.currentHead(),false),trace(request));
    }

    @GetMapping("/history")
    public ApiResponse<MarketLifecycleRecords.History> history(@PathVariable String instrumentId,@PathVariable String versionId,
        @RequestParam MultiValueMap<String,String> query,HttpServletRequest request,HttpServletResponse response) throws IOException {
        guard(instrumentId,versionId,query,Set.of("cursor","limit"),request,response);
        String cursor=query.getFirst("cursor"),limit=query.getFirst("limit");
        if(cursor!=null)MarketLifecycleContract.id(cursor);
        if(limit!=null&&!limit.matches("[1-9]|1[0-9]|20"))throw MarketLifecycleContract.invalid();
        return ApiResponse.success(lifecycle.history(instrumentId,versionId,cursor,limit==null?20:Integer.parseInt(limit)),trace(request));
    }

    private static void guard(String stock,String version,MultiValueMap<String,String> query,Set<String> keys,
        HttpServletRequest request,HttpServletResponse response) throws IOException {
        response.setHeader("Cache-Control","no-store");
        if(!Boolean.TRUE.equals(request.getAttribute(AdminMarketDataAccessFilter.ADMIN)))
            throw new BusinessException("ACCESS_DENIED","仅管理员可以查看版本使用状态",HttpStatus.FORBIDDEN);
        MarketLifecycleContract.instrument(stock);
        MarketLifecycleContract.id(version);
        if(!keys.containsAll(query.keySet())||query.values().stream().anyMatch(values->values.size()!=1)
            ||request.getInputStream().read()!=-1)throw MarketLifecycleContract.invalid();
    }

    private static String trace(HttpServletRequest request) {
        return TraceIds.normalize(request.getHeader("X-Trace-Id"));
    }
}
