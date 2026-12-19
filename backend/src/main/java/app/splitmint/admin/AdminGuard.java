package app.splitmint.admin;

import app.splitmint.auth.SessionService;
import app.splitmint.common.ApiException;
import app.splitmint.people.User;
import app.splitmint.people.UserRepository;
import app.splitmint.security.CurrentUser;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Arrays;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

/**
 * Who may use the admin pages. There are no built-in admin accounts or passwords: an admin is an ordinary,
 * confirmed account whose email is listed in ADMIN_EMAILS on the server. Taking the email off the list
 * takes the role away at once. Two-step sign-in is recommended but optional; with ADMIN_REQUIRE_2FA=true,
 * every admin request also needs it to be on and the current session to have been signed in with a code.
 */
@Component
public class AdminGuard {
    private final Set<String> emails;
    private final UserRepository users;
    private final boolean requireTwoStep;

    public AdminGuard(@Value("${splitmint.admin-emails:}") String adminEmails,
                      @Value("${splitmint.admin-require-2fa:false}") boolean requireTwoStep, UserRepository users) {
        this.requireTwoStep = requireTwoStep;
        this.emails = Arrays.stream(adminEmails.split(","))
                .map(e -> e.trim().toLowerCase(Locale.ROOT))
                .filter(e -> !e.isEmpty())
                .collect(Collectors.toUnmodifiableSet());
        this.users = users;
    }

    /** Listed in ADMIN_EMAILS and a confirmed, active account. Two-step sign-in is checked separately. */
    public boolean isAdmin(User u) {
        return u != null && u.active() && emails.contains(u.email().toLowerCase(Locale.ROOT));
    }

    public enum Readiness { READY, NOT_ADMIN, NEEDS_TWO_STEP, NEEDS_TWO_STEP_SIGN_IN }

    public Readiness readiness(HttpServletRequest req) {
        User u = users.findById(CurrentUser.id()).orElse(null);
        if (!isAdmin(u)) return Readiness.NOT_ADMIN;
        if (!requireTwoStep) return Readiness.READY;
        if (!u.totpEnabled()) return Readiness.NEEDS_TWO_STEP;
        if (!SessionService.passedSecondFactor(req)) return Readiness.NEEDS_TWO_STEP_SIGN_IN;
        return Readiness.READY;
    }

    /** Whether the signed-in person has two-step sign-in on, for the page's reminder. */
    public boolean twoStepOn() {
        return users.findById(CurrentUser.id()).map(User::totpEnabled).orElse(false);
    }

    /** The signed-in admin, or an error that says what's missing. Non-admins get a plain 404. */
    public User require(HttpServletRequest req) {
        switch (readiness(req)) {
            case NOT_ADMIN -> throw ApiException.notFound("Page");
            case NEEDS_TWO_STEP -> throw new ApiException(HttpStatus.FORBIDDEN, "admin_needs_two_step",
                    "Turn on two-step sign-in in Settings, then sign out and sign in again with your code.");
            case NEEDS_TWO_STEP_SIGN_IN -> throw new ApiException(HttpStatus.FORBIDDEN, "admin_needs_two_step_sign_in",
                    "Sign out and sign in again with your two-step code to open the admin pages.");
            case READY -> { }
        }
        return users.require(CurrentUser.id());
    }
}
