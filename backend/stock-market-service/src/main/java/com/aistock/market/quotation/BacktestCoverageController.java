package com.aistock.market.quotation;

import com.aistock.common.ApiResponse;
import com.aistock.common.BusinessException;
import com.aistock.common.TraceIds;
import jakarta.servlet.http.HttpServletRequest;
import java.time.LocalDate;
import java.util.Set;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 内部只读回测覆盖披露：按指定 RAW 版本查询，省略版本仅用于查看当前覆盖，服务令牌由 CandidateRequestFilter 校验。 */
@RestController
public class BacktestCoverageController {
    private final BacktestCoverageService service;

    public BacktestCoverageController(BacktestCoverageService service){
        this.service=service;
    }

    @GetMapping("/internal/v1/market/backtest-coverage")
    public ApiResponse<BacktestCoverageService.Coverage> coverage(@RequestParam(required=false)String instrumentId,
            @RequestParam(required=false)String from,@RequestParam(required=false)String to,
            @RequestParam(required=false)String dataVersionId,
            HttpServletRequest request,@RequestHeader(value="X-Trace-Id",required=false)String trace){
        var names=request.getParameterMap().keySet();
        if(!(names.equals(Set.of("instrumentId","from","to"))||names.equals(Set.of("instrumentId","from","to","dataVersionId")))
                ||request.getParameterMap().values().stream().anyMatch(values->values.length!=1))
            throw new BusinessException("VALIDATION_FAILED","backtest-coverage 查询参数须为 instrumentId、from、to，可指定 dataVersionId",
                    HttpStatus.BAD_REQUEST);
        LocalDate start,end;
        try{start=LocalDate.parse(from);end=LocalDate.parse(to);}catch(RuntimeException error){
            throw new BusinessException("VALIDATION_FAILED","请输入有效的起止日期",HttpStatus.BAD_REQUEST);
        }
        return ApiResponse.success((dataVersionId==null?service.coverage(instrumentId,start,end):service.coverage(instrumentId,start,end,dataVersionId)),TraceIds.normalize(trace));
    }
}
