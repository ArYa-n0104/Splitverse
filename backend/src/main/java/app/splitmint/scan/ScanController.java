package app.splitmint.scan;

import app.splitmint.security.CurrentUser;
import java.io.IOException;
import java.util.Map;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/api/receipts")
public class ScanController {
    private final ScanService scans;

    public ScanController(ScanService scans) { this.scans = scans; }

    @PostMapping(value = "/scan", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ReceiptParser.Result scan(@RequestParam("file") MultipartFile file) throws IOException {
        if (file.getSize() > app.splitmint.expenses.ReceiptStorage.MAX_BYTES)
            throw new app.splitmint.common.ApiException(org.springframework.http.HttpStatus.CONTENT_TOO_LARGE, "file_too_large", "Files can be at most 5 MB");
        return scans.scan(CurrentUser.id(), file.getBytes());
    }

    @GetMapping("/scan/status")
    public Map<String, Boolean> status() { return Map.of("enabled", scans.enabled()); }
}
