package com.aistock.notification.notice;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
public final class AccountNoticeRecords {
 private AccountNoticeRecords(){}
 public record Notice(UUID id,String kind,UUID predictionId,String instrumentId,String title,String body,Instant createdAt,Instant readAt){}
 public record Page(List<Notice> items,int page,int size,long total,long unreadCount){}
 public record CreateResult(UUID noticeId,boolean created){}
}
