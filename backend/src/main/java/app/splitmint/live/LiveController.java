package app.splitmint.live;

import app.splitmint.security.CurrentUser;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

@RestController
public class LiveController {
    private final LiveHub hub;

    public LiveController(LiveHub hub) { this.hub = hub; }

    /** One long-lived stream per tab. The browser's EventSource reconnects by itself. */
    @GetMapping(value = "/api/events", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter events(HttpServletRequest req, HttpServletResponse res) {
        res.setHeader("Cache-Control", "no-store");
        res.setHeader("X-Accel-Buffering", "no");   // tell nginx-style proxies not to buffer the stream
        return hub.open(CurrentUser.id(), req.getSession().getId());
    }
}
