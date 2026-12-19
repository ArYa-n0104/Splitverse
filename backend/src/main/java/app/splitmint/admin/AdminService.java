package app.splitmint.admin;

import app.splitmint.auth.MailService;
import app.splitmint.auth.SessionService;
import app.splitmint.common.ApiException;
import app.splitmint.common.Tokens;
import app.splitmint.common.Validation;
import app.splitmint.people.User;
import app.splitmint.people.UserRepository;
import app.splitmint.security.AuditService;
import jakarta.servlet.http.HttpServletRequest;
import java.time.Duration;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * What an admin can see and do. Deliberately narrow: counts and account status only. Nothing here reads
 * expenses, amounts, balances, receipts, comments or UPI IDs, and the admin role grants no access to any
 * table, so those stay private between the people who share them.
 */
@Service
public class AdminService {
    private static final Duration VERIFY_TTL = Duration.ofHours(24);
    private static final Duration RESEND_GAP = Duration.ofMinutes(5);

    private final JdbcClient jdbc;
    private final UserRepository users;
    private final AdminGuard guard;
    private final AuditService audit;
    private final SessionService sessions;
    private final MailService mail;

    public AdminService(JdbcClient jdbc, UserRepository users, AdminGuard guard, AuditService audit,
                        SessionService sessions, MailService mail) {
        this.jdbc = jdbc;
        this.users = users;
        this.guard = guard;
        this.audit = audit;
        this.sessions = sessions;
        this.mail = mail;
    }

    // ---------------------------------------------------------------- numbers

    public record Day(LocalDate day, long signUps) {}
    public record Stats(long accounts, long confirmed, long waitingForConfirmation, long invitedOnly, long locked,
                        long withTwoStep, long signUpsLast7Days, long signUpsLast30Days,
                        long activeLast7Days, long activeLast30Days,
                        long tables, long expenses, long payments, long demosLast7Days, List<Day> signUpsByDay) {}

    public Stats stats() {
        record Row(long accounts, long confirmed, long waiting, long invited, long locked, long twoStep, long s7, long s30) {}
        Row u = jdbc.sql("""
                SELECT count(*) AS accounts,
                       count(*) FILTER (WHERE status = 'ACTIVE') AS confirmed,
                       count(*) FILTER (WHERE status = 'PENDING_VERIFICATION') AS waiting,
                       count(*) FILTER (WHERE status = 'INVITED') AS invited,
                       count(*) FILTER (WHERE status = 'DISABLED') AS locked,
                       count(*) FILTER (WHERE status = 'ACTIVE' AND totp_enabled) AS two_step,
                       count(*) FILTER (WHERE status <> 'INVITED' AND created_at > now() - interval '7 days') AS s7,
                       count(*) FILTER (WHERE status <> 'INVITED' AND created_at > now() - interval '30 days') AS s30
                FROM users WHERE demo_expires_at IS NULL""").query(Row.class).single();
        long a7 = active("7 days"), a30 = active("30 days");
        String real = " AND created_by NOT IN (SELECT id FROM users WHERE demo_expires_at IS NOT NULL)";
        long tables = jdbc.sql("SELECT count(*) FROM expense_groups WHERE deleted_at IS NULL" + real).query(Long.class).single();
        long expenses = jdbc.sql("SELECT count(*) FROM expenses WHERE kind = 'EXPENSE' AND deleted_at IS NULL" + real).query(Long.class).single();
        long payments = jdbc.sql("SELECT count(*) FROM expenses WHERE kind = 'PAYMENT' AND deleted_at IS NULL" + real).query(Long.class).single();
        long demos = jdbc.sql("SELECT count(*) FROM audit_events WHERE event = 'DEMO_STARTED' AND created_at > now() - interval '7 days'")
                .query(Long.class).single();
        List<Day> days = jdbc.sql("""
                SELECT d::date AS day, count(u.id) AS sign_ups
                FROM generate_series(current_date - 13, current_date, interval '1 day') d
                LEFT JOIN users u ON u.created_at::date = d::date AND u.status <> 'INVITED' AND u.demo_expires_at IS NULL
                GROUP BY d ORDER BY d""").query(Day.class).list();
        return new Stats(u.accounts(), u.confirmed(), u.waiting(), u.invited(), u.locked(), u.twoStep(), u.s7(), u.s30(),
                a7, a30, tables, expenses, payments, demos, days);
    }

