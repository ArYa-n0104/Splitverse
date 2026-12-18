package app.splitmint.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.verify;

import app.splitmint.auth.MailService;
import app.splitmint.security.Totp;
import java.nio.file.Files;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import tools.jackson.databind.JsonNode;

/**
 * Runs the real app (filters, Spring Session, CSRF, rate limiter) on a random port against a Postgres
 * test database. Point TEST_DB_URL / TEST_DB_USER / TEST_DB_PASSWORD at any empty Postgres; Flyway builds the schema.
 */
class ApiSecurityTest extends ItBase {

    @Test
    void csrfAndAuthenticationAreRequired() {
        ApiClient c = client();
        assertThat(c.get("/api/me").status()).isEqualTo(401);
        assertThat(c.postWithoutCsrf("/api/auth/login", Map.of("email", "x@example.com", "password", "y")).status()).isEqualTo(403);
        User u = signUp("Asha");
        assertThat(u.c().postWithoutCsrf("/api/groups", Map.of("name", "No token")).status()).isEqualTo(403);
        assertThat(u.c().post("/api/groups", Map.of("name", "With token")).status()).isEqualTo(201);
    }

    @Test
    void securityHeadersAreSet() {
        ApiClient.Res r = client().get("/api/auth/csrf");
        assertThat(r.header("Content-Security-Policy")).contains("default-src 'self'").contains("frame-ancestors 'none'");
        assertThat(r.header("X-Frame-Options")).isEqualTo("DENY");
        assertThat(r.header("X-Content-Type-Options")).isEqualTo("nosniff");
        assertThat(r.header("Referrer-Policy")).isEqualTo("no-referrer");
    }

    @Test
    void outsidersCannotSeeOrTouchAnotherTable() {
        User a = signUp("Asha"), b = signUp("Bilal"), x = signUp("Xena");
        String g = a.c().post("/api/groups", Map.of("name", "Flat", "defaultCurrency", "INR",
                "members", List.of(Map.of("email", b.email())))).body().get("group").get("id").asString();
        String e = a.c().post("/api/expenses", expense(g, a.id(), List.of(a.id(), b.id()), 1000)).body().get("id").asString();

        // 404, not 403: an outsider can't even learn that the table or expense exists.
        assertThat(x.c().get("/api/groups/" + g).status()).isEqualTo(404);
        assertThat(x.c().get("/api/expenses/" + e).status()).isEqualTo(404);
        assertThat(x.c().get("/api/expenses/" + e + "/receipt").status()).isEqualTo(404);
        assertThat(x.c().get("/api/groups/" + g + "/export.csv").status()).isEqualTo(404);
        assertThat(x.c().post("/api/expenses/" + e + "/comments", Map.of("body", "hi")).status()).isEqualTo(404);
        assertThat(x.c().put("/api/expenses/" + e, expense(g, x.id(), List.of(x.id()), 5)).status()).isEqualTo(404);
        assertThat(x.c().post("/api/expenses", expense(g, x.id(), List.of(x.id()), 500)).status()).isIn(403, 404);
        assertThat(x.c().get("/api/expenses?groupId=" + g).status()).isIn(403, 404);
        // ...and can't put a member of the table into a split on their own expense either.
        assertThat(x.c().post("/api/expenses", expense(null, x.id(), List.of(x.id(), a.id()), 500)).status()).isEqualTo(400);
        // Members can.
        assertThat(b.c().get("/api/expenses/" + e).status()).isEqualTo(200);
    }

    @Test
    void balancesAddUpAndSettleUpClearsThem() {
        User a = signUp("Asha"), b = signUp("Bilal"), c = signUp("Chen");
        String g = a.c().post("/api/groups", Map.of("name", "Trip", "defaultCurrency", "INR",
                "members", List.of(Map.of("email", b.email()), Map.of("email", c.email())))).body().get("group").get("id").asString();
        a.c().post("/api/expenses", expense(g, a.id(), List.of(a.id(), b.id(), c.id()), 1000));
        JsonNode net = a.c().get("/api/groups/" + g).body().get("net").get("INR");
        long sum = net.get(a.id()).asLong() + net.get(b.id()).asLong() + net.get(c.id()).asLong();
        assertThat(sum).isZero();
        assertThat(net.get(a.id()).asLong()).isIn(666L, 667L);
        long bOwes = -net.get(b.id()).asLong();
        assertThat(b.c().post("/api/payments", Map.of("groupId", g, "fromUserId", b.id(), "toUserId", a.id(), "currency", "INR",
                "amountMinor", bOwes)).status()).isEqualTo(201);
        JsonNode after = a.c().get("/api/groups/" + g).body().get("net").get("INR");
        assertThat(after.has(b.id()) ? after.get(b.id()).asLong() : 0L).isZero();
        assertThat(after.get(c.id()).asLong()).isEqualTo(net.get(c.id()).asLong());
    }

