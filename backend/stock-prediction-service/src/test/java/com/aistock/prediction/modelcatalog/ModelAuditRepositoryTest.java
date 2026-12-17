package com.aistock.prediction.modelcatalog;

import com.aistock.prediction.modelcatalog.ModelRecords.ModelAudit;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * Mocked-JDBC contract test for the model audit read projection. The MySQL
 * suite covers real ordering/event coverage; this test pins SQL whitelisting,
 * the operation_id mapping and null-safe mapping of service REGISTER events.
 */
class ModelAuditRepositoryTest {
    private static final ObjectMapper MAPPER=new ObjectMapper().findAndRegisterModules();
    private static final UUID EVENT=UUID.fromString("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa");
    private static final UUID OPERATION=UUID.fromString("bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb");
    private static final UUID MODEL=UUID.fromString("cccccccc-cccc-cccc-cccc-cccccccccccc");
    private static final UUID ACTOR=UUID.fromString("dddddddd-dddd-dddd-dddd-dddddddddddd");
    private static final Instant NOW=Instant.parse("2026-12-16T01:00:00Z");
    private record Row(UUID eventId,UUID operationId,UUID modelId,UUID actorId,String actionCode,Instant createdAt){}

    private static final class StubJdbc extends JdbcTemplate {
        String lastSql="";
        Object[] lastArgs=new Object[0];
        List<Row> rows=List.of();
        StubJdbc(){super(new DriverManagerDataSource("jdbc:mysql://127.0.0.1:13316/stock_prediction_test?serverTimezone=UTC","root","unused"));}
        @Override public <T> List<T> query(String sql,RowMapper<T> mapper,Object... args){
            lastSql=sql;lastArgs=args;
            try{
                var out=new ArrayList<T>();
                for(var row:rows){
                    var rs=mock(ResultSet.class);
                    when(rs.getString("event_id")).thenReturn(row.eventId().toString());
                    if(row.operationId()!=null)when(rs.getString("operation_id")).thenReturn(row.operationId().toString());
                    when(rs.getString("model_id")).thenReturn(row.modelId().toString());
                    if(row.actorId()!=null)when(rs.getString("actor_id")).thenReturn(row.actorId().toString());
                    when(rs.getString("action_code")).thenReturn(row.actionCode());
                    when(rs.getTimestamp("created_at")).thenReturn(Timestamp.from(row.createdAt()));
                    out.add(mapper.mapRow(rs,0));
                }
                return out;
            }catch(SQLException error){throw new RuntimeException(error);}
        }
    }

    @Test void traceMapsToOperationIdAndOnlyWhitelistedColumnsAreSelected(){
        var stub=new StubJdbc();
        stub.rows=List.of(new Row(EVENT,OPERATION,MODEL,ACTOR,"PUBLISH",NOW));
        var repo=new ModelRepository(stub,MAPPER);
        var rows=repo.audits(OPERATION.toString(),50);
        assertEquals(List.of(new ModelAudit(EVENT,OPERATION,MODEL,ACTOR,"PUBLISH",NOW,"MODEL")),rows);
        assertTrue(stub.lastSql.contains("from model_release_event"));
        assertTrue(stub.lastSql.contains("where operation_id=?"));
        assertTrue(stub.lastSql.contains("order by created_at desc,event_sequence desc limit ?"));
        assertArrayEquals(new Object[]{OPERATION.toString(),50},stub.lastArgs);
        for(var forbidden:List.of("reason","result_json","request_hash","manifest_json","evaluation_json"))
            assertFalse(stub.lastSql.contains(forbidden),forbidden);
    }

    @Test void omittedTraceScansNewestEventsWithOnlyTheLimitParameter(){
        var stub=new StubJdbc();
        var repo=new ModelRepository(stub,MAPPER);
        assertTrue(repo.audits(null,5).isEmpty());
        assertTrue(stub.lastSql.contains("from model_release_event"));
        assertFalse(stub.lastSql.contains("where"));
        assertArrayEquals(new Object[]{5},stub.lastArgs);
    }

    @Test void serviceRegisterEventsMapNullOperationAndActorWithoutSynthesizingValues(){
        var stub=new StubJdbc();
        stub.rows=List.of(new Row(EVENT,null,MODEL,null,"REGISTER",NOW));
        var repo=new ModelRepository(stub,MAPPER);
        var row=repo.audits(null,20).get(0);
        assertNull(row.operationId());
        assertNull(row.actorId());
        assertEquals("REGISTER",row.actionCode());
        assertEquals("MODEL",row.source());
        assertEquals(EVENT,row.eventId());
        assertEquals(MODEL,row.modelId());
    }
}
