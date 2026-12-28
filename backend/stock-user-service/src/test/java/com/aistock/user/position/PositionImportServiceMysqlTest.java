package com.aistock.user.position;

import com.aistock.common.ApiResponse;
import com.aistock.common.BusinessException;
import com.aistock.user.watchlist.MarketIdentityClient;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.ZoneOffset;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;
import static org.junit.jupiter.api.Assertions.*;
import static com.aistock.user.position.PositionRecords.*;

@Tag("mysql")
class PositionImportServiceMysqlTest {
    private static MarketIdentityClient market(){
        return (id,token)->ApiResponse.success(new MarketIdentityClient.InstrumentView(id,id,"名称·"+id,false,"stock-market-service"),"t");
    }
    private static String csv(String... rows){return "instrumentId,quantity,averageCost\n"+String.join("\n",rows)+"\n";}
    private static void seed(PositionTestFixture f,String stock,String quantity,String cost){
        f.service.apply(f.owner,new PositionMutation(UUID.randomUUID(),"CREATE",null,stock,quantity,cost,null));
    }
    private static PositionImportService service(PositionTestFixture f,MarketIdentityClient market,int maxItems){
        var repo=new PositionImportRepository(f.db.jdbc(),f.context.getBean(PlatformTransactionManager.class));
        return new PositionImportService(repo,market,"fixture",Clock.fixed(f.db.clock().instant(),ZoneOffset.UTC),maxItems,1000000000L,new BigDecimal("1000000"));
    }
    private static String code(ThrowingRunnable action){return assertThrows(BusinessException.class,action::run).code();}
    private interface ThrowingRunnable{void run();}

    @Test void preflightAndApplyUpsertOnlyAndKeepManualMaintenanceUsable(){
        try(var f=new PositionTestFixture()){
            seed(f,"SH600030","1","20");
            var svc=service(f,market(),100);
            String content=csv("SH600030,2,25.86","SH600276,3,15");
            var preview=svc.preflight(f.owner,content);
            assertTrue(preview.valid());
            assertEquals("1",preview.bookRevision());
            assertEquals(2,preview.rows().size());
            assertEquals("UPDATE",preview.rows().get(0).action());
            assertEquals("25.860000",preview.rows().get(0).averageCost());
            assertEquals("1",preview.rows().get(0).currentQuantity());
            assertEquals("CREATE",preview.rows().get(1).action());
            assertEquals(1,preview.createCount());
            assertEquals(1,preview.updateCount());
            assertEquals(0,preview.unchangedCount());
            assertEquals(0,preview.retainedCount());
            assertTrue(preview.retained().isEmpty());

            UUID request=UUID.randomUUID();
            var receipt=svc.apply(f.owner,request,1L,content);
            assertEquals("IMPORTED",receipt.state());
            assertEquals("1",receipt.previousBookRevision());
            assertEquals("2",receipt.bookRevision());
            assertEquals(1,receipt.createdCount());
            assertEquals(1,receipt.updatedCount());
            var book=f.service.list(f.owner);
            assertEquals("2",book.bookRevision());
            assertEquals(2,book.items().size());
            var updated=book.items().stream().filter(item->item.instrumentId().equals("SH600030")).findFirst().orElseThrow();
            assertEquals("2",updated.quantity());
            assertEquals("25.860000",updated.averageCost());
            assertEquals("2",updated.revision());
            var created=book.items().stream().filter(item->item.instrumentId().equals("SH600276")).findFirst().orElseThrow();
            assertEquals("3",created.quantity());
            assertEquals("15.000000",created.averageCost());
            assertEquals("1",created.revision());

            assertEquals(receipt,svc.operation(f.owner,request));
            assertEquals(receipt,svc.apply(f.owner,request,1L,content));
            assertEquals("2",f.service.list(f.owner).bookRevision());
            assertEquals("RESOURCE_NOT_FOUND",code(()->svc.operation(f.other,request)));

            var manual=f.service.apply(f.owner,new PositionMutation(UUID.randomUUID(),"UPDATE",UUID.fromString(updated.positionId()),null,"4","30",Long.parseLong(updated.revision())));
            assertEquals("UPDATED",manual.state());
            assertEquals("3",f.service.list(f.owner).bookRevision());
        }
    }

    @Test void unlistedHoldingsAreRetainedAndNoopImportDoesNotAdvanceVersion(){
        try(var f=new PositionTestFixture()){
            seed(f,"SH600030","2","25.86");seed(f,"SZ000002","5","10");
            var svc=service(f,market(),100);
            String content=csv("SH600030,2,25.86");
            var preview=svc.preflight(f.owner,content);
            assertTrue(preview.valid());
            assertEquals("2",preview.bookRevision());
            assertEquals("UNCHANGED",preview.rows().get(0).action());
            assertEquals(0,preview.createCount());
            assertEquals(0,preview.updateCount());
            assertEquals(1,preview.unchangedCount());
            assertEquals(1,preview.retainedCount());
            assertEquals("SZ000002",preview.retained().get(0).instrumentId());
            var receipt=svc.apply(f.owner,UUID.randomUUID(),2L,content);
            assertEquals("UNCHANGED",receipt.state());
            assertEquals("2",receipt.previousBookRevision());
            assertEquals("2",receipt.bookRevision());
            assertEquals(1,receipt.unchangedCount());
            assertEquals(1,receipt.retainedCount());
            var book=f.service.list(f.owner);
            assertEquals("2",book.bookRevision());
            assertEquals(2,book.items().size());
        }
    }

