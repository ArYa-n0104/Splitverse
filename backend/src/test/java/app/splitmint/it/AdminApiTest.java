package app.splitmint.it;

import static org.assertj.core.api.Assertions.assertThat;

import app.splitmint.security.Totp;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.JsonNode;

/** The admin pages: who gets in, what they can do, and what stays out of reach. */
class AdminApiTest extends ItBase {
    /** One run's admin addresses, so a reused test database never already holds them. */
    static final String RUN = UUID.randomUUID().toString().substring(0, 8);

    @DynamicPropertySource
    static void admins(DynamicPropertyRegistry r) {
        r.add("splitmint.admin-emails", () -> " Admin1." + RUN + "@Example.com , admin2." + RUN + "@example.com,admin3." + RUN + "@example.com,admin4." + RUN + "@example.com");
    }

    @Autowired JdbcClient jdbc;

    User signUpAs(String email, String name) {
        ApiClient c = client();
        assertThat(c.post("/api/auth/register", Map.of("email", email, "displayName", name, "password", PW)).status()).isEqualTo(202);
        assertThat(c.post("/api/auth/verify-email", Map.of("token", lastToken(email, "verify-email"))).status()).isEqualTo(200);
        ApiClient.Res r = c.post("/api/auth/login", Map.of("email", email, "password", PW));
        assertThat(r.status()).isEqualTo(200);
        return new User(c, r.body().get("id").asString(), email);
    }

    /** An admin with two-step sign-in on, signed in afresh with a code: the only way into the admin pages. */
    User readyAdmin(String n) {
        User a = signUpAs("admin" + n + "." + RUN + "@example.com", "Admin " + n);
        String secret = a.c().post("/api/me/2fa/setup", Map.of()).body().get("secret").asString();
        String code = Totp.code(Totp.fromBase32(secret), Totp.stepAt(System.currentTimeMillis() / 1000), 6);
        JsonNode codes = a.c().post("/api/me/2fa/enable", Map.of("code", code)).body().get("recoveryCodes");
        ApiClient c = client();
        c.post("/api/auth/login", Map.of("email", a.email(), "password", PW));
        assertThat(c.post("/api/auth/login/2fa", Map.of("code", codes.get(0).asString())).status()).isEqualTo(200);
        return new User(c, a.id(), a.email());
    }

    String status(User u) { return u.c().get("/api/admin/status").body().get("status").asString(); }

    @Test
    void onlyListedAccountsWithTwoStepSignInGetIn() {
        User b = signUp("Bilal");
        assertThat(status(b)).isEqualTo("NOT_ADMIN");
        assertThat(b.c().get("/api/me").body().get("admin").asBoolean()).isFalse();
        assertThat(b.c().get("/api/admin/stats").status()).isEqualTo(404);          // a normal user can't tell it exists
        assertThat(b.c().get("/api/admin/security-log").status()).isEqualTo(404);
        assertThat(b.c().post("/api/admin/accounts/lookup", Map.of("email", b.email())).status()).isEqualTo(404);

        // Listed in ADMIN_EMAILS (case and spaces don't matter), but two-step sign-in is still off.
        User a = signUpAs("admin1." + RUN + "@example.com", "Admin One");
        assertThat(a.c().get("/api/me").body().get("admin").asBoolean()).isTrue();
        assertThat(status(a)).isEqualTo("NEEDS_TWO_STEP");
        ApiClient.Res r = a.c().get("/api/admin/stats");
        assertThat(r.status()).isEqualTo(403);
        assertThat(r.body().get("code").asString()).isEqualTo("admin_needs_two_step");

        // Turning it on isn't enough for this session: it was signed in with a password alone.
        String secret = a.c().post("/api/me/2fa/setup", Map.of()).body().get("secret").asString();
        String code = Totp.code(Totp.fromBase32(secret), Totp.stepAt(System.currentTimeMillis() / 1000), 6);
        JsonNode codes = a.c().post("/api/me/2fa/enable", Map.of("code", code)).body().get("recoveryCodes");
        assertThat(status(a)).isEqualTo("NEEDS_TWO_STEP_SIGN_IN");
        assertThat(a.c().get("/api/admin/stats").body().get("code").asString()).isEqualTo("admin_needs_two_step_sign_in");

        ApiClient c = client();
        c.post("/api/auth/login", Map.of("email", a.email(), "password", PW));
        c.post("/api/auth/login/2fa", Map.of("code", codes.get(0).asString()));
        User admin = new User(c, a.id(), a.email());
        assertThat(status(admin)).isEqualTo("READY");
        JsonNode stats = c.get("/api/admin/stats").body();
        assertThat(stats.get("accounts").asLong()).isGreaterThanOrEqualTo(2);
        assertThat(stats.get("withTwoStep").asLong()).isGreaterThanOrEqualTo(1);
        assertThat(stats.get("signUpsByDay").size()).isEqualTo(14);
    }

