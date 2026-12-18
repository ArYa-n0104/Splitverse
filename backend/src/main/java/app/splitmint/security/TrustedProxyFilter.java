package app.splitmint.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * When the page is served by Vercel and Vercel forwards /api to this server, every request arrives
 * from one of Vercel's addresses. Rate limits and the sign-in history would then lump all visitors
 * together. Vercel overwrites X-Vercel-Forwarded-For / X-Real-IP with the visitor's real address,
 * but anyone could send those headers straight to the server, so they only count when the request
 * also carries a shared secret that Vercel adds from its own settings (PROXY_SECRET here, and
 * SPLITMINT_PROXY_SECRET in Vercel). Without the secret nothing changes.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class TrustedProxyFilter extends OncePerRequestFilter {
    public static final String SECRET_HEADER = "X-Splitmint-Proxy";
    private static final Logger log = LoggerFactory.getLogger(TrustedProxyFilter.class);
    private static final Pattern IP = Pattern.compile("^(?:\\d{1,3}(?:\\.\\d{1,3}){3}|[0-9A-Fa-f:.]{2,45})$");
    static final int MIN_SECRET_LENGTH = 24;

    private final byte[] secret;

    public TrustedProxyFilter(@Value("${splitmint.proxy.secret:}") String secret) {
        String s = secret == null ? "" : secret.trim();
        if (!s.isEmpty() && s.length() < MIN_SECRET_LENGTH) {
            log.warn("PROXY_SECRET is shorter than {} characters, so it is ignored", MIN_SECRET_LENGTH);
            s = "";
        }
        this.secret = s.isEmpty() ? null : s.getBytes(StandardCharsets.UTF_8);
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return secret == null;
    }

    @Override
    protected boolean shouldNotFilterAsyncDispatch() { return false; }

    @Override
    protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain chain)
            throws ServletException, IOException {
        String given = req.getHeader(SECRET_HEADER);
        String client = given != null && MessageDigest.isEqual(secret, given.getBytes(StandardCharsets.UTF_8))
                ? visitor(req) : null;
        chain.doFilter(client == null ? req : new HttpServletRequestWrapper(req) {
            @Override public String getRemoteAddr() { return client; }
            @Override public String getRemoteHost() { return client; }
        }, res);
    }

    /** The first address in the header Vercel sets, if it looks like an IP address. */
    static String visitor(HttpServletRequest req) {
        for (String h : new String[] {"X-Vercel-Forwarded-For", "X-Real-IP"}) {
            String v = req.getHeader(h);
            if (v == null) continue;
            String first = v.split(",", 2)[0].trim();
            if (IP.matcher(first).matches() && (first.contains(".") || first.contains(":"))) return first;
        }
        return null;
    }
}
