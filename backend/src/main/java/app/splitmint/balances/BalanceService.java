package app.splitmint.balances;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

/**
 * Reads balances out of the pairwise ledger. Amounts are per currency: Splitmint never converts
 * money, so a trip in EUR and rent in INR stay separate (no silent exchange-rate guesses).
 */
@Service
public class BalanceService {
    private final JdbcClient jdbc;

    public BalanceService(JdbcClient jdbc) { this.jdbc = jdbc; }

    /** A payment someone should make: from owes to. */
    public record Debt(UUID from, UUID to, String currency, long amount) {}
    /** Positive amount: they owe me. Negative: I owe them. */
    public record Amount(String currency, long amount) {}

    private record NetRow(UUID groupId, String currency, UUID userId, long amount) {}
    private record PairRow(UUID other, String currency, long amount) {}

    /** Everyone's net position in a group: currency -> user -> (paid - owed). */
    public Map<String, Map<UUID, Long>> groupNet(UUID groupId) {
        Map<String, Map<UUID, Long>> out = new TreeMap<>();
        for (NetRow r : netRows("le.group_id = :g", Map.of("g", groupId)))
            out.computeIfAbsent(r.currency(), k -> new TreeMap<>()).put(r.userId(), r.amount());
        return out;
    }

    /** Who should pay whom in a group, simplified or as recorded (netted per pair). */
    public List<Debt> groupDebts(UUID groupId, boolean simplify) {
        List<Debt> out = new ArrayList<>();
        if (simplify) {
            groupNet(groupId).forEach((cur, net) ->
                    DebtSimplifier.simplify(net).forEach(t -> out.add(new Debt(t.from(), t.to(), cur, t.amount()))));
        } else {
            record Edge(UUID debtorId, UUID creditorId, String currency, long amount) {}
            Map<String, Long> pair = new TreeMap<>();
            jdbc.sql("SELECT debtor_id, creditor_id, currency, SUM(amount_minor) AS amount FROM ledger_entries WHERE group_id = ? GROUP BY 1,2,3")
                    .param(groupId).query(Edge.class).list().forEach(e -> {
                        boolean fwd = e.debtorId().compareTo(e.creditorId()) < 0;
                        UUID lo = fwd ? e.debtorId() : e.creditorId(), hi = fwd ? e.creditorId() : e.debtorId();
                        pair.merge(lo + "|" + hi + "|" + e.currency(), fwd ? e.amount() : -e.amount(), Long::sum);
                    });
            pair.forEach((k, v) -> {
                String[] p = k.split("\\|");
                UUID lo = UUID.fromString(p[0]), hi = UUID.fromString(p[1]);
                if (v > 0) out.add(new Debt(lo, hi, p[2], v));
                else if (v < 0) out.add(new Debt(hi, lo, p[2], -v));
            });
        }
        out.sort((a, b) -> Long.compare(b.amount(), a.amount()));
        return out;
    }

    /**
     * My balance with every person, across all groups and one-to-one expenses.
     * Groups with "simplify debts" on contribute their simplified payments; others contribute the
     * raw pairwise ledger. That way the dashboard always agrees with what each group page says.
     */
    public Map<UUID, List<Amount>> balancesByPerson(UUID me) {
        Map<UUID, Map<String, Long>> acc = new HashMap<>();
        jdbc.sql("""
                SELECT CASE WHEN le.creditor_id = :me THEN le.debtor_id ELSE le.creditor_id END AS other,
                       le.currency,
                       SUM(CASE WHEN le.creditor_id = :me THEN le.amount_minor ELSE -le.amount_minor END) AS amount
                FROM ledger_entries le LEFT JOIN expense_groups g ON g.id = le.group_id
                WHERE (le.creditor_id = :me OR le.debtor_id = :me) AND (le.group_id IS NULL OR g.simplify_debts = FALSE)
                GROUP BY 1, 2""").param("me", me).query(PairRow.class).list()
                .forEach(r -> acc.computeIfAbsent(r.other(), k -> new TreeMap<>()).merge(r.currency(), r.amount(), Long::sum));

        Map<UUID, Map<String, Map<UUID, Long>>> nets = new HashMap<>();
        for (NetRow r : netRows("""
                le.group_id IN (SELECT gm.group_id FROM group_members gm JOIN expense_groups g ON g.id = gm.group_id
                                WHERE gm.user_id = :me AND g.simplify_debts = TRUE)""", Map.of("me", me)))
            nets.computeIfAbsent(r.groupId(), k -> new TreeMap<>()).computeIfAbsent(r.currency(), k -> new TreeMap<>()).put(r.userId(), r.amount());
        nets.forEach((g, byCur) -> byCur.forEach((cur, net) -> {
            for (DebtSimplifier.Transfer t : DebtSimplifier.simplify(net)) {
                if (t.to().equals(me)) acc.computeIfAbsent(t.from(), k -> new TreeMap<>()).merge(cur, t.amount(), Long::sum);
                else if (t.from().equals(me)) acc.computeIfAbsent(t.to(), k -> new TreeMap<>()).merge(cur, -t.amount(), Long::sum);
            }
        }));

        Map<UUID, List<Amount>> out = new LinkedHashMap<>();
        acc.forEach((u, byCur) -> {
            List<Amount> list = new ArrayList<>();
            byCur.forEach((c, v) -> { if (v != 0) list.add(new Amount(c, v)); });
            if (!list.isEmpty()) out.put(u, list);
        });
        return out;
    }

    /** My net in each of my groups: group -> amounts. */
    public Map<UUID, List<Amount>> myGroupNets(UUID me) {
        Map<UUID, List<Amount>> out = new HashMap<>();
        for (NetRow r : netRows("le.group_id IN (SELECT group_id FROM group_members WHERE user_id = :me)", Map.of("me", me))) {
            if (r.userId().equals(me) && r.amount() != 0)
                out.computeIfAbsent(r.groupId(), k -> new ArrayList<>()).add(new Amount(r.currency(), r.amount()));
        }
        return out;
    }

    private List<NetRow> netRows(String where, Map<String, ?> params) {
        var spec = jdbc.sql("""
                SELECT le.group_id, le.currency, x.user_id, SUM(x.amount) AS amount
                FROM ledger_entries le
                CROSS JOIN LATERAL (VALUES (le.creditor_id, le.amount_minor), (le.debtor_id, -le.amount_minor)) AS x(user_id, amount)
                WHERE %s
                GROUP BY 1, 2, 3""".formatted(where));
        for (var e : params.entrySet()) spec = spec.param(e.getKey(), e.getValue());
        return spec.query(NetRow.class).list();
    }
}
