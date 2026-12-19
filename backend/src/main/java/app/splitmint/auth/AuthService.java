package app.splitmint.auth;

import app.splitmint.common.ApiException;
import app.splitmint.common.Tokens;
import app.splitmint.common.Validation;
import app.splitmint.people.User;
import app.splitmint.people.UserRepository;
import app.splitmint.security.AuditService;
import app.splitmint.security.AuthUser;
import app.splitmint.security.CryptoBox;
import app.splitmint.security.PasswordPolicy;
import app.splitmint.security.Totp;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import java.io.Serializable;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AuthService {
    public static final String PENDING_2FA = "splitmint.pending2fa";
    static final int LOCK_AFTER = 5, LOCK_MINUTES = 15;
    private static final Duration VERIFY_TTL = Duration.ofHours(24), RESET_TTL = Duration.ofMinutes(30);
    private static final ApiException BAD_LOGIN = new ApiException(HttpStatus.UNAUTHORIZED, "invalid_credentials",
            "That email and password don't match, or the account is paused after too many tries. Try again in a few minutes, or reset your password.");

    /** Waiting for the second factor. Lives in the (not yet authenticated) session. */
    public record Pending2fa(UUID userId, Instant expiresAt, int attempts) implements Serializable {}

    public enum LoginOutcome { SIGNED_IN, TWO_FACTOR_REQUIRED }

    private final UserRepository users;
    private final JdbcClient jdbc;
    private final PasswordEncoder encoder;
    private final PasswordPolicy policy;
    private final MailService mail;
    private final AuditService audit;
    private final SessionService sessions;
    private final CryptoBox crypto;
    private final RecoveryCodes recoveryCodes;
    private final String dummyHash;
    /** Failure counts for emails with no account, so unknown and known emails behave the same. */
    private final Map<String, long[]> unknownFailures = new ConcurrentHashMap<>();

    public AuthService(UserRepository users, JdbcClient jdbc, PasswordEncoder encoder, PasswordPolicy policy,
                       MailService mail, AuditService audit, SessionService sessions, CryptoBox crypto,
                       RecoveryCodes recoveryCodes) {
        this.users = users;
        this.jdbc = jdbc;
        this.encoder = encoder;
        this.policy = policy;
        this.mail = mail;
        this.audit = audit;
        this.sessions = sessions;
        this.crypto = crypto;
        this.recoveryCodes = recoveryCodes;
        this.dummyHash = encoder.encode("not-a-real-password-" + Tokens.newToken());
    }

    // ---------------------------------------------------------------- sign-up

    /** Always answers the same way, so sign-up can't be used to find out who has an account. */
    @Transactional
    public void register(String rawEmail, String rawName, String password, HttpServletRequest req) {
        String email = Validation.email(rawEmail);
        String name = Validation.text(rawName, 80, true, "name");
        policy.check(password, email, name);

        Optional<User> existing = users.findByEmail(email);
        if (existing.isPresent() && existing.get().active()) {
            mail.send(email, "Someone tried to sign up with your email",
                    "Someone (maybe you) tried to create a Splitmint account with this email, but you already have one.\n\n"
                            + "Sign in: " + mail.link("/login") + "\nForgot your password? " + mail.link("/forgot-password"));
            return;
        }
        if (existing.isPresent() && "DISABLED".equals(existing.get().status())) return;

        UUID userId = existing.map(User::id).orElseGet(() -> users.createPending(email, name));
        users.markPendingIfInvited(userId);
        String token = Tokens.newToken();
        // The password is held on the token, not the account: it only takes effect if the owner of
        // the inbox clicks *this* link. A stranger who signs up first with your email can't plant a
        // password you would later inherit (pre-account-takeover).
        jdbc.sql("INSERT INTO email_tokens(user_id, purpose, token_hash, pending_password_hash, pending_display_name, expires_at) "
                        + "VALUES (?, 'VERIFY', ?, ?, ?, ?)")
                .params(userId, Tokens.sha256Hex(token), encoder.encode(password), name,
                        OffsetDateTime.now().plus(VERIFY_TTL)).update();
        mail.send(email, "Confirm your email for Splitmint",
                "Hi " + name + ",\n\nConfirm your email to finish setting up Splitmint:\n"
                        + mail.link("/verify-email?token=" + token) + "\n\nThis link works once and expires in 24 hours.");
        audit.record(userId, "SIGNUP_STARTED", req, null);
    }

    @Transactional
    public void verifyEmail(String token, HttpServletRequest req) {
        record Row(UUID id, UUID userId, String pendingPasswordHash, String pendingDisplayName) {}
        Row row = jdbc.sql("""
                SELECT id, user_id, pending_password_hash, pending_display_name FROM email_tokens
                WHERE token_hash = ? AND purpose = 'VERIFY' AND used_at IS NULL AND expires_at > now() FOR UPDATE""")
                .param(Tokens.sha256Hex(token == null ? "" : token)).query(Row.class).optional()
                .orElseThrow(() -> ApiException.badRequest("invalid_token", "This link has expired or was already used. Sign up again to get a new one."));
        users.activate(row.userId(), row.pendingPasswordHash(), row.pendingDisplayName());
        jdbc.sql("UPDATE email_tokens SET used_at = now() WHERE user_id = ? AND purpose = 'VERIFY' AND used_at IS NULL")
                .param(row.userId()).update();
        audit.record(row.userId(), "EMAIL_VERIFIED", req, null);
    }

    // ---------------------------------------------------------------- sign-in

    @Transactional(noRollbackFor = ApiException.class)
    public LoginOutcome login(String rawEmail, String password, HttpServletRequest req, HttpServletResponse res) {
        String email;
        try {
            email = Validation.email(rawEmail);
        } catch (ApiException e) {
            throw BAD_LOGIN;
        }
        Optional<User> found = users.findByEmail(email);
        if (found.isEmpty() || found.get().passwordHash() == null || !found.get().active()) {
            encoder.matches(password == null ? "" : password, dummyHash);   // same work either way: no timing oracle
            if (unknownLocked(email)) throw BAD_LOGIN;
            unknownFailures.computeIfAbsent(email, k -> new long[2])[0]++;
            unknownFailures.get(email)[1] = System.currentTimeMillis();
            audit.record(found.map(User::id).orElse(null), "LOGIN_FAILED", req, "no active account");
            throw BAD_LOGIN;
        }
        User u = found.get();
        if (u.lockedUntil() != null && u.lockedUntil().isAfter(OffsetDateTime.now())) {
            encoder.matches(password == null ? "" : password, dummyHash);
            audit.record(u.id(), "LOGIN_BLOCKED_LOCKED", req, null);
            throw BAD_LOGIN;
        }
        if (password == null || !encoder.matches(password, u.passwordHash())) {
            failed(u, req, "wrong password");
            throw BAD_LOGIN;
        }
        if (u.totpEnabled()) {
            HttpSession s = req.getSession(true);
            s.setAttribute(PENDING_2FA, new Pending2fa(u.id(), Instant.now().plus(Duration.ofMinutes(5)), 0));
            audit.record(u.id(), "LOGIN_PASSWORD_OK_2FA_PENDING", req, null);
            return LoginOutcome.TWO_FACTOR_REQUIRED;
        }
        complete(u, req, res, false);
        return LoginOutcome.SIGNED_IN;
    }

    @Transactional(noRollbackFor = ApiException.class)
    public void loginSecondFactor(String code, HttpServletRequest req, HttpServletResponse res) {
        HttpSession s = req.getSession(false);
        Pending2fa p = s == null ? null : (Pending2fa) s.getAttribute(PENDING_2FA);
        if (p == null || p.expiresAt().isBefore(Instant.now()) || p.attempts() >= 5) {
            if (s != null) s.removeAttribute(PENDING_2FA);
            throw new ApiException(HttpStatus.UNAUTHORIZED, "twofactor_expired", "Please sign in again");
        }
        User u = users.require(p.userId());
        String c = code == null ? "" : code.trim().replace(" ", "");
        boolean ok;
        if (c.matches("\\d{6}")) {
            long step = Totp.verify(Totp.fromBase32(crypto.decrypt(u.totpSecretEnc())), c, Instant.now().getEpochSecond());
            ok = step >= 0 && users.acceptTotpStep(u.id(), step);
        } else {
            ok = recoveryCodes.use(u.id(), c);
            if (ok) audit.record(u.id(), "RECOVERY_CODE_USED", req, null);
        }
        if (!ok) {
            s.setAttribute(PENDING_2FA, new Pending2fa(p.userId(), p.expiresAt(), p.attempts() + 1));
            failed(u, req, "wrong 2FA code");
            throw new ApiException(HttpStatus.UNAUTHORIZED, "invalid_code", "That code didn't work. Check your authenticator app and try again.");
        }
        complete(u, req, res, true);
    }

    private void complete(User u, HttpServletRequest req, HttpServletResponse res, boolean passedSecondFactor) {
        users.clearFailedLogins(u.id());
        sessions.signIn(new AuthUser(u.id(), u.email()), req, res, passedSecondFactor);
        audit.record(u.id(), "LOGIN_SUCCESS", req, null);
        // Opportunistic re-hash if we ever raise the Argon2 cost or move algorithms.
    }

    private void failed(User u, HttpServletRequest req, String why) {
        int count = users.recordFailedLogin(u.id(), LOCK_AFTER, LOCK_MINUTES);
        audit.record(u.id(), "LOGIN_FAILED", req, why);
        if (count == LOCK_AFTER) {
            audit.record(u.id(), "ACCOUNT_LOCKED", req, LOCK_MINUTES + " minutes");
            mail.send(u.email(), "We paused sign-ins to your Splitmint account",
                    "There were " + LOCK_AFTER + " failed attempts to sign in to your account, so we've paused sign-ins for "
                            + LOCK_MINUTES + " minutes.\n\nIf this wasn't you, you may want to reset your password: "
                            + mail.link("/forgot-password"));
        }
    }

    private boolean unknownLocked(String email) {
        long[] f = unknownFailures.get(email);
        if (f == null) return false;
        if (System.currentTimeMillis() - f[1] > LOCK_MINUTES * 60_000L) {
            unknownFailures.remove(email);
            return false;
        }
        return f[0] >= LOCK_AFTER;
    }

    // ---------------------------------------------------------------- password reset

    @Transactional
    public void forgotPassword(String rawEmail, HttpServletRequest req) {
        String email;
        try {
            email = Validation.email(rawEmail);
        } catch (ApiException e) {
            return;
        }
        users.findByEmail(email).filter(User::active).ifPresent(u -> {
            String token = Tokens.newToken();
            jdbc.sql("INSERT INTO email_tokens(user_id, purpose, token_hash, expires_at) VALUES (?, 'RESET', ?, ?)")
                    .params(u.id(), Tokens.sha256Hex(token), OffsetDateTime.now().plus(RESET_TTL)).update();
            mail.send(email, "Reset your Splitmint password",
                    "Use this link to choose a new password:\n" + mail.link("/reset-password?token=" + token)
                            + "\n\nIt works once and expires in 30 minutes.");
            audit.record(u.id(), "PASSWORD_RESET_REQUESTED", req, null);
        });
    }

    @Transactional
    public void resetPassword(String token, String password, HttpServletRequest req) {
        UUID userId = jdbc.sql("""
                SELECT user_id FROM email_tokens WHERE token_hash = ? AND purpose = 'RESET'
                AND used_at IS NULL AND expires_at > now() FOR UPDATE""")
                .param(Tokens.sha256Hex(token == null ? "" : token)).query(UUID.class).optional()
                .orElseThrow(() -> ApiException.badRequest("invalid_token", "This link has expired or was already used. Ask for a new one."));
        User u = users.require(userId);
        policy.check(password, u.email(), u.displayName());
        users.setPassword(userId, encoder.encode(password));
        jdbc.sql("UPDATE email_tokens SET used_at = now() WHERE user_id = ? AND purpose = 'RESET' AND used_at IS NULL")
                .param(userId).update();
        sessions.revokeAll(userId, null);
        audit.record(userId, "PASSWORD_RESET", req, null);
        mail.send(u.email(), "Your Splitmint password was changed",
                "Your password was just reset and you've been signed out everywhere. If this wasn't you, reset it again now: "
                        + mail.link("/forgot-password"));
    }
}
