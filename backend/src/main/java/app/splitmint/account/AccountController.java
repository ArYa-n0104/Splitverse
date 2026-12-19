package app.splitmint.account;

import app.splitmint.auth.SessionService;
import app.splitmint.security.AuditService;
import app.splitmint.security.CurrentUser;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.Map;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/me")
public class AccountController {
    private final AccountService accounts;
    private final SessionService sessions;
    private final AuditService audit;

    public AccountController(AccountService accounts, SessionService sessions, AuditService audit) {
        this.accounts = accounts;
        this.sessions = sessions;
        this.audit = audit;
    }

    public record ProfileRequest(@Size(max = 80) String displayName, @Size(min = 3, max = 3) String defaultCurrency, Boolean reminderEmails,
                                 Boolean monthlySummary) {}
    public record PasswordRequest(@Size(max = 128) String currentPassword, @Size(max = 128) String newPassword) {}
    public record CodeRequest(@Size(max = 32) String code) {}
    public record DisableRequest(@Size(max = 128) String password, @Size(max = 32) String code) {}
    public record PasswordOnly(@Size(max = 128) String password) {}

    @GetMapping
    public AccountService.Me me() { return accounts.me(CurrentUser.id()); }

    @PatchMapping
    public AccountService.Me update(@Valid @RequestBody ProfileRequest r) {
        return accounts.updateProfile(CurrentUser.id(), r.displayName(), r.defaultCurrency(), r.reminderEmails(), r.monthlySummary());
    }

    @PostMapping("/password")
    public Map<String, Integer> password(@Valid @RequestBody PasswordRequest r, HttpServletRequest req) {
        return Map.of("signedOutSessions", accounts.changePassword(CurrentUser.id(), r.currentPassword(), r.newPassword(), req));
    }

    @PostMapping("/2fa/setup")
    public AccountService.TotpSetup setup() { return accounts.startTotp(CurrentUser.id()); }

    @PostMapping("/2fa/enable")
    public Map<String, List<String>> enable(@Valid @RequestBody CodeRequest r, HttpServletRequest req) {
        return Map.of("recoveryCodes", accounts.enableTotp(CurrentUser.id(), r.code(), req));
    }

    @PostMapping("/2fa/disable")
    public AccountService.Me disable(@Valid @RequestBody DisableRequest r, HttpServletRequest req) {
        accounts.disableTotp(CurrentUser.id(), r.password(), r.code(), req);
        return accounts.me(CurrentUser.id());
    }

    @PostMapping("/2fa/recovery-codes")
    public Map<String, List<String>> recovery(@Valid @RequestBody PasswordOnly r, HttpServletRequest req) {
        return Map.of("recoveryCodes", accounts.regenerateRecoveryCodes(CurrentUser.id(), r.password(), req));
    }

    @GetMapping("/sessions")
    public List<SessionService.SessionInfo> sessions(HttpServletRequest req) {
        return sessions.list(CurrentUser.id(), req.getSession().getId());
    }

    @PostMapping("/sessions/revoke-others")
    public Map<String, Integer> revokeOthers(HttpServletRequest req) {
        int n = sessions.revokeAll(CurrentUser.id(), req.getSession().getId());
        audit.record(CurrentUser.id(), "SESSIONS_REVOKED", req, n + " sessions");
        return Map.of("signedOutSessions", n);
    }

    @GetMapping("/security-events")
    public List<AuditService.Event> events() { return audit.recent(CurrentUser.id()); }
}
