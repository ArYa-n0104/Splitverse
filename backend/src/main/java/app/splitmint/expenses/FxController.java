package app.splitmint.expenses;

import java.time.LocalDate;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** The rate trip mode suggests; the person can always type their own. Signed-in only. */
@RestController
public class FxController {
    private final FxService fx;

    public FxController(FxService fx) { this.fx = fx; }

    @GetMapping("/api/fx")
    public FxService.Rate rate(@RequestParam String from, @RequestParam String to,
                               @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
        return fx.rate(from, to, date);
    }
}
