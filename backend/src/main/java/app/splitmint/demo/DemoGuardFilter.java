package app.splitmint.demo;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import java.io.IOException;
import java.util.List;
import java.util.regex.Pattern;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Keeps a demo visitor inside their own throwaway world. In a demo session these are switched off: anything
 * about passwords, two-step sign-in or UPI IDs, adding people by email, join links, receipt uploads and the
 * admin pages. Each demo person can also add at most a few hundred expenses, payments and comments.
 */
@Component
public class DemoGuardFilter extends OncePerRequestFilter {
    private static final List<Pattern> BLOCKED = List.of(
            Pattern.compile("^(POST|PUT|PATCH|DELETE) /api/me/(password|2fa|upi)(/.*)?$"),
            Pattern.compile("^POST /api/friends$"),
            Pattern.compile("^POST /api/groups/[^/]+/members$"),
            Pattern.compile("^(GET|POST|DELETE) /api/groups/[^/]+/invite-link$"),
            Pattern.compile("^(GET|POST) /api/invites/.*$"),
            Pattern.compile("^POST /api/expenses/[^/]+/receipt$"),
            Pattern.compile("^[A-Z]+ /api/admin/.*$"));
    private static final Pattern WRITES = Pattern.compile("^POST /api/(expenses|payments|expenses/[^/]+/comments)$");
    static final int MAX_WRITES = 300;

    private final JdbcClient jdbc;

    public DemoGuardFilter(JdbcClient jdbc) { this.jdbc = jdbc; }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest req) {
        if (!req.getRequestURI().startsWith("/api/")) return true;
        HttpSession s = req.getSession(false);
        return s == null || !Boolean.TRUE.equals(s.getAttribute(DemoService.SESSION_FLAG));
    }

    @Override
    protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain chain) throws ServletException, IOException {
        String call = req.getMethod() + " " + req.getRequestURI();
        if (BLOCKED.stream().anyMatch(p -> p.matcher(call).matches())) {
            refuse(res, "demo_off_limits", "That's switched off in the demo. Make a free account to use it.");
            return;
        }
        if (WRITES.matcher(call).matches() && tooMany()) {
            refuse(res, "demo_full", "This demo has had enough for one day. Make a free account to keep going.");
            return;
        }
        chain.doFilter(req, res);
    }

    private boolean tooMany() {
        Authentication a = SecurityContextHolder.getContext().getAuthentication();
        Object principal = a == null ? null : a.getPrincipal();
        if (!(principal instanceof app.splitmint.security.AuthUser u)) return false;
        int n = jdbc.sql("""
                SELECT (SELECT count(*) FROM expenses WHERE created_by = :u) + (SELECT count(*) FROM comments WHERE author_id = :u)""")
                .param("u", u.id()).query(Integer.class).single();
        return n >= MAX_WRITES;
    }

    private static void refuse(HttpServletResponse res, String code, String message) throws IOException {
        res.setStatus(403);
        res.setContentType("application/json");
        res.getWriter().write("{\"code\":\"" + code + "\",\"message\":\"" + message + "\"}");
    }
}
