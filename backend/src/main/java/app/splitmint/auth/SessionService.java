package app.splitmint.auth;

import app.splitmint.security.AuthUser;
import app.splitmint.security.ClientInfo;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.session.FindByIndexNameSessionRepository;
import org.springframework.session.Session;
import org.springframework.stereotype.Service;

/** Starts, lists and revokes server-side sessions (stored in Postgres by Spring Session). */
@Service
public class SessionService {
    public static final String ATTR_IP = "splitmint.ip", ATTR_UA = "splitmint.ua", ATTR_SINCE = "splitmint.since";
    /** Set only when this sign-in passed a two-step code, which the admin pages require. */
    public static final String ATTR_MFA = "splitmint.mfa";

    private final SecurityContextRepository contextRepo = new HttpSessionSecurityContextRepository();
    private final FindByIndexNameSessionRepository<? extends Session> sessions;

    public SessionService(FindByIndexNameSessionRepository<? extends Session> sessions) {
        this.sessions = sessions;
    }

    public record SessionInfo(String id, String ip, String userAgent, Instant signedInAt, Instant lastSeenAt, boolean current) {}

    public void signIn(AuthUser user, HttpServletRequest req, HttpServletResponse res) {
        signIn(user, req, res, false);
    }

    public void signIn(AuthUser user, HttpServletRequest req, HttpServletResponse res, boolean passedSecondFactor) {
        HttpSession session = req.getSession(true);
        req.changeSessionId();   // a fresh id on every sign-in defeats session fixation
        session = req.getSession(false);
        session.removeAttribute(AuthService.PENDING_2FA);
        SecurityContext ctx = SecurityContextHolder.createEmptyContext();
        ctx.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(
                user, null, List.of(new SimpleGrantedAuthority("ROLE_USER"))));
        SecurityContextHolder.setContext(ctx);
        contextRepo.saveContext(ctx, req, res);
        session.setAttribute(ATTR_IP, ClientInfo.ip(req));
        session.setAttribute(ATTR_UA, ClientInfo.userAgent(req));
        session.setAttribute(ATTR_SINCE, Instant.now());
        if (passedSecondFactor) session.setAttribute(ATTR_MFA, Boolean.TRUE);
        else session.removeAttribute(ATTR_MFA);
    }

    /** True when the current session's sign-in included a two-step code. */
    public static boolean passedSecondFactor(HttpServletRequest req) {
        HttpSession s = req.getSession(false);
        return s != null && Boolean.TRUE.equals(s.getAttribute(ATTR_MFA));
    }

    public void signOut(HttpServletRequest req) {
        HttpSession s = req.getSession(false);
        if (s != null) s.invalidate();
        SecurityContextHolder.clearContext();
    }

    public List<SessionInfo> list(UUID userId, String currentSessionId) {
        List<SessionInfo> out = new ArrayList<>();
        for (Map.Entry<String, ? extends Session> e : sessions.findByPrincipalName(userId.toString()).entrySet()) {
            Session s = e.getValue();
            String id = e.getKey();
            out.add(new SessionInfo(publicId(id), s.getAttribute(ATTR_IP), s.getAttribute(ATTR_UA),
                    s.getAttribute(ATTR_SINCE), s.getLastAccessedTime(), id.equals(currentSessionId)));
        }
        out.sort(Comparator.comparing(SessionInfo::lastSeenAt).reversed());
        return out;
    }

    /** Signs the user out everywhere except (optionally) the current session. */
    public int revokeAll(UUID userId, String keepSessionId) {
        int n = 0;
        for (String id : sessions.findByPrincipalName(userId.toString()).keySet()) {
            if (id.equals(keepSessionId)) continue;
            sessions.deleteById(id);
            n++;
        }
        return n;
    }

    /** Session ids are bearer secrets, so only a hash prefix is ever shown. */
    private static String publicId(String sessionId) {
        return app.splitmint.common.Tokens.sha256Hex(sessionId).substring(0, 12);
    }
}
