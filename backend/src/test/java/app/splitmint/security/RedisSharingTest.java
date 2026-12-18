package app.splitmint.security;

import static org.assertj.core.api.Assertions.assertThat;

import app.splitmint.live.LiveEvent;
import app.splitmint.live.LiveHub;
import app.splitmint.live.RedisEventBus;
import io.lettuce.core.RedisClient;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * Two "app servers" in one JVM, each with its own Redis connection, as two containers behind a load
 * balancer would have. Needs a Redis-compatible server at REDIS_TEST_URL (default localhost:6379).
 */
class RedisSharingTest {
    static RedisClient c1, c2;

    @BeforeAll
    static void connect() {
        String url = System.getenv().getOrDefault("REDIS_TEST_URL", "redis://localhost:6379");
        try {
            c1 = RedisClient.create(url);
            c1.connect().sync().ping();
            c2 = RedisClient.create(url);
        } catch (Exception e) {
            Assumptions.abort("no Redis at " + url);
        }
    }

    @AfterAll
    static void close() {
        if (c1 != null) c1.shutdown();
        if (c2 != null) c2.shutdown();
    }

    @Test
    void twoServersShareOneRateLimit() {
        var s1 = new RedisRateLimiter(c1);
        var s2 = new RedisRateLimiter(c2);
        String key = "test:" + UUID.randomUUID();
        for (int i = 0; i < 3; i++) assertThat(s1.tryConsume(key, 6, Duration.ofMinutes(1))).isZero();
        for (int i = 0; i < 3; i++) assertThat(s2.tryConsume(key, 6, Duration.ofMinutes(1))).isZero();
        assertThat(s1.tryConsume(key, 6, Duration.ofMinutes(1))).as("seventh request on either server").isPositive();
        assertThat(s2.tryConsume(key, 6, Duration.ofMinutes(1))).isPositive();
    }

    @Test
    void anEventPublishedOnOneServerReachesStreamsOnTheOther() throws Exception {
        List<LiveEvent> got2 = new CopyOnWriteArrayList<>();
        LiveHub hub1 = new LiveHub(null) { @Override public void deliver(LiveEvent e) { } };
        LiveHub hub2 = new LiveHub(null) { @Override public void deliver(LiveEvent e) { got2.add(e); } };
        try (var bus1 = new RedisEventBus(c1, hub1); var bus2 = new RedisEventBus(c2, hub2)) {
            Thread.sleep(300); // let both subscriptions settle
            UUID user = UUID.randomUUID(), group = UUID.randomUUID(), expense = UUID.randomUUID();
            bus1.publish(new LiveEvent(List.of(user), "EXPENSE_ADDED", group, expense));
            long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
            while (got2.isEmpty() && System.nanoTime() < end) Thread.sleep(50);
            assertThat(got2).containsExactly(new LiveEvent(List.of(user), "EXPENSE_ADDED", group, expense));
        }
    }
}
