package app.splitmint.auth;

import app.splitmint.account.AccountService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/auth")
@Validated
public class AuthController {
    private final AuthService auth;
    private final SessionService sessions;
    private final AccountService accounts;

    public AuthController(AuthService auth, SessionService sessions, AccountService accounts) {
        this.auth = auth;
        this.sessions = sessions;
        this.accounts = accounts;
    }

    public record RegisterRequest(@NotBlank @Size(max = 254) String email, @NotBlank @Size(max = 80) String displayName,
                                  @NotBlank @Size(max = 128) String password) {}
    public record LoginRequest(@Size(max = 254) String email, @Size(max = 128) String password) {}
    public record CodeRequest(@Size(max = 32) String code) {}
    public record TokenRequest(@Size(max = 100) String token) {}
    public record EmailRequest(@Size(max = 254) String email) {}
    public record ResetRequest(@Size(max = 100) String token, @Size(max = 128) String password) {}

    /** The SPA calls this once on load so the XSRF-TOKEN cookie is set before any POST. */
    @GetMapping("/csrf")
    public ResponseEntity<Void> csrf(CsrfToken token) {
        token.getToken();
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/register")
    public ResponseEntity<Map<String, String>> register(@jakarta.validation.Valid @RequestBody RegisterRequest r, HttpServletRequest req) {
        auth.register(r.email(), r.displayName(), r.password(), req);
        return ResponseEntity.status(HttpStatus.ACCEPTED)
                .body(Map.of("message", "Check your inbox for a link to confirm your email."));
    }

    @PostMapping("/verify-email")
    public Map<String, String> verify(@RequestBody TokenRequest r, HttpServletRequest req) {
        auth.verifyEmail(r.token(), req);
        return Map.of("message", "Email confirmed. You can sign in now.");
    }

    @PostMapping("/login")
    public Object login(@jakarta.validation.Valid @RequestBody LoginRequest r, HttpServletRequest req, HttpServletResponse res) {
        if (auth.login(r.email(), r.password(), req, res) == AuthService.LoginOutcome.TWO_FACTOR_REQUIRED)
            return Map.of("twoFactorRequired", true);
        return accounts.me(app.splitmint.security.CurrentUser.id());
    }

    @PostMapping("/login/2fa")
    public Object secondFactor(@jakarta.validation.Valid @RequestBody CodeRequest r, HttpServletRequest req, HttpServletResponse res) {
        auth.loginSecondFactor(r.code(), req, res);
        return accounts.me(app.splitmint.security.CurrentUser.id());
    }

    @PostMapping("/logout")
    public ResponseEntity<Void> logout(HttpServletRequest req) {
        sessions.signOut(req);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/forgot-password")
    public ResponseEntity<Map<String, String>> forgot(@jakarta.validation.Valid @RequestBody EmailRequest r, HttpServletRequest req) {
        auth.forgotPassword(r.email(), req);
        return ResponseEntity.status(HttpStatus.ACCEPTED)
                .body(Map.of("message", "If there's an account for that email, a reset link is on its way."));
    }

    @PostMapping("/reset-password")
    public Map<String, String> reset(@jakarta.validation.Valid @RequestBody ResetRequest r, HttpServletRequest req) {
        auth.resetPassword(r.token(), r.password(), req);
        return Map.of("message", "Password updated. Please sign in.");
    }
}
