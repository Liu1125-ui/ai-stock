package com.aistock.user.registration;

import com.aistock.common.BusinessException;
import com.aistock.user.account.PasswordHasher;
import com.aistock.user.account.UserRepository;
import com.aistock.user.session.SessionRepository;
import com.aistock.user.support.AuthDatabaseFixture;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

@Tag("mysql")
class PasswordResetMysqlTest {
    private final byte[] key="0123456789abcdef0123456789abcdef".getBytes(StandardCharsets.US_ASCII);
    private final RegistrationPayloadCodec codec=new RegistrationPayloadCodec(key);

    private PasswordResetService service(AuthDatabaseFixture db){
        return new PasswordResetService(db.jdbc(),key,new RegistrationPayloadCodec(key),db.clock(),new RateLimitService(db.jdbc(),key));
    }
    private String wrong(String code){return code.equals("000000")?"999999":"000000";}
    private UUID addUser(AuthDatabaseFixture db,String email,String password) {
        UUID id=UUID.randomUUID();
        new UserRepository(db.jdbc()).insertVerifiedOrdinaryUser(id,email,new PasswordHasher().encode(password),"测试用户",db.clock().instant());
        return id;
    }

    @Test void resetsPasswordAndRevokesSessionsOnlyAfterCorrectCode() {
        var db=new AuthDatabaseFixture(); var jdbc=db.jdbc(); var service=service(db);
        String email=UUID.randomUUID()+"@example.com",source="test-"+UUID.randomUUID();
        String old="Old-password-123", fresh="New-password-456";
        UUID user=addUser(db,email,old);
        String tokenHash="a".repeat(64);
        new SessionRepository(jdbc).create(UUID.randomUUID(),user,tokenHash,1,db.clock().instant(),db.clock().instant().plusSeconds(3600));
        var view=service.request(email,source);
        var mail=RegistrationTestMail.read(jdbc,view.challengeId(),codec);
        service.confirm(view.challengeId(),mail.code(),fresh,source);
        String passwordHash=jdbc.queryForObject("select password_hash from user_account where user_id=?",String.class,user.toString());
        assertTrue(new PasswordHasher().matches(fresh,passwordHash));
        assertFalse(new PasswordHasher().matches(old,passwordHash));
        var account=new UserRepository(jdbc).findById(user).orElseThrow();
        assertEquals(2L,account.credentialVersion());
        assertEquals(1L,account.revision());
        assertNotNull(jdbc.queryForObject("select revoked_at from login_session where user_id=?",java.sql.Timestamp.class,user.toString()));
        assertTrue(new SessionRepository(jdbc).resolve(tokenHash,db.clock().instant()).isEmpty());
        assertThrows(BusinessException.class,()->service.confirm(view.challengeId(),mail.code(),fresh,source));
    }

    @Test void wrongCodeCommitsAttemptsAndLocksAfterFiveFailures() {
        var db=new AuthDatabaseFixture(); var service=service(db);
        String email=UUID.randomUUID()+"@example.com",source="test-"+UUID.randomUUID();
        String password="Fixture-password-1";
        UUID user=addUser(db,email,password);
        var view=service.request(email,source);
        var mail=RegistrationTestMail.read(db.jdbc(),view.challengeId(),codec);
        for(int attempt=0;attempt<5;attempt++){
            assertEquals("CHALLENGE_INVALID",assertThrows(BusinessException.class,()->service.confirm(view.challengeId(),wrong(mail.code()),password,source)).code());
        }
        assertEquals(5,db.jdbc().queryForObject("select failed_attempts from registration_challenge where challenge_id=?",Integer.class,view.challengeId().toString()));
        assertThrows(BusinessException.class,()->service.confirm(view.challengeId(),mail.code(),password,source));
        String hash=db.jdbc().queryForObject("select password_hash from user_account where user_id=?",String.class,user.toString());
        assertTrue(new PasswordHasher().matches(password,hash));
    }

    @Test void supersedingInvalidatesPreviousCodeAndExpiryIsEnforced() {
        var db=new AuthDatabaseFixture(); var service=service(db);
        String email=UUID.randomUUID()+"@example.com",source="test-"+UUID.randomUUID();
        String password="Fixture-password-2";
        UUID user=addUser(db,email,password);
        var first=service.request(email,source);
        var oldMail=RegistrationTestMail.read(db.jdbc(),first.challengeId(),codec);
        assertThrows(BusinessException.class,()->service.request(email,source));
        db.clock().advance(Duration.ofSeconds(61));
        var second=service.request(email,source);
        assertThrows(BusinessException.class,()->service.confirm(first.challengeId(),oldMail.code(),password,source));
        var newMail=RegistrationTestMail.read(db.jdbc(),second.challengeId(),codec);
        db.clock().advance(Duration.ofMinutes(11));
        assertThrows(BusinessException.class,()->service.confirm(second.challengeId(),newMail.code(),password,source));
        String hash=db.jdbc().queryForObject("select password_hash from user_account where user_id=?",String.class,user.toString());
        assertTrue(new PasswordHasher().matches(password,hash));
    }

    @Test void unknownAndDisabledEmailsDoNotCreateUsableChallenges() {
        var db=new AuthDatabaseFixture(); var service=service(db);
        String source="test-"+UUID.randomUUID();
        String missing=UUID.randomUUID()+"@example.com";
        var unknown=service.request(missing,source);
        assertNotNull(unknown.challengeId());
        assertEquals(0,db.jdbc().queryForObject("select count(*) from registration_challenge where email_normalized=?",Integer.class,missing));
        assertThrows(BusinessException.class,()->service.confirm(unknown.challengeId(),"123456","Fixture-password-3",source));
        String disabled=UUID.randomUUID()+"@example.com";
        UUID user=addUser(db,disabled,"Fixture-password-4");
        db.jdbc().update("update user_account set status='DISABLED' where user_id=?",user.toString());
        var decoy=service.request(disabled,"test-"+UUID.randomUUID());
        assertNotNull(decoy.challengeId());
        assertEquals(0,db.jdbc().queryForObject("select count(*) from registration_challenge where email_normalized=? and purpose='PASSWORD_RESET'",Integer.class,disabled));
    }

    @Test void invalidPasswordDoesNotConsumeTheChallenge() {
        var db=new AuthDatabaseFixture(); var service=service(db);
        String email=UUID.randomUUID()+"@example.com",source="test-"+UUID.randomUUID();
        addUser(db,email,"Fixture-password-5");
        var view=service.request(email,source);
        var mail=RegistrationTestMail.read(db.jdbc(),view.challengeId(),codec);
        assertEquals("VALIDATION_FAILED",assertThrows(BusinessException.class,()->service.confirm(view.challengeId(),mail.code(),"short",source)).code());
        service.confirm(view.challengeId(),mail.code(),"Fresh-password-6",source);
    }
}
