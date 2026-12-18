package app.splitmint.security;

import io.github.bucket4j.Bandwidth;
import io.github.bucket4j.Bucket;
import io.github.bucket4j.ConsumptionProbe;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.scheduling.annotation.Scheduled;

/** In-memory buckets: right for a single app instance. Idle buckets are dropped every few minutes. */
public class LocalRateLimiter implements RateLimiter {
    private record Entry(Bucket bucket, long[] lastSeen) {}

    private final Map<String, Entry> buckets = new ConcurrentHashMap<>();

    @Override
    public long tryConsume(String key, int capacity, Duration window) {
        Entry e = buckets.computeIfAbsent(key + "|" + capacity + "|" + window.toSeconds(), k -> new Entry(
                Bucket.builder().addLimit(Bandwidth.builder().capacity(capacity).refillGreedy(capacity, window).build()).build(),
                new long[1]));
        e.lastSeen()[0] = System.currentTimeMillis();
        ConsumptionProbe p = e.bucket().tryConsumeAndReturnRemaining(1);
        return p.isConsumed() ? 0 : Math.max(1, p.getNanosToWaitForRefill() / 1_000_000_000L);
    }

    @Scheduled(fixedDelay = 300_000)
    void evictIdle() {
        long cutoff = System.currentTimeMillis() - 3_600_000;
        buckets.entrySet().removeIf(en -> en.getValue().lastSeen()[0] < cutoff);
    }

    @Override
    public void reset() { buckets.clear(); }
}
