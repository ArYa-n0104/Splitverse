package app.splitmint.balances;

import app.splitmint.security.CurrentUser;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/balances")
public class ExplainController {
    private final ExplainService explain;

    public ExplainController(ExplainService explain) { this.explain = explain; }

    @GetMapping("/explain")
    public ExplainService.Explanation explain(@RequestParam("with") UUID with, @RequestParam(required = false) UUID groupId) {
        return explain.explain(CurrentUser.id(), with, groupId);
    }
}
