package com.aistock.user.admin;

import com.aistock.common.ApiExceptionHandler;
import com.aistock.user.security.SecurityConfiguration;
import com.aistock.user.session.AuthController;
import com.aistock.user.session.Identity;
import com.aistock.user.session.SessionService;
import com.aistock.user.support.AuthDatabaseFixture;
import com.aistock.user.watchlist.PersonalStorage;
import com.aistock.user.watchlist.SimulationLedgerController;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.mock.web.MockCookie;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;
import org.springframework.test.context.web.WebAppConfiguration;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.web.context.WebApplicationContext;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@Tag("mysql") @WebAppConfiguration @SpringJUnitConfig(AdminAuditHttpTest.Config.class)
class AdminAuditHttpTest {
    @Configuration @EnableWebSecurity @EnableTransactionManagement @org.springframework.web.servlet.config.annotation.EnableWebMvc
    @Import({SecurityConfiguration.class,AuthController.class,AdminAuditController.class,SimulationLedgerController.class,ApiExceptionHandler.class})
    static class Config {
        @Bean AuthDatabaseFixture db(){return new AuthDatabaseFixture();}
        @Bean PlatformTransactionManager transactionManager(AuthDatabaseFixture db){return new DataSourceTransactionManager(db.jdbc().getDataSource());}
        @Bean SessionService sessions(AuthDatabaseFixture db){return new SessionService(db.jdbc(),new byte[32],db.clock());}
        @Bean AdminUserService admins(AuthDatabaseFixture db){return new AdminUserService(db.jdbc(),db.clock());}
        @Bean PersonalStorage storage(AuthDatabaseFixture db){return new PersonalStorage(db.jdbc(),null,null,db.clock());}
    }
    @Autowired WebApplicationContext context;
    @Autowired AuthDatabaseFixture db;
    @Autowired SessionService sessions;
    @Autowired AdminUserService admins;
    @Autowired PersonalStorage storage;
    private final ObjectMapper json=new ObjectMapper().findAndRegisterModules();
    private JdbcTemplate jdbc;
    private UUID admin;
    private UUID member;
    private MockCookie adminCookie;
    private MockCookie memberCookie;
    private MockMvc mvc;

    @BeforeEach void setup(){
        jdbc=db.jdbc();
        for(var table:new String[]{"login_session","user_audit","experiment_grant","simulation_import_operation","simulation_archive","simulation_order","simulation_trade_void","simulation_account","simulation_trade"})
            jdbc.update("delete from "+table);
        admin=account("admin@example.com").orElseGet(()->AdminUserServiceTest.admin(db));
        member=account("member@example.com").orElseGet(()->AdminUserServiceTest.member(db));
        // Previous tests in this class may downgrade/disable accounts; restore the fixture baseline.
        jdbc.update("update user_account set role_code='ADMIN',status='ENABLED',revision=0 where user_id=?",admin.toString());
        jdbc.update("update user_account set role_code='USER',status='ENABLED',revision=0 where user_id=?",member.toString());
        // Isolate from the bootstrap audit so each assertion accounts for exactly the rows it seeds.
        jdbc.update("delete from user_audit");
        adminCookie=new MockCookie("AISTOCK_SESSION",sessions.login("admin@example.com","Long-admin-password-1","test").rawToken());
        memberCookie=new MockCookie("AISTOCK_SESSION",sessions.login("member@example.com","Long-test-password-1","test").rawToken());
        mvc=MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    }
    private java.util.Optional<UUID> account(String email){
        return jdbc.query("select user_id from user_account where email_normalized=?",(r,n)->UUID.fromString(r.getString(1)),email).stream().findFirst();
    }
    private void audit(String id,UUID operator,UUID target,String action,String trace,Instant at){
        jdbc.update("insert into user_audit(audit_id,operator_id,target_id,action,result,trace_id,occurred_at) values(?,?,?,?,'SUCCESS',?,?)",
                id,operator==null?null:operator.toString(),target.toString(),action,trace,Timestamp.from(at));
    }
    private UsernamePasswordAuthenticationToken memberAuth(){
        return new UsernamePasswordAuthenticationToken(new Identity(member,"USER",false,1),null,List.of());
    }
    private MockCookie csrf(MockCookie session)throws Exception{
        var issued=mvc.perform(get("/api/v1/auth/csrf").cookie(session)).andReturn().getResponse();
        return MockCookie.parse(issued.getHeader("Set-Cookie"));
    }
    private static String resetBody(UUID requestId,int expectedRows,long expectedAccountRevision){
        return "{\"requestId\":\""+requestId+"\",\"expectedRows\":"+expectedRows+",\"expectedAccountRevision\":"+expectedAccountRevision+"}";
    }

