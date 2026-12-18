package app.splitmint.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Token-bucket rate limiting per client IP. Sign-in and sign-up endpoints get a much tighter
 * budget than the rest of the API. The buckets live in a {@link RateLimiter}: in memory for one
 * instance, or in Redis so every instance behind a load balancer shares the same limit.
 */
@Component
public class RateLimitFilter extends OncePerRequestFilter {
    private final RateLimiter limiter;
    private final int authPerMinute;
    private final int apiPerMinute;

    public RateLimitFilter(RateLimiter limiter,
                           @Value("${splitmint.rate-limit.auth-per-minute:10}") int authPerMinute,
                           @Value("${splitmint.rate-limit.api-per-minute:300}") int apiPerMinute) {
        this.limiter = limiter;
        this.authPerMinute = authPerMinute;
        this.apiPerMinute = apiPerMinute;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !request.getRequestURI().startsWith("/api/");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain chain)
            throws ServletException, IOException {
        String path = req.getRequestURI();
        boolean sensitive = "POST".equals(req.getMethod()) && path.startsWith("/api/auth/") && !path.equals("/api/auth/logout");
        String key = (sensitive ? "auth:" : "api:") + ClientInfo.ip(req);
        long wait = limiter.tryConsume(key, sensitive ? authPerMinute : apiPerMinute, Duration.ofMinutes(1));
        if (wait > 0) {
            res.setStatus(429);
            res.setHeader("Retry-After", Long.toString(wait));
            res.setContentType("application/json");
            res.getWriter().write("{\"code\":\"rate_limited\",\"message\":\"Too many requests. Please wait a moment and try again.\"}");
            return;
        }
        chain.doFilter(req, res);
    }

    /** For tests. */
    public void reset() { limiter.reset(); }
}
