package com.aistock.user.announcement;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** H 批 37 站内公告接口记录：管理员公告视图、用户已发布视图、操作历史与请求输入。 */
public final class AnnouncementRecords {
    private AnnouncementRecords() { }

    /** 管理员列表/详情与写接口返回的公告记录；包含状态、版本与操作者编号。 */
    public record Announcement(UUID announcementId, String title, String body, String category, String status,
                               boolean pinned, long revision, Instant publishedAt, UUID createdBy, UUID updatedBy,
                               Instant createdAt, Instant updatedAt) { }

    /** 普通用户可见的已发布公告：不暴露草稿/下线状态、版本与操作者。 */
    public record PublishedAnnouncement(UUID announcementId, String title, String body, String category,
                                        boolean pinned, Instant publishedAt, Instant createdAt,
                                        Instant updatedAt) { }

    /** 可追踪操作历史；不含内部请求摘要（requestHash 不进入响应）。 */
    public record AnnouncementAction(UUID actionId, UUID announcementId, UUID actorId, String action,
                                     String fromStatus, String toStatus, String traceId, UUID requestId,
                                     Instant createdAt) { }

    public record AnnouncementList(List<Announcement> items) { }

    public record PublishedAnnouncementList(List<PublishedAnnouncement> items) { }

    /** 管理员详情：公告与按时间正序排列的操作历史。 */
    public record AnnouncementDetail(Announcement announcement, List<AnnouncementAction> actions) { }

    /** 创建输入；pinned 为 null 表示请求值不合法（由校验层映射 422）。 */
    public record CreateInput(UUID requestId, String title, String body, String category, Boolean pinned) { }

    /** 编辑输入；expectedRevision 为操作前公告 revision。 */
    public record UpdateInput(UUID requestId, String title, String body, String category, Boolean pinned,
                              long expectedRevision) { }

    /** 状态动作输入：仅 PUBLISH/OFFLINE，expectedRevision 为操作前公告 revision。 */
    public record ActionInput(UUID requestId, String action, long expectedRevision) { }
}
