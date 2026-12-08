package com.aistock.market.refresh;
import com.aistock.common.adminrefresh.AdminMarketRefreshRecords.Constraint;
import java.time.*;
public record RefreshRequest(String operationId,String instrumentId,LocalDate targetDate,Instant leaseUntil,Constraint adminConstraint,
        @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL) String preparationKey,
        @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_DEFAULT) boolean incremental) {
    public RefreshRequest(String operationId,String instrumentId,LocalDate targetDate,Instant leaseUntil,
            Constraint adminConstraint,String preparationKey) {
        this(operationId,instrumentId,targetDate,leaseUntil,adminConstraint,preparationKey,false);
    }
    public RefreshRequest(String operationId,String instrumentId,LocalDate targetDate,Instant leaseUntil,Constraint adminConstraint){
        this(operationId,instrumentId,targetDate,leaseUntil,adminConstraint,null);
    }
    public RefreshRequest(String operationId,String instrumentId,LocalDate targetDate,Instant leaseUntil){this(operationId,instrumentId,targetDate,leaseUntil,null);}
}