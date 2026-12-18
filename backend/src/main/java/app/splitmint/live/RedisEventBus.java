package app.splitmint.live;

import io.lettuce.core.RedisClient;
import io.lettuce.core.api.StatefulRedisConnection;
import io.lettuce.core.pubsub.RedisPubSubAdapter;
import io.lettuce.core.pubsub.StatefulRedisPubSubConnection;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.json.JsonMapper;

/**
 * Cluster-wide bus: every instance publishes to one Redis channel and every instance subscribes,
 * then delivers to the streams it holds. Lettuce reconnects and re-subscribes by itself.
 * Events carry only ids, so nothing sensitive passes through Redis.
 */
public class RedisEventBus implements EventBus, AutoCloseable {
    static final String CHANNEL = "splitmint:live";
    private static final Logger log = LoggerFactory.getLogger(RedisEventBus.class);
    private final JsonMapper json = JsonMapper.builder().build();
    private final StatefulRedisConnection<String, String> pub;
    private final StatefulRedisPubSubConnection<String, String> sub;

    public RedisEventBus(RedisClient client, LiveHub hub) {
        this.pub = client.connect();
        this.sub = client.connectPubSub();
        sub.addListener(new RedisPubSubAdapter<>() {
            @Override
            public void message(String channel, String message) {
                try {
                    hub.deliver(json.readValue(message, LiveEvent.class));
                } catch (RuntimeException e) {
                    log.warn("Ignoring a malformed live event: {}", e.toString());
                }
            }
        });
        sub.sync().subscribe(CHANNEL);
    }

    @Override
    public void publish(LiveEvent event) {
        try {
            pub.async().publish(CHANNEL, json.writeValueAsString(event));
        } catch (RuntimeException e) {
            // A missed live event only means a browser updates on its next refresh; never fail the write.
            log.warn("Could not publish live event: {}", e.toString());
        }
    }

    @Override
    public void close() {
        sub.close();
        pub.close();
    }
}