    private long active(String window) {
        return jdbc.sql("SELECT count(DISTINCT user_id) FROM audit_events WHERE event = 'LOGIN_SUCCESS' AND created_at > now() - CAST(? AS interval)")
                .param(window).query(Long.class).single();
    }

    // ---------------------------------------------------------------- one account

    public record Account(UUID id, String email, String displayName, String status, OffsetDateTime createdAt,
                          boolean twoStepOn, int failedSignIns, OffsetDateTime pausedUntil, long tables,
                          OffsetDateTime lastSignIn, boolean admin, boolean canResendConfirmation) {}

    /** Exact email only: no browsing or searching through everyone's accounts. */
    public Account lookup(User admin, String rawEmail, HttpServletRequest req) {
        String email = Validation.email(rawEmail);
        audit.record(admin.id(), "ADMIN_LOOKUP", req, email);
        User u = users.findByEmail(email).orElseThrow(() -> ApiException.notFound("Account"));
        return account(u);
    }

    private Account account(User u) {
        long tables = jdbc.sql("SELECT count(*) FROM group_members m JOIN expense_groups g ON g.id = m.group_id WHERE m.user_id = ? AND g.deleted_at IS NULL")
                .param(u.id()).query(Long.class).single();
        OffsetDateTime last = jdbc.sql("SELECT max(created_at) FROM audit_events WHERE user_id = ? AND event = 'LOGIN_SUCCESS'")
                .param(u.id()).query(OffsetDateTime.class).optional().orElse(null);
        boolean paused = u.lockedUntil() != null && u.lockedUntil().isAfter(OffsetDateTime.now());
        return new Account(u.id(), u.email(), u.displayName(), u.status(), createdAt(u.id()), u.totpEnabled(), u.failedLogins(),
                paused ? u.lockedUntil() : null, tables, last, guard.isAdmin(u),
                "PENDING_VERIFICATION".equals(u.status()) && latestSignUp(u.id()) != null);
    }

    private OffsetDateTime createdAt(UUID id) {
        return jdbc.sql("SELECT created_at FROM users WHERE id = ?").param(id).query(OffsetDateTime.class).single();
    }

    @Transactional
    public Account lock(User admin, UUID id, HttpServletRequest req) {
        User u = users.findById(id).orElseThrow(() -> ApiException.notFound("Account"));
        if (u.id().equals(admin.id())) throw ApiException.conflict("own_account", "You can't lock your own account.");
        if (guard.isAdmin(u)) throw ApiException.conflict("is_admin", "This account is an admin. Take its email off ADMIN_EMAILS first.");
        if ("DISABLED".equals(u.status())) return account(u);
        jdbc.sql("UPDATE users SET status = 'DISABLED', updated_at = now() WHERE id = ?").param(id).update();
        int signedOut = sessions.revokeAll(id, null);
        audit.record(admin.id(), "ADMIN_LOCKED_ACCOUNT", req, u.email());
        audit.record(id, "LOCKED_BY_ADMIN", req, "signed out " + signedOut + " sessions");
        return account(users.require(id));
    }

    @Transactional
    public Account unlock(User admin, UUID id, HttpServletRequest req) {
        User u = users.findById(id).orElseThrow(() -> ApiException.notFound("Account"));
        if ("DISABLED".equals(u.status())) {
            String next = u.passwordHash() == null ? "PENDING_VERIFICATION" : "ACTIVE";
            jdbc.sql("UPDATE users SET status = ?, failed_logins = 0, locked_until = NULL, updated_at = now() WHERE id = ?")
                    .params(next, id).update();
        } else {
            // Not locked by an admin: this only lifts the short pause after too many wrong passwords.
            jdbc.sql("UPDATE users SET failed_logins = 0, locked_until = NULL, updated_at = now() WHERE id = ?").param(id).update();
        }
        audit.record(admin.id(), "ADMIN_UNLOCKED_ACCOUNT", req, u.email());
        audit.record(id, "UNLOCKED_BY_ADMIN", req, null);
        return account(users.require(id));
    }

