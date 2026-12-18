package app.splitmint.balances;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.UUID;

/**
 * "Simplify debts": given everyone's net position in a group, produce a short list of payments
 * that settles everybody.
 *
 * Greedy: repeatedly match the largest debtor with the largest creditor. Each step zeroes at
 * least one person, so a group of n people never needs more than n-1 payments. (Finding the true
 * minimum is NP-hard - it contains subset-sum - so greedy is the standard practical choice.)
 * Ties are broken by user id so the result is stable between page loads.
 */
public final class DebtSimplifier {

    public record Transfer(UUID from, UUID to, long amount) {}

    private record Party(UUID id, long amount) {}

    private DebtSimplifier() {}

    public static List<Transfer> simplify(Map<UUID, Long> net) {
        long check = net.values().stream().mapToLong(Long::longValue).sum();
        if (check != 0) throw new IllegalArgumentException("Net balances must sum to zero, got " + check);

        Comparator<Party> biggestFirst = Comparator.comparingLong(Party::amount).reversed().thenComparing(Party::id);
        PriorityQueue<Party> creditors = new PriorityQueue<>(biggestFirst);
        PriorityQueue<Party> debtors = new PriorityQueue<>(biggestFirst);
        net.forEach((id, v) -> {
            if (v > 0) creditors.add(new Party(id, v));
            else if (v < 0) debtors.add(new Party(id, -v));
        });

        List<Transfer> out = new ArrayList<>();
        while (!creditors.isEmpty() && !debtors.isEmpty()) {
            Party cr = creditors.poll(), db = debtors.poll();
            long x = Math.min(cr.amount(), db.amount());
            out.add(new Transfer(db.id(), cr.id(), x));
            if (cr.amount() > x) creditors.add(new Party(cr.id(), cr.amount() - x));
            if (db.amount() > x) debtors.add(new Party(db.id(), db.amount() - x));
        }
        return out;
    }
}
