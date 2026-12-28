package com.aistock.user.admin;

import com.aistock.common.BusinessException;
import com.aistock.user.session.Identity;
import com.aistock.user.support.AuthDatabaseFixture;
import com.aistock.user.watchlist.PersonalStorage;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.transaction.support.TransactionTemplate;
import static org.junit.jupiter.api.Assertions.*;

@Tag("mysql")
class AdminAuditMysqlTest {
    private AuthDatabaseFixture f;
    private JdbcTemplate jdbc;
    private UUID admin;
    private UUID member;

    @BeforeEach void setup(){
        f=new AuthDatabaseFixture();jdbc=f.jdbc();
        admin=AdminUserServiceTest.admin(f);member=AdminUserServiceTest.member(f);
        // Isolate from the bootstrap audit so each assertion accounts for exactly the rows it seeds.
        jdbc.update("delete from user_audit");
    }
    private AdminUserService service(){return new AdminUserService(jdbc,f.clock());}
    private UsernamePasswordAuthenticationToken auth(UUID id){
        return new UsernamePasswordAuthenticationToken(new Identity(id,"USER",false,1),null,List.of());
    }
    private void audit(String id,UUID operator,UUID target,String action,String trace,Instant at){
        jdbc.update("insert into user_audit(audit_id,operator_id,target_id,action,result,trace_id,occurred_at) values(?,?,?,?,'SUCCESS',?,?)",
                id,operator==null?null:operator.toString(),target.toString(),action,trace,Timestamp.from(at));
    }

    @Test void nonAdministratorUnknownAndDisabledAdministratorCannotReadAudits(){
        var service=service();
        var denied=assertThrows(BusinessException.class,()->service.audits(member,null,20));
        assertEquals("ACCESS_DENIED",denied.code());assertEquals(HttpStatus.FORBIDDEN,denied.status());
        assertEquals("ACCESS_DENIED",assertThrows(BusinessException.class,()->service.audits(UUID.randomUUID(),null,20)).code());
        jdbc.update("update user_account set status='DISABLED' where user_id=?",admin.toString());
        assertEquals("ACCESS_DENIED",assertThrows(BusinessException.class,()->service.audits(admin,null,20)).code());
    }

    @Test void exactTraceFilterNewestFirstBoundedLimitAndWhitelistedProjection(){
        var base=Instant.parse("2026-09-30T00:00:00Z");
        audit("00000000-0000-0000-0000-000000000001",admin,member,"ACCOUNT_STATUS","trace-alpha",base.plusSeconds(3600));
        audit("00000000-0000-0000-0000-000000000002",admin,member,"EXPERIMENT_GRANT","trace-alpha",base.plusSeconds(3*3600));
        audit("00000000-0000-0000-0000-000000000003",admin,member,"ACCOUNT_STATUS","trace-alpha-extra",base.plusSeconds(4*3600));
        audit("00000000-0000-0000-0000-000000000004",admin,member,"ACCOUNT_STATUS","trace-beta",base.plusSeconds(5*3600));
        audit("00000000-0000-0000-0000-000000000005",null,admin,"ADMIN_BOOTSTRAP","trace-alpha",base);
        var service=service();

        var alpha=service.audits(admin,"trace-alpha",20);
        assertEquals(List.of("00000000-0000-0000-0000-000000000002","00000000-0000-0000-0000-000000000001","00000000-0000-0000-0000-000000000005"),
                alpha.stream().map(AuditView::auditId).toList());
        assertTrue(alpha.stream().allMatch(row->"USER".equals(row.source())&&"SUCCESS".equals(row.result())&&"trace-alpha".equals(row.traceId())));
        assertEquals(admin.toString(),alpha.get(0).operatorId());
        assertEquals(member.toString(),alpha.get(0).targetId());
        assertNull(alpha.get(2).operatorId());
        assertEquals(admin.toString(),alpha.get(2).targetId());
        assertNotNull(alpha.get(0).occurredAt());

        // Exact match only: a prefix and a longer trace are different audit filters.
        assertEquals(List.of("00000000-0000-0000-0000-000000000003"),service.audits(admin,"trace-alpha-extra",20).stream().map(AuditView::auditId).toList());
        assertTrue(service.audits(admin,"trace-alph",20).isEmpty());
        assertTrue(service.audits(admin,"trace-missing",20).isEmpty());

        // Newest first, with limit bounded by the validated query contract.
        assertEquals(List.of("00000000-0000-0000-0000-000000000004","00000000-0000-0000-0000-000000000003","00000000-0000-0000-0000-000000000002","00000000-0000-0000-0000-000000000001","00000000-0000-0000-0000-000000000005"),
                service.audits(admin,null,20).stream().map(AuditView::auditId).toList());
        assertEquals(List.of("00000000-0000-0000-0000-000000000002","00000000-0000-0000-0000-000000000001"),
                service.audits(admin,"trace-alpha",2).stream().map(AuditView::auditId).toList());
        assertEquals(List.of("00000000-0000-0000-0000-000000000004","00000000-0000-0000-0000-000000000003"),
                service.audits(admin,null,2).stream().map(AuditView::auditId).toList());

        assertEquals(List.of("auditId","operatorId","targetId","action","result","traceId","occurredAt","source"),
                java.util.Arrays.stream(AuditView.class.getRecordComponents()).map(java.lang.reflect.RecordComponent::getName).toList());

        assertEquals("VALIDATION_FAILED",assertThrows(BusinessException.class,()->service.audits(admin,"x".repeat(65),20)).code());
        assertEquals("VALIDATION_FAILED",assertThrows(BusinessException.class,()->service.audits(admin,"bad\ntrace",20)).code());
        assertEquals("VALIDATION_FAILED",assertThrows(BusinessException.class,()->service.audits(admin,null,0)).code());
        assertEquals("VALIDATION_FAILED",assertThrows(BusinessException.class,()->service.audits(admin,null,51)).code());
    }

