package app.splitmint.it;

import static org.assertj.core.api.Assertions.assertThat;

import app.splitmint.security.RateLimitFilter;
import app.splitmint.security.TrustedProxyFilter;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** Page on Vercel, server on Render: with the shared secret, each visitor keeps their own request limit. */
class ProxySecretApiTest extends ItBase {
    static final String SECRET = "a-long-random-proxy-secret-1234567890";

    @DynamicPropertySource
    static void proxy(DynamicPropertyRegistry r) {
        r.add("splitmint.proxy.secret", () -> SECRET);
        r.add("splitmint.rate-limit.api-per-minute", () -> "3");
    }

    @Autowired RateLimitFilter rateLimit;

    @BeforeEach
    void reset() { rateLimit.reset(); }

    int call(ApiClient c, Map<String, String> headers) {
        return c.call("GET", "/api/auth/csrf", null, headers, false).status();
    }

    static Map<String, String> via(String secret, String ip) {
        return Map.of(TrustedProxyFilter.SECRET_HEADER, secret, "X-Vercel-Forwarded-For", ip);
    }

    @Test
    void eachVisitorBehindTheProxyHasTheirOwnLimit() {
        ApiClient c = client();
        for (int i = 0; i < 3; i++) assertThat(call(c, via(SECRET, "203.0.113.7"))).isEqualTo(204);
        assertThat(call(c, via(SECRET, "203.0.113.7"))).isEqualTo(429);
        // Another visitor coming through the same proxy is not blocked.
        assertThat(call(c, via(SECRET, "198.51.100.4"))).isEqualTo(204);
        // Without the right secret the header is ignored, so it can't be used to dodge the limit.
        // (The client's own first request already used one of this address's three.)
        for (int i = 0; i < 2; i++) assertThat(call(c, via("wrong-" + SECRET, "192.0.2." + i))).isEqualTo(204);
        assertThat(call(c, via("wrong-" + SECRET, "192.0.2.99"))).isEqualTo(429);
    }
}
