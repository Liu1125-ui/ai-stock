package com.aistock.market.refresh;
import java.time.*;
public record RefreshRequest(String operationId,String instrumentId,LocalDate targetDate,Instant leaseUntil) {}