    @Test void exactTargetFilterFindsAnnouncementAuditAndCanCombineWithTrace(){
        var base=Instant.parse("2026-12-17T01:00:00Z");
        audit("00000000-0000-0000-0000-000000000101",admin,member,"ACCOUNT_STATUS","trace-account",base);
        audit("00000000-0000-0000-0000-000000000102",admin,admin,"ADMIN_BOOTSTRAP","trace-bootstrap",base.plusSeconds(60));
        var announcement="00000000-0000-0000-0000-0000000000aa";
        jdbc.update("insert into user_audit(audit_id,operator_id,target_id,action,result,trace_id,occurred_at) values(?,?,?,?,'SUCCESS',?,?)",
                "00000000-0000-0000-0000-000000000103",admin.toString(),announcement,"ANNOUNCEMENT_PUBLISH","trace-announce-a",Timestamp.from(base.plusSeconds(120)));
        jdbc.update("insert into user_audit(audit_id,operator_id,target_id,action,result,trace_id,occurred_at) values(?,?,?,?,'SUCCESS',?,?)",
                "00000000-0000-0000-0000-000000000104",admin.toString(),announcement,"ANNOUNCEMENT_OFFLINE","trace-announce-b",Timestamp.from(base.plusSeconds(180)));
        var service=service();

        var announcementRows=service.audits(admin,null,announcement,20);
        assertEquals(List.of("00000000-0000-0000-0000-000000000104","00000000-0000-0000-0000-000000000103"),
                announcementRows.stream().map(AuditView::auditId).toList());
        assertTrue(announcementRows.stream().allMatch(row->announcement.equals(row.targetId())));
        assertTrue(service.audits(admin,null,announcement.substring(0,announcement.length()-1),20).isEmpty());

        assertEquals(List.of("00000000-0000-0000-0000-000000000103"),
                service.audits(admin,"trace-announce-a",announcement,20).stream().map(AuditView::auditId).toList());
        assertTrue(service.audits(admin,"trace-account",announcement,20).isEmpty());
        assertEquals("VALIDATION_FAILED",assertThrows(BusinessException.class,()->service.audits(admin,null,"x".repeat(65),20)).code());
        assertEquals("VALIDATION_FAILED",assertThrows(BusinessException.class,()->service.audits(admin,null,"bad\ntarget",20)).code());
        assertEquals("ACCESS_DENIED",assertThrows(BusinessException.class,()->service.audits(member,null,announcement,20)).code());
    }

