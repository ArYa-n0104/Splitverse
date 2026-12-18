package app.splitmint.expenses;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import app.splitmint.common.ApiException;
import app.splitmint.expenses.SplitCalculator.PayerInput;
import app.splitmint.expenses.SplitCalculator.ShareInput;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class SplitCalculatorTest {
    final UUID a = UUID.randomUUID(), b = UUID.randomUUID(), c = UUID.randomUUID();

    static long sum(Map<UUID, Long> m) { return m.values().stream().mapToLong(Long::longValue).sum(); }

    @Test
    void equalSplitNeverLosesACent() {
        Map<UUID, Long> r = SplitCalculator.owed(1000, SplitType.EQUAL, List.of(new ShareInput(a, null), new ShareInput(b, null), new ShareInput(c, null)), 7);
        assertThat(sum(r)).isEqualTo(1000);
        assertThat(r.values()).allMatch(v -> v == 333 || v == 334);
        assertThat(r.values().stream().filter(v -> v == 334).count()).isEqualTo(1);
    }

    @Test
    void theExtraCentMovesBetweenExpenses() {
        // Who gets the odd cent depends on the seed (the expense id), so the same person doesn't always pay it.
        var inputs = List.of(new ShareInput(a, null), new ShareInput(b, null), new ShareInput(c, null));
        java.util.Set<UUID> gotExtra = new java.util.HashSet<>();
        for (int seed = 0; seed < 30; seed++) {
            SplitCalculator.owed(100, SplitType.EQUAL, inputs, seed).forEach((u, v) -> { if (v == 34) gotExtra.add(u); });
        }
        assertThat(gotExtra).hasSize(3);
    }

    @Test
    void exactMustAddUp() {
        assertThat(SplitCalculator.owed(500, SplitType.EXACT, List.of(new ShareInput(a, 200L), new ShareInput(b, 300L)), 1))
                .containsEntry(a, 200L).containsEntry(b, 300L);
        assertThatThrownBy(() -> SplitCalculator.owed(500, SplitType.EXACT, List.of(new ShareInput(a, 200L), new ShareInput(b, 299L)), 1))
                .isInstanceOf(ApiException.class).hasMessageContaining("add up");
        assertThatThrownBy(() -> SplitCalculator.owed(500, SplitType.EXACT, List.of(new ShareInput(a, -100L), new ShareInput(b, 600L)), 1))
                .isInstanceOf(ApiException.class);
    }

    @Test
    void percentUsesBasisPointsAndMustTotal100() {
        Map<UUID, Long> r = SplitCalculator.owed(110550, SplitType.PERCENT,
                List.of(new ShareInput(a, 5000L), new ShareInput(b, 2500L), new ShareInput(c, 2500L)), 3);
        assertThat(sum(r)).isEqualTo(110550);
        assertThat(r.get(a)).isEqualTo(55275);
        assertThat(r.get(b) + r.get(c)).isEqualTo(55275);
        assertThatThrownBy(() -> SplitCalculator.owed(100, SplitType.PERCENT, List.of(new ShareInput(a, 5000L), new ShareInput(b, 4999L)), 1))
                .hasMessageContaining("100%");
    }

    @Test
    void sharesAreProportional() {
        Map<UUID, Long> r = SplitCalculator.owed(4_500_000, SplitType.SHARES,
                List.of(new ShareInput(a, 2L), new ShareInput(b, 1L), new ShareInput(c, 1L)), 0);
        assertThat(r).containsEntry(a, 2_250_000L).containsEntry(b, 1_125_000L).containsEntry(c, 1_125_000L);
        assertThatThrownBy(() -> SplitCalculator.owed(100, SplitType.SHARES, List.of(new ShareInput(a, 0L)), 0))
                .isInstanceOf(ApiException.class);
    }

    @Test
    void adjustmentAddsExtrasThenSplitsTheRestEvenly() {
        Map<UUID, Long> r = SplitCalculator.owed(2_400_000, SplitType.ADJUSTMENT,
                List.of(new ShareInput(a, 0L), new ShareInput(b, 0L), new ShareInput(c, 150_000L)), 0);
        assertThat(r).containsEntry(a, 750_000L).containsEntry(b, 750_000L).containsEntry(c, 900_000L);
        assertThatThrownBy(() -> SplitCalculator.owed(100, SplitType.ADJUSTMENT, List.of(new ShareInput(a, 200L)), 0))
                .isInstanceOf(ApiException.class);
    }

    @Test
    void rejectsDuplicatesEmptyAndNonPositiveTotals() {
        assertThatThrownBy(() -> SplitCalculator.owed(100, SplitType.EQUAL, List.of(new ShareInput(a, null), new ShareInput(a, null)), 0))
                .hasMessageContaining("once");
        assertThatThrownBy(() -> SplitCalculator.owed(100, SplitType.EQUAL, List.of(), 0)).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> SplitCalculator.owed(0, SplitType.EQUAL, List.of(new ShareInput(a, null)), 0)).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> SplitCalculator.owed(Allocation.MAX_TOTAL + 1, SplitType.EQUAL, List.of(new ShareInput(a, null)), 0))
                .isInstanceOf(ApiException.class);
    }

    @Test
    void payersMustAddUpToTheTotal() {
        assertThat(SplitCalculator.paid(1000, List.of(new PayerInput(a, 600), new PayerInput(b, 400)))).containsEntry(a, 600L);
        assertThatThrownBy(() -> SplitCalculator.paid(1000, List.of(new PayerInput(a, 600), new PayerInput(b, 300)))).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> SplitCalculator.paid(1000, List.of(new PayerInput(a, 1000), new PayerInput(a, 0)))).isInstanceOf(ApiException.class);
    }

    /** Property test: for thousands of random weights and totals, parts sum exactly and stay within one unit of fair. */
    @Test
    void largestRemainderIsExactAndFair() {
        Random rnd = new Random(42);
        for (int t = 0; t < 5000; t++) {
            int n = 1 + rnd.nextInt(12);
            long[] w = new long[n];
            long ws = 0;
            for (int i = 0; i < n; i++) { w[i] = rnd.nextInt(10) == 0 ? 0 : 1 + rnd.nextInt(10_000); ws += w[i]; }
            if (ws == 0) continue;
            long total = 1 + (long) (rnd.nextDouble() * (rnd.nextBoolean() ? 10_000 : Allocation.MAX_TOTAL));
            long[] parts = Allocation.byWeights(total, w, rnd.nextInt());
            long s = 0;
            for (int i = 0; i < n; i++) {
                s += parts[i];
                java.math.BigInteger ideal = java.math.BigInteger.valueOf(total).multiply(java.math.BigInteger.valueOf(w[i]));
                long floor = ideal.divide(java.math.BigInteger.valueOf(ws)).longValue();
                assertThat(parts[i]).isBetween(floor, floor + 1);
                if (w[i] == 0) assertThat(parts[i]).isZero();
            }
            assertThat(s).isEqualTo(total);
        }
    }

    @Test
    void manyPeopleEqualSplit() {
        List<ShareInput> in = new ArrayList<>();
        for (int i = 0; i < 100; i++) in.add(new ShareInput(UUID.randomUUID(), null));
        assertThat(sum(SplitCalculator.owed(9_999, SplitType.EQUAL, in, 5))).isEqualTo(9_999);
    }
}
