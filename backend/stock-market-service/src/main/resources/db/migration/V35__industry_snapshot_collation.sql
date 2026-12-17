-- 与 instrument 目录保持同一排序规则，便于按证券编号与成员表关联对账。
ALTER TABLE industry_snapshot_member DROP FOREIGN KEY fk_industry_member_snapshot;
ALTER TABLE industry_snapshot CONVERT TO CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;
ALTER TABLE industry_snapshot_member CONVERT TO CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;
ALTER TABLE industry_snapshot_member
    ADD CONSTRAINT fk_industry_member_snapshot FOREIGN KEY (snapshot_id) REFERENCES industry_snapshot(snapshot_id);
