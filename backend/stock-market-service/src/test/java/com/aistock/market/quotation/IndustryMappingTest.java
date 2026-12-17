package com.aistock.market.quotation;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class IndustryMappingTest {
    @Test void snapshotUsesLatestMemberDateAndCurrentStandard(@TempDir Path dir) throws Exception {
        Path file = dir.resolve("industry.tsv");
        Files.writeString(file, "SH600030\t2026-12-13\tJ66货币金融服务\t证监会行业分类\n"
                + "SZ000002\t2026-12-14\tK70房地产业\t证监会行业分类\n", StandardCharsets.UTF_8);
        var snapshot = new IndustryMapping(file.toString()).snapshot(List.of("SZ000002", "SH600999", "SH600030"));
        assertEquals("2026-12-14", snapshot.snapshotDate());
        assertEquals("证监会行业分类", snapshot.standard());
        assertEquals(List.of(new IndustryMapping.Item("SZ000002", "K70房地产业"),
                new IndustryMapping.Item("SH600999", null),
                new IndustryMapping.Item("SH600030", "J66货币金融服务")), snapshot.items());
    }

    @Test void unavailableSnapshotNeverInventsMembers(@TempDir Path dir) throws Exception {
        Path duplicate = dir.resolve("duplicate.tsv");
        Files.writeString(duplicate, "SH600030\t2026-12-14\tJ66货币金融服务\t证监会行业分类\n"
                + "SH600030\t2026-12-14\tK70房地产业\t证监会行业分类\n", StandardCharsets.UTF_8);
        Path mixedStandard = dir.resolve("mixed.tsv");
        Files.writeString(mixedStandard, "SH600030\t2026-12-14\tJ66货币金融服务\tA\n"
                + "SZ000002\t2026-12-14\tK70房地产业\tB\n", StandardCharsets.UTF_8);
        Path shortRow = dir.resolve("short.tsv");
        Files.writeString(shortRow, "SH600030\t2026-12-14\tJ66货币金融服务\n", StandardCharsets.UTF_8);
        for (String source : List.of("", dir.resolve("missing.tsv").toString(), duplicate.toString(),
                mixedStandard.toString(), shortRow.toString())) {
            var snapshot = new IndustryMapping(source).snapshot(List.of("SH600030"));
            assertNull(snapshot.snapshotDate(), source);
            assertNull(snapshot.standard(), source);
            assertTrue(snapshot.items().isEmpty(), source);
        }
    }

    @Test void existingBoardRotationReviewReadsSameSnapshot(@TempDir Path dir) throws Exception {
        Path file = dir.resolve("industry.tsv");
        Files.writeString(file, "SH600030\t2026-12-14\tJ66货币金融服务\t证监会行业分类\n"
                + "SH600004\t2026-12-14\tG56航空运输业\t证监会行业分类\n", StandardCharsets.UTF_8);
        var review = IndustryReview.load(file.toString());
        assertEquals("2026-12-14", review.snapshotDate());
        assertEquals("证监会行业分类", review.standard());
        assertEquals("J66货币金融服务", review.member("SH600030").name());
        assertNull(review.member("SH600999"));
        // 未配置/缺失时保持原有空快照行为，板块轮动不输出分组。
        assertNull(IndustryReview.load("").snapshotDate());
        assertNull(IndustryReview.load("").finish());
    }

    @Test void prefersVersionedRegistryAndFallsBackToFile(@TempDir Path dir) throws Exception {
        Path file = dir.resolve("industry.tsv");
        Files.writeString(file, "SH600030\t2026-12-13\tJ66货币金融服务\t证监会行业分类\n", StandardCharsets.UTF_8);
        var store = mock(IndustrySnapshotStore.class);
        when(store.load()).thenReturn(new IndustryReview(List.of(
                new IndustryReview.Member("SH600030", "2026-12-14", "J66货币金融服务", "证监会行业分类"),
                new IndustryReview.Member("SZ000002", "2026-12-14", "K70房地产业", "证监会行业分类"))));
        var mapping = new IndustryMapping(file.toString(), store);
        var snapshot = mapping.snapshot(List.of("SH600030", "SZ000002", "SH600999"));
        assertEquals("2026-12-14", snapshot.snapshotDate());
        assertEquals("证监会行业分类", snapshot.standard());
        assertEquals("K70房地产业", snapshot.items().get(1).industry());
        assertNull(snapshot.items().get(2).industry());
        verify(store).load();

        when(store.load()).thenReturn(new IndustryReview(List.of()));
        var fallback = mapping.snapshot(List.of("SH600030"));
        assertEquals("2026-12-13", fallback.snapshotDate());
        assertEquals("J66货币金融服务", fallback.items().get(0).industry());
    }
}
