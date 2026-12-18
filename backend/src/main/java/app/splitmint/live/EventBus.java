package app.splitmint.live;

/**
 * Fan-out of live events. With one app instance, events go straight to this instance's open
 * streams. With Redis configured, they go through Redis pub/sub so every instance hears them.
 */
public interface EventBus {
    void publish(LiveEvent event);
}
