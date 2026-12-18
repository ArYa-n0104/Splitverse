package app.splitmint.activity;

import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.UUID;
import app.splitmint.live.EventBus;
import app.splitmint.live.LiveEvent;
import java.util.ArrayList;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Activity feed with fan-out on write: each event is copied to the people allowed to see it.
 * Reading a feed is then one indexed query, and "unread" doubles as notifications.
 */
@Service
public class ActivityService {
    private final JdbcClient jdbc;
    private final EventBus bus;

    public ActivityService(JdbcClient jdbc, EventBus bus) {
        this.jdbc = jdbc;
        this.bus = bus;
    }

    public record Item(UUID id, String type, UUID actorId, String actorName, UUID groupId, String groupName,
                       UUID expenseId, String summary, OffsetDateTime createdAt, boolean unread) {}

    public void record(UUID actor, String type, UUID groupId, UUID expenseId, String summary, Collection<UUID> audience) {
        UUID id = UUID.randomUUID();
        jdbc.sql("INSERT INTO activities(id, actor_id, type, group_id, expense_id, summary) VALUES (?,?,?,?,?,?)")
                .params(id, actor, type, groupId, expenseId, summary.length() > 300 ? summary.substring(0, 297) + "..." : summary)
                .update();
        var everyone = new LinkedHashSet<>(audience);
        everyone.add(actor);
        for (UUID u : everyone) {
            // The actor's own copy starts read; everyone else gets an unread notification.
            jdbc.sql("INSERT INTO activity_recipients(activity_id, user_id, read_at) VALUES (?, ?, ?) ON CONFLICT DO NOTHING")
                    .params(id, u, u.equals(actor) ? OffsetDateTime.now() : null).update();
        }
        // Tell open browsers only once the change is committed, so their refetch sees it.
        LiveEvent ev = new LiveEvent(new ArrayList<>(everyone), type, groupId, expenseId);
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public void afterCommit() { bus.publish(ev); }
            });
        } else {
            bus.publish(ev);
        }
    }

    public List<Item> feed(UUID me, OffsetDateTime before, int limit) {
        return jdbc.sql("""
                SELECT a.id, a.type, a.actor_id, u.display_name AS actor_name, a.group_id, g.name AS group_name,
                       a.expense_id, a.summary, a.created_at, (r.read_at IS NULL) AS unread
                FROM activity_recipients r
                JOIN activities a ON a.id = r.activity_id
                JOIN users u ON u.id = a.actor_id
                LEFT JOIN expense_groups g ON g.id = a.group_id
                WHERE r.user_id = :me AND a.created_at < :before
                ORDER BY a.created_at DESC
                LIMIT :limit""")
                .param("me", me).param("before", before == null ? OffsetDateTime.now().plusYears(1) : before)
                .param("limit", Math.min(Math.max(limit, 1), 100))
                .query(Item.class).list();
    }

    public int unreadCount(UUID me) {
        return jdbc.sql("SELECT count(*) FROM activity_recipients WHERE user_id = ? AND read_at IS NULL")
                .param(me).query(Integer.class).single();
    }

    public void markAllRead(UUID me) {
        jdbc.sql("UPDATE activity_recipients SET read_at = now() WHERE user_id = ? AND read_at IS NULL").param(me).update();
    }
}
