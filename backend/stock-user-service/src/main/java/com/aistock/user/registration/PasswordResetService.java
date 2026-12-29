package com.aistock.user.registration;

import com.aistock.common.BusinessException;
import com.aistock.user.account.EmailAddress;
import com.aistock.user.account.PasswordHasher;
import com.aistock.user.account.SecretDigests;
import com.aistock.user.account.UserRepository;
import com.aistock.user.session.SessionRepository;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.Locale;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

public final class PasswordResetService {
    public record RequestView(UUID challengeId, Instant expiresAt, Instant resendAfter) { }
    private record Challenge(String email, String digest, Instant expiry, long version, boolean open) { }
    private static final String PURPOSE = "PASSWORD_RESET";
    private static final int MAX_FAILURES = 5;
    private static final long TTL_SECONDS = 600;
    private static final long RESEND_SECONDS = 60;
    private final JdbcTemplate jdbc;
    private final Clock clock;
    private final RegistrationPayloadCodec codec;
    private final RegistrationDispatchRepository dispatch;
    private final UserRepository users;
    private final SessionRepository sessions;
    private final SecretDigests digests;
    private final RateLimitService limits;
    private final PasswordHasher passwords = new PasswordHasher();
    private final SecureRandom random = new SecureRandom();
    private final TransactionTemplate tx;

    public PasswordResetService(JdbcTemplate jdbc, byte[] key, RegistrationPayloadCodec codec, Clock clock, RateLimitService limits) {
        this.jdbc = jdbc;
        this.clock = clock;
        this.codec = codec;
        this.limits = limits;
        this.dispatch = new RegistrationDispatchRepository(jdbc);
        this.users = new UserRepository(jdbc);
        this.sessions = new SessionRepository(jdbc);
        this.digests = new SecretDigests(key);
        this.tx = new TransactionTemplate(new DataSourceTransactionManager(jdbc.getDataSource()));
    }

    public RequestView request(String email, String source) {
        Instant now = clock.instant();
        limits.reservePasswordReset(email, source, now);
        String normalized = EmailAddress.normalize(email);
        var candidate = users.findByEmail(normalized).filter(a -> "ENABLED".equals(a.status())).orElse(null);
        if (candidate == null) return decoy(now);
        RequestView issued = tx.execute(status -> {
            var account = users.lockById(candidate.userId())
                    .filter(a -> "ENABLED".equals(a.status()) && normalized.equals(a.email())).orElse(null);
            if (account == null) return null;
            Instant issuedAt = clock.instant();
            invalidatePending(account.userId(), issuedAt);
            UUID id = UUID.randomUUID();
            String code = String.format(Locale.ROOT, "%06d", random.nextInt(1_000_000));
            Instant expiry = issuedAt.plusSeconds(TTL_SECONDS);
            jdbc.update("""
                    insert into registration_challenge(challenge_id,email_normalized,code_digest,digest_key_id,
                        purpose,created_at,expires_at,owner_user_id,credential_version)
                    values (?,?,?,'v1',?,?,?,?,?)
                    """, id.toString(), normalized, digest(id, account.userId(), normalized, code), PURPOSE,
                    Timestamp.from(issuedAt), Timestamp.from(expiry), account.userId().toString(), account.credentialVersion());
            var command = new MailDeliveryClient.Command(UUID.randomUUID(), id, normalized, code, expiry);
            dispatch.save(command, codec.encrypt(command), issuedAt);
            return new RequestView(id, expiry, issuedAt.plusSeconds(RESEND_SECONDS));
        });
        return issued == null ? decoy(now) : issued;
    }

