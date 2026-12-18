package app.splitmint.expenses;

import app.splitmint.common.ApiException;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Turns "total + split rule + per-person inputs" into exact minor-unit amounts per person. */
public final class SplitCalculator {

    public record ShareInput(UUID userId, Long value) {}
    public record PayerInput(UUID userId, long amountMinor) {}

    public static final long PERCENT_SCALE = 10_000;   // basis points
    public static final long MAX_SHARE_WEIGHT = 10_000;

    private SplitCalculator() {}

    /**
     * @param seed any stable number (we use the expense id's hash) that decides who gets odd minor units
     * @return user -> owed amount, in input order, summing exactly to total
     */
    public static Map<UUID, Long> owed(long total, SplitType type, List<ShareInput> inputs, int seed) {
        if (total <= 0 || total > Allocation.MAX_TOTAL)
            throw ApiException.badRequest("invalid_amount", "Enter an amount greater than zero");
        if (inputs == null || inputs.isEmpty())
            throw ApiException.badRequest("no_participants", "Choose at least one person to split with");
        if (inputs.size() > 100)
            throw ApiException.badRequest("too_many_participants", "An expense can be split between at most 100 people");
        Set<UUID> seen = new HashSet<>();
        for (ShareInput s : inputs) {
            if (s.userId() == null || !seen.add(s.userId()))
                throw ApiException.badRequest("duplicate_participant", "Each person can appear only once in a split");
        }

        int n = inputs.size();
        long[] result;
        switch (type) {
            case EQUAL -> {
                long[] w = new long[n];
                java.util.Arrays.fill(w, 1);
                result = Allocation.byWeights(total, w, seed);
            }
            case EXACT -> {
                result = new long[n];
                long sum = 0;
                for (int i = 0; i < n; i++) {
                    long v = valueOf(inputs.get(i));
                    if (v < 0) throw ApiException.badRequest("invalid_split", "Amounts can't be negative");
                    result[i] = v;
                    sum = Math.addExact(sum, v);
                }
                if (sum != total) throw ApiException.badRequest("split_mismatch",
                        "The amounts add up to " + sum + " but the total is " + total + " (in minor units)");
            }
            case PERCENT -> {
                long[] w = new long[n];
                long sum = 0;
                for (int i = 0; i < n; i++) {
                    long v = valueOf(inputs.get(i));
                    if (v < 0 || v > PERCENT_SCALE) throw ApiException.badRequest("invalid_split", "Percentages must be between 0 and 100");
                    w[i] = v;
                    sum += v;
                }
                if (sum != PERCENT_SCALE) throw ApiException.badRequest("split_mismatch", "Percentages must add up to exactly 100%");
                result = Allocation.byWeights(total, w, seed);
            }
            case SHARES -> {
                long[] w = new long[n];
                long sum = 0;
                for (int i = 0; i < n; i++) {
                    long v = valueOf(inputs.get(i));
                    if (v < 0 || v > MAX_SHARE_WEIGHT) throw ApiException.badRequest("invalid_split", "Shares must be whole numbers from 0 to 10000");
                    w[i] = v;
                    sum += v;
                }
                if (sum == 0) throw ApiException.badRequest("invalid_split", "At least one person needs a share");
                result = Allocation.byWeights(total, w, seed);
            }
            case ADJUSTMENT -> {
                long adjSum = 0;
                long[] adj = new long[n];
                for (int i = 0; i < n; i++) {
                    long v = valueOf(inputs.get(i));
                    if (Math.abs(v) > Allocation.MAX_TOTAL) throw ApiException.badRequest("invalid_split", "Adjustment is too large");
                    adj[i] = v;
                    adjSum += v;
                }
                long rest = total - adjSum;
                if (rest < 0) throw ApiException.badRequest("split_mismatch", "Adjustments add up to more than the total");
                long[] w = new long[n];
                java.util.Arrays.fill(w, 1);
                long[] eq = Allocation.byWeights(rest, w, seed);
                result = new long[n];
                for (int i = 0; i < n; i++) {
                    result[i] = eq[i] + adj[i];
                    if (result[i] < 0) throw ApiException.badRequest("invalid_split", "An adjustment leaves someone owing less than zero");
                }
            }
            default -> throw new IllegalStateException();
        }

        Map<UUID, Long> out = new LinkedHashMap<>();
        for (int i = 0; i < n; i++) out.put(inputs.get(i).userId(), result[i]);
        return out;
    }

    public static Map<UUID, Long> paid(long total, List<PayerInput> payers) {
        if (payers == null || payers.isEmpty())
            throw ApiException.badRequest("no_payer", "Choose who paid");
        if (payers.size() > 100) throw ApiException.badRequest("too_many_payers", "Too many payers");
        Map<UUID, Long> out = new LinkedHashMap<>();
        long sum = 0;
        for (PayerInput p : payers) {
            if (p.userId() == null || out.containsKey(p.userId()))
                throw ApiException.badRequest("duplicate_payer", "Each person can appear only once as a payer");
            if (p.amountMinor() < 0 || p.amountMinor() > Allocation.MAX_TOTAL)
                throw ApiException.badRequest("invalid_payer", "Paid amounts can't be negative");
            out.put(p.userId(), p.amountMinor());
            sum += p.amountMinor();
        }
        if (sum != total) throw ApiException.badRequest("payer_mismatch", "What people paid must add up to the total");
        return out;
    }

    private static long valueOf(ShareInput s) {
        if (s.value() == null) throw ApiException.badRequest("invalid_split", "Fill in a value for everyone in the split");
        return s.value();
    }
}
