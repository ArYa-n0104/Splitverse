package app.splitmint.upi;

import app.splitmint.auth.MailService;
import app.splitmint.common.ApiException;
import app.splitmint.people.Access;
import app.splitmint.people.User;
import app.splitmint.people.UserRepository;
import app.splitmint.security.AuditService;
import jakarta.servlet.http.HttpServletRequest;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

@Service
public class UpiService {
    private final JdbcClient jdbc;
    private final UserRepository users;
    private final Access access;
    private final PasswordEncoder encoder;
    private final AuditService audit;
    private final MailService mail;

    public UpiService(JdbcClient jdbc, UserRepository users, Access access, PasswordEncoder encoder,
                      AuditService audit, MailService mail) {
        this.jdbc = jdbc;
        this.users = users;
        this.access = access;
        this.encoder = encoder;
        this.audit = audit;
        this.mail = mail;
    }

    public record PayLink(UUID payeeId, String payeeName, String upiId, long amountMinor, String uri) {}

    public String upiIdOf(UUID userId) {
        return jdbc.sql("SELECT upi_id FROM users WHERE id = ?").param(userId).query(String.class).optional().orElse(null);
    }

    /**
     * Where your money arrives is the most valuable thing an attacker with a stolen session could
     * change, so this asks for your password again, is audited, and emails you.
     */
    public String setUpiId(UUID me, String rawUpi, String password, HttpServletRequest req) {
        User u = users.require(me);
        if (password == null || u.passwordHash() == null || !encoder.matches(password, u.passwordHash()))
            throw new ApiException(HttpStatus.BAD_REQUEST, "wrong_password", "Your current password isn't right");
        String vpa = Upi.normalizeVpa(rawUpi);
        String before = upiIdOf(me);
        if (vpa == null ? before == null : vpa.equals(before)) return vpa;
        jdbc.sql("UPDATE users SET upi_id = ?, updated_at = now() WHERE id = ?").params(vpa, me).update();
        audit.record(me, vpa == null ? "UPI_ID_REMOVED" : "UPI_ID_CHANGED", req, null);
        mail.send(u.email(), vpa == null ? "Your UPI ID was removed from Splitmint" : "Your UPI ID on Splitmint was changed",
                (vpa == null ? "Your UPI ID was removed. People can still record payments to you by hand."
                        : "People settling up with you will now be sent to the UPI ID ending in " + tail(vpa) + ".")
                        + "\n\nIf this wasn't you, reset your password now: " + mail.link("/forgot-password"));
        return vpa;
    }

    /** A pay link from me to someone I share a table or friendship with. */
    public PayLink payLink(UUID me, UUID payee, long amountMinor, UUID groupId) {
        if (me.equals(payee)) throw ApiException.badRequest("self", "You can't pay yourself");
        String note;
        if (groupId != null) {
            access.requireGroupMember(groupId, me);
            if (!access.isGroupMember(groupId, payee)) throw ApiException.notFound("Person");
            String g = jdbc.sql("SELECT name FROM expense_groups WHERE id = ?").param(groupId).query(String.class).single();
            note = "Splitmint: " + g;
        } else {
            if (!access.isConnected(me, payee)) throw ApiException.notFound("Person");
            note = "Splitmint settle-up";
        }
        User p = users.require(payee);
        String vpa = upiIdOf(payee);
        if (vpa == null) throw ApiException.conflict("no_upi_id", p.displayName() + " hasn't added a UPI ID yet");
        return new PayLink(payee, p.displayName(), vpa, amountMinor, Upi.payUri(vpa, p.displayName(), amountMinor, note));
    }

    private static String tail(String vpa) {
        int at = vpa.indexOf('@');
        return "…" + vpa.substring(Math.max(0, at - 2));
    }
}
