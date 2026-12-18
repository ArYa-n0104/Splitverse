package app.splitmint.expenses;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Exact integer apportionment using the largest-remainder (Hamilton) method.
 * The result always sums to {@code total} exactly and each part is within one minor unit of its
 * ideal fractional value. Ties are broken by a rotation so no single person always absorbs the
 * odd paisa, yet the same inputs always give the same answer.
 */
public final class Allocation {
    public static final long MAX_TOTAL = 100_000_000_000L;   // 1 billion in a 2-digit currency

    private Allocation() {}

    public static long[] byWeights(long total, long[] weights, int rotation) {
        int n = weights.length;
        if (n == 0) throw new IllegalArgumentException("no weights");
        if (total < 0 || total > MAX_TOTAL) throw new IllegalArgumentException("total out of range");
        long sumW = 0;
        for (long w : weights) {
            if (w < 0) throw new IllegalArgumentException("negative weight");
            sumW = Math.addExact(sumW, w);
        }
        if (sumW <= 0) throw new IllegalArgumentException("weights sum to zero");

        long[] out = new long[n];
        long[] rem = new long[n];
        long assigned = 0;
        for (int i = 0; i < n; i++) {
            long product = Math.multiplyExact(total, weights[i]);   // bounded by validation, but never silently overflow
            out[i] = product / sumW;
            rem[i] = product % sumW;
            assigned += out[i];
        }
        long leftover = total - assigned;   // 0 <= leftover < n
        if (leftover == 0) return out;

        int rot = Math.floorMod(rotation, n);
        List<Integer> order = new ArrayList<>(n);
        for (int i = 0; i < n; i++) if (weights[i] > 0) order.add(i);
        order.sort(Comparator.<Integer>comparingLong(i -> -rem[i])
                .thenComparingInt(i -> Math.floorMod(i - rot, n)));
        for (int k = 0; k < leftover; k++) out[order.get(k)]++;
        return out;
    }
}
