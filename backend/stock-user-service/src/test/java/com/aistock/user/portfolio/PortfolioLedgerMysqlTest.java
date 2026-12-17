package com.aistock.user.portfolio;

import com.aistock.common.ApiResponse;
import com.aistock.common.BusinessException;
import com.aistock.user.position.PositionPersistenceConfiguration;
import com.aistock.user.position.PositionRepository;
import com.aistock.user.position.PositionRecords;
import com.aistock.user.position.PositionService;
import com.aistock.user.position.PositionImportService;
import com.aistock.user.session.Identity;
import com.aistock.user.support.AuthDatabaseFixture;
import com.aistock.user.watchlist.MarketIdentityClient;
import com.baomidou.mybatisplus.autoconfigure.MybatisPlusAutoConfiguration;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.jdbc.DataSourceTransactionManagerAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import static com.aistock.user.portfolio.PortfolioLedgerRecords.*;
import static org.junit.jupiter.api.Assertions.*;

@Tag("mysql")
class PortfolioLedgerMysqlTest {
    private final AuthDatabaseFixture f=new AuthDatabaseFixture();
    private final Clock clock=Clock.fixed(Instant.parse("2026-09-30T00:00:00Z"),ZoneOffset.UTC);
    private final ObjectMapper json=new ObjectMapper().findAndRegisterModules();
    private final PortfolioLedgerService ledger=new PortfolioLedgerService(f.jdbc(),transactionManager(),json,clock);

    private PlatformTransactionManager transactionManager(){
        return new org.springframework.jdbc.datasource.DataSourceTransactionManager(f.jdbc().getDataSource());
    }
    private Identity user(){
        UUID id=UUID.randomUUID();
        f.jdbc().update("INSERT INTO user_account(user_id,email,email_normalized,email_verified_at,password_hash,role_code,status,nickname,credential_version,created_at) VALUES (?,?,?,now(3),'fixture','USER','ENABLED','fixture',1,now(3))",
                id.toString(),id+"@example.com",id+"@example.com");
        return new Identity(id,"USER",false,1);
    }
    private void opening(Identity owner,String instrument,long quantity,String cost,int revision){
        f.jdbc().update("insert into position_book(user_id,revision,updated_at) values(?,?,now(3)) on duplicate key update revision=?",owner.userId().toString(),revision,revision);
        f.jdbc().update("insert into `position`(position_id,user_id,instrument_id,quantity,average_cost,revision,created_at,updated_at) values(?,?,?,?,?,1,now(3),now(3))",
                UUID.randomUUID().toString(),owner.userId().toString(),instrument,quantity,new BigDecimal(cost));
    }
    private static TransactionInput input(String txId,String type,String instrument,String date,Long qty,String price,String fee,String amount,String note){
        return new TransactionInput(txId,type,instrument,date,qty,price,fee,amount,note);
    }
    private static TransactionInput input(String type,String instrument,String date,Long qty,String price,String fee,String amount,String note){
        return input(UUID.randomUUID().toString(),type,instrument,date,qty,price,fee,amount,note);
    }
    private static BusinessException expectError(Runnable action,String code,int status){
        BusinessException error=assertThrows(BusinessException.class,action::run);
        assertEquals(code,error.code());
        assertEquals(status,error.status().value());
        return error;
    }