    private record SignUp(String pendingPasswordHash, String pendingDisplayName, OffsetDateTime createdAt) {}

    private SignUp latestSignUp(UUID userId) {
        return jdbc.sql("""
                SELECT pending_password_hash, pending_display_name, created_at FROM email_tokens
                WHERE user_id = ? AND purpose = 'VERIFY' AND pending_password_hash IS NOT NULL
                ORDER BY created_at DESC LIMIT 1""").param(userId).query(SignUp.class).optional().orElse(null);
    }

    /**
     * Sends a fresh confirmation link for the person's own last sign-up. Older links stop working. The
     * password stays the one they chose when they signed up; the admin never sets or sees it.
     */
    @Transactional
    public Account resendConfirmation(User admin, UUID id, HttpServletRequest req) {
        User u = users.findById(id).orElseThrow(() -> ApiException.notFound("Account"));
        if (!"PENDING_VERIFICATION".equals(u.status()))
            throw ApiException.conflict("not_waiting", "This account isn't waiting for an email confirmation.");
        SignUp s = latestSignUp(id);
        if (s == null)
            throw ApiException.conflict("no_sign_up", "This person hasn't signed up yet, so there's nothing to confirm. They can sign up from the home page.");
        if (s.createdAt().isAfter(OffsetDateTime.now().minus(RESEND_GAP)))
            throw ApiException.conflict("too_soon", "A confirmation email went out in the last 5 minutes. Give it a little longer.");
        jdbc.sql("UPDATE email_tokens SET used_at = now() WHERE user_id = ? AND purpose = 'VERIFY' AND used_at IS NULL").param(id).update();
        String token = Tokens.newToken();
        jdbc.sql("INSERT INTO email_tokens(user_id, purpose, token_hash, pending_password_hash, pending_display_name, expires_at) "
                        + "VALUES (?, 'VERIFY', ?, ?, ?, ?)")
                .params(id, Tokens.sha256Hex(token), s.pendingPasswordHash(), s.pendingDisplayName(),
                        OffsetDateTime.now().plus(VERIFY_TTL)).update();
        mail.send(u.email(), "Confirm your email for Splitmint",
                "Hi " + s.pendingDisplayName() + ",\n\nHere's a new link to finish setting up Splitmint:\n"
                        + mail.link("/verify-email?token=" + token) + "\n\nThis link works once and expires in 24 hours.");
        audit.record(admin.id(), "ADMIN_RESENT_CONFIRMATION", req, u.email());
        audit.record(id, "CONFIRMATION_RESENT_BY_ADMIN", req, null);
        return account(users.require(id));
    }

    // ---------------------------------------------------------------- security log

    public record LogEntry(long id, String event, String email, String ip, String userAgent, String detail, OffsetDateTime createdAt) {}
    public record LogPage(List<LogEntry> events, Long nextBefore) {}

    public LogPage log(String event, String rawEmail, Long before) {
        String email = rawEmail == null || rawEmail.isBlank() ? null : rawEmail.trim().toLowerCase();
        String ev = event == null || event.isBlank() ? null : event.trim().toUpperCase();
        List<LogEntry> rows = jdbc.sql("""
                SELECT a.id, a.event, u.email, a.ip, a.user_agent, a.detail, a.created_at
                FROM audit_events a LEFT JOIN users u ON u.id = a.user_id
                WHERE (CAST(? AS VARCHAR) IS NULL OR a.event = ?)
                  AND (CAST(? AS VARCHAR) IS NULL OR u.email = ?)
                  AND (CAST(? AS BIGINT) IS NULL OR a.id < ?)
                ORDER BY a.id DESC LIMIT 101""")
                .params(ev, ev, email, email, before, before).query(LogEntry.class).list();
        Long next = rows.size() > 100 ? rows.get(99).id() : null;
        return new LogPage(rows.size() > 100 ? rows.subList(0, 100) : rows, next);
    }

    public List<String> eventNames() {
        return jdbc.sql("SELECT DISTINCT event FROM audit_events ORDER BY event").query(String.class).list();
    }
}
