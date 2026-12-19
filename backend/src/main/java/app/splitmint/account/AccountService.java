package app.splitmint.account;

import app.splitmint.admin.AdminGuard;
import app.splitmint.auth.MailService;
import app.splitmint.auth.RecoveryCodes;
import app.splitmint.auth.SessionService;
import app.splitmint.common.ApiException;
import app.splitmint.common.Currencies;
import app.splitmint.common.Tokens;
import app.splitmint.common.Validation;
import app.splitmint.people.User;
import app.splitmint.people.UserRepository;
import app.splitmint.security.AuditService;
import app.splitmint.security.CryptoBox;
import app.splitmint.security.PasswordPolicy;
import app.splitmint.security.Totp;
import jakarta.servlet.http.HttpServletRequest;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AccountService {
    private final UserRepository users;
    private final PasswordEncoder encoder;
    private final PasswordPolicy policy;
    private final CryptoBox crypto;
    private final RecoveryCodes recoveryCodes;
    private final SessionService sessions;
    private final AuditService audit;
    private final MailService mail;
    private final AdminGuard adminGuard;

    public AccountService(UserRepository users, PasswordEncoder encoder, PasswordPolicy policy, CryptoBox crypto,
                          RecoveryCodes recoveryCodes, SessionService sessions, AuditService audit, MailService mail,
                          AdminGuard adminGuard) {
        this.adminGuard = adminGuard;
        this.users = users;
        this.encoder = encoder;
        this.policy = policy;
        this.crypto = crypto;
        this.recoveryCodes = recoveryCodes;
        this.sessions = sessions;
        this.audit = audit;
        this.mail = mail;
    }

    public record Me(UUID id, String email, String displayName, String defaultCurrency, boolean twoFactorEnabled,
                     int recoveryCodesLeft, String upiId, boolean reminderEmails, boolean admin,
                     boolean monthlySummary, java.time.OffsetDateTime demoUntil) {}
    public record TotpSetup(String secret, String otpauthUri) {}

    public Me me(UUID id) {
        User u = users.require(id);
        var prefs = users.prefs(id);
        return new Me(u.id(), u.email(), u.displayName(), u.defaultCurrency(), u.totpEnabled(),
                u.totpEnabled() ? recoveryCodes.remaining(id) : 0, prefs.upiId(), prefs.reminderEmails(), adminGuard.isAdmin(u),
                prefs.monthlySummary(), prefs.demoExpiresAt());
    }

    public Me updateProfile(UUID id, String displayName, String currency, Boolean reminderEmails, Boolean monthlySummary) {
        String name = Validation.text(displayName, 80, false, "name");
        String cur = currency == null ? null : Currencies.require(currency);
        users.updateProfile(id, name, cur, reminderEmails, monthlySummary);
        return me(id);
    }

    @Transactional
    public int changePassword(UUID id, String current, String next, HttpServletRequest req) {
        User u = users.require(id);
        requirePassword(u, current);
        policy.check(next, u.email(), u.displayName());
        users.setPassword(id, encoder.encode(next));
        int revoked = sessions.revokeAll(id, req.getSession().getId());
        audit.record(id, "PASSWORD_CHANGED", req, "signed out " + revoked + " other sessions");
        mail.send(u.email(), "Your Splitmint password was changed",
                "Your password was changed and your other devices were signed out. If this wasn't you, reset it now: "
                        + mail.link("/forgot-password"));
        return revoked;
    }

    /** Step 1: create a secret (not active until a code from it is confirmed). */
    public TotpSetup startTotp(UUID id) {
        User u = users.require(id);
        if (u.totpEnabled()) throw ApiException.conflict("already_enabled", "Two-step sign-in is already on");
        String secret = Totp.base32(Tokens.randomBytes(20));
        users.setTotp(id, crypto.encrypt(secret), false);
        String label = URLEncoder.encode("Splitmint:" + u.email(), StandardCharsets.UTF_8).replace("+", "%20");
        return new TotpSetup(secret, "otpauth://totp/" + label + "?secret=" + secret + "&issuer=Splitmint&algorithm=SHA1&digits=6&period=30");
    }

    /** Step 2: confirm a code, switch 2FA on and hand out recovery codes (shown once). */
    @Transactional
    public List<String> enableTotp(UUID id, String code, HttpServletRequest req) {
        User u = users.require(id);
        if (u.totpEnabled()) throw ApiException.conflict("already_enabled", "Two-step sign-in is already on");
        if (u.totpSecretEnc() == null) throw ApiException.badRequest("no_setup", "Start setup first");
        long step = Totp.verify(Totp.fromBase32(crypto.decrypt(u.totpSecretEnc())), code, Instant.now().getEpochSecond());
        if (step < 0) throw ApiException.badRequest("invalid_code", "That code didn't match. Check the time on your phone and try again.");
        users.setTotp(id, u.totpSecretEnc(), true);
        users.acceptTotpStep(id, step);
        List<String> codes = recoveryCodes.regenerate(id);
        audit.record(id, "TWO_FACTOR_ENABLED", req, null);
        mail.send(u.email(), "Two-step sign-in is on", "Two-step sign-in was turned on for your Splitmint account.");
        return codes;
    }

    @Transactional
    public void disableTotp(UUID id, String password, String code, HttpServletRequest req) {
        User u = users.require(id);
        if (!u.totpEnabled()) return;
        requirePassword(u, password);
        long step = Totp.verify(Totp.fromBase32(crypto.decrypt(u.totpSecretEnc())), code, Instant.now().getEpochSecond());
        boolean ok = (step >= 0 && users.acceptTotpStep(id, step)) || recoveryCodes.use(id, code);
        if (!ok) throw ApiException.badRequest("invalid_code", "That code didn't work");
        users.setTotp(id, null, false);
        recoveryCodes.deleteAll(id);
        audit.record(id, "TWO_FACTOR_DISABLED", req, null);
        mail.send(u.email(), "Two-step sign-in is off",
                "Two-step sign-in was turned off for your Splitmint account. If this wasn't you, reset your password now: "
                        + mail.link("/forgot-password"));
    }

    @Transactional
    public List<String> regenerateRecoveryCodes(UUID id, String password, HttpServletRequest req) {
        User u = users.require(id);
        if (!u.totpEnabled()) throw ApiException.badRequest("not_enabled", "Turn on two-step sign-in first");
        requirePassword(u, password);
        audit.record(id, "RECOVERY_CODES_REGENERATED", req, null);
        return recoveryCodes.regenerate(id);
    }

    private void requirePassword(User u, String password) {
        if (password == null || u.passwordHash() == null || !encoder.matches(password, u.passwordHash()))
            throw new ApiException(HttpStatus.BAD_REQUEST, "wrong_password", "Your current password isn't right");
    }
}
