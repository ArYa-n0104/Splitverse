package app.splitmint.security;

import java.time.Duration;

/** Token buckets by key. In memory for one instance, or in Redis so several instances share the limit. */
public interface RateLimiter {
    /** Takes one token. Returns 0 if allowed, otherwise how many seconds until a token is free. */
    long tryConsume(String key, int capacity, Duration window);

    /** For tests. */
    void reset();
}
