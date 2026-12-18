package app.splitmint.it;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/** Round four: table budgets with warnings, and UPI payments that wait for the receiver to confirm them. */
class RoundFourApiTest extends ItBase {

    String table(User owner, User... others) {
        return owner.c().post("/api/groups", Map.of("name", "Trip " + tag, "defaultCurrency", "INR",
                        "members", java.util.Arrays.stream(others).map(u -> Map.of("email", u.email())).toList()))
                .body().get("group").get("id").asString();
    }

    static boolean noBudget(JsonNode group) { return group.get("budget") == null || group.get("budget").isNull(); }

    @Test
    void budgetWarnsOnceAt80AndOnceWhenOverAndOnlyMembersCanSetIt() {
        User a = signUp("Asha"), b = signUp("Bilal"), x = signUp("Xena");
        String g = table(a, b);
        assertThat(noBudget(a.c().get("/api/groups/" + g).body())).isTrue();

        assertThat(a.c().put("/api/groups/" + g + "/budget", Map.of("amountMinor", 0, "currency", "INR")).body().get("code").asString())
                .isEqualTo("invalid_budget");
        assertThat(x.c().put("/api/groups/" + g + "/budget", Map.of("amountMinor", 100000, "currency", "INR")).status()).isEqualTo(404);
        JsonNode set = a.c().put("/api/groups/" + g + "/budget", Map.of("amountMinor", 100000, "currency", "INR")).body();
        assertThat(set.get("budget").get("amountMinor").asLong()).isEqualTo(100000);
        assertThat(set.get("budget").get("level").asInt()).isZero();

        a.c().post("/api/expenses", expense(g, a.id(), List.of(a.id(), b.id()), 50000));
        assertThat(b.c().get("/api/groups/" + g).body().get("budget").get("percent").asInt()).isEqualTo(50);
        b.c().post("/api/expenses", expense(g, b.id(), List.of(a.id(), b.id()), 35000));
        JsonNode bud = a.c().get("/api/groups/" + g).body().get("budget");
        assertThat(bud.get("percent").asInt()).isEqualTo(85);
        assertThat(bud.get("level").asInt()).isEqualTo(80);
        // Another small expense at the same level doesn't warn again.
        a.c().post("/api/expenses", expense(g, a.id(), List.of(a.id(), b.id()), 1000));
        String act = b.c().get("/api/activity").body().toString();
        assertThat(act.split("used 8", -1).length - 1).isEqualTo(1);

        a.c().post("/api/expenses", expense(g, a.id(), List.of(a.id(), b.id()), 20000));
        bud = a.c().get("/api/groups/" + g).body().get("budget");
        assertThat(bud.get("level").asInt()).isEqualTo(100);
        assertThat(bud.get("spentMinor").asLong()).isEqualTo(106000);
        assertThat(b.c().get("/api/activity").body().toString()).contains("has gone over its budget");
        // A settle-up payment isn't spending.
        b.c().post("/api/payments", Map.of("groupId", g, "fromUserId", b.id(), "toUserId", a.id(), "amountMinor", 500, "currency", "INR"));
        assertThat(a.c().get("/api/groups/" + g).body().get("budget").get("spentMinor").asLong()).isEqualTo(106000);
        // Removing the budget.
        assertThat(b.c().put("/api/groups/" + g + "/budget", java.util.Collections.singletonMap("amountMinor", null)).status()).isEqualTo(200);
        assertThat(noBudget(a.c().get("/api/groups/" + g).body())).isTrue();
    }

    @Test
    void upiPaymentCountsOnlyAfterTheReceiverConfirms() {
        User a = signUp("Asha"), b = signUp("Bilal"), x = signUp("Xena");
        String g = table(a, b);
        a.c().post("/api/expenses", expense(g, a.id(), List.of(a.id(), b.id()), 10000)); // Bilal owes 50.00
        String before = b.c().get("/api/groups/" + g).body().get("net").toString();

        // UPI is rupees only, and only the payer can mark it.
        assertThat(b.c().post("/api/payments", Map.of("groupId", g, "fromUserId", b.id(), "toUserId", a.id(), "amountMinor", 5000,
                "currency", "USD", "method", "UPI")).body().get("code").asString()).isEqualTo("upi_inr_only");
        assertThat(a.c().post("/api/payments", Map.of("groupId", g, "fromUserId", b.id(), "toUserId", a.id(), "amountMinor", 5000,
                "currency", "INR", "method", "UPI")).body().get("code").asString()).isEqualTo("upi_payer_only");

        JsonNode p = b.c().post("/api/payments", Map.of("groupId", g, "fromUserId", b.id(), "toUserId", a.id(), "amountMinor", 5000,
                "currency", "INR", "method", "UPI")).body();
        String pid = p.get("id").asString();
        assertThat(p.get("paymentStatus").asString()).isEqualTo("PENDING");
        // Nothing changes until Asha confirms.
        assertThat(b.c().get("/api/groups/" + g).body().get("net").toString()).isEqualTo(before);
        assertThat(a.c().get("/api/payments/pending").body().toString()).contains(pid).contains("PENDING");
        assertThat(a.c().get("/api/activity").body().toString()).contains("It counts once Asha confirms it");

        // Bilal can't confirm his own payment, and a stranger can't see it.
        assertThat(b.c().post("/api/payments/" + pid + "/answer", Map.of("arrived", true)).status()).isEqualTo(403);
        assertThat(x.c().post("/api/payments/" + pid + "/answer", Map.of("arrived", true)).status()).isEqualTo(404);

        // Asha says it didn't arrive: still not counted, and Bilal hears about it.
        assertThat(a.c().post("/api/payments/" + pid + "/answer", Map.of("arrived", false)).body().get("paymentStatus").asString())
                .isEqualTo("DISPUTED");
        assertThat(b.c().get("/api/groups/" + g).body().get("net").toString()).isEqualTo(before);
        assertThat(b.c().get("/api/activity").body().toString()).contains("didn't arrive");

        // It turns up after all: now it settles the debt.
        assertThat(a.c().post("/api/payments/" + pid + "/answer", Map.of("arrived", true)).body().get("paymentStatus").asString())
                .isEqualTo("CONFIRMED");
        assertThat(b.c().get("/api/groups/" + g).body().get("net").toString()).isNotEqualTo(before);
        assertThat(a.c().get("/api/payments/pending").body().toString()).doesNotContain(pid);
        assertThat(a.c().post("/api/payments/" + pid + "/answer", Map.of("arrived", false)).body().get("code").asString())
                .isEqualTo("already_confirmed");

        // A cash payment recorded by either side still counts at once, as before.
        JsonNode cash = b.c().post("/api/payments", Map.of("groupId", g, "fromUserId", b.id(), "toUserId", a.id(), "amountMinor", 100,
                "currency", "INR")).body();
        assertThat(cash.get("paymentStatus").asString()).isEqualTo("CONFIRMED");
    }
}
