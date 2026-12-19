package app.splitmint.it;

import static org.assertj.core.api.Assertions.assertThat;

import app.splitmint.security.Totp;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.JsonNode;

/** With ADMIN_REQUIRE_2FA=true, admins need two-step sign-in on and a sign-in that used a code. */
class AdminTwoStepRequiredApiTest extends ItBase {
    static final String RUN = UUID.randomUUID().toString().substring(0, 8);

    @DynamicPropertySource
    static void admins(DynamicPropertyRegistry r) {
        r.add("splitmint.admin-emails", () -> "strict." + RUN + "@example.com");
        r.add("splitmint.admin-require-2fa", () -> "true");
    }

    @Test
    void anAdminNeedsTwoStepSignInWhenTheSwitchIsOn() {
        String email = "strict." + RUN + "@example.com";
        ApiClient c = client();
        c.post("/api/auth/register", Map.of("email", email, "displayName", "Strict", "password", PW));
        c.post("/api/auth/verify-email", Map.of("token", lastToken(email, "verify-email")));
        c.post("/api/auth/login", Map.of("email", email, "password", PW));

        assertThat(c.get("/api/admin/status").body().get("status").asString()).isEqualTo("NEEDS_TWO_STEP");
        assertThat(c.get("/api/admin/stats").body().get("code").asString()).isEqualTo("admin_needs_two_step");

        // Turning it on isn't enough for this session: it was signed in with a password alone.
        String secret = c.post("/api/me/2fa/setup", Map.of()).body().get("secret").asString();
        String code = Totp.code(Totp.fromBase32(secret), Totp.stepAt(System.currentTimeMillis() / 1000), 6);
        JsonNode codes = c.post("/api/me/2fa/enable", Map.of("code", code)).body().get("recoveryCodes");
        assertThat(c.get("/api/admin/status").body().get("status").asString()).isEqualTo("NEEDS_TWO_STEP_SIGN_IN");
        assertThat(c.get("/api/admin/stats").body().get("code").asString()).isEqualTo("admin_needs_two_step_sign_in");

        ApiClient d = client();
        d.post("/api/auth/login", Map.of("email", email, "password", PW));
        d.post("/api/auth/login/2fa", Map.of("code", codes.get(0).asString()));
        assertThat(d.get("/api/admin/status").body().get("status").asString()).isEqualTo("READY");
        assertThat(d.get("/api/admin/stats").status()).isEqualTo(200);
    }
}