    public void confirm(UUID challengeId, String code, String password, String source) {
        limits.limitPasswordResetSubmission(source, clock.instant());
        if (challengeId == null || code == null || !code.matches("[0-9]{6}")) throw invalid();
        passwords.validate(password);
        UUID owner = jdbc.query("select owner_user_id from registration_challenge where challenge_id=? and purpose=?",
                (row, index) -> { String value = row.getString(1); return value == null ? null : UUID.fromString(value); },
                challengeId.toString(), PURPOSE).stream().findFirst().orElse(null);
        if (owner == null) throw invalid();
        boolean reset = Boolean.TRUE.equals(tx.execute(status -> {
            var account = users.lockById(owner).orElse(null);
            if (account == null || !"ENABLED".equals(account.status())) return false;
            Challenge challenge = lookup(owner, challengeId, true);
            Instant now = clock.instant();
            if (challenge == null || !challenge.open() || !now.isBefore(challenge.expiry())
                    || challenge.version() != account.credentialVersion()) return false;
            if (!MessageDigest.isEqual(ascii(challenge.digest()), ascii(digest(challengeId, owner, challenge.email(), code)))) {
                jdbc.update("update registration_challenge set failed_attempts=failed_attempts+1 where challenge_id=?", challengeId.toString());
                return false;
            }
            if (!users.resetPassword(owner, passwords.encode(password), account.credentialVersion())) return false;
            jdbc.update("update registration_challenge set consumed_at=? where challenge_id=?", Timestamp.from(now), challengeId.toString());
            invalidateOther(owner, challengeId, now);
            sessions.revokeAll(owner, now);
            return true;
        }));
        if (!reset) throw invalid();
    }

    private RequestView decoy(Instant now) {
        return new RequestView(UUID.randomUUID(), now.plusSeconds(TTL_SECONDS), now.plusSeconds(RESEND_SECONDS));
    }

    private Challenge lookup(UUID owner, UUID id, boolean lock) {
        return jdbc.query("""
                select email_normalized,code_digest,expires_at,credential_version,
                    consumed_at is null and invalidated_at is null and failed_attempts<5 and digest_key_id='v1' as is_open
                from registration_challenge where challenge_id=? and owner_user_id=? and purpose=?
                """ + (lock ? " for update" : ""), (row, index) -> new Challenge(row.getString(1), row.getString(2),
                row.getTimestamp(3).toInstant(), row.getLong(4), row.getBoolean(5)),
                id.toString(), owner.toString(), PURPOSE).stream().findFirst().orElse(null);
    }

    private void invalidatePending(UUID owner, Instant now) {
        jdbc.update("""
                update registration_challenge set invalidated_at=? where owner_user_id=? and purpose=?
                and consumed_at is null and invalidated_at is null
                """, Timestamp.from(now), owner.toString(), PURPOSE);
        expireDispatches(owner, now);
    }

    private void invalidateOther(UUID owner, UUID current, Instant now) {
        jdbc.update("""
                update registration_challenge set invalidated_at=? where owner_user_id=? and purpose=?
                and consumed_at is null and invalidated_at is null and challenge_id<>?
                """, Timestamp.from(now), owner.toString(), PURPOSE, current.toString());
        expireDispatches(owner, now);
    }

    private void expireDispatches(UUID owner, Instant now) {
        jdbc.update("""
                update registration_dispatch d join registration_challenge c on c.challenge_id=d.challenge_id
                set d.state='EXPIRED',d.payload_ciphertext=null,d.payload_nonce=null,d.payload_key_id=null,
                    d.lease_until=null,d.updated_at=?
                where c.owner_user_id=? and c.purpose=? and (c.invalidated_at is not null or c.consumed_at is not null)
                and d.state in ('PENDING','CLAIMED','FAILED')
                """, Timestamp.from(now), owner.toString(), PURPOSE);
    }

    private String digest(UUID id, UUID owner, String email, String code) {
        return digests.scope("PASSWORD_RESET_CODE", id + "\n" + owner + "\n" + email + "\n" + code);
    }

    private static byte[] ascii(String value) {
        return value.getBytes(StandardCharsets.US_ASCII);
    }

    private static BusinessException invalid() {
        return new BusinessException("CHALLENGE_INVALID", "验证码无效或已失效，请重新申请", HttpStatus.BAD_REQUEST);
    }
}
