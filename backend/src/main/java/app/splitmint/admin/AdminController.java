package app.splitmint.admin;

import app.splitmint.people.User;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Admin pages. Every call goes through AdminGuard first; none of them return money, expenses or UPI IDs. */
@RestController
@RequestMapping("/api/admin")
public class AdminController {
    private final AdminGuard guard;
    private final AdminService admin;

    public AdminController(AdminGuard guard, AdminService admin) {
        this.guard = guard;
        this.admin = admin;
    }

    public record LookupRequest(@NotBlank @Size(max = 254) String email) {}

    /** Tells the page whether to show the admin screens or what's missing. Safe for anyone signed in. */
    @GetMapping("/status")
    public Map<String, Object> status(HttpServletRequest req) {
        return Map.of("status", guard.readiness(req).name(), "twoStepOn", guard.twoStepOn());
    }

    @GetMapping("/stats")
    public AdminService.Stats stats(HttpServletRequest req) {
        guard.require(req);
        return admin.stats();
    }

    @PostMapping("/accounts/lookup")
    public AdminService.Account lookup(@Valid @RequestBody LookupRequest r, HttpServletRequest req) {
        User me = guard.require(req);
        return admin.lookup(me, r.email(), req);
    }

    @PostMapping("/accounts/{id}/lock")
    public AdminService.Account lock(@PathVariable UUID id, HttpServletRequest req) {
        return admin.lock(guard.require(req), id, req);
    }

    @PostMapping("/accounts/{id}/unlock")
    public AdminService.Account unlock(@PathVariable UUID id, HttpServletRequest req) {
        return admin.unlock(guard.require(req), id, req);
    }

    @PostMapping("/accounts/{id}/resend-confirmation")
    public AdminService.Account resend(@PathVariable UUID id, HttpServletRequest req) {
        return admin.resendConfirmation(guard.require(req), id, req);
    }

    @GetMapping("/security-log")
    public AdminService.LogPage log(@RequestParam(required = false) @Size(max = 40) String event,
                                    @RequestParam(required = false) @Size(max = 254) String email,
                                    @RequestParam(required = false) Long before, HttpServletRequest req) {
        guard.require(req);
        return admin.log(event, email, before);
    }

    @GetMapping("/security-log/events")
    public List<String> events(HttpServletRequest req) {
        guard.require(req);
        return admin.eventNames();
    }
}