    @Test void openSnapshotsHoldingsLocksManualEditsAndFeedsDerivedPositions(){
        Identity owner=user(),other=user();
        opening(owner,"SH600030",100,"10.000000",5);
        opening(owner,"SZ000002",50,"20.000000",5);
        assertFalse(ledger.active(owner.userId()));
        assertFalse(ledger.state(owner.userId()).active());
        assertEquals(List.of(),ledger.transactions(owner.userId()).items());

        LedgerState state=ledger.open(owner.userId(),"2026-09-01");
        assertTrue(state.active());
        assertEquals("2026-09-01",state.startDate());
        assertEquals(0,state.revision());
        assertEquals(0,state.cashFen());
        assertEquals(2,state.openingPositions().size());
        assertEquals("SH600030",state.openingPositions().get(0).instrumentId());
        assertEquals("10.000000",state.openingPositions().get(0).averageCost());
        assertEquals("SZ000002",state.openingPositions().get(1).instrumentId());
        assertEquals(state.openingPositions(),state.positions());
        assertEquals(0,state.transactionCount());
        assertNotNull(state.openedAt());

        LedgerState again=ledger.open(owner.userId(),"2026-09-01");
        assertEquals(state.revision(),again.revision());
        assertEquals(state.openedAt(),again.openedAt());
        expectError(()->ledger.open(owner.userId(),"2026-09-02"),"PORTFOLIO_LEDGER_ALREADY_OPEN",409);
        expectError(()->ledger.open(owner.userId(),"2026-10-01"),"PORTFOLIO_LEDGER_INPUT_INVALID",422);
        expectError(()->ledger.open(owner.userId(),"bad"),"VALIDATION_FAILED",400);

        var context=cx();
        try{
            var repo=new PositionRepository(context.getBean(com.aistock.user.position.PositionMapper.class),context.getBean(PlatformTransactionManager.class),json,100);
            MarketIdentityClient market=(id,token)->ApiResponse.success(new MarketIdentityClient.InstrumentView(id,id,id,false,"stock-market-service"),"t");
            var positions=new PositionService(repo,market,"fixture",clock,1_000_000_000L,new BigDecimal("1000000"),ledger);
            var book=positions.list(owner);
            assertEquals("L0",book.bookRevision());
            assertEquals(2,book.items().size());
            assertEquals("SH600030",book.items().get(0).instrumentId());
            assertEquals("100",book.items().get(0).quantity());
            assertEquals("10.000000",book.items().get(0).averageCost());
            assertEquals("0",book.items().get(0).revision());
            UUID stable=UUID.fromString(book.items().get(0).positionId());
            assertEquals(stable,UUID.fromString(positions.list(owner).items().get(0).positionId()));

            var mutation=new PositionRecords.PositionMutation(UUID.randomUUID(),"CREATE",null,"SH600031","1","1",null);
            expectError(()->positions.apply(owner,mutation),"PORTFOLIO_LEDGER_ACTIVE",409);
            var update=new PositionRecords.PositionMutation(UUID.randomUUID(),"UPDATE",UUID.fromString(book.items().get(0).positionId()),null,"2","10",0L);
            expectError(()->positions.apply(owner,update),"PORTFOLIO_LEDGER_ACTIVE",409);
            var imports=new PositionImportService(null,null,"fixture",clock,100,1_000_000_000L,new BigDecimal("1000000"),ledger);
            expectError(()->imports.preflight(owner,"instrumentId,quantity,averageCost\nSH600032,1,1"),"PORTFOLIO_LEDGER_ACTIVE",409);
            expectError(()->imports.apply(owner,UUID.randomUUID(),0,"instrumentId,quantity,averageCost\nSH600032,1,1"),"PORTFOLIO_LEDGER_ACTIVE",409);

            // 另一账号不受影响、状态独立。
            assertFalse(ledger.state(other.userId()).active());
            assertEquals(List.of(),ledger.transactions(other.userId()).items());
            var otherState=ledger.open(other.userId(),"2026-09-10");
            assertTrue(otherState.active());
            assertEquals(0,otherState.openingPositions().size());

            // 流水改变推导持仓与账本版本。
            var deposited=ledger.append(owner.userId(),input("DEPOSIT",null,"2026-09-02",null,null,null,"1000.00",null));
            assertEquals(1,deposited.transaction().seq());
            assertEquals(100000,deposited.transaction().amountFen());
            assertEquals(100000,deposited.ledger().cashFen());
            assertEquals(1,deposited.ledger().revision());
            var bought=ledger.append(owner.userId(),input("BUY","SZ000002","2026-09-03",10L,"21.00","5.00",null,""));
            // 现金 100000 - (10*2100 + 500) = 78500；成本 (50*20 + 10*21 + 5)/60 = 20.25
            assertEquals(78500,bought.ledger().cashFen());
            assertEquals(60,bought.ledger().positions().stream().filter(p->p.instrumentId().equals("SZ000002")).findFirst().orElseThrow().quantity());
            assertEquals("20.250000",bought.ledger().positions().stream().filter(p->p.instrumentId().equals("SZ000002")).findFirst().orElseThrow().averageCost());
            var after=positions.list(owner);
            assertEquals("L2",after.bookRevision());
            assertEquals(2,after.items().size());
            assertEquals("60",after.items().get(1).quantity());
            assertEquals("2",after.items().get(0).revision());
        }finally{context.close();}
    }

    private org.springframework.context.ConfigurableApplicationContext cx(){
        var c=new org.springframework.context.annotation.AnnotationConfigApplicationContext();
        c.registerBean(DataSource.class,()->f.jdbc().getDataSource());
        c.register(DataSourceTransactionManagerAutoConfiguration.class,MybatisPlusAutoConfiguration.class,PositionPersistenceConfiguration.class);
        c.refresh();
        return c;
    }

