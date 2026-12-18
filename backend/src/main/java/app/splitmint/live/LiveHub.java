package app.splitmint.live;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.event.ContextClosedEvent;
import org.springframework.context.event.EventListener;
import org.springframework.http.MediaType;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.session.FindByIndexNameSessionRepository;
import org.springframework.session.Session;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * Open Server-Sent Event streams on this instance, by user. Each stream remembers the session that
 * opened it, and the heartbeat closes streams whose session was signed out or revoked, so
 * "sign out other devices" also cuts their live feed.
 */
@Component
public class LiveHub {
    static final int MAX_STREAMS_PER_USER = 5;
    static final long STREAM_TIMEOUT_MS = 30 * 60_000L;
    private static final Logger log = LoggerFactory.getLogger(LiveHub.class);

    record Client(SseEmitter emitter, String sessionId) {}

    private final Map<UUID, List<Client>> clients = new ConcurrentHashMap<>();
    private final FindByIndexNameSessionRepository<? extends Session> sessions;
    private final AtomicInteger open = new AtomicInteger();

    public LiveHub(FindByIndexNameSessionRepository<? extends Session> sessions) { this.sessions = sessions; }

    public SseEmitter open(UUID user, String sessionId) {
        SseEmitter emitter = new SseEmitter(STREAM_TIMEOUT_MS);
        Client c = new Client(emitter, sessionId);
        List<Client> mine = clients.computeIfAbsent(user, k -> new CopyOnWriteArrayList<>());
        // Cap streams per person, so one account can't tie up the server's threads; the oldest tab yields.
        while (mine.size() >= MAX_STREAMS_PER_USER) {
            Client oldest = mine.remove(0);
            oldest.emitter().complete();
        }
        mine.add(c);
        open.incrementAndGet();
        Runnable remove = () -> {
            if (mine.remove(c)) open.decrementAndGet();
        };
        emitter.onCompletion(remove);
        emitter.onTimeout(remove);
        emitter.onError(e -> remove.run());
        try {
            emitter.send(SseEmitter.event().name("ready").data("{}", MediaType.APPLICATION_JSON).reconnectTime(5000));
        } catch (IOException e) {
            remove.run();
        }
        return emitter;
    }

    /** Called by the event bus; sends to whichever of the users have a stream open here. */
    public void deliver(LiveEvent event) {
        var payload = Map.of("type", event.type(),
                "groupId", event.groupId() == null ? "" : event.groupId().toString(),
                "expenseId", event.expenseId() == null ? "" : event.expenseId().toString());
        for (UUID u : event.userIds()) {
            for (Client c : clients.getOrDefault(u, List.of())) {
                try {
                    c.emitter().send(SseEmitter.event().name("change").data(payload, MediaType.APPLICATION_JSON));
                } catch (IOException | IllegalStateException e) {
                    c.emitter().completeWithError(e);
                }
            }
        }
    }

    /** Keeps proxies from closing idle streams, and drops streams whose session has ended. */
    @Scheduled(fixedDelay = 25_000)
    public void heartbeat() {
        clients.forEach((user, list) -> {
            for (Client c : list) {
                try {
                    if (sessions.findById(c.sessionId()) == null) {
                        c.emitter().complete();
                        continue;
                    }
                    c.emitter().send(SseEmitter.event().comment("ping"));
                } catch (IOException | IllegalStateException e) {
                    c.emitter().completeWithError(e);
                } catch (RuntimeException e) {
                    log.debug("heartbeat failed", e);
                }
            }
        });
        clients.values().removeIf(List::isEmpty);
    }

    /**
     * On shutdown, end every open stream first. Otherwise the server's graceful shutdown waits the full
     * 30 seconds for these long-lived requests. Browsers reconnect by themselves to the next server.
     */
    @EventListener(ContextClosedEvent.class)
    public void closeAll() {
        clients.values().forEach(list -> list.forEach(c -> c.emitter().complete()));
        clients.clear();
    }

    public int openStreams() { return open.get(); }
}
