package app.splitmint.people;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class UserRepository {
    private static final String COLS = "id, email, display_name, password_hash, status, default_currency, totp_secret_enc, "
            + "totp_enabled, totp_last_step, failed_logins, locked_until";
    private final JdbcClient jdbc;

    public UserRepository(JdbcClient jdbc) { this.jdbc = jdbc; }

    public Optional<User> findByEmail(String email) {
        return jdbc.sql("SELECT " + COLS + " FROM users WHERE email = ?").param(email).query(User.class).optional();
    }

    public Optional<User> findById(UUID id) {
        return jdbc.sql("SELECT " + COLS + " FROM users WHERE id = ?").param(id).query(User.class).optional();
    }

    public User require(UUID id) {
        return findById(id).orElseThrow(() -> app.splitmint.common.ApiException.notFound("Person"));
    }

    public List<UserSummary> summaries(Collection<UUID> ids) {
        if (ids.isEmpty()) return List.of();
        return jdbc.sql("SELECT id, display_name, email, status = 'INVITED' AS invited, upi_id IS NOT NULL AS has_upi FROM users WHERE id IN (:ids) ORDER BY display_name")
                .param("ids", ids).query(UserSummary.class).list();
    }

    public UserSummary summary(UUID id) {
        return jdbc.sql("SELECT id, display_name, email, status = 'INVITED' AS invited, upi_id IS NOT NULL AS has_upi FROM users WHERE id = ?")
                .param(id).query(UserSummary.class).single();
    }

    /** Creates a placeholder for someone who was added before signing up. Returns the id either way. */
    public UUID findOrCreateInvited(String email, String displayName, UUID invitedBy) {
        jdbc.sql("INSERT INTO users(email, display_name, status, invited_by) VALUES (?,?,'INVITED',?) ON CONFLICT (email) DO NOTHING")
                .params(email, displayName, invitedBy).update();
        return jdbc.sql("SELECT id FROM users WHERE email = ?").param(email).query(UUID.class).single();
    }

    public UUID createPending(String email, String displayName) {
        jdbc.sql("INSERT INTO users(email, display_name, status) VALUES (?,?,'PENDING_VERIFICATION') ON CONFLICT (email) DO NOTHING")
                .params(email, displayName).update();
        return jdbc.sql("SELECT id FROM users WHERE email = ?").param(email).query(UUID.class).single();
    }

    public void activate(UUID id, String passwordHash, String displayName) {
        jdbc.sql("UPDATE users SET password_hash = ?, display_name = COALESCE(?, display_name), status = 'ACTIVE', "
                        + "failed_logins = 0, locked_until = NULL, updated_at = now() WHERE id = ?")
                .params(passwordHash, displayName, id).update();
    }

    public void setPassword(UUID id, String hash) {
        jdbc.sql("UPDATE users SET password_hash = ?, failed_logins = 0, locked_until = NULL, updated_at = now() WHERE id = ?")
                .params(hash, id).update();
    }

    public void markPendingIfInvited(UUID id) {
        jdbc.sql("UPDATE users SET status = 'PENDING_VERIFICATION' WHERE id = ? AND status = 'INVITED'").param(id).update();
    }

    public int recordFailedLogin(UUID id, int lockAfter, int lockMinutes) {
        return jdbc.sql("""
                UPDATE users SET failed_logins = failed_logins + 1,
                  locked_until = CASE WHEN failed_logins + 1 >= ? THEN now() + make_interval(mins => ?) ELSE locked_until END
                WHERE id = ? RETURNING failed_logins""")
                .params(lockAfter, lockMinutes, id).query(Integer.class).single();
    }

    public void clearFailedLogins(UUID id) {
        jdbc.sql("UPDATE users SET failed_logins = 0, locked_until = NULL WHERE id = ?").param(id).update();
    }

    public void updateProfile(UUID id, String displayName, String currency, Boolean reminderEmails, Boolean monthlySummary) {
        jdbc.sql("UPDATE users SET display_name = COALESCE(?, display_name), default_currency = COALESCE(?, default_currency), "
                        + "reminder_emails = COALESCE(?, reminder_emails), monthly_summary = COALESCE(?, monthly_summary), "
                        + "updated_at = now() WHERE id = ?")
                .params(displayName, currency, reminderEmails, monthlySummary, id).update();
    }

    public record Prefs(String upiId, boolean reminderEmails, boolean monthlySummary, java.time.OffsetDateTime demoExpiresAt) {}

    public Prefs prefs(UUID id) {
        return jdbc.sql("SELECT upi_id, reminder_emails, monthly_summary, demo_expires_at FROM users WHERE id = ?").param(id).query(Prefs.class).single();
    }

    public void setTotp(UUID id, String secretEnc, boolean enabled) {
        jdbc.sql("UPDATE users SET totp_secret_enc = ?, totp_enabled = ?, totp_last_step = NULL, updated_at = now() WHERE id = ?")
                .params(secretEnc, enabled, id).update();
    }

    /** Atomically accepts a TOTP step only if it is newer than the last one used (no replay). */
    public boolean acceptTotpStep(UUID id, long step) {
        return jdbc.sql("UPDATE users SET totp_last_step = ? WHERE id = ? AND (totp_last_step IS NULL OR totp_last_step < ?)")
                .params(step, id, step).update() == 1;
    }
}
