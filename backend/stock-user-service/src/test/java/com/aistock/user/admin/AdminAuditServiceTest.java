package com.aistock.user.admin;

import com.aistock.common.BusinessException;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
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
 * Mocked-JDBC contract test for the administrator audit read path. The MySQL
 * suite covers the real schema/transaction behaviour; this test pins the
 * authorization order, exact trace filter, bounded limit and projection.
 */
class AdminAuditServiceTest {
    private static final UUID ADMIN=UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID MEMBER=UUID.fromString("22222222-2222-2222-2222-222222222222");
    private static final Instant NOW=Instant.parse("2026-12-16T01:00:00Z");
    private final Clock clock=Clock.fixed(NOW,ZoneOffset.UTC);
    private record Row(String auditId,String operatorId,String targetId,String action,String result,String traceId,Instant occurredAt){}

    private static final class StubJdbc extends JdbcTemplate {
        String accountRole="ADMIN";
        String accountStatus="ENABLED";
        String lastSql="";
        Object[] lastArgs=new Object[0];
        List<Row> rows=List.of();
        StubJdbc(){super(new DriverManagerDataSource("jdbc:mysql://127.0.0.1:13316/stock_user_test?serverTimezone=UTC","root","unused"));}
        @Override public <T> List<T> query(String sql,RowMapper<T> mapper,Object... args){
            lastSql=sql;lastArgs=args;
            try{
                if(sql.contains("from user_account")){
                    if(args.length!=1||!ADMIN.toString().equals(args[0]))return List.of();
                    var rs=mock(ResultSet.class);
                    when(rs.getString("user_id")).thenReturn(ADMIN.toString());
                    when(rs.getString("email_normalized")).thenReturn("admin@example.com");
                    when(rs.getString("nickname")).thenReturn("管理员");
                    when(rs.getString("role_code")).thenReturn(accountRole);
                    when(rs.getString("status")).thenReturn(accountStatus);
                    when(rs.getLong("credential_version")).thenReturn(0L);
                    when(rs.getLong("revision")).thenReturn(0L);
                    return List.of(mapper.mapRow(rs,0));
                }
                if(sql.contains("from user_audit")){
                    var out=new ArrayList<T>();
                    for(var row:rows){
                        var rs=mock(ResultSet.class);
                        when(rs.getString("audit_id")).thenReturn(row.auditId());
                        if(row.operatorId()!=null)when(rs.getString("operator_id")).thenReturn(row.operatorId());
                        when(rs.getString("target_id")).thenReturn(row.targetId());
                        when(rs.getString("action")).thenReturn(row.action());
                        when(rs.getString("result")).thenReturn(row.result());
                        when(rs.getString("trace_id")).thenReturn(row.traceId());
                        when(rs.getTimestamp("occurred_at")).thenReturn(Timestamp.from(row.occurredAt()));
                        out.add(mapper.mapRow(rs,0));
                    }
                    return out;
                }
            }catch(SQLException error){throw new RuntimeException(error);}
            throw new IllegalStateException("unexpected query: "+sql);
        }
    }

    @Test void administratorReadsWhitelistedProjectionWithExactTraceAndLimit(){
        var stub=new StubJdbc();
        stub.rows=List.of(
                new Row("audit-1",ADMIN.toString(),MEMBER.toString(),"SIMULATION_LEDGER_RESET","SUCCESS","trace-a",NOW),
                new Row("audit-2",null,ADMIN.toString(),"ADMIN_BOOTSTRAP","SUCCESS","trace-a",NOW));
        var service=new AdminUserService(stub,clock);
        var rows=service.audits(ADMIN,"trace-a",20);
        assertEquals(List.of(
                new AuditView("audit-1",ADMIN.toString(),MEMBER.toString(),"SIMULATION_LEDGER_RESET","SUCCESS","trace-a",NOW,"USER"),
                new AuditView("audit-2",null,ADMIN.toString(),"ADMIN_BOOTSTRAP","SUCCESS","trace-a",NOW,"USER")),rows);
        assertTrue(stub.lastSql.contains("from user_audit"));
        assertTrue(stub.lastSql.contains("where trace_id=?"));
        assertTrue(stub.lastSql.contains("order by occurred_at desc,audit_id desc limit ?"));
        assertArrayEquals(new Object[]{"trace-a",20},stub.lastArgs);
        for(var forbidden:List.of("email","password","token","request_body","response_body","credential"))assertFalse(stub.lastSql.contains(forbidden),forbidden);
    }

