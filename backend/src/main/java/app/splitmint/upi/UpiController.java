package app.splitmint.upi;

import app.splitmint.security.CurrentUser;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Size;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api")
public class UpiController {
    private final UpiService upi;

    public UpiController(UpiService upi) { this.upi = upi; }

    public record UpiRequest(@Size(max = 100) String upiId, @Size(max = 128) String password) {}

    @PutMapping("/me/upi")
    public Map<String, String> set(@Valid @RequestBody UpiRequest r, HttpServletRequest req) {
        Map<String, String> out = new HashMap<>();
        out.put("upiId", upi.setUpiId(CurrentUser.id(), r.upiId(), r.password(), req));
        return out;
    }

    @GetMapping("/upi/pay-link")
    public UpiService.PayLink payLink(@RequestParam UUID to, @RequestParam long amountMinor,
                                      @RequestParam(required = false) UUID groupId) {
        return upi.payLink(CurrentUser.id(), to, amountMinor, groupId);
    }
}
