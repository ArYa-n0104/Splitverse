package app.splitmint.insights;

import app.splitmint.security.CurrentUser;
import java.util.UUID;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/insights")
public class InsightsController {
    private final InsightsService insights;

    public InsightsController(InsightsService insights) { this.insights = insights; }

    @GetMapping
    public InsightsService.Insights get(@RequestParam(required = false) UUID groupId,
                                        @RequestParam(required = false) String currency,
                                        @RequestParam(defaultValue = "6") int months) {
        UUID me = CurrentUser.id();
        return groupId == null ? insights.forMe(me, currency, months) : insights.forGroup(me, groupId, currency, months);
    }
}
