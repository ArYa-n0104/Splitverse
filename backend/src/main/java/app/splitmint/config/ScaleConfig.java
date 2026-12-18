package app.splitmint.config;

import app.splitmint.live.EventBus;
import app.splitmint.live.LiveHub;
import app.splitmint.live.LocalEventBus;
import app.splitmint.live.RedisEventBus;
import app.splitmint.security.LocalRateLimiter;
import app.splitmint.security.RateLimiter;
import app.splitmint.security.RedisRateLimiter;
import io.lettuce.core.RedisClient;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * One instance needs nothing extra: limits and live events stay in memory. Set REDIS_URL and
 * several instances behind a load balancer share rate limits and see each other's live events.
 */
public class ScaleConfig {
    static final String REDIS_ON = "!'${splitmint.redis-url:}'.isBlank()";

    @Configuration
    @ConditionalOnExpression(REDIS_ON)
    static class WithRedis {
        @Bean(destroyMethod = "shutdown")
        RedisClient redisClient(@Value("${splitmint.redis-url}") String url) { return RedisClient.create(url); }

        @Bean
        RateLimiter rateLimiter(RedisClient client) { return new RedisRateLimiter(client); }

        @Bean(destroyMethod = "close")
        EventBus eventBus(RedisClient client, LiveHub hub) { return new RedisEventBus(client, hub); }
    }

    @Configuration
    @ConditionalOnExpression("!(" + REDIS_ON + ")")
    static class SingleInstance {
        @Bean
        RateLimiter rateLimiter() { return new LocalRateLimiter(); }

        @Bean
        EventBus eventBus(LiveHub hub) { return new LocalEventBus(hub); }
    }
}
