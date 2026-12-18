package app.splitmint.activity;

import app.splitmint.security.CurrentUser;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/activity")
public class ActivityController {
    private final ActivityService activity;

    public ActivityController(ActivityService activity) { this.activity = activity; }

    @GetMapping
    public List<ActivityService.Item> feed(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) OffsetDateTime before,
                                           @RequestParam(defaultValue = "40") int limit) {
        return activity.feed(CurrentUser.id(), before, limit);
    }

    @GetMapping("/unread-count")
    public Map<String, Integer> unread() { return Map.of("unread", activity.unreadCount(CurrentUser.id())); }

    @PostMapping("/mark-read")
    public ResponseEntity<Void> markRead() {
        activity.markAllRead(CurrentUser.id());
        return ResponseEntity.noContent().build();
    }
}
