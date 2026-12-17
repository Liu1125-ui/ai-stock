package com.aistock.user.admin;

import java.time.Instant;

/**
 * Administrator audit read model. Only the whitelisted {@code user_audit}
 * columns are exposed; account emails, credentials, tokens and raw request or
 * response bodies never enter this projection.
 */
public record AuditView(String auditId,String operatorId,String targetId,String action,
                        String result,String traceId,Instant occurredAt,String source) {
    public static final String SOURCE="USER";
    public AuditView(String auditId,String operatorId,String targetId,String action,
                     String result,String traceId,Instant occurredAt){
        this(auditId,operatorId,targetId,action,result,traceId,occurredAt,SOURCE);
    }
}