    @Test void omittedTraceAppliesOnlyTheBoundedLimit(){
        var stub=new StubJdbc();
        var service=new AdminUserService(stub,clock);
        assertTrue(service.audits(ADMIN,null,5).isEmpty());
        assertTrue(stub.lastSql.contains("from user_audit"));
        assertFalse(stub.lastSql.contains("where"));
        assertArrayEquals(new Object[]{5},stub.lastArgs);
    }

    @Test void targetFilterUsesExactTargetAndCanCombineWithTrace(){
        var stub=new StubJdbc();
        stub.rows=List.of(new Row("audit-a",ADMIN.toString(),"announcement-1","ANNOUNCEMENT_PUBLISH","SUCCESS","trace-publish",NOW));
        var service=new AdminUserService(stub,clock);
        var rows=service.audits(ADMIN,null,"announcement-1",20);
        assertEquals(1,rows.size());
        assertEquals("announcement-1",rows.get(0).targetId());
        assertTrue(stub.lastSql.contains("where target_id=?"));
        assertArrayEquals(new Object[]{"announcement-1",20},stub.lastArgs);

        service.audits(ADMIN,"trace-publish","announcement-1",5);
        assertTrue(stub.lastSql.contains("where trace_id=? and target_id=?"));
        assertArrayEquals(new Object[]{"trace-publish","announcement-1",5},stub.lastArgs);

        var longError=assertThrows(BusinessException.class,()->service.audits(ADMIN,null,"x".repeat(65),20));
        assertEquals("VALIDATION_FAILED",longError.code());
        var controlError=assertThrows(BusinessException.class,()->service.audits(ADMIN,null,"bad\ntarget",20));
        assertEquals("VALIDATION_FAILED",controlError.code());
    }

    @Test void nonAdministratorUnknownAndDisabledAdministratorAreRejectedBeforeAuditRead(){
        var userStub=new StubJdbc();userStub.accountRole="USER";
        var denied=assertThrows(BusinessException.class,()->new AdminUserService(userStub,clock).audits(ADMIN,null,20));
        assertEquals("ACCESS_DENIED",denied.code());assertEquals(403,denied.status().value());
        assertTrue(userStub.lastSql.contains("from user_account"));assertFalse(userStub.lastSql.contains("user_audit"));

        var unknownStub=new StubJdbc();
        assertEquals("ACCESS_DENIED",assertThrows(BusinessException.class,()->new AdminUserService(unknownStub,clock).audits(MEMBER,null,20)).code());
        assertFalse(unknownStub.lastSql.contains("user_audit"));

        var disabledStub=new StubJdbc();disabledStub.accountStatus="DISABLED";
        assertEquals("ACCESS_DENIED",assertThrows(BusinessException.class,()->new AdminUserService(disabledStub,clock).audits(ADMIN,null,20)).code());
        assertFalse(disabledStub.lastSql.contains("user_audit"));
    }

    @Test void invalidFiltersAreRejectedBeforeAnyRead(){
        var stub=new StubJdbc();
        var service=new AdminUserService(stub,clock);
        for(var bad:List.of("x".repeat(65),"bad\ntrace","bad\u0000trace")){
            var error=assertThrows(BusinessException.class,()->service.audits(ADMIN,bad,20));
            assertEquals("VALIDATION_FAILED",error.code());assertEquals(400,error.status().value());
        }
        for(int limit:new int[]{0,51,-1}){
            var error=assertThrows(BusinessException.class,()->service.audits(ADMIN,null,limit));
            assertEquals("VALIDATION_FAILED",error.code());
        }
        assertFalse(stub.lastSql.contains("user_audit"));
    }
}
