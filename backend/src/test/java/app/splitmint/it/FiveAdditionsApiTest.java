package app.splitmint.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.startsWith;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import app.splitmint.demo.DemoService;
import app.splitmint.summary.MonthlySummaryService;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.JsonNode;

/** Try-it demo, trip mode, the monthly summary and join links. */
class FiveAdditionsApiTest extends ItBase {
    static final AtomicInteger RATE_CALLS = new AtomicInteger();
    static final HttpServer RATES;

    static {
        try {
            // A stand-in for the exchange-rate service, so the test needs no internet.
            RATES = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            RATES.createContext("/", ex -> {
                RATE_CALLS.incrementAndGet();
                String q = ex.getRequestURI().getQuery();
                int status = 200;
                String body;
                if (q.contains("base=JPY")) { status = 500; body = "{}"; }
                else if (q.contains("base=AED")) body = "{\"amount\":1.0,\"base\":\"AED\",\"date\":\"2026-12-18\",\"rates\":{}}";
                else body = "{\"amount\":1.0,\"base\":\"THB\",\"date\":\"2026-12-18\",\"rates\":{\"INR\":2.4567}}";
                byte[] b = body.getBytes(StandardCharsets.UTF_8);
                ex.sendResponseHeaders(status, b.length);
                ex.getResponseBody().write(b);
                ex.close();
            });
            RATES.start();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry r) {
        r.add("splitmint.fx.url", () -> "http://127.0.0.1:" + RATES.getAddress().getPort() + "/v1");
        r.add("splitmint.summary.even-when-mail-off", () -> "true");
    }

    @Autowired JdbcClient jdbc;
    @Autowired DemoService demo;
    @Autowired MonthlySummaryService summaries;

    ApiClient demoClient() {
        ApiClient c = client();
        assertThat(c.post("/api/auth/demo", Map.of()).status()).isEqualTo(204);
        return c;
    }

    // ------------------------------------------------------------------ demo

    @Test
    void theDemoIsAPrivateThrowawayWorldThatCantReachRealAccounts() {
        assertThat(client().get("/api/meta/demo").body().get("enabled").asBoolean()).isTrue();
        ApiClient d = demoClient();
        JsonNode me = d.get("/api/me").body();
        assertThat(me.get("email").asString()).endsWith(DemoService.DOMAIN);
        assertThat(me.get("demoUntil").isNull()).isFalse();
        JsonNode tables = d.get("/api/groups").body();
        assertThat(tables.size()).isEqualTo(3);
        String flat = null;
        for (JsonNode t : tables) if (t.get("name").asString().equals("Flat 4B")) flat = t.get("id").asString();
        assertThat(d.get("/api/payments/pending").body().size()).isEqualTo(1);   // Tara's UPI payment to confirm

        // Switched off in a demo session.
        assertThat(d.put("/api/me/upi", Map.of("upiId", "x@okbank", "password", "x")).body().get("code").asString()).isEqualTo("demo_off_limits");
        assertThat(d.post("/api/me/password", Map.of("currentPassword", "a", "newPassword", "b")).status()).isEqualTo(403);
        assertThat(d.post("/api/me/2fa/setup", Map.of()).status()).isEqualTo(403);
        assertThat(d.post("/api/groups/" + flat + "/members", Map.of("email", "real." + tag + "@example.com")).status()).isEqualTo(403);
        assertThat(d.post("/api/friends", Map.of("email", "real." + tag + "@example.com")).status()).isEqualTo(403);
        assertThat(d.post("/api/groups/" + flat + "/invite-link", Map.of()).status()).isEqualTo(403);
        assertThat(d.get("/api/admin/stats").status()).isEqualTo(403);
        // ...but the app itself works.
        assertThat(d.post("/api/expenses", expense(flat, me.get("id").asString(), List.of(me.get("id").asString()), 5000)).status()).isEqualTo(201);

        // Another visitor gets their own world and can't see this one.
        ApiClient other = demoClient();
        assertThat(other.get("/api/groups/" + flat).status()).isEqualTo(404);

        // A real person can't pull a demo person into a real table, and nothing is mailed to demo addresses.
        User real = signUp("Riya");
        String demoEmail = d.get("/api/me").body().get("email").asString();
        assertThat(real.c().post("/api/groups", Map.of("name", "Real", "defaultCurrency", "INR",
                "members", List.of(Map.of("email", demoEmail)))).status()).isEqualTo(400);
        verify(mail, never()).send(argThat(DemoService::isDemoEmail), anyString(), anyString());
        assertThat(client().post("/api/auth/login", Map.of("email", demoEmail, "password", PW)).status()).isEqualTo(401);

        // Once a day old, the whole world is deleted and the session ends.
        jdbc.sql("UPDATE users SET demo_expires_at = now() - interval '1 minute' WHERE email = ?").param(demoEmail).update();
        String tagPart = demoEmail.substring(demoEmail.indexOf('.') + 1);
        jdbc.sql("UPDATE users SET demo_expires_at = now() - interval '1 minute' WHERE email LIKE ?").param("%." + tagPart).update();
        assertThat(demo.deleteExpired()).isGreaterThanOrEqualTo(4);
        assertThat(d.get("/api/me").status()).isEqualTo(401);
        assertThat(jdbc.sql("SELECT count(*) FROM expense_groups WHERE id = ?").param(UUID.fromString(flat)).query(Integer.class).single()).isZero();
        assertThat(real.c().get("/api/me").status()).isEqualTo(200);
    }

    // ------------------------------------------------------------------ trip mode

    @Test
    void tripModeConvertsAtTheDaysRateAndKeepsTheOriginal() {
        User a = signUp("Asha"), b = signUp("Bilal");
        int before = RATE_CALLS.get();
        JsonNode r = a.c().get("/api/fx?from=THB&to=INR&date=2026-12-18").body();
        assertThat(r.get("rate").asString()).isEqualTo("2.4567");
        assertThat(r.get("source").asString()).isEqualTo("frankfurter");
        a.c().get("/api/fx?from=THB&to=INR&date=2026-12-18");
        assertThat(RATE_CALLS.get() - before).isLessThanOrEqualTo(1);   // the second time comes from the cache
        assertThat(a.c().get("/api/fx?from=JPY&to=INR&date=2026-12-17").body().get("code").asString()).isEqualTo("fx_unavailable");
        assertThat(a.c().get("/api/fx?from=AED&to=INR&date=2026-12-17").body().get("code").asString()).isEqualTo("fx_not_covered");

        String g = a.c().post("/api/groups", Map.of("name", "Bangkok", "kind", "TRIP", "defaultCurrency", "INR",
                "members", List.of(Map.of("email", b.email())))).body().get("group").get("id").asString();
        Map<String, Object> e = expense(g, a.id(), List.of(a.id(), b.id()), 24567);
        e.put("conversion", Map.of("currency", "THB", "totalMinor", 10000, "rate", "2.4567", "rateDate", "2026-12-18", "source", "frankfurter"));
        assertThat(a.c().post("/api/expenses", e).body().get("code").asString()).isEqualTo("trip_mode_off");

        assertThat(a.c().patch("/api/groups/" + g, Map.of("tripMode", true)).body().get("group").get("tripMode").asBoolean()).isTrue();
        Map<String, Object> wrong = new java.util.HashMap<>(e);
        wrong.put("totalMinor", 24600);
        wrong.put("payers", List.of(Map.of("userId", a.id(), "amountMinor", 24600)));
        assertThat(a.c().post("/api/expenses", wrong).body().get("code").asString()).isEqualTo("conversion_mismatch");

        String id = a.c().post("/api/expenses", e).body().get("id").asString();
        JsonNode detail = a.c().get("/api/expenses/" + id).body();
        assertThat(detail.get("currency").asString()).isEqualTo("INR");
        assertThat(detail.get("totalMinor").asLong()).isEqualTo(24567);
        assertThat(detail.get("conversion").get("currency").asString()).isEqualTo("THB");
        assertThat(detail.get("conversion").get("totalMinor").asLong()).isEqualTo(10000);
        assertThat(detail.get("conversion").get("rate").asString()).isEqualTo("2.4567");
        // Balances are plain rupees, so settling up works as usual.
        JsonNode debts = a.c().get("/api/groups/" + g).body().get("debts");
        assertThat(debts.get(0).get("currency").asString()).isEqualTo("INR");
        assertThat(debts.get(0).get("amount").asLong()).isBetween(12283L, 12284L);
    }

    // ------------------------------------------------------------------ monthly summary

    @Test
    void theMonthlySummaryGoesOutOnceAndCanBeTurnedOff() {
        User a = signUp("Asha"), b = signUp("Bilal"), c = signUp("Chen");
        String g = a.c().post("/api/groups", Map.of("name", "Flat " + tag, "defaultCurrency", "INR",
                "members", List.of(Map.of("email", b.email()), Map.of("email", c.email())))).body().get("group").get("id").asString();
        Map<String, Object> e = expense(g, a.id(), List.of(a.id(), b.id(), c.id()), 300000);
        e.put("date", LocalDate.now().toString());
        assertThat(a.c().post("/api/expenses", e).status()).isEqualTo(201);
        assertThat(c.c().patch("/api/me", Map.of("monthlySummary", false)).body().get("monthlySummary").asBoolean()).isFalse();

        LocalDate nextMonth = LocalDate.now().plusMonths(1).withDayOfMonth(1);
        String month = LocalDate.now().format(DateTimeFormatter.ofPattern("MMMM yyyy", Locale.ENGLISH));
        assertThat(summaries.sendIfDue(UUID.fromString(a.id()), nextMonth)).isTrue();
        verify(mail).send(eq(a.email()), eq("Your Splitmint summary for " + month),
                argThat(body -> body.contains("INR 1000.00") && body.contains("Bilal owes you") && body.contains("/settings")));
        assertThat(summaries.sendIfDue(UUID.fromString(a.id()), nextMonth)).isFalse();   // once a month
        assertThat(summaries.sendIfDue(UUID.fromString(b.id()), nextMonth)).isTrue();
        assertThat(summaries.sendIfDue(UUID.fromString(c.id()), nextMonth)).isFalse();   // turned off
        verify(mail, never()).send(eq(c.email()), startsWith("Your Splitmint summary"), anyString());
        // Not this month yet: they joined this month, so there's nothing from last month to report.
        assertThat(summaries.sendIfDue(UUID.fromString(b.id()), LocalDate.now().withDayOfMonth(1))).isFalse();
    }

    // ------------------------------------------------------------------ join links

    @Test
    void joinLinksWorkForSignedInPeopleUntilTheOwnerTurnsThemOff() {
        User a = signUp("Asha"), b = signUp("Bilal"), x = signUp("Xena"), y = signUp("Yusuf");
        String g = a.c().post("/api/groups", Map.of("name", "Goa " + tag, "defaultCurrency", "INR",
                "members", List.of(Map.of("email", b.email())))).body().get("group").get("id").asString();
        assertThat(b.c().post("/api/groups/" + g + "/invite-link", Map.of()).status()).isEqualTo(403);   // only the owner
        JsonNode link = a.c().post("/api/groups/" + g + "/invite-link", Map.of()).body();
        assertThat(link.get("url").asString()).contains("/join/");
        String token = link.get("token").asString();
        assertThat(a.c().get("/api/groups/" + g + "/invite-link").body().get("active").asBoolean()).isTrue();

        assertThat(client().get("/api/invites/" + token).status()).isEqualTo(401);       // needs an account
        JsonNode preview = x.c().get("/api/invites/" + token).body();
        assertThat(preview.get("groupName").asString()).isEqualTo("Goa " + tag);
        assertThat(preview.get("alreadyMember").asBoolean()).isFalse();
        assertThat(x.c().post("/api/invites/" + token + "/join", Map.of()).body().get("groupId").asString()).isEqualTo(g);
        assertThat(x.c().get("/api/groups/" + g).status()).isEqualTo(200);
        assertThat(a.c().get("/api/groups/" + g + "/invite-link").body().get("joins").asInt()).isEqualTo(1);

        // A new link replaces the old one, and turning it off stops it.
        String second = a.c().post("/api/groups/" + g + "/invite-link", Map.of()).body().get("token").asString();
        assertThat(y.c().post("/api/invites/" + token + "/join", Map.of()).body().get("code").asString()).isEqualTo("invite_invalid");
        assertThat(a.c().delete("/api/groups/" + g + "/invite-link").status()).isEqualTo(204);
        assertThat(y.c().post("/api/invites/" + second + "/join", Map.of()).status()).isEqualTo(404);

        // Links run out after a week.
        String third = a.c().post("/api/groups/" + g + "/invite-link", Map.of()).body().get("token").asString();
        jdbc.sql("UPDATE group_invite_links SET expires_at = ? WHERE group_id = ? AND revoked_at IS NULL")
                .params(OffsetDateTime.now().minusMinutes(1), UUID.fromString(g)).update();
        assertThat(y.c().get("/api/invites/" + third).status()).isEqualTo(404);
        assertThat(y.c().get("/api/groups/" + g).status()).isEqualTo(404);
    }
}
