package app.splitmint.balances;

import app.splitmint.common.ApiException;
import app.splitmint.people.Access;
import app.splitmint.people.UserRepository;
import app.splitmint.people.UserSummary;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

/**
 * "Why do I owe this?": every expense and payment behind the balance between me and one person,
 * oldest first, with a running total, so nobody has to take a number on trust.
 */
@Service
public class ExplainService {
    public static final int MAX_LINES = 500;

    private final JdbcClient jdbc;
    private final Access access;
    private final UserRepository users;
    private final BalanceService balances;

    public ExplainService(JdbcClient jdbc, Access access, UserRepository users, BalanceService balances) {
        this.jdbc = jdbc;
        this.access = access;
        this.users = users;
        this.balances = balances;
    }

    /** amountMinor and runningMinor are from my side: positive means they owe me. */
    public record Line(UUID expenseId, String kind, String description, LocalDate date, UUID groupId, String groupName,
                       String currency, long amountMinor, long runningMinor) {}

    /** A payment between us that doesn't count yet: waiting for the receiver, or they said it didn't arrive. */
    public record NotCounted(UUID expenseId, LocalDate date, String currency, long amountMinor, UUID fromUserId, String status) {}

    public record SimplifiedGroup(UUID id, String name) {}

    public record Explanation(UUID withUserId, List<BalanceService.Amount> total, List<BalanceService.Amount> balance,
                              List<Line> lines, boolean truncated, List<NotCounted> notCounted,
                              List<SimplifiedGroup> simplifiedGroups, List<UserSummary> people) {}

    private record Raw(UUID expenseId, String kind, String description, LocalDate date, UUID groupId, String groupName,
                       String currency, long amountMinor) {}

    public Explanation explain(UUID me, UUID other, UUID groupId) {
        if (me.equals(other) || !access.isConnected(me, other)) throw ApiException.notFound("Person");
        if (groupId != null) access.requireGroupMember(groupId, me);
        String groupFilter = groupId == null ? "" : " AND le.group_id = :g";
        var q = jdbc.sql("""
                SELECT le.expense_id, e.kind, e.description, e.expense_date AS date, le.group_id, g.name AS group_name, le.currency,
                       SUM(CASE WHEN le.creditor_id = :me THEN le.amount_minor ELSE -le.amount_minor END) AS amount_minor
                FROM ledger_entries le
                JOIN expenses e ON e.id = le.expense_id
                LEFT JOIN expense_groups g ON g.id = le.group_id
                WHERE ((le.creditor_id = :me AND le.debtor_id = :o) OR (le.creditor_id = :o AND le.debtor_id = :me))""" + groupFilter + """

                GROUP BY le.expense_id, e.kind, e.description, e.expense_date, e.created_at, le.group_id, g.name, le.currency
                ORDER BY e.expense_date, e.created_at""")
                .param("me", me).param("o", other);
        if (groupId != null) q = q.param("g", groupId);
        List<Raw> raw = q.query(Raw.class).list();

        Map<String, Long> running = new TreeMap<>();
        List<Line> lines = new ArrayList<>();
        for (Raw r : raw) {
            if (r.amountMinor() == 0) continue;
            long run = running.merge(r.currency(), r.amountMinor(), Long::sum);
            lines.add(new Line(r.expenseId(), r.kind(), r.description(), r.date(), r.groupId(), r.groupName(), r.currency(), r.amountMinor(), run));
        }
        boolean truncated = lines.size() > MAX_LINES;
        // Keep the newest lines; their running totals still include everything before them.
        if (truncated) lines = new ArrayList<>(lines.subList(lines.size() - MAX_LINES, lines.size()));

        List<BalanceService.Amount> total = new ArrayList<>();
        running.forEach((c, v) -> { if (v != 0) total.add(new BalanceService.Amount(c, v)); });

        // The dashboard figure, which uses each table's simplified payments where that's switched on.
        List<BalanceService.Amount> balance = groupId == null ? balances.balancesByPerson(me).getOrDefault(other, List.of()) : total;

        List<SimplifiedGroup> simplified = new ArrayList<>();
        Set<UUID> seen = new LinkedHashSet<>();
        for (Raw r : raw) if (r.groupId() != null) seen.add(r.groupId());
        if (!seen.isEmpty())
            simplified = jdbc.sql("SELECT id, name FROM expense_groups WHERE id IN (:ids) AND simplify_debts = TRUE ORDER BY name")
                    .param("ids", seen).query(SimplifiedGroup.class).list();

        List<NotCounted> notCounted = jdbc.sql("""
                SELECT e.id AS expense_id, e.expense_date AS date, e.currency, e.total_minor AS amount_minor,
                       p.user_id AS from_user_id, e.payment_status AS status
                FROM expenses e JOIN expense_payers p ON p.expense_id = e.id JOIN expense_shares s ON s.expense_id = e.id
                WHERE e.kind = 'PAYMENT' AND e.deleted_at IS NULL AND e.payment_status IN ('PENDING', 'DISPUTED')
                  AND ((p.user_id = :me AND s.user_id = :o) OR (p.user_id = :o AND s.user_id = :me))""" + groupFilter.replace("le.", "e.") + """

                ORDER BY e.expense_date""").param("me", me).param("o", other)
                .params(groupId == null ? Map.of() : Map.of("g", groupId)).query(NotCounted.class).list();

        return new Explanation(other, total, balance, lines, truncated, notCounted, simplified, users.summaries(List.of(me, other)));
    }
}
