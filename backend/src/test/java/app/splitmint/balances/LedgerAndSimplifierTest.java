package app.splitmint.balances;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class LedgerAndSimplifierTest {

    @Test
    void oneExpenseTwoPayersFourSharers() {
        UUID a = UUID.randomUUID(), b = UUID.randomUUID(), c = UUID.randomUUID(), d = UUID.randomUUID();
        Map<UUID, Long> paid = Map.of(a, 4000L, b, 2840L);
        Map<UUID, Long> owed = Map.of(a, 2052L, b, 1368L, c, 1710L, d, 1710L);
        List<PairwiseLedger.Edge> edges = PairwiseLedger.edges(paid, owed);
        assertMarginals(paid, owed, edges);
        assertThat(edges).allMatch(e -> e.amount() > 0 && !e.debtor().equals(e.creditor()));
    }

    /** Every person's edges add up to exactly what they paid minus what they owe: no cent created or lost. */
    @Test
    void randomExpensesKeepExactMarginals() {
        Random rnd = new Random(7);
        for (int t = 0; t < 3000; t++) {
            int n = 2 + rnd.nextInt(8);
            UUID[] u = new UUID[n];
            for (int i = 0; i < n; i++) u[i] = UUID.randomUUID();
            long total = 1 + rnd.nextInt(10_000_000);
            Map<UUID, Long> paid = randomPartition(rnd, u, total);
            Map<UUID, Long> owed = randomPartition(rnd, u, total);
            assertMarginals(paid, owed, PairwiseLedger.edges(paid, owed));
        }
    }

    @Test
    void simplifierSettlesEveryoneInAtMostNMinusOneTransfers() {
        Random rnd = new Random(11);
        for (int t = 0; t < 3000; t++) {
            int n = 2 + rnd.nextInt(12);
            Map<UUID, Long> net = new LinkedHashMap<>();
            long s = 0;
            for (int i = 0; i < n - 1; i++) { long v = rnd.nextInt(200_001) - 100_000; net.put(UUID.randomUUID(), v); s += v; }
            net.put(UUID.randomUUID(), -s);
            List<DebtSimplifier.Transfer> tr = DebtSimplifier.simplify(net);
            long nonZero = net.values().stream().filter(v -> v != 0).count();
            assertThat(tr.size()).isLessThanOrEqualTo((int) Math.max(0, nonZero - 1));
            Map<UUID, Long> after = new HashMap<>(net);
            for (DebtSimplifier.Transfer x : tr) {
                assertThat(x.amount()).isPositive();
                after.merge(x.from(), x.amount(), Long::sum);   // debtor's negative net goes up
                after.merge(x.to(), -x.amount(), Long::sum);    // creditor's positive net goes down
            }
            assertThat(after.values()).allMatch(v -> v == 0);
        }
    }

    @Test
    void simplifierRejectsBooksThatDontBalance() {
        assertThatThrownBy(() -> DebtSimplifier.simplify(Map.of(UUID.randomUUID(), 5L, UUID.randomUUID(), -4L)))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("sum to zero");
    }

    @Test
    void classicTriangleCollapses() {
        // A owes B 10, B owes C 10: simplified, A pays C 10 once.
        UUID a = UUID.randomUUID(), b = UUID.randomUUID(), c = UUID.randomUUID();
        List<DebtSimplifier.Transfer> tr = DebtSimplifier.simplify(Map.of(a, -10L, b, 0L, c, 10L));
        assertThat(tr).containsExactly(new DebtSimplifier.Transfer(a, c, 10));
    }

    private static Map<UUID, Long> randomPartition(Random rnd, UUID[] u, long total) {
        Map<UUID, Long> m = new LinkedHashMap<>();
        long left = total;
        for (int i = 0; i < u.length; i++) {
            if (rnd.nextInt(3) == 0 && i < u.length - 1) continue;
            long v = i == u.length - 1 ? left : (long) (rnd.nextDouble() * left);
            if (v > 0) m.put(u[i], v);
            left -= v;
        }
        return m;
    }

    private static void assertMarginals(Map<UUID, Long> paid, Map<UUID, Long> owed, List<PairwiseLedger.Edge> edges) {
        Map<UUID, Long> net = new HashMap<>();
        for (PairwiseLedger.Edge e : edges) {
            net.merge(e.creditor(), e.amount(), Long::sum);
            net.merge(e.debtor(), -e.amount(), Long::sum);
        }
        java.util.Set<UUID> all = new java.util.HashSet<>(paid.keySet());
        all.addAll(owed.keySet());
        for (UUID x : all)
            assertThat(net.getOrDefault(x, 0L)).as("net for %s", x).isEqualTo(paid.getOrDefault(x, 0L) - owed.getOrDefault(x, 0L));
    }
}
