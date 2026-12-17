package com.aistock.market.refresh;

import com.aistock.common.ApiResponse;
import com.aistock.common.TraceIds;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/internal/v1/market/akshare-forecast-candidates")
public class AkshareCandidateVersionsController {
    private final AkshareCandidateVersions versions;

    private final Clock clock;
    private final int updateHour;
    private final AkshareWatchlistPreparation preparation;

    public AkshareCandidateVersionsController(AkshareCandidateVersions versions, Clock clock,
            @Value("${aistock.market.update-hour:20}") int updateHour, AkshareWatchlistPreparation preparation) {
        this.versions = versions;
        this.preparation = preparation;
        this.clock = clock;
        this.updateHour = updateHour;
    }

    @GetMapping("/current")
    public ApiResponse<AkshareCandidateVersions.CandidateVersion> current(
            @RequestParam String instrumentId,
            @RequestHeader(value = "X-Trace-Id", required = false) String trace) {
        return ApiResponse.success(versions.findCurrent(instrumentId, cutoff()), TraceIds.normalize(trace));
    }

    @GetMapping("/actual-window")
    public ApiResponse<AkshareCandidateVersions.CandidateVersion> actualWindow(
            @RequestParam String instrumentId, @RequestParam LocalDate through,
            @RequestHeader(value = "X-Trace-Id", required = false) String trace) {
        if (through.isAfter(cutoff())) {
            throw new com.aistock.common.BusinessException("AKSHARE_CANDIDATE_REFERENCE_INVALID",
                    "核验日期超过当前行情截止日期", org.springframework.http.HttpStatus.BAD_REQUEST);
        }
        return ApiResponse.success(versions.actualWindow(instrumentId,through),TraceIds.normalize(trace));
    }

    public record ActualPreparation(String instrumentId, String inputVersionId, LocalDate through, Instant leaseUntil) {}

    @PostMapping("/actual-window/prepare")
    public ApiResponse<AkshareCandidateVersions.CandidateVersion> prepareActual(@RequestBody ActualPreparation request,
            @RequestHeader(value = "X-Trace-Id", required = false) String trace) {
        if (request.through()==null || request.through().isAfter(cutoff()) || request.leaseUntil()==null) {
            throw new com.aistock.common.BusinessException("AKSHARE_CANDIDATE_REFERENCE_INVALID",
                    "核验日期或任务有效期不符合要求",org.springframework.http.HttpStatus.BAD_REQUEST);
        }
        return ApiResponse.success(preparation.prepareActual(versions, request.instrumentId(),request.inputVersionId(),
                request.through(),request.leaseUntil()),TraceIds.normalize(trace));
    }

    public record InputPublication(String instrumentId, String candidateVersionId, String sourcePayloadHash) {}

    @PostMapping("/inputs")
    public ApiResponse<AkshareCandidateVersions.InputVersion> publishInput(
            @RequestBody InputPublication request,
            @RequestHeader(value = "X-Trace-Id", required = false) String trace) {
        var input = versions.publishInput(request.instrumentId(), request.candidateVersionId(), request.sourcePayloadHash(), cutoff());
        return ApiResponse.success(input, TraceIds.normalize(trace));
    }

    @GetMapping("/inputs/{inputVersionId}")
    public ApiResponse<AkshareCandidateVersions.InputVersion> input(
            @PathVariable String inputVersionId, @RequestParam String instrumentId,
            @RequestHeader(value = "X-Trace-Id", required = false) String trace) {
        return ApiResponse.success(versions.findInput(instrumentId, inputVersionId), TraceIds.normalize(trace));
    }

    private LocalDate cutoff() {
        var now = ZonedDateTime.now(clock.withZone(ZoneId.of("Asia/Shanghai")));
        return now.getHour() < updateHour ? now.toLocalDate().minusDays(1) : now.toLocalDate();
    }

    @GetMapping
    public ApiResponse<AkshareCandidateVersions.CandidateVersion> byTarget(
            @RequestParam String instrumentId, @RequestParam String targetDate,
            @RequestHeader(value = "X-Trace-Id", required = false) String trace) {
        return ApiResponse.success(versions.findByTarget(instrumentId, targetDate), TraceIds.normalize(trace));
    }

    @GetMapping("/{versionId}")
    public ApiResponse<AkshareCandidateVersions.CandidateVersion> byId(
            @PathVariable String versionId, @RequestParam String instrumentId,
            @RequestHeader(value = "X-Trace-Id", required = false) String trace) {
        return ApiResponse.success(versions.findById(instrumentId, versionId), TraceIds.normalize(trace));
    }
}