    @Test void rowErrorsAndUnverifiedInstrumentsBlockApply(){
        try(var f=new PositionTestFixture()){
            seed(f,"SH600030","1","20");
            MarketIdentityClient demo=(id,token)->ApiResponse.success(new MarketIdentityClient.InstrumentView(id,id,"fixture",id.equals("SZ000002"),"stock-market-service"),"t");
            var svc=service(f,demo,100);
            String content=csv("SH600030,0,20","SH600030,1,20","SZ000002,5,10","BAD,5,10","SH600276,5,10,extra");
            var preview=svc.preflight(f.owner,content);
            assertFalse(preview.valid());
            assertEquals(5,preview.rows().size());
            for(var row:preview.rows())assertFalse(row.errors().isEmpty(),"row "+row.line());
            assertTrue(preview.rows().get(0).errors().contains("同一股票代码在文件中重复出现"));
            assertTrue(preview.rows().get(1).errors().contains("同一股票代码在文件中重复出现"));
            assertTrue(preview.rows().get(2).errors().contains("证券不存在或未核验"));
            assertTrue(preview.rows().get(3).errors().contains("股票代码须为 SH/SZ 加 6 位数字"));
            var actualError=preview.rows().get(4).errors().get(0);
            assertTrue(actualError.contains("每行必须为 3 列"),actualError);
            assertEquals("POSITION_IMPORT_INVALID",code(()->svc.apply(f.owner,UUID.randomUUID(),1L,content)));
            assertEquals("1",f.service.list(f.owner).bookRevision());
            assertEquals(1,f.service.list(f.owner).items().size());
        }
    }

    @Test void marketOutagePreflightIsUnavailableRatherThanInvalid(){
        try(var f=new PositionTestFixture()){
            var svc=service(f,(id,token)->{throw new RuntimeException("offline");},100);
            assertEquals("MARKET_SERVICE_UNAVAILABLE",code(()->svc.preflight(f.owner,csv("SH600030,1,20"))));
        }
    }

    @Test void staleBookVersionAndReusedRequestIdAreConflicts(){
        try(var f=new PositionTestFixture()){
            seed(f,"SH600030","1","20");
            var svc=service(f,market(),100);
            String content=csv("SH600030,2,25","SH600276,3,15");
            var preview=svc.preflight(f.owner,content);
            UUID request=UUID.randomUUID();
            seed(f,"SZ000002","5","10");
            assertEquals("POSITION_IMPORT_CONFLICT",code(()->svc.apply(f.owner,request,Long.parseLong(preview.bookRevision()),content)));
            assertEquals("2",f.service.list(f.owner).bookRevision());
            assertEquals(2,f.service.list(f.owner).items().size());
            var fresh=svc.preflight(f.owner,content);
            assertEquals("2",fresh.bookRevision());
            var receipt=svc.apply(f.owner,request,2L,content);
            assertEquals("IMPORTED",receipt.state());
            assertEquals("3",receipt.bookRevision());
            assertEquals("POSITION_REQUEST_CONFLICT",code(()->svc.apply(f.owner,request,2L,csv("SH600030,9,30"))));
        }
    }

    @Test void importRowLimitAndResultingPositionLimitAreEnforced(){
        try(var f=new PositionTestFixture()){
            seed(f,"SH600030","1","20");
            var svc=service(f,market(),2);
            var tooMany=svc.preflight(f.owner,csv("SH600276,3,15","SZ000002,5,10","SH600519,1,10"));
            assertFalse(tooMany.valid());
            assertTrue(tooMany.errors().stream().anyMatch(error->error.contains("一次最多导入")));
            String content=csv("SH600276,3,15","SZ000002,5,10");
            var preview=svc.preflight(f.owner,content);
            assertFalse(preview.valid());
            assertTrue(preview.errors().stream().anyMatch(error->error.contains("超过最多")));
            assertEquals("POSITION_LIMIT_REACHED",code(()->svc.apply(f.owner,UUID.randomUUID(),1L,content)));
            assertEquals("1",f.service.list(f.owner).bookRevision());
            assertEquals(1,f.service.list(f.owner).items().size());
        }
    }

    @Test void receiptInsertFailureRollsBackPositionsAndBookRevision(){
        try(var f=new PositionTestFixture()){
            seed(f,"SH600030","1","20");
            var svc=service(f,market(),100);
            f.db.jdbc().execute("DROP TRIGGER IF EXISTS reject_import_receipt");
            f.db.jdbc().execute("CREATE TRIGGER reject_import_receipt BEFORE INSERT ON position_import_operation FOR EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='fixture rejection'");
            try{
                var content=csv("SH600030,2,20","SH600276,3,15");
                assertThrows(RuntimeException.class,()->svc.apply(f.owner,UUID.randomUUID(),1L,content));
                assertEquals("1",f.service.list(f.owner).bookRevision());
                assertEquals(1,f.service.list(f.owner).items().size());
                assertEquals(0,f.db.jdbc().queryForObject("select count(*) from position_import_operation",Integer.class));
            }finally{f.db.jdbc().execute("DROP TRIGGER IF EXISTS reject_import_receipt");}
        }
    }
}