    @Test void appendsAllTransactionTypesValidatesBalanceAndReplaysIdempotently(){
        Identity owner=user(),other=user();
        opening(owner,"SH600030",100,"10.000000",1);
        ledger.open(owner.userId(),"2026-09-01");

        var deposit=input("DEPOSIT",null,"2026-09-01",null,null,null,"5000.00",null);
        ledger.append(owner.userId(),deposit);
        ledger.append(owner.userId(),input("BUY","SZ000002","2026-09-02",100L,"20.00","5.00",null,null));
        ledger.append(owner.userId(),input("SELL","SH600030","2026-09-03",40L,"12.00","2.00",null,""));
        ledger.append(owner.userId(),input("DIVIDEND","SH600030","2026-09-04",null,null,null,"100.00",null));
        ledger.append(owner.userId(),input("FEE","SH600030","2026-09-04",null,null,null,"5.00",null));
        ledger.append(owner.userId(),input("CORRECTION","SZ000002","2026-09-05",10L,null,null,null,"补记数量"));
        ledger.append(owner.userId(),input("CORRECTION",null,"2026-09-05",null,null,null,"-1.00","现金更正"));
        var last=input("WITHDRAW",null,"2026-09-06",null,null,null,"1000.00",null);
        var result=ledger.append(owner.userId(),last);

        // 现金：500000 - 200500 + 47800 + 10000 - 500 - 100 - 100000 = 256700
        assertEquals(256700,result.ledger().cashFen());
        assertEquals(8,result.ledger().transactionCount());
        assertEquals(8,result.ledger().revision());
        assertEquals(8,result.transaction().seq());
        var sh=result.ledger().positions().stream().filter(p->p.instrumentId().equals("SH600030")).findFirst().orElseThrow();
        var sz=result.ledger().positions().stream().filter(p->p.instrumentId().equals("SZ000002")).findFirst().orElseThrow();
        assertEquals(60,sh.quantity());
        assertEquals("10.000000",sh.averageCost());
        assertEquals(110,sz.quantity());
        assertEquals("20.050000",sz.averageCost());
        assertEquals(-100000,result.transaction().amountFen());

        var rows=ledger.transactions(owner.userId()).items();
        assertEquals(8,rows.size());
        assertEquals(List.of("DEPOSIT","BUY","SELL","DIVIDEND","FEE","CORRECTION","CORRECTION","WITHDRAW"),rows.stream().map(LedgerTransaction::type).toList());
        assertEquals("2026-09-05",rows.get(5).tradeDate());
        assertEquals(10L,rows.get(5).quantity());
        assertEquals("补记数量",rows.get(5).note());
        assertEquals("2026-09-06",rows.get(7).tradeDate());

        // 幂等重放：相同 txId + 相同内容返回原记录，不新增流水、不改版本。
        var replay=ledger.append(owner.userId(),last);
        assertEquals(8,replay.transaction().seq());
        assertEquals(8,replay.ledger().transactionCount());
        assertEquals(8,replay.ledger().revision());
        expectError(()->ledger.append(owner.userId(),input(last.txId(),"WITHDRAW",null,"2026-09-06",null,null,null,"999.00",null)),"REQUEST_CONFLICT",409);

        // 跨账号隔离：第二账号未启用账本拒绝；使用相同 txId 不冲突。
        expectError(()->ledger.append(other.userId(),last),"PORTFOLIO_LEDGER_NOT_OPEN",409);
        ledger.open(other.userId(),"2026-09-01");
        // 同 txId 在另一账号可作为独立流水使用（唯一约束按账号隔离）。
        var otherDeposit=ledger.append(other.userId(),input(last.txId(),"DEPOSIT",null,"2026-09-01",null,null,null,"5000.00",null));
        assertEquals(1,otherDeposit.ledger().transactionCount());
        assertEquals(500000,otherDeposit.ledger().cashFen());

        long revisionBefore=result.ledger().revision();
        int countBefore=result.ledger().transactionCount();
        expectError(()->ledger.append(owner.userId(),input("BUY",null,"2026-09-07",1L,"10.00",null,null,null)),"PORTFOLIO_LEDGER_INPUT_INVALID",422);
        expectError(()->ledger.append(owner.userId(),input("BUY","SH600030","2026-09-07",1L,"10.00",null,"1.00",null)),"PORTFOLIO_LEDGER_INPUT_INVALID",422);
        expectError(()->ledger.append(owner.userId(),input("BUY","SH600030","2026-09-07",0L,"10.00",null,null,null)),"PORTFOLIO_LEDGER_INPUT_INVALID",422);
        expectError(()->ledger.append(owner.userId(),input("BUY","SH600030","2026-09-07",1L,"10.123",null,null,null)),"PORTFOLIO_LEDGER_INPUT_INVALID",422);
        expectError(()->ledger.append(owner.userId(),input("BUY","SH600030","2026-09-07",1L,"-1.00",null,null,null)),"PORTFOLIO_LEDGER_INPUT_INVALID",422);
        expectError(()->ledger.append(owner.userId(),input("SELL","SH600030","2026-09-07",61L,"10.00",null,null,null)),"PORTFOLIO_LEDGER_INVALID_BALANCE",422);
        expectError(()->ledger.append(owner.userId(),input("WITHDRAW",null,"2026-09-07",null,null,null,"999999.00",null)),"PORTFOLIO_LEDGER_INVALID_BALANCE",422);
        // 回补到更早日期也不能破坏当时余额：SZ 在 2026-09-01 尚未持有。
        expectError(()->ledger.append(owner.userId(),input("SELL","SZ000002","2026-09-01",10L,"20.00",null,null,null)),"PORTFOLIO_LEDGER_INVALID_BALANCE",422);
        expectError(()->ledger.append(owner.userId(),input("DEPOSIT",null,"2026-08-31",null,null,null,"1.00",null)),"PORTFOLIO_LEDGER_INPUT_INVALID",422);
        expectError(()->ledger.append(owner.userId(),input("DEPOSIT",null,"2026-10-01",null,null,null,"1.00",null)),"PORTFOLIO_LEDGER_INPUT_INVALID",422);
        expectError(()->ledger.append(owner.userId(),input("DEPOSIT","SH600030","2026-09-07",null,null,null,"1.00",null)),"PORTFOLIO_LEDGER_INPUT_INVALID",422);
        expectError(()->ledger.append(owner.userId(),input("DEPOSIT",null,"2026-09-07",null,null,null,"-1.00",null)),"PORTFOLIO_LEDGER_INPUT_INVALID",422);
        expectError(()->ledger.append(owner.userId(),input("CORRECTION","SH600030","2026-09-07",5L,null,null,null,"")),"PORTFOLIO_LEDGER_INPUT_INVALID",422);
        expectError(()->ledger.append(owner.userId(),input("CORRECTION","SH600030","2026-09-07",-1000L,null,null,null,"负调整")),"PORTFOLIO_LEDGER_INVALID_BALANCE",422);
        expectError(()->ledger.append(owner.userId(),input("CORRECTION",null,"2026-09-07",null,null,null,null,"缺少数值")),"PORTFOLIO_LEDGER_INPUT_INVALID",422);
        expectError(()->ledger.append(owner.userId(),input("TRANSFER",null,"2026-09-07",null,null,null,"1.00",null)),"PORTFOLIO_LEDGER_INPUT_INVALID",422);
        expectError(()->ledger.append(owner.userId(),input("DEPOSIT",null,"2026-09-07",null,null,null,"1.00","x".repeat(201))),"PORTFOLIO_LEDGER_INPUT_INVALID",422);
        expectError(()->ledger.append(owner.userId(),input("DEPOSIT",null,"2026-09-07",null,null,null,"1.00","坏\u0001字符")),"PORTFOLIO_LEDGER_INPUT_INVALID",422);
        expectError(()->ledger.append(owner.userId(),new TransactionInput("bad","DEPOSIT",null,"2026-09-07",null,null,null,"1.00",null)),"VALIDATION_FAILED",400);
        // 失败不落库：版本与流水数保持不变。
        var unchanged=ledger.state(owner.userId());
        assertEquals(revisionBefore,unchanged.revision());
        assertEquals(countBefore,unchanged.transactionCount());
    }

    @Test void rejectsAppendBeyondTransactionLimit(){
        Identity owner=user();
        ledger.open(owner.userId(),"2026-09-01");
        String hash="a".repeat(64);
        for(int i=1;i<=1000;i++){
            UUID txId=UUID.nameUUIDFromBytes(("limit-"+i).getBytes());
            f.jdbc().update("INSERT INTO portfolio_tx(user_id,seq_no,tx_id,type,instrument_id,trade_date,quantity,price_fen,fee_fen,amount_fen,note,payload_hash,created_at) VALUES (?,?,?,'DEPOSIT',NULL,'2026-09-02',NULL,NULL,0,100,'',?,now(3))",
                    owner.userId().toString(),i,txId.toString(),hash);
        }
        expectError(()->ledger.append(owner.userId(),input("DEPOSIT",null,"2026-09-03",null,null,null,"1.00",null)),"PORTFOLIO_LEDGER_LIMIT",422);
        assertEquals(1000,ledger.state(owner.userId()).transactionCount());
    }
}
