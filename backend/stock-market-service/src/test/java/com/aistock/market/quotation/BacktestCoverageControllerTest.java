package com.aistock.market.quotation;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.aistock.common.ApiExceptionHandler;
import com.aistock.common.BusinessException;
import com.aistock.market.ingestion.CandidateRequestFilter;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

class BacktestCoverageControllerTest {
    private static final String TOKEN="private";

    private static MockMvc mvc(BacktestCoverageService service){
        return MockMvcBuilders.standaloneSetup(new BacktestCoverageController(service))
                .setControllerAdvice(new ApiExceptionHandler())
                .addFilters(new CandidateRequestFilter(TOKEN,4096)).build();
    }

    private static BacktestCoverageService.Coverage sample(){
        return new BacktestCoverageService.Coverage("SH600030","ACTIVE","SH","STOCK","2010-01-04",null,
                false,null,null,"v-1","2024-01-02","2026-12-16",true,true,120,2,"2024-01-02","2026-12-16",
                "货币金融服务","J66","证监会行业分类","2026-12-14",false,5226,5223,371,5223,12944,5946,
                List.of("偏差披露：本次为单标的路径回测，存在幸存者偏差。"));
    }

    @Test void requiresServiceTokenAndStrictParams() throws Exception{
        var service=mock(BacktestCoverageService.class);
        var mvc=mvc(service);
        mvc.perform(get("/internal/v1/market/backtest-coverage")
                        .param("instrumentId","SH600030").param("from","2026-01-05").param("to","2026-01-09"))
                .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("INTERNAL_AUTH_REQUIRED"));
        mvc.perform(get("/internal/v1/market/backtest-coverage").header("X-Service-Token","wrong")
                        .param("instrumentId","SH600030").param("from","2026-01-05").param("to","2026-01-09"))
                .andExpect(status().isUnauthorized());
        verifyNoInteractions(service);

        for(String query:List.of("", "instrumentId=SH600030&from=2026-01-05",
                "instrumentId=SH600030&from=2026-01-05&to=2026-01-09&extra=1",
                "instrumentId=SH600030&from=2026-01-05&to=2026-01-09&to=2026-01-10",
                "instrumentId=SH600030&from=bad&to=2026-01-09",
                "instrumentId=SH600030&from=2026-01-05&to=bad")){
            var request=get("/internal/v1/market/backtest-coverage").header("X-Service-Token",TOKEN);
            for(String pair:query.isEmpty()?new String[0]:query.split("&")){
                request.param(pair.substring(0,pair.indexOf('=')),pair.substring(pair.indexOf('=')+1));
            }
            mvc.perform(request).andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        }
        verifyNoInteractions(service);
    }

    @Test void passesPinnedVersionInsteadOfLookingUpLatest() throws Exception{
        var service=mock(BacktestCoverageService.class);
        var mvc=mvc(service);
        var from=LocalDate.parse("2026-01-05");
        var to=LocalDate.parse("2026-01-09");
        when(service.coverage("SH600030",from,to,"v-1")).thenReturn(sample());
        mvc.perform(get("/internal/v1/market/backtest-coverage").header("X-Service-Token",TOKEN)
                        .param("instrumentId","SH600030").param("from","2026-01-05").param("to","2026-01-09")
                        .param("dataVersionId","v-1"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.dataVersionId").value("v-1"));
        verify(service).coverage("SH600030",from,to,"v-1");
        verifyNoMoreInteractions(service);
    }

    @Test void returnsCoveragePayloadAndMapsErrors() throws Exception{
        var service=mock(BacktestCoverageService.class);
        var mvc=mvc(service);
        when(service.coverage("SH600030",LocalDate.parse("2026-01-05"),LocalDate.parse("2026-01-09")))
                .thenReturn(sample());
        mvc.perform(get("/internal/v1/market/backtest-coverage").header("X-Service-Token",TOKEN)
                        .param("instrumentId","SH600030").param("from","2026-01-05").param("to","2026-01-09"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.code").value("OK"))
                .andExpect(jsonPath("$.data.instrumentId").value("SH600030"))
                .andExpect(jsonPath("$.data.listingStatus").value("ACTIVE"))
                .andExpect(jsonPath("$.data.versionCoversRequestedStart").value(true))
                .andExpect(jsonPath("$.data.normalBarCount").value(120))
                .andExpect(jsonPath("$.data.suspendedBarCount").value(2))
                .andExpect(jsonPath("$.data.historicalIndustryAvailable").value(false))
                .andExpect(jsonPath("$.data.industrySnapshotDate").value("2026-12-14"))
                .andExpect(jsonPath("$.data.marketStockCount").value(5226))
                .andExpect(jsonPath("$.data.disclosures[0]").value("偏差披露：本次为单标的路径回测，存在幸存者偏差。"));
        // 服务层区间校验失败与证券缺失映射。
        when(service.coverage(eq("SH600030"),any(),any()))
                .thenThrow(new BusinessException("RESOURCE_NOT_FOUND","证券目录不存在该标的",HttpStatus.NOT_FOUND));
        mvc.perform(get("/internal/v1/market/backtest-coverage").header("X-Service-Token",TOKEN)
                        .param("instrumentId","SH600030").param("from","2026-01-05").param("to","2026-01-09"))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));
    }
}
