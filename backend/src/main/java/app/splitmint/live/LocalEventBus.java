package app.splitmint.live;

/** Single-instance bus: delivers to this JVM's open streams. */
public class LocalEventBus implements EventBus {
    private final LiveHub hub;

    public LocalEventBus(LiveHub hub) { this.hub = hub; }

    @Override
    public void publish(LiveEvent event) { hub.deliver(event); }
}
