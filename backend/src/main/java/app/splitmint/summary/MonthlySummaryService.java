package app.splitmint.summary;

import app.splitmint.auth.MailService;
import app.splitmint.balances.BalanceService;
import app.splitmint.common.Currencies;
import app.splitmint.config.AppProperties;
import app.splitmint.people.UserRepository;
import app.splitmint.people.UserSummary;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * A short email on the first days of each month: what you spent last month (your share) and who owes whom now.
 * It runs every hour during days 1 to 7, so a free server that was asleep on the 1st still sends it when it
 * wakes. It never sends when email is off, skips people who turned it off or had nothing to report, and sends
 * at most a set number a day to stay inside a free email plan (Brevo's free plan allows 300 a day).
 */
@Service
public class MonthlySummaryService {
    private static final Logger log = LoggerFactory.getLogger(MonthlySummaryService.class);
    private static final DateTimeFormatter MONTH = DateTimeFormatter.ofPattern("MMMM yyyy", Locale.ENGLISH);

    private final JdbcClient jdbc;
    private final MailService mail;
    private final BalanceService balances;
    private final UserRepository users;
    private final AppProperties props;
    private final TransactionTemplate tx;
    private final ZoneId zone;
    private final int dailyCap;
    private final boolean evenWhenMailOff;
    private final AtomicBoolean running = new AtomicBoolean();

    public MonthlySummaryService(JdbcClient jdbc, MailService mail, BalanceService balances, UserRepository users,
                                 AppProperties props, TransactionTemplate tx,
                                 @Value("${splitmint.summary.zone:Asia/Kolkata}") String zone,
                                 @Value("${splitmint.summary.daily-cap:250}") int dailyCap,
                                 @Value("${splitmint.summary.even-when-mail-off:false}") boolean evenWhenMailOff) {
        this.jdbc = jdbc;
        this.mail = mail;
        this.balances = balances;
        this.users = users;
        this.props = props;
        this.tx = tx;
        this.zone = ZoneId.of(zone);
        this.dailyCap = dailyCap;
        this.evenWhenMailOff = evenWhenMailOff;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void onStartup() {
        Thread t = new Thread(() -> safeRun(), "monthly-summary");
        t.setDaemon(true);
        t.start();
    }

    @Scheduled(cron = "${splitmint.summary.cron:0 20 * * * *}")
    public void hourly() { safeRun(); }

    private void safeRun() {
        try {
            sendDue(LocalDate.now(zone));
        } catch (Exception e) {
            log.warn("Monthly summaries stopped: {}", e.toString());
        }
    }

    /** Sends what's due for this month, up to today's cap. Returns how many emails went out. */
    public int sendDue(LocalDate today) {
        if (!props.mailEnabled() && !evenWhenMailOff) return 0;
        if (today.getDayOfMonth() > 7) return 0;
        if (!running.compareAndSet(false, true)) return 0;
        try {
            LocalDate month = today.withDayOfMonth(1), last = month.minusMonths(1);
            int sent = 0;
            while (true) {
                int sentToday = jdbc.sql("SELECT count(*) FROM users WHERE summary_sent_at >= ?")
                        .param(today.atStartOfDay(zone).toOffsetDateTime()).query(Integer.class).single();
                int room = dailyCap - sentToday;
                if (room <= 0) break;
                List<UUID> batch = tx.execute(s -> {
                    List<UUID> ids = jdbc.sql("""
                            SELECT id FROM users
                            WHERE status = 'ACTIVE' AND demo_expires_at IS NULL AND monthly_summary AND password_hash IS NOT NULL
                              AND (summary_sent_for IS NULL OR summary_sent_for < ?) AND created_at < ?
                            ORDER BY created_at LIMIT ? FOR UPDATE SKIP LOCKED""")
                            .params(month, month.atStartOfDay(zone).toOffsetDateTime(), Math.min(room, 25)).query(UUID.class).list();
                    // Claim the batch first, so a second server or a crash never sends twice.
                    for (UUID id : ids) jdbc.sql("UPDATE users SET summary_sent_for = ? WHERE id = ?").params(month, id).update();
                    return ids;
                });
                if (batch == null || batch.isEmpty()) break;
                for (UUID id : batch) if (sendOne(id, last)) sent++;
            }
            if (sent > 0) log.info("Sent {} monthly summaries for {}", sent, last.format(MONTH));
            return sent;
        } finally {
            running.set(false);
        }
    }

    /**
     * Sends one person's summary for the month before {@code today}'s, if it's due and they want it.
     * Used by tests and by an admin re-run; the hourly job uses the batch above.
     */
    public boolean sendIfDue(UUID userId, LocalDate today) {
        LocalDate month = today.withDayOfMonth(1);
        Boolean claimed = tx.execute(s -> jdbc.sql("""
                UPDATE users SET summary_sent_for = ?
                WHERE id = ? AND status = 'ACTIVE' AND demo_expires_at IS NULL AND monthly_summary AND password_hash IS NOT NULL
                  AND (summary_sent_for IS NULL OR summary_sent_for < ?) AND created_at < ?""")
                .params(month, userId, month, month.atStartOfDay(zone).toOffsetDateTime()).update() == 1);
        return Boolean.TRUE.equals(claimed) && sendOne(userId, month.minusMonths(1));
    }

    record Spent(String currency, long amount) {}
    record ByTable(String name, String currency, long amount) {}

    /** Builds and sends one person's summary; false when there was nothing to say. */
    boolean sendOne(UUID userId, LocalDate monthStart) {
        LocalDate end = monthStart.plusMonths(1);
        List<Spent> spent = jdbc.sql("""
                SELECT e.currency, SUM(s.amount_minor) AS amount
                FROM expense_shares s JOIN expenses e ON e.id = s.expense_id
                WHERE s.user_id = ? AND e.kind = 'EXPENSE' AND e.deleted_at IS NULL AND e.expense_date >= ? AND e.expense_date < ?
                GROUP BY e.currency ORDER BY amount DESC""").params(userId, monthStart, end).query(Spent.class).list();
        List<ByTable> tables = jdbc.sql("""
                SELECT COALESCE(g.name, 'Outside tables') AS name, e.currency, SUM(s.amount_minor) AS amount
                FROM expense_shares s JOIN expenses e ON e.id = s.expense_id LEFT JOIN expense_groups g ON g.id = e.group_id
                WHERE s.user_id = ? AND e.kind = 'EXPENSE' AND e.deleted_at IS NULL AND e.expense_date >= ? AND e.expense_date < ?
                GROUP BY 1, 2 ORDER BY amount DESC LIMIT 3""").params(userId, monthStart, end).query(ByTable.class).list();
        Map<UUID, List<BalanceService.Amount>> owed = balances.balancesByPerson(userId);
        if (spent.isEmpty() && owed.isEmpty()) return false;

        var me = users.require(userId);
        Map<UUID, String> names = new java.util.HashMap<>();
        for (UserSummary u : users.summaries(owed.keySet())) names.put(u.id(), u.displayName());
        String month = monthStart.format(MONTH);

        StringBuilder b = new StringBuilder("Hi ").append(me.displayName()).append(",\n\n");
        if (spent.isEmpty()) b.append("You had no shared expenses in ").append(month).append(".\n");
        else {
            List<String> parts = new ArrayList<>();
            spent.forEach(s -> parts.add(Currencies.format(s.currency(), s.amount())));
            b.append("Your share of shared expenses in ").append(month).append(": ").append(String.join(" and ", parts)).append(".\n");
            if (tables.size() > 1 || (tables.size() == 1 && !"Outside tables".equals(tables.get(0).name()))) {
                b.append("\nWhere it went:\n");
                tables.forEach(t -> b.append("- ").append(t.name()).append(": ").append(Currencies.format(t.currency(), t.amount())).append('\n'));
            }
        }
        if (owed.isEmpty()) b.append("\nYou're all settled up. Nobody owes anybody.\n");
        else {
            b.append("\nWhere things stand today:\n");
            owed.forEach((other, amounts) -> amounts.forEach(a -> {
                String who = names.getOrDefault(other, "Someone");
                String money = Currencies.format(a.currency(), Math.abs(a.amount()));
                b.append("- ").append(a.amount() > 0 ? who + " owes you " + money : "You owe " + who + " " + money).append('\n');
            }));
        }
        b.append("\nSee the details: ").append(mail.link("/dashboard"))
                .append("\nDon't want these emails? Turn them off in Settings: ").append(mail.link("/settings"));
        mail.send(me.email(), "Your Splitmint summary for " + month, b.toString());
        jdbc.sql("UPDATE users SET summary_sent_at = now() WHERE id = ?").param(userId).update();
        return true;
    }
}
