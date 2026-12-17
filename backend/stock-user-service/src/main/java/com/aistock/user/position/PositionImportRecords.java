package com.aistock.user.position;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
public final class PositionImportRecords {
 private PositionImportRecords(){}
 public record PreviewRow(int line,String instrumentId,String displayName,String quantity,String averageCost,String action,String currentQuantity,String currentAverageCost,List<String> errors){}
 public record Retained(String instrumentId,String quantity,String averageCost){}
 public record Preview(String bookRevision,boolean valid,List<String> errors,List<PreviewRow> rows,List<Retained> retained,int createCount,int updateCount,int unchangedCount,int retainedCount){}
 public record Receipt(UUID requestId,String state,String message,String expectedBookRevision,String previousBookRevision,String bookRevision,int createdCount,int updatedCount,int unchangedCount,int retainedCount,Instant createdAt){}
 record Target(String instrumentId,long quantity,BigDecimal averageCost){}
}
