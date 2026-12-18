package app.splitmint.balances;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * For one expense, turns "who paid" and "who owes" into pairwise debts (debtor -> creditor).
 *
 * Each debtor's debt is spread over the creditors in proportion to what they're owed, then the
 * leftover minor units are matched greedily. Both marginals are preserved exactly: every debtor
 * owes exactly their net, every creditor is owed exactly their net.
 */
public final class PairwiseLedger {

    public record Edge(UUID debtor, UUID creditor, long amount) {}

    private PairwiseLedger() {}

    public static List<Edge> edges(Map<UUID, Long> paid, Map<UUID, Long> owed) {
        Map<UUID, Long> net = new java.util.TreeMap<>();   // sorted: deterministic output
        paid.forEach((u, a) -> net.merge(u, a, Long::sum));
        owed.forEach((u, a) -> net.merge(u, -a, Long::sum));

        List<UUID> creditors = new ArrayList<>();
        List<UUID> debtors = new ArrayList<>();
        net.forEach((u, v) -> { if (v > 0) creditors.add(u); else if (v < 0) debtors.add(u); });
        if (creditors.isEmpty()) return List.of();

        long[] credit = creditors.stream().mapToLong(net::get).toArray();
        long totalCredit = java.util.Arrays.stream(credit).sum();

        int D = debtors.size(), C = creditors.size();
        long[][] m = new long[D][C];
        long[] rowLeft = new long[D];
        long[] colLeft = credit.clone();
        for (int d = 0; d < D; d++) {
            long debt = -net.get(debtors.get(d));
            rowLeft[d] = debt;
            for (int c = 0; c < C; c++) {
                // debt * credit can exceed a long for huge amounts, so do this one step in BigInteger.
                long share = BigInteger.valueOf(debt).multiply(BigInteger.valueOf(credit[c]))
                        .divide(BigInteger.valueOf(totalCredit)).longValueExact();
                m[d][c] = share;
                rowLeft[d] -= share;
                colLeft[c] -= share;
            }
        }
        // Leftovers are tiny (< number of creditors per row). Fill them north-west-corner style.
        int c = 0;
        for (int d = 0; d < D; d++) {
            while (rowLeft[d] > 0) {
                while (colLeft[c] == 0) c++;
                long x = Math.min(rowLeft[d], colLeft[c]);
                m[d][c] += x;
                rowLeft[d] -= x;
                colLeft[c] -= x;
            }
        }

        List<Edge> out = new ArrayList<>();
        for (int d = 0; d < D; d++)
            for (int k = 0; k < C; k++)
                if (m[d][k] > 0) out.add(new Edge(debtors.get(d), creditors.get(k), m[d][k]));
        out.sort(Comparator.comparing(Edge::debtor).thenComparing(Edge::creditor));
        return out;
    }
}
