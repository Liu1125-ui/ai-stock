package com.aistock.user.portfolio;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.*;

class PortfolioValuationJobTest {
    @Test void continuesWithOtherAccountsWhenOneFails(){
        JdbcTemplate db=mock(JdbcTemplate.class);
        PortfolioValuationService service=mock(PortfolioValuationService.class);
        UUID first=UUID.fromString("11111111-1111-1111-1111-111111111111");
        UUID second=UUID.fromString("22222222-2222-2222-2222-222222222222");
        when(db.queryForList(anyString(),eq(String.class))).thenReturn(List.of(first.toString(),second.toString()));
        when(service.save(eq(first),isNull())).thenThrow(new IllegalStateException("boom"));
        when(service.save(eq(second),isNull())).thenReturn(null);
        assertDoesNotThrow(()->new PortfolioValuationJob(service,db,true).poll());
        verify(service).save(first,null);
        verify(service).save(second,null);
    }

    @Test void swallowsDatabaseFailureAndSkipsWhenDisabled(){
        JdbcTemplate db=mock(JdbcTemplate.class);
        PortfolioValuationService service=mock(PortfolioValuationService.class);
        when(db.queryForList(anyString(),eq(String.class))).thenThrow(new IllegalStateException("db down"));
        assertDoesNotThrow(()->new PortfolioValuationJob(service,db,true).poll());
        verifyNoInteractions(service);

        clearInvocations(db);
        new PortfolioValuationJob(service,db,false).poll();
        verify(db,never()).queryForList(anyString(),eq(String.class));
    }
}
