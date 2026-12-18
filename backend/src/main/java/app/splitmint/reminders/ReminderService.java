package app.splitmint.reminders;

import app.splitmint.activity.ActivityService;
import app.splitmint.auth.MailService;
import app.splitmint.balances.BalanceService;
import app.splitmint.common.ApiException;
import app.splitmint.common.Currencies;
import app.splitmint.people.Access;
import app.splitmint.people.User;
import app.splitmint.people.UserRepository;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Friendly nudges to people who owe you. The text is fixed (no free-text message), so Splitmint's
 * mail can't be used to send someone arbitrary content, and there is a cool-down per pair plus a
 * daily cap per sender. Only someone who actually owes you can be reminded.
 */
@Service
public class ReminderService {
    static final int COOLDOWN_HOURS = 24, DAILY_CAP = 20;
    private final JdbcClient jdbc;
    private final Access access;
    private final UserRepository users;
    private final BalanceService balances;
    private final ActivityService activity;
    private final MailService mail;

    public ReminderService(JdbcClient jdbc, Access access, UserRepository users, BalanceService balances,
                           ActivityService activity, MailService mail) {
        this.jdbc = jdbc;
        this.access = access;
        this.users = users;
        this.balances = balances;
        this.activity = activity;
        this.mail = mail;
    }

    public record Sent(UUID toUserId, String owed, boolean emailed, OffsetDateTime nextAllowedAt) {}

    @Transactional
    public Sent remind(UUID me, UUID to, UUID groupId) {
        if (me.equals(to)) throw ApiException.badRequest("self", "You can't remind yourself");
        String groupName = null;
        List<BalanceService.Amount> owed = new ArrayList<>();
        if (groupId != null) {
            access.requireGroupMember(groupId, me);
            if (!access.isGroupMember(groupId, to)) throw ApiException.notFound("Person");
            record G(String name, boolean simplifyDebts) {}
            G g = jdbc.sql("SELECT name, simplify_debts FROM expense_groups WHERE id = ?").param(groupId).query(G.class).single();
            groupName = g.name();
            for (var d : balances.groupDebts(groupId, g.simplifyDebts()))
                if (d.from().equals(to) && d.to().equals(me)) owed.add(new BalanceService.Amount(d.currency(), d.amount()));
        } else {
            if (!access.isConnected(me, to)) throw ApiException.notFound("Person");
            for (var a : balances.balancesByPerson(me).getOrDefault(to, List.of()))
                if (a.amount() > 0) owed.add(a);
        }
        User them = users.require(to);
        if (owed.isEmpty())
            throw ApiException.conflict("nothing_owed", them.displayName() + " doesn't owe you anything" + (groupName == null ? "" : " in " + groupName));
        if (!them.active())
            throw ApiException.conflict("not_joined", them.displayName() + " hasn't joined Splitmint yet, so there's no one to remind");

        // Serialise reminders from me, so two quick clicks can't both pass the cool-down check.
        jdbc.sql("SELECT id FROM users WHERE id = ? FOR UPDATE").param(me).query(UUID.class).single();
        OffsetDateTime last = jdbc.sql("SELECT max(created_at) FROM reminders WHERE from_user = ? AND to_user = ?")
                .params(me, to).query(OffsetDateTime.class).optional().orElse(null);
        if (last != null && last.isAfter(OffsetDateTime.now().minusHours(COOLDOWN_HOURS)))
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "reminder_cooldown",
                    "You reminded " + them.displayName() + " in the last day. You can send another one tomorrow.");
        int today = jdbc.sql("SELECT count(*) FROM reminders WHERE from_user = ? AND created_at > now() - interval '1 day'")
                .param(me).query(Integer.class).single();
        if (today >= DAILY_CAP)
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "reminder_limit", "You've sent a lot of reminders today. Try again tomorrow.");

        jdbc.sql("INSERT INTO reminders(from_user, to_user, group_id) VALUES (?, ?, ?)").params(me, to, groupId).update();
        String amount = owed.stream().map(a -> Currencies.format(a.currency(), a.amount())).collect(Collectors.joining(" and "));
        User sender = users.require(me);
        String where = groupName == null ? "" : " in " + groupName;
        activity.record(me, "REMINDER_SENT", groupId, null,
                sender.displayName() + " sent " + them.displayName() + " a reminder about " + amount + where, List.of(to));

        boolean emailed = users.prefs(to).reminderEmails();
        if (emailed) {
            String link = mail.link(groupId == null ? "/friends/" + me : "/groups/" + groupId);
            mail.send(them.email(), "A friendly reminder from " + sender.displayName(),
                    "Hi " + them.displayName() + ",\n\n"
                            + sender.displayName() + " sent you a reminder on Splitmint: you owe " + amount + where + ".\n"
                            + "If you've already paid, you can record it so it's off your list.\n\n"
                            + "See the details and settle up: " + link + "\n\n"
                            + "You can turn off reminder emails in Settings: " + mail.link("/settings"));
        }
        return new Sent(to, amount, emailed, OffsetDateTime.now().plusHours(COOLDOWN_HOURS));
    }
}
