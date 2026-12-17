package com.aistock.market.quotation;

import java.util.ArrayList;
import java.util.List;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/**
 * 内部只读“当前行业分类映射”：每次按配置读取当前快照（aistock.industry.file）。
 * 只返回当前快照已有成员；未配置、文件缺失或内容非法时返回空项，不猜测、不重算历史成员。
 */
@Service
public class IndustryMapping {
    public record Item(String instrumentId, String industry) {}
    public record Snapshot(String snapshotDate, String standard, List<Item> items) {}

    private final String source;
    private final IndustrySnapshotStore snapshots;

    public IndustryMapping(@Value("${aistock.industry.file:}") String source) {
        this(source, null);
    }

    @Autowired
    public IndustryMapping(@Value("${aistock.industry.file:}") String source, IndustrySnapshotStore snapshots) {
        this.source = source == null ? "" : source;
        this.snapshots = snapshots;
    }

    public Snapshot snapshot(List<String> ids) {
        IndustryReview review = snapshots == null ? new IndustryReview(List.of()) : snapshots.load();
        if (review.snapshotDate() == null) review = IndustryReview.load(source);
        String snapshotDate = review.snapshotDate();
        if (snapshotDate == null) return new Snapshot(null, null, List.of());
        List<Item> items = new ArrayList<>(ids.size());
        for (String id : ids) {
            IndustryReview.Member member = review.member(id);
            items.add(new Item(id, member == null || member.name().isBlank() ? null : member.name()));
        }
        return new Snapshot(snapshotDate, review.standard(), List.copyOf(items));
    }
}
