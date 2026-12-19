package app.splitmint.people;

import app.splitmint.auth.MailService;
import app.splitmint.common.ApiException;
import app.splitmint.common.Validation;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

/** Adding people by email. Unknown emails get a placeholder account that they claim by signing up. */
@Service
public class PeopleService {
    static final int INVITES_PER_DAY = 40;
    private final UserRepository users;
    private final JdbcClient jdbc;
    private final MailService mail;

    public PeopleService(UserRepository users, JdbcClient jdbc, MailService mail) {
        this.users = users;
        this.jdbc = jdbc;
        this.mail = mail;
    }

    /** Finds a person by email or invites them. The answer looks the same either way (no account probing). */
    public UUID findOrInvite(UUID me, String rawEmail, String rawName, String context) {
        String email = Validation.email(rawEmail);
        String name = Validation.text(rawName, 80, false, "name");
        User inviter = users.require(me);
        if (email.equals(inviter.email())) throw ApiException.badRequest("self", "That's your own email");
        // Demo people live in their own throwaway world: nobody can add them, and they can't add anyone.
        if (app.splitmint.demo.DemoService.isDemoEmail(email) || app.splitmint.demo.DemoService.isDemoEmail(inviter.email()))
            throw ApiException.badRequest("demo_people", "Demo accounts can't be added to real tables");
        var existing = users.findByEmail(email);
        if (existing.isPresent()) {
            if (existing.get().active())
                mail.send(email, inviter.displayName() + " added you on Splitmint",
                        inviter.displayName() + " added you " + context + " on Splitmint.\n\n" + mail.link("/"));
            return existing.get().id();
        }
        // Cap how many new addresses one person can email per day, so Splitmint can't be used to send spam.
        int recent = jdbc.sql("SELECT count(*) FROM users WHERE invited_by = ? AND created_at > now() - interval '1 day'")
                .param(me).query(Integer.class).single();
        if (recent >= INVITES_PER_DAY)
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "invite_limit", "You've invited a lot of people today. Try again tomorrow.");
        String display = name != null ? name : email.substring(0, email.indexOf('@'));
        UUID id = users.findOrCreateInvited(email, display, me);
        mail.send(email, inviter.displayName() + " invited you to Splitmint",
                inviter.displayName() + " added you " + context + " on Splitmint, an app for sharing costs with friends.\n\n"
                        + "Create your account with this email address to see what's been shared: " + mail.link("/register"));
        return id;
    }

    public void befriend(UUID a, UUID b) {
        if (a.equals(b)) return;
        // Order the pair in SQL: Java's UUID.compareTo uses signed longs, Postgres compares bytes unsigned.
        jdbc.sql("INSERT INTO friendships(user_a, user_b) VALUES (LEAST(?::uuid, ?::uuid), GREATEST(?::uuid, ?::uuid)) ON CONFLICT DO NOTHING")
                .params(a, b, a, b).update();
    }

    public void unfriend(UUID a, UUID b) {
        jdbc.sql("DELETE FROM friendships WHERE user_a = LEAST(?::uuid, ?::uuid) AND user_b = GREATEST(?::uuid, ?::uuid)")
                .params(a, b, a, b).update();
    }

    public java.util.List<UUID> friendIds(UUID me) {
        return jdbc.sql("SELECT CASE WHEN user_a = ? THEN user_b ELSE user_a END FROM friendships WHERE user_a = ? OR user_b = ?")
                .params(me, me, me).query(UUID.class).list();
    }
}
