package com.aistock.notification.alertmail;
import com.aistock.notification.alert.*;
import java.time.*;
import org.junit.jupiter.api.*;
import static org.mockito.Mockito.*;
import static org.junit.jupiter.api.Assertions.*;
@Tag("mysql") class TechnicalMailMysqlTest extends AlertMailDatabaseFixture {
 SmtpAlertMailTransport smtp;
 TechnicalMail mail;
 @BeforeEach void prepare(){
  preference(true,1);
  var accounts=mock(AlertMailAccountClient.class);
  smtp=mock(SmtpAlertMailTransport.class);
  when(smtp.ready()).thenReturn(true);
  when(accounts.target(owner,7)).thenReturn(new AlertMailAccountClient.MailTarget(owner,"ENABLED",7,true,"tester@example.com",clock.instant()));
  mail=new TechnicalMail(jdbc,accounts,smtp,new AlertMailConfiguration.Policy(false,3,Duration.ofMinutes(2),Duration.ofDays(1),2000,60,300),clock,true);
  jdbc.update("insert into technical_subscription(owner_id,stock,revision,since_day,result_code,mail_account,mail_since) values(?,'SH600030','rev','2026-10-01','UP',7,'2026-10-09')",owner.toString());
  capture("2026-10-10");
 }
 @AfterEach void cleanup(){
  jdbc.update("delete from technical_signal where owner_id=?",owner.toString());
  jdbc.update("delete from technical_subscription where owner_id=?",owner.toString());
  jdbc.update("delete from notification_preference where user_id=?",owner.toString());
 }
 void capture(String date){mail.record(owner.toString(),"SH600030",LocalDate.parse(date),"UP","v1","rev");}
 String state(){return jdbc.queryForObject("select mail_state from technical_signal where owner_id=? and trade_day='2026-10-10'",String.class,owner.toString());}
 @Test void dedup(){when(smtp.send(any())).thenReturn(AlertMailTransport.Result.ACCEPTED);capture("2026-10-09");mail.tick();capture("2026-10-10");mail.tick();verify(smtp).send(any());assertEquals("ACCEPTED",state());}
 @Test void changed(){preference(true,3);mail.tick();verify(smtp,never()).send(any());assertEquals("CANCELLED",state());}
 @Test void stopped(){jdbc.update("delete from technical_subscription where owner_id=?",owner.toString());mail.tick();verify(smtp,never()).send(any());assertEquals("CANCELLED",state());}
 @Test void uncertain(){when(smtp.send(any())).thenReturn(AlertMailTransport.Result.UNKNOWN);mail.tick();mail.tick();verify(smtp).send(any());assertEquals("UNKNOWN",state());}
 @Test void sameDayDuplicateKeepsSingleRecordAndSingleMailWithExtendedCode(){
  var stored=jdbc.queryForObject("select count(*) from technical_signal where owner_id=? and stock='SH600030' and trade_day='2026-10-10'",Integer.class,owner.toString());
  assertEquals(1,stored);
  // 同股同日重复检查：即使命中新组合代码也不新增记录、不改写已有结果。
  mail.record(owner.toString(),"SH600030",LocalDate.parse("2026-10-10"),"DOWN_VOLUME_FALL3_BRKDOWN","v2","rev");
  mail.record(owner.toString(),"SH600030",LocalDate.parse("2026-10-10"),"UP","v2","rev");
  assertEquals(1,jdbc.queryForObject("select count(*) from technical_signal where owner_id=? and trade_day='2026-10-10'",Integer.class,owner.toString()));
  assertEquals("UP",jdbc.queryForObject("select result_code from technical_signal where owner_id=? and trade_day='2026-10-10'",String.class,owner.toString()));
  when(smtp.send(any())).thenReturn(AlertMailTransport.Result.ACCEPTED);
  mail.tick();
  mail.record(owner.toString(),"SH600030",LocalDate.parse("2026-10-10"),"UP","v2","rev");
  mail.tick();
  var captor=org.mockito.ArgumentCaptor.forClass(AlertMailTransport.Command.class);
  verify(smtp,times(1)).send(captor.capture());
  assertEquals(1,(int)jdbc.queryForObject("select count(*) from technical_signal where owner_id=? and trade_day='2026-10-10'",Integer.class,owner.toString()));
  assertTrue(captor.getValue().body().contains("MA5 上穿 MA20"));
  assertTrue(captor.getValue().body().contains("历史窗口均不含当日"));
  assertEquals("ACCEPTED",state());
 }
 @Test void storesExtendedCombinationCodeInWidenedColumn(){
  String code="DOWN_VOLUME_FALL3_BRKDOWN";
  assertEquals(25,code.length());
  mail.record(owner.toString(),"SZ000002",LocalDate.parse("2026-10-10"),code,"v1","rev");
  assertEquals(code,jdbc.queryForObject("select result_code from technical_signal where owner_id=? and stock='SZ000002' and trade_day='2026-10-10'",String.class,owner.toString()));
  assertEquals(64,jdbc.queryForObject("select character_maximum_length from information_schema.columns where table_schema=database() and table_name='technical_signal' and column_name='result_code'",Integer.class));
 }
}
