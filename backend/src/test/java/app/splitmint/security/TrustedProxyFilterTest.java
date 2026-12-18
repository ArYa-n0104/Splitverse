package app.splitmint.security;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.servlet.ServletRequest;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

class TrustedProxyFilterTest {
    static final String SECRET = "a-long-random-proxy-secret-1234567890";

    static String seen(TrustedProxyFilter f, MockHttpServletRequest req) throws Exception {
        AtomicReference<ServletRequest> out = new AtomicReference<>();
        f.doFilter(req, new MockHttpServletResponse(), (rq, rs) -> out.set(rq));
        return out.get().getRemoteAddr();
    }

    static MockHttpServletRequest req(String secret, String vercelIp) {
        MockHttpServletRequest r = new MockHttpServletRequest("POST", "/api/auth/login");
        r.setRemoteAddr("76.76.21.9");   // what the server sees: Vercel's address
        if (secret != null) r.addHeader(TrustedProxyFilter.SECRET_HEADER, secret);
        if (vercelIp != null) r.addHeader("X-Vercel-Forwarded-For", vercelIp);
        return r;
    }

    @Test
    void usesTheVisitorAddressOnlyWithTheRightSecret() throws Exception {
        TrustedProxyFilter f = new TrustedProxyFilter(SECRET);
        assertThat(seen(f, req(SECRET, "203.0.113.7"))).isEqualTo("203.0.113.7");
        assertThat(seen(f, req(SECRET, "2001:db8::1, 10.0.0.1"))).isEqualTo("2001:db8::1");
        assertThat(seen(f, req("wrong-" + SECRET, "203.0.113.7"))).isEqualTo("76.76.21.9");
        assertThat(seen(f, req(null, "203.0.113.7"))).isEqualTo("76.76.21.9");
        assertThat(seen(f, req(SECRET, "not an address"))).isEqualTo("76.76.21.9");
        assertThat(seen(f, req(SECRET, null))).isEqualTo("76.76.21.9");

        MockHttpServletRequest realIp = req(SECRET, null);
        realIp.addHeader("X-Real-IP", "198.51.100.4");
        assertThat(seen(f, realIp)).isEqualTo("198.51.100.4");
    }

    @Test
    void isOffWithoutASecretOrWithAShortOne() throws Exception {
        assertThat(seen(new TrustedProxyFilter(""), req("", "203.0.113.7"))).isEqualTo("76.76.21.9");
        assertThat(seen(new TrustedProxyFilter("short"), req("short", "203.0.113.7"))).isEqualTo("76.76.21.9");
    }
}
