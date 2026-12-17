package com.aistock.user.feedback;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** G 批 36 用户反馈接口记录：工单、消息、管理员可追踪动作与请求输入。 */
public final class FeedbackRecords {
    private FeedbackRecords() { }

    /** 工单摘要与详情共用；列表只返回本人最近 50 条或管理员最近 100 条。 */
    public record FeedbackTicket(UUID ticketId, UUID ownerId, String subject, String category, String status,
                                 long revision, Instant createdAt, Instant updatedAt, Instant closedAt) { }

    /** 工单消息；authorRole 为 USER 或 ADMIN，仅本人/管理员可读。 */
    public record FeedbackMessage(UUID messageId, UUID ticketId, UUID authorId, String authorRole, String body,
                                  Instant createdAt) { }

    /** 可追踪动作；requestId 用于幂等，traceId 记录 X-Trace-Id 或回退的请求编号。 */
    public record FeedbackAction(UUID actionId, UUID ticketId, UUID actorId, String actorRole, String action,
                                 String fromStatus, String toStatus, String traceId, UUID requestId,
                                 Instant createdAt) { }

    public record FeedbackList(List<FeedbackTicket> items) { }

    /** 普通用户可见的工单详情：不含操作历史。 */
    public record FeedbackDetail(FeedbackTicket ticket, List<FeedbackMessage> messages) { }

    /** 管理员可见的工单详情：附操作历史（操作者、动作、前后状态、追踪编号、时间）。 */
    public record AdminFeedbackDetail(FeedbackTicket ticket, List<FeedbackMessage> messages,
                                      List<FeedbackAction> actions) { }

    public record CreateInput(UUID requestId, String subject, String category, String body) { }

    /** 动作输入；body 仅 REPLY 需要，expectedRevision 为操作前工单 revision。 */
    public record ActionInput(UUID requestId, String action, String body, long expectedRevision) { }
}