    @Test
    void idempotencyKeyStopsDuplicatesAndStaleEditsAreRefused() {
        User a = signUp("Asha"), b = signUp("Bilal");
        String g = a.c().post("/api/groups", Map.of("name", "Flat", "members", List.of(Map.of("email", b.email()))))
                .body().get("group").get("id").asString();
        Map<String, Object> body = expense(g, a.id(), List.of(a.id(), b.id()), 2500);
        Map<String, String> key = Map.of("Idempotency-Key", "submit-" + tag);
        JsonNode first = a.c().post("/api/expenses", body, key).body();
        JsonNode second = a.c().post("/api/expenses", body, key).body();
        assertThat(second.get("id").asString()).isEqualTo(first.get("id").asString());
        assertThat(a.c().get("/api/expenses?groupId=" + g).body().get("items").size()).isEqualTo(1);

        String id = first.get("id").asString();
        Map<String, Object> edit = new java.util.HashMap<>(body);
        edit.put("version", first.get("version").asLong());
        edit.put("description", "Edited once");
        assertThat(a.c().put("/api/expenses/" + id, edit).status()).isEqualTo(200);
        edit.put("description", "Edited from an old tab");
        assertThat(b.c().put("/api/expenses/" + id, edit).status()).isEqualTo(409);
    }

    @Test
    void accountLocksAfterRepeatedFailuresWithTheSameMessage() {
        User a = signUp("Asha");
        ApiClient c = client();
        String wrongMsg = null;
        for (int i = 0; i < 5; i++) {
            ApiClient.Res r = c.post("/api/auth/login", Map.of("email", a.email(), "password", "wrong password " + i));
            assertThat(r.status()).isEqualTo(401);
            wrongMsg = r.body().get("message").asString();
        }
        ApiClient.Res locked = c.post("/api/auth/login", Map.of("email", a.email(), "password", PW));
        assertThat(locked.status()).isEqualTo(401);
        assertThat(locked.body().get("message").asString()).isEqualTo(wrongMsg);
        ApiClient.Res unknown = c.post("/api/auth/login", Map.of("email", "nobody." + tag + "@example.com", "password", PW));
        assertThat(unknown.body().get("message").asString()).isEqualTo(wrongMsg);
        assertThat(a.c().get("/api/me/security-events").body().toString()).contains("ACCOUNT_LOCKED");
    }

    @Test
    void someoneWhoSignsUpFirstWithYourEmailCannotPlantAPassword() {
        String email = "victim." + tag + "@example.com";
        ApiClient attacker = client(), victim = client();
        attacker.post("/api/auth/register", Map.of("email", email, "displayName", "Mallory", "password", "attacker chose this 1"));
        victim.post("/api/auth/register", Map.of("email", email, "displayName", "Victim", "password", PW));
        // Only the owner of the inbox gets links. They click the newest one, from their own sign-up.
        assertThat(victim.post("/api/auth/verify-email", Map.of("token", lastToken(email, "verify-email"))).status()).isEqualTo(200);
        assertThat(client().post("/api/auth/login", Map.of("email", email, "password", "attacker chose this 1")).status()).isEqualTo(401);
        ApiClient.Res ok = client().post("/api/auth/login", Map.of("email", email, "password", PW));
        assertThat(ok.status()).isEqualTo(200);
        assertThat(ok.body().get("displayName").asString()).isEqualTo("Victim");
    }

    @Test
    void verifyLinksWorkOnce() {
        String email = "once." + tag + "@example.com";
        ApiClient c = client();
        c.post("/api/auth/register", Map.of("email", email, "displayName", "Once", "password", PW));
        String t = lastToken(email, "verify-email");
        assertThat(c.post("/api/auth/verify-email", Map.of("token", t)).status()).isEqualTo(200);
        assertThat(c.post("/api/auth/verify-email", Map.of("token", t)).status()).isEqualTo(400);
    }