    @Test void resetWritesSelfAuditOnlyOnceForTheSuccessfulResetAndKeepsAtomicity(){
        var store=new PersonalStorage(jdbc,null,null,f.clock());
        var tx=new TransactionTemplate(new DataSourceTransactionManager(jdbc.getDataSource()));
        var memberAuth=auth(member);

        tx.executeWithoutResult(s->store.setAccount(memberAuth,new PersonalStorage.AccountUpdate(200_000L,0)));
        tx.execute(s->store.append(memberAuth,new PersonalStorage.Batch(UUID.randomUUID(),0,
                List.of(new PersonalStorage.Trade(0,"SH600030",LocalDate.of(2025,5,7),100,1000,500,"归档测试",false)))));
        var account=store.account(memberAuth);
        assertEquals(1,account.tradeCount());
        var resetId=UUID.randomUUID();
        var archive=tx.execute(s->store.reset(memberAuth,new PersonalStorage.ResetInput(resetId,account.tradeCount(),account.revision())));
        assertEquals(1,archive.tradeCount());

        var service=service();
        var rows=service.audits(admin,resetId.toString(),20);
        assertEquals(1,rows.size());
        var row=rows.get(0);
        assertEquals("SIMULATION_LEDGER_RESET",row.action());
        assertEquals("SUCCESS",row.result());
        assertEquals(member.toString(),row.operatorId());
        assertEquals(member.toString(),row.targetId());
        assertEquals(resetId.toString(),row.traceId());
        assertEquals("USER",row.source());
        assertNotNull(row.occurredAt());

        // Replaying the same request returns the original archive and does not add another event.
        assertEquals(archive,tx.execute(s->store.reset(memberAuth,new PersonalStorage.ResetInput(resetId,account.tradeCount(),account.revision()))));
        assertEquals(1,jdbc.queryForObject("select count(*) from user_audit where action='SIMULATION_LEDGER_RESET'",Integer.class));

        // A reset that is rejected for an empty ledger records nothing.
        var emptyRevision=store.account(memberAuth).revision();
        assertEquals("SIMULATION_LEDGER_EMPTY",assertThrows(BusinessException.class,
                ()->tx.executeWithoutResult(s->store.reset(memberAuth,new PersonalStorage.ResetInput(UUID.randomUUID(),0,emptyRevision)))).code());
        assertEquals(1,jdbc.queryForObject("select count(*) from user_audit where action='SIMULATION_LEDGER_RESET'",Integer.class));

        // An explicit request trace wins over the reset requestId.
        tx.executeWithoutResult(s->store.setAccount(memberAuth,new PersonalStorage.AccountUpdate(300_000L,emptyRevision)));
        tx.execute(s->store.append(memberAuth,new PersonalStorage.Batch(UUID.randomUUID(),0,
                List.of(new PersonalStorage.Trade(0,"SH600030",LocalDate.of(2025,5,8),100,1000,0,"第二笔",false)))));
        var second=store.account(memberAuth);
        var secondId=UUID.randomUUID();
        var headerTrace="trace-reset-header-0001";
        tx.execute(s->store.reset(memberAuth,new PersonalStorage.ResetInput(secondId,second.tradeCount(),second.revision()),headerTrace));
        var byHeader=service.audits(admin,headerTrace,20);
        assertEquals(1,byHeader.size());
        assertEquals("SIMULATION_LEDGER_RESET",byHeader.get(0).action());
        assertEquals(headerTrace,byHeader.get(0).traceId());
        assertEquals(member.toString(),byHeader.get(0).operatorId());
        assertTrue(service.audits(admin,secondId.toString(),20).isEmpty());
        assertEquals(2,jdbc.queryForObject("select count(*) from user_audit where action='SIMULATION_LEDGER_RESET'",Integer.class));
    }

    @Test void auditFailureRollsBackTheWholeReset(){
        var store=new PersonalStorage(jdbc,null,null,f.clock());
        var tx=new TransactionTemplate(new DataSourceTransactionManager(jdbc.getDataSource()));
        var memberAuth=auth(member);
        tx.executeWithoutResult(s->store.setAccount(memberAuth,new PersonalStorage.AccountUpdate(200_000L,0)));
        tx.execute(s->store.append(memberAuth,new PersonalStorage.Batch(UUID.randomUUID(),0,
                List.of(new PersonalStorage.Trade(0,"SH600030",LocalDate.of(2025,5,7),100,1000,500,"归档测试",false)))));
        var before=store.account(memberAuth);
        var brokenJdbc=new JdbcTemplate(jdbc.getDataSource()){
            @Override public int update(String sql,Object... args){
                if(sql.startsWith("insert into user_audit"))throw new IllegalStateException("isolated audit failure");
                return super.update(sql,args);
            }
        };
        var broken=new PersonalStorage(brokenJdbc,null,null,f.clock());
        assertThrows(IllegalStateException.class,()->tx.executeWithoutResult(s->broken.reset(memberAuth,
                new PersonalStorage.ResetInput(UUID.randomUUID(),before.tradeCount(),before.revision()))));
        assertEquals(before,store.account(memberAuth));
        assertEquals(1,store.trades(memberAuth).size());
        assertTrue(store.archives(memberAuth).isEmpty());
        assertEquals(0,jdbc.queryForObject("select count(*) from user_audit where action='SIMULATION_LEDGER_RESET'",Integer.class));
    }
}
