package app.splitmint.reminders;

import app.splitmint.security.CurrentUser;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import java.util.UUID;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/reminders")
public class ReminderController {
    private final ReminderService reminders;

    public ReminderController(ReminderService reminders) { this.reminders = reminders; }

    public record ReminderRequest(@NotNull UUID toUserId, UUID groupId) {}

    @PostMapping
    public ReminderService.Sent send(@Valid @RequestBody ReminderRequest r) {
        return reminders.remind(CurrentUser.id(), r.toUserId(), r.groupId());
    }
}