    @Test
    void twoFactorSignInBlocksReplayAndRecoveryCodesWorkOnce() {
        User a = signUp("Asha");
        String secret = a.c().post("/api/me/2fa/setup", Map.of()).body().get("secret").asString();
        byte[] key = Totp.fromBase32(secret);
        String code = Totp.code(key, Totp.stepAt(System.currentTimeMillis() / 1000), 6);
        JsonNode codes = a.c().post("/api/me/2fa/enable", Map.of("code", code)).body().get("recoveryCodes");
        assertThat(codes.size()).isEqualTo(10);

        ApiClient c = client();
        assertThat(c.post("/api/auth/login", Map.of("email", a.email(), "password", PW)).body().get("twoFactorRequired").asBoolean()).isTrue();
        assertThat(c.get("/api/me").status()).isEqualTo(401);                     // password alone isn't a session
        assertThat(c.post("/api/auth/login/2fa", Map.of("code", code)).status()).isEqualTo(401);   // same code again: replay
        String recovery = codes.get(0).asString();
        assertThat(c.post("/api/auth/login/2fa", Map.of("code", recovery)).status()).isEqualTo(200);
        assertThat(c.get("/api/me").body().get("recoveryCodesLeft").asInt()).isEqualTo(9);

        ApiClient d = client();
        d.post("/api/auth/login", Map.of("email", a.email(), "password", PW));
        assertThat(d.post("/api/auth/login/2fa", Map.of("code", recovery)).status()).isEqualTo(401); // used up
    }

    @Test
    void sessionsCanBeListedAndRevoked() {
        User a = signUp("Asha");
        ApiClient laptop = client();
        laptop.post("/api/auth/login", Map.of("email", a.email(), "password", PW));
        assertThat(a.c().get("/api/me/sessions").body().size()).isGreaterThanOrEqualTo(2);
        a.c().post("/api/me/sessions/revoke-others", Map.of());
        assertThat(laptop.get("/api/me").status()).isEqualTo(401);
        assertThat(a.c().get("/api/me").status()).isEqualTo(200);
    }

    @Test
    void receiptsAreCheckedByContentAndServedSafely() {
        User a = signUp("Asha"), b = signUp("Bilal");
        a.c().post("/api/friends", Map.of("email", b.email()));
        String e = a.c().post("/api/expenses", expense(null, a.id(), List.of(a.id(), b.id()), 900)).body().get("id").asString();
        byte[] svg = "<svg xmlns='http://www.w3.org/2000/svg' onload='alert(1)'/>".getBytes();
        assertThat(a.c().upload("/api/expenses/" + e + "/receipt", "receipt.png", "image/png", svg).status()).isEqualTo(415);  // Unsupported Media Type
        assertThat(a.c().upload("/api/expenses/" + e + "/receipt", "r.png", "image/png", png()).status()).isEqualTo(200);
        ApiClient.Res got = b.c().get("/api/expenses/" + e + "/receipt");
        assertThat(got.status()).isEqualTo(200);
        assertThat(got.header("Content-Type")).isEqualTo("image/png");
        assertThat(got.header("Content-Security-Policy")).contains("sandbox");
        assertThat(got.header("X-Content-Type-Options")).isEqualTo("nosniff");
    }

    @Test
    void csvExportNeutralisesFormulas() {
        User a = signUp("Asha");
        String g = a.c().post("/api/groups", Map.of("name", "Solo")).body().get("group").get("id").asString();
        Map<String, Object> body = new java.util.HashMap<>(expense(g, a.id(), List.of(a.id()), 100));
        body.put("description", "=HYPERLINK(\"http://evil.example\",\"click\")");
        a.c().post("/api/expenses", body);
        String csv = new String(a.c().get("/api/groups/" + g + "/export.csv").raw().body());
        assertThat(csv).contains("'=HYPERLINK").doesNotContain(",=HYPERLINK");
    }


    static byte[] png() throws RuntimeException {
        try {
            var img = new java.awt.image.BufferedImage(4, 4, java.awt.image.BufferedImage.TYPE_INT_RGB);
            var out = new java.io.ByteArrayOutputStream();
            javax.imageio.ImageIO.write(img, "png", out);
            return out.toByteArray();
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }
}