    @Test void administratorReadsWhitelistedAuditsWhileAnonymousAndOrdinaryUsersAreRejected()throws Exception{
        var base=Instant.parse("2026-12-16T01:00:00Z");
        audit("00000000-0000-0000-0000-000000000001",admin,member,"SIMULATION_LEDGER_RESET","trace-http-0001",base);
        audit("00000000-0000-0000-0000-000000000002",admin,member,"ACCOUNT_STATUS","trace-http-0001",base.plusSeconds(7200));
        audit("00000000-0000-0000-0000-000000000003",admin,member,"EXPERIMENT_GRANT","trace-http-other",base.plusSeconds(3600));

        mvc.perform(get("/api/v1/admin/audits")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/admin/audits").cookie(memberCookie).header("X-Role","ADMIN")).andExpect(status().isForbidden());

        var response=mvc.perform(get("/api/v1/admin/audits").cookie(adminCookie)
                        .param("traceId","trace-http-0001").param("limit","20"))
                .andExpect(status().isOk()).andExpect(header().string("Cache-Control","no-store"))
                .andExpect(jsonPath("$.data.length()").value(2))
                .andExpect(jsonPath("$.data[0].auditId").value("00000000-0000-0000-0000-000000000002"))
                .andExpect(jsonPath("$.data[0].operatorId").value(admin.toString()))
                .andExpect(jsonPath("$.data[0].targetId").value(member.toString()))
                .andExpect(jsonPath("$.data[0].action").value("ACCOUNT_STATUS"))
                .andExpect(jsonPath("$.data[0].result").value("SUCCESS"))
                .andExpect(jsonPath("$.data[0].traceId").value("trace-http-0001"))
                .andExpect(jsonPath("$.data[0].source").value("USER"))
                .andExpect(jsonPath("$.data[1].auditId").value("00000000-0000-0000-0000-000000000001"))
                .andReturn();

        var body=response.getResponse().getContentAsString();
        var items=json.readTree(body).path("data");
        var keys=new TreeSet<String>();items.get(0).fieldNames().forEachRemaining(keys::add);
        assertEquals(Set.of("auditId","operatorId","targetId","action","result","traceId","occurredAt","source"),keys);
        for(var forbidden:List.of("email","password","token","requestbody","responsebody","credential"))
            assertFalse(body.toLowerCase(Locale.ROOT).contains(forbidden),forbidden);

        // No match is an empty list, not a permission failure.
        mvc.perform(get("/api/v1/admin/audits").cookie(adminCookie).param("traceId","trace-http"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data").isArray()).andExpect(jsonPath("$.data.length()").value(0));
        mvc.perform(get("/api/v1/admin/audits").cookie(adminCookie).param("traceId","trace-http-0001").param("limit","1"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.length()").value(1))
                .andExpect(jsonPath("$.data[0].auditId").value("00000000-0000-0000-0000-000000000002"));
        mvc.perform(get("/api/v1/admin/audits").cookie(adminCookie))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.length()").value(3))
                .andExpect(jsonPath("$.data[0].auditId").value("00000000-0000-0000-0000-000000000002"));
    }

    @Test void invalidQueriesAreRejectedAndNonGetMethodsAreNotAllowed()throws Exception{
        mvc.perform(get("/api/v1/admin/audits").cookie(adminCookie).param("limit","0")).andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        mvc.perform(get("/api/v1/admin/audits").cookie(adminCookie).param("limit","51")).andExpect(status().isBadRequest());
        mvc.perform(get("/api/v1/admin/audits").cookie(adminCookie).param("limit","abc")).andExpect(status().isBadRequest());
        mvc.perform(get("/api/v1/admin/audits").cookie(adminCookie).param("foo","1")).andExpect(status().isBadRequest());
        mvc.perform(get("/api/v1/admin/audits").cookie(adminCookie).param("traceId","a","b")).andExpect(status().isBadRequest());
        mvc.perform(get("/api/v1/admin/audits").cookie(adminCookie).param("traceId","a".repeat(65))).andExpect(status().isBadRequest());
        mvc.perform(get("/api/v1/admin/audits").cookie(adminCookie).param("traceId","bad\ntrace")).andExpect(status().isBadRequest());

        var csrf=csrf(adminCookie);
        var reset=post("/api/v1/admin/audits").cookie(adminCookie,csrf).header("X-XSRF-TOKEN",csrf.getValue())
                .header("Origin","http://127.0.0.1:15173").contentType("application/json").content("{}");
        mvc.perform(reset).andExpect(status().isMethodNotAllowed()).andExpect(jsonPath("$.code").value("METHOD_NOT_ALLOWED"));
        mvc.perform(post("/api/v1/admin/audits").cookie(adminCookie).header("Origin","http://127.0.0.1:15173").contentType("application/json").content("{}"))
                .andExpect(status().isForbidden());
    }

    @Test void ledgerResetAuditIsQueryableByRequestIdAndPermissionChangeByExistingTrace()throws Exception{
        var tx=new TransactionTemplate(new DataSourceTransactionManager(jdbc.getDataSource()));
        var memberAuth=memberAuth();
        tx.executeWithoutResult(s->storage.setAccount(memberAuth,new PersonalStorage.AccountUpdate(200_000L,0)));
        tx.execute(s->storage.append(memberAuth,new PersonalStorage.Batch(UUID.randomUUID(),0,
                List.of(new PersonalStorage.Trade(0,"SH600030",LocalDate.of(2025,5,7),100,1000,500,"归档测试",false)))));
        var acct=storage.account(memberAuth);
        assertEquals(1,acct.tradeCount());
        var requestId=UUID.randomUUID();
        var csrf=csrf(memberCookie);
        mvc.perform(post("/api/v1/users/me/simulation-ledger/reset").cookie(memberCookie,csrf)
                        .header("X-XSRF-TOKEN",csrf.getValue()).header("Origin","http://127.0.0.1:15173")
                        .contentType("application/json").content(resetBody(requestId,acct.tradeCount(),acct.revision())))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.archiveId").exists());

        mvc.perform(get("/api/v1/admin/audits").cookie(adminCookie).param("traceId",requestId.toString()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.length()").value(1))
                .andExpect(jsonPath("$.data[0].action").value("SIMULATION_LEDGER_RESET"))
                .andExpect(jsonPath("$.data[0].operatorId").value(member.toString()))
                .andExpect(jsonPath("$.data[0].targetId").value(member.toString()))
                .andExpect(jsonPath("$.data[0].result").value("SUCCESS"))
                .andExpect(jsonPath("$.data[0].source").value("USER"));

        // Existing permission changes keep their established action codes and traces.
        admins.setStatus(admin,member,"DISABLED",0,"trace-perm-0001");
        mvc.perform(get("/api/v1/admin/audits").cookie(adminCookie).param("traceId","trace-perm-0001"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.length()").value(1))
                .andExpect(jsonPath("$.data[0].action").value("ACCOUNT_STATUS"))
                .andExpect(jsonPath("$.data[0].operatorId").value(admin.toString()))
                .andExpect(jsonPath("$.data[0].targetId").value(member.toString()));
    }

    @Test void downgradedOrDisabledAdministratorIsRejected()throws Exception{
        jdbc.update("update user_account set role_code='USER' where user_id=?",admin.toString());
        mvc.perform(get("/api/v1/admin/audits").cookie(adminCookie)).andExpect(status().isForbidden());
        jdbc.update("update user_account set role_code='ADMIN',status='DISABLED' where user_id=?",admin.toString());
        mvc.perform(get("/api/v1/admin/audits").cookie(adminCookie)).andExpect(status().isUnauthorized());
    }
}
