package app.splitmint.demo;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.util.Map;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class DemoController {
    private final DemoService demo;

    public DemoController(DemoService demo) { this.demo = demo; }

    @GetMapping("/api/meta/demo")
    public Map<String, Boolean> enabled() { return Map.of("enabled", demo.enabled()); }

    /** "Try it without signing up": makes a private demo world and signs this browser into it. */
    @PostMapping("/api/auth/demo")
    public ResponseEntity<Void> start(HttpServletRequest req, HttpServletResponse res) {
        demo.start(req, res);
        return ResponseEntity.noContent().build();
    }
}
