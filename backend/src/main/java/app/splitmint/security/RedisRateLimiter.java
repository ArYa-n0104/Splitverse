package app.splitmint.security;

import io.github.bucket4j.Bandwidth;
import io.github.bucket4j.BucketConfiguration;
import io.github.bucket4j.ConsumptionProbe;
import io.github.bucket4j.distributed.ExpirationAfterWriteStrategy;
import io.github.bucket4j.redis.lettuce.Bucket4jLettuce;
import io.github.bucket4j.redis.lettuce.cas.LettuceBasedProxyManager;
import io.lettuce.core.RedisClient;
import io.lettuce.core.api.sync.RedisCommands;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Buckets stored in Redis (compare-and-swap, so no lost updates between instances). Keys expire
 * once a bucket would be full again, so Redis doesn't fill up with one key per visitor.
 * If Redis is unreachable the request is allowed and a warning logged: an outage of the
 * limiter shouldn't take sign-in down, and the per-account lockout in Postgres still applies.
 */
public class RedisRateLimiter implements RateLimiter {
    static final String PREFIX = "splitmint:rl:";
    private static final Logger log = LoggerFactory.getLogger(RedisRateLimiter.class);
    private final LettuceBasedProxyManager<byte[]> proxies;
    private final RedisClient client;

    public RedisRateLimiter(RedisClient client) {
        this.client = client;
        this.proxies = Bucket4jLettuce.casBasedBuilder(client)
                .expirationAfterWrite(ExpirationAfterWriteStrategy.basedOnTimeForRefillingBucketUpToMax(Duration.ofMinutes(1)))
                .requestTimeout(Duration.ofSeconds(2))
                .build();
    }

    @Override
    public long tryConsume(String key, int capacity, Duration window) {
        byte[] k = (PREFIX + key + "|" + capacity + "|" + window.toSeconds()).getBytes(StandardCharsets.UTF_8);
        BucketConfiguration cfg = BucketConfiguration.builder()
                .addLimit(Bandwidth.builder().capacity(capacity).refillGreedy(capacity, window).build()).build();
        try {
            ConsumptionProbe p = proxies.builder().build(k, () -> cfg).tryConsumeAndReturnRemaining(1);
            return p.isConsumed() ? 0 : Math.max(1, p.getNanosToWaitForRefill() / 1_000_000_000L);
        } catch (RuntimeException e) {
            log.warn("Rate limiter unavailable, allowing request: {}", e.toString());
            return 0;
        }
    }

    @Override
    public void reset() {
        try (var conn = client.connect()) {
            RedisCommands<String, String> cmd = conn.sync();
            var keys = cmd.keys(PREFIX + "*");
            if (!keys.isEmpty()) cmd.del(keys.toArray(String[]::new));
        }
    }
}