    @Test
    void anAdminSeesCountsAndAccountStatusButNoMoneyOrUpiIds() {
        User admin = readyAdmin("2");
        User b = signUp("Bilal"), ch = signUp("Chandni");
        String g = b.c().post("/api/groups", Map.of("name", "Flat", "defaultCurrency", "INR",
                "members", List.of(Map.of("email", ch.email())))).body().get("group").get("id").asString();
        String e = b.c().post("/api/expenses", expense(g, b.id(), List.of(b.id(), ch.id()), 123457)).body().get("id").asString();
        assertThat(b.c().put("/api/me/upi", Map.of("upiId", "bilal@okbank", "password", PW)).status()).isEqualTo(200);

        // Being an admin opens no table, expense, receipt, balance or pay link.
        assertThat(admin.c().get("/api/groups/" + g).status()).isEqualTo(404);
        assertThat(admin.c().get("/api/expenses/" + e).status()).isEqualTo(404);
        assertThat(admin.c().get("/api/expenses/" + e + "/receipt").status()).isEqualTo(404);
        assertThat(admin.c().get("/api/groups/" + g + "/export.csv").status()).isEqualTo(404);
        assertThat(admin.c().get("/api/expenses?groupId=" + g).status()).isIn(403, 404);
        assertThat(admin.c().get("/api/upi/pay-link?to=" + b.id() + "&amountMinor=100&groupId=" + g).status()).isEqualTo(404);
        assertThat(admin.c().get("/api/balances/explain?with=" + b.id()).body().toString()).doesNotContain("123457", "1234.57");

        // What the admin pages return holds no amounts, expense details or UPI IDs.
        JsonNode acct = admin.c().post("/api/admin/accounts/lookup", Map.of("email", b.email().toUpperCase())).body();
        assertThat(acct.get("id").asString()).isEqualTo(b.id());
        assertThat(acct.get("tables").asLong()).isEqualTo(1);
        assertThat(acct.get("status").asString()).isEqualTo("ACTIVE");
        String all = acct.toString() + admin.c().get("/api/admin/stats").body() + admin.c().get("/api/admin/security-log").body();
        assertThat(all).doesNotContain("okbank", "upi", "Dinner", "123457", "1234.57", "amount", "Minor", "balance");

        // Only exact addresses can be looked up, and every look-up is in the log under the admin's name.
        assertThat(admin.c().post("/api/admin/accounts/lookup", Map.of("email", "bilal")).status()).isEqualTo(400);
        assertThat(admin.c().post("/api/admin/accounts/lookup", Map.of("email", "nobody." + tag + "@example.com")).status()).isEqualTo(404);
        JsonNode log = admin.c().get("/api/admin/security-log?event=ADMIN_LOOKUP&email=" + admin.email()).body().get("events");
        assertThat(log.size()).isGreaterThanOrEqualTo(1);
        assertThat(log.get(0).get("detail").asString()).isEqualTo("nobody." + tag + "@example.com");
    }

