package app.splitmint.expenses;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Adds the next copy of each repeating expense when it falls due.
 * Uses SELECT ... FOR UPDATE SKIP LOCKED, so several app instances can run this at once and
 * each due expense is still processed exactly once.
 */
@Component
public class RecurringJob {
    private static final Logger log = LoggerFactory.getLogger(RecurringJob.class);
    private final JdbcClient jdbc;
    private final ExpenseService expenses;
    private final TransactionTemplate tx;

    public RecurringJob(JdbcClient jdbc, ExpenseService expenses, TransactionTemplate tx) {
        this.jdbc = jdbc;
        this.expenses = expenses;
        this.tx = tx;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void onStartup() { runDue(LocalDate.now()); }

    @Scheduled(cron = "${splitmint.recurring-cron:0 5 * * * *}")
    public void hourly() { runDue(LocalDate.now()); }

    public int runDue(LocalDate today) {
        int created = 0;
        while (true) {
            Integer n = tx.execute(status -> {
                List<UUID> due = jdbc.sql("""
                        SELECT id FROM expenses
                        WHERE repeat_interval <> 'NONE' AND deleted_at IS NULL AND next_repeat_on <= ?
                        ORDER BY next_repeat_on
                        LIMIT 50
                        FOR UPDATE SKIP LOCKED""").param(today).query(UUID.class).list();
                due.forEach(expenses::createOccurrence);
                return due.size();
            });
            if (n == null || n == 0) break;
            created += n;
            if (created > 5000) break;   // safety valve
        }
        if (created > 0) log.info("Added {} repeating expenses", created);
        return created;
    }
}
