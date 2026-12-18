package app.splitmint.security;

import jakarta.servlet.http.HttpServletRequest;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

/** Append-only log of security-relevant events, also shown to the user on their Security page. */
@Service
public class AuditService {
    private final JdbcClient jdbc;

    public AuditService(JdbcClient jdbc) { this.jdbc = jdbc; }

    public record Event(String event, String ip, String userAgent, String detail, OffsetDateTime createdAt) {}

    public void record(UUID userId, String event, HttpServletRequest req, String detail) {
        jdbc.sql("INSERT INTO audit_events(user_id, event, ip, user_agent, detail) VALUES (?,?,?,?,?)")
                .params(userId, event, req == null ? null : ClientInfo.ip(req), req == null ? null : ClientInfo.userAgent(req), detail)
                .update();
    }

    public List<Event> recent(UUID userId) {
        return jdbc.sql("SELECT event, ip, user_agent, detail, created_at FROM audit_events WHERE user_id = ? ORDER BY created_at DESC LIMIT 50")
                .param(userId).query(Event.class).list();
    }
}
