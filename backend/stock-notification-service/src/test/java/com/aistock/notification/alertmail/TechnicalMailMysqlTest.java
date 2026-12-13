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
 void capture(String date){mail.record(owner.toString(),"SH600030",LocalDate.parse(date),"UP","v1","rev");}
 String state(){return jdbc.queryForObject("select mail_state from technical_signal where owner_id=? and trade_day='2026-10-10'",String.class,owner.toString());}
 @Test void dedup(){when(smtp.send(any())).thenReturn(AlertMailTransport.Result.ACCEPTED);capture("2026-10-09");mail.tick();capture("2026-10-10");mail.tick();verify(smtp).send(any());assertEquals("ACCEPTED",state());}
 @Test void changed(){preference(true,3);mail.tick();verify(smtp,never()).send(any());assertEquals("CANCELLED",state());}
 @Test void stopped(){jdbc.update("delete from technical_subscription where owner_id=?",owner.toString());mail.tick();verify(smtp,never()).send(any());assertEquals("CANCELLED",state());}
 @Test void uncertain(){when(smtp.send(any())).thenReturn(AlertMailTransport.Result.UNKNOWN);mail.tick();mail.tick();verify(smtp).send(any());assertEquals("UNKNOWN",state());}
}
