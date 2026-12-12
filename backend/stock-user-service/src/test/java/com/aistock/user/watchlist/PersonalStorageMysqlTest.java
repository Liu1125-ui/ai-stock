package com.aistock.user.watchlist;
import com.aistock.user.support.AuthDatabaseFixture;
import com.aistock.user.session.Identity;
import com.aistock.common.BusinessException;
import java.util.*;
import java.time.LocalDate;
import org.junit.jupiter.api.*;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import static org.junit.jupiter.api.Assertions.*;
import static com.aistock.user.watchlist.PersonalStorage.*;

@Tag("mysql")
class PersonalStorageMysqlTest {
 @Test void labelsAndLedgerArePrivateAndAtomic(){
  var f=new AuthDatabaseFixture();
  var db=f.jdbc();
  var store=new PersonalStorage(db);
  var tx=new TransactionTemplate(new DataSourceTransactionManager(db.getDataSource()));
  var a=UUID.randomUUID(); var b=UUID.randomUUID();
  var first=new UsernamePasswordAuthenticationToken(new Identity(a,"USER",false,1),null);
  var second=new UsernamePasswordAuthenticationToken(new Identity(b,"USER",false,1),null);
  var repo=new WatchlistRepository(db);
  for(var user:List.of(a,b)){
   new WatchlistMysqlTest().user(f,user);
   repo.add(user,"SH600030",f.clock().instant());
  }
  var tag=new Label("SH600030","银行观察",true);
  tx.executeWithoutResult(s->store.update(first,List.of(tag)));
  assertEquals(List.of(tag),new PersonalStorage(db).labels(first));
  assertTrue(store.labels(second).isEmpty());
  assertThrows(BusinessException.class,()->tx.executeWithoutResult(s->store.update(first,List.of(
   new Label("SH600030",null,false),new Label("SH600004","测试",null)))));
  assertEquals(List.of(tag),store.labels(first));
  var trade=new Trade("SH600030",LocalDate.of(2025,5,7),100,3100,500);
  var batch=new Batch(UUID.randomUUID(),0,List.of(trade));
  for(int i=0;i<2;i++)assertEquals(List.of(trade),tx.execute(s->store.append(first,batch)));
  assertThrows(BusinessException.class,()->tx.executeWithoutResult(s->store.append(first,new Batch(UUID.randomUUID(),0,List.of(trade)))));
  assertTrue(store.trades(second).isEmpty());
  repo.delete(a,"SH600030");
  assertTrue(store.labels(first).isEmpty());
  assertEquals(List.of(trade),new PersonalStorage(db).trades(first));
 }
}
