package com.aistock.market.quotation;

import com.aistock.common.ApiExceptionHandler;
import com.aistock.market.ingestion.CandidateRequestFilter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import static org.hamcrest.Matchers.nullValue;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class IndustryControllerTest {
    private static final String TOKEN = "private";
    private static final String SNAPSHOT = "SH600030\t2026-12-14\tJ66货币金融服务\t证监会行业分类\n"
            + "SZ000002\t2026-12-13\tK70房地产业\t证监会行业分类\n";

    private static MockMvc mvc(IndustryMapping mapping) {
        return MockMvcBuilders.standaloneSetup(new IndustryController(mapping))
                .setControllerAdvice(new ApiExceptionHandler())
                .addFilters(new CandidateRequestFilter(TOKEN, 4096)).build();
    }

    @Test void requiresServiceTokenBeforeReadingSnapshot() throws Exception {
        var mapping = mock(IndustryMapping.class);
        var mvc = mvc(mapping);
        mvc.perform(get("/internal/v1/market/industry").param("ids", "SH600030"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("INTERNAL_AUTH_REQUIRED"));
        mvc.perform(get("/internal/v1/market/industry").header("X-Service-Token", "wrong").param("ids", "SH600030"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("INTERNAL_AUTH_REQUIRED"));
        verifyNoInteractions(mapping);
    }

    @Test void rejectsMissingMalformedDuplicateOrTooManyIdsBeforeLookup() throws Exception {
        var mapping = mock(IndustryMapping.class);
        var mvc = mvc(mapping);
        List<String> tooMany = new ArrayList<>();
        for (int i = 1; i <= 101; i++) tooMany.add(String.format("SH%06d", i));
        List<String> invalid = List.of("", "SH600030,", ",SH600030", "SH600030,SH600030", "sh600030",
                "SH60003", "SH6000300", "HK00700", "SH600030, SZ000002", "SH600030;SZ000002");
        for (String ids : invalid) {
            mvc.perform(get("/internal/v1/market/industry").header("X-Service-Token", TOKEN).param("ids", ids))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        }
        mvc.perform(get("/internal/v1/market/industry").header("X-Service-Token", TOKEN))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        mvc.perform(get("/internal/v1/market/industry").header("X-Service-Token", TOKEN)
                        .param("ids", "SH600030").param("ids", "SZ000002"))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/internal/v1/market/industry").header("X-Service-Token", TOKEN)
                        .param("ids", "SH600030").param("extra", "1"))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/internal/v1/market/industry").header("X-Service-Token", TOKEN)
                        .param("ids", String.join(",", tooMany)))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(mapping);
    }

    @Test void acceptsHundredIds() throws Exception {
        var mapping = mock(IndustryMapping.class);
        when(mapping.snapshot(anyList())).thenReturn(new IndustryMapping.Snapshot("2026-12-14", "证监会行业分类", List.of()));
        List<String> ids = new ArrayList<>();
        for (int i = 1; i <= 100; i++) ids.add(String.format("SH%06d", i));
        mvc(mapping).perform(get("/internal/v1/market/industry").header("X-Service-Token", TOKEN)
                        .param("ids", String.join(",", ids)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items").isEmpty());
        @SuppressWarnings("unchecked")
        org.mockito.ArgumentCaptor<List<String>> captor = org.mockito.ArgumentCaptor.forClass(List.class);
        verify(mapping).snapshot(captor.capture());
        org.junit.jupiter.api.Assertions.assertEquals(100, captor.getValue().size());
        org.junit.jupiter.api.Assertions.assertEquals("SH000001", captor.getValue().get(0));
    }

    @Test void returnsCurrentSnapshotInRequestOrderAndLeavesUnknownCodesNull(@TempDir Path dir) throws Exception {
        Path file = dir.resolve("industry.tsv");
        Files.writeString(file, SNAPSHOT, StandardCharsets.UTF_8);
        mvc(new IndustryMapping(file.toString())).perform(get("/internal/v1/market/industry")
                        .header("X-Service-Token", TOKEN).param("ids", "SZ000002,SH600004,SH600030"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value("OK"))
                .andExpect(jsonPath("$.data.snapshotDate").value("2026-12-14"))
                .andExpect(jsonPath("$.data.standard").value("证监会行业分类"))
                .andExpect(jsonPath("$.data.items.length()").value(3))
                .andExpect(jsonPath("$.data.items[0].instrumentId").value("SZ000002"))
                .andExpect(jsonPath("$.data.items[0].industry").value("K70房地产业"))
                .andExpect(jsonPath("$.data.items[1].instrumentId").value("SH600004"))
                .andExpect(jsonPath("$.data.items[1].industry").value(nullValue()))
                .andExpect(jsonPath("$.data.items[2].instrumentId").value("SH600030"))
                .andExpect(jsonPath("$.data.items[2].industry").value("J66货币金融服务"));
    }

    @Test void returnsEmptyItemsWhenFileMissingUnconfiguredOrMalformed(@TempDir Path dir) throws Exception {
        Path malformed = dir.resolve("broken.tsv");
        Files.writeString(malformed, "SH600030\tnot-a-date\tJ66货币金融服务\t证监会行业分类\n", StandardCharsets.UTF_8);
        for (String source : List.of("", dir.resolve("missing.tsv").toString(), malformed.toString())) {
            mvc(new IndustryMapping(source)).perform(get("/internal/v1/market/industry")
                            .header("X-Service-Token", TOKEN).param("ids", "SH600030"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.snapshotDate").value(nullValue()))
                    .andExpect(jsonPath("$.data.standard").value(nullValue()))
                    .andExpect(jsonPath("$.data.items").isEmpty());
        }
    }
}