    @Test
    void lockingSignsThePersonOutAndUnlockingLetsThemBackIn() {
        User admin = readyAdmin("3");
        User b = signUp("Bilal");
        assertThat(b.c().get("/api/me").status()).isEqualTo(200);

        // A normal user can't lock anyone.
        User x = signUp("Xena");
        assertThat(x.c().post("/api/admin/accounts/" + b.id() + "/lock", Map.of()).status()).isEqualTo(404);
        assertThat(b.c().get("/api/me").status()).isEqualTo(200);

        JsonNode locked = admin.c().post("/api/admin/accounts/" + b.id() + "/lock", Map.of()).body();
        assertThat(locked.get("status").asString()).isEqualTo("DISABLED");
        assertThat(b.c().get("/api/me").status()).isEqualTo(401);                    // signed out everywhere
        assertThat(client().post("/api/auth/login", Map.of("email", b.email(), "password", PW)).status()).isEqualTo(401);
        // Signing up again with the same email doesn't reopen it.
        client().post("/api/auth/register", Map.of("email", b.email(), "displayName", "Bilal", "password", PW));
        assertThat(jdbc.sql("SELECT status FROM users WHERE id = ?").param(UUID.fromString(b.id())).query(String.class).single()).isEqualTo("DISABLED");

        assertThat(admin.c().post("/api/admin/accounts/" + admin.id() + "/lock", Map.of()).body().get("code").asString()).isEqualTo("own_account");

        JsonNode open = admin.c().post("/api/admin/accounts/" + b.id() + "/unlock", Map.of()).body();
        assertThat(open.get("status").asString()).isEqualTo("ACTIVE");
        assertThat(client().post("/api/auth/login", Map.of("email", b.email(), "password", PW)).status()).isEqualTo(200);

        List<String> events = new java.util.ArrayList<>();
        admin.c().get("/api/admin/security-log?email=" + b.email()).body().get("events").forEach(n -> events.add(n.get("event").asString()));
        assertThat(events).contains("LOCKED_BY_ADMIN", "UNLOCKED_BY_ADMIN");
        events.clear();
        admin.c().get("/api/admin/security-log?email=" + admin.email()).body().get("events").forEach(n -> events.add(n.get("event").asString()));
        assertThat(events).contains("ADMIN_LOCKED_ACCOUNT", "ADMIN_UNLOCKED_ACCOUNT");
    }

    @Test
    void resendingAConfirmationKeepsThePasswordTheyChose() {
        User admin = readyAdmin("4");
        String email = "late." + tag + "@example.com";
        assertThat(client().post("/api/auth/register", Map.of("email", email, "displayName", "Late", "password", PW)).status()).isEqualTo(202);
        String first = lastToken(email, "verify-email");
        String id = admin.c().post("/api/admin/accounts/lookup", Map.of("email", email)).body().get("id").asString();

        assertThat(admin.c().post("/api/admin/accounts/" + id + "/resend-confirmation", Map.of()).body().get("code").asString()).isEqualTo("too_soon");
        jdbc.sql("UPDATE email_tokens SET created_at = ? WHERE user_id = ?").params(OffsetDateTime.now().minusHours(1), UUID.fromString(id)).update();
        assertThat(admin.c().post("/api/admin/accounts/" + id + "/resend-confirmation", Map.of()).status()).isEqualTo(200);

        String second = lastToken(email, "verify-email");
        assertThat(second).isNotEqualTo(first);
        ApiClient c = client();
        assertThat(c.post("/api/auth/verify-email", Map.of("token", first)).status()).isEqualTo(400);   // the old link stops working
        assertThat(c.post("/api/auth/verify-email", Map.of("token", second)).status()).isEqualTo(200);
        assertThat(c.post("/api/auth/login", Map.of("email", email, "password", PW)).status()).isEqualTo(200);
        assertThat(admin.c().post("/api/admin/accounts/" + id + "/resend-confirmation", Map.of()).body().get("code").asString()).isEqualTo("not_waiting");
    }
}
