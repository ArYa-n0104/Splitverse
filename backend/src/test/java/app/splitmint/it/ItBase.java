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

/** Shared set-up for the API tests: the real app on a random port against a Postgres test database. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
abstract class ItBase {

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry r) throws Exception {
        r.add("spring.datasource.url", () -> env("TEST_DB_URL", "jdbc:postgresql://localhost:5432/splitmint_test"));
        r.add("spring.datasource.username", () -> env("TEST_DB_USER", "splitmint"));
        r.add("spring.datasource.password", () -> env("TEST_DB_PASSWORD", "splitmint"));
        r.add("splitmint.dev-mode", () -> "true");
        r.add("splitmint.mail-enabled", () -> "false");
        r.add("splitmint.upload-dir", Files.createTempDirectory("splitmint-test")::toString);
        r.add("splitmint.rate-limit.auth-per-minute", () -> "10000");
    }

    static String env(String k, String d) { String v = System.getenv(k); return v == null || v.isBlank() ? d : v; }

    @Value("${local.server.port}") int port;
    @MockitoSpyBean MailService mail;
    static final String PW = "a long passphrase 42";
    String tag;

    @BeforeEach
    void setUp() { tag = UUID.randomUUID().toString().substring(0, 8); }

    ApiClient client() { return new ApiClient("http://localhost:" + port); }

    /** Reads the most recent link of a kind from mail the app tried to send to this address. */
    String lastToken(String email, String kind) {
        ArgumentCaptor<String> to = ArgumentCaptor.forClass(String.class), body = ArgumentCaptor.forClass(String.class);
        verify(mail, atLeastOnce()).send(to.capture(), org.mockito.ArgumentMatchers.anyString(), body.capture());
        String token = null;
        for (int i = 0; i < to.getAllValues().size(); i++) {
            if (!to.getAllValues().get(i).equals(email)) continue;
            Matcher m = Pattern.compile(kind + "\\?token=([A-Za-z0-9_-]+)").matcher(body.getAllValues().get(i));
            if (m.find()) token = m.group(1);
        }
        assertThat(token).as("a %s link mailed to %s", kind, email).isNotNull();
        return token;
    }

    record User(ApiClient c, String id, String email) {}

    User signUp(String name) {
        String email = name.toLowerCase() + "." + tag + "@example.com";
        ApiClient c = client();
        assertThat(c.post("/api/auth/register", Map.of("email", email, "displayName", name, "password", PW)).status()).isEqualTo(202);
        assertThat(c.post("/api/auth/verify-email", Map.of("token", lastToken(email, "verify-email"))).status()).isEqualTo(200);
        ApiClient.Res r = c.post("/api/auth/login", Map.of("email", email, "password", PW));
        assertThat(r.status()).isEqualTo(200);
        return new User(c, r.body().get("id").asString(), email);
    }

    static Map<String, Object> expense(String groupId, String payer, List<String> sharers, long total) {
        Map<String, Object> m = new java.util.HashMap<>();
        m.put("groupId", groupId);
        m.put("description", "Dinner");
        m.put("category", "food");
        m.put("currency", "INR");
        m.put("totalMinor", total);
        m.put("date", "2026-12-01");
        m.put("splitType", "EQUAL");
        m.put("payers", List.of(Map.of("userId", payer, "amountMinor", total)));
        m.put("shares", sharers.stream().map(s -> Map.of("userId", s)).toList());
        return m;
    }
}
