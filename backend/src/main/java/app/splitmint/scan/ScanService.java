package app.splitmint.scan;

import app.splitmint.common.ApiException;
import app.splitmint.expenses.FileSniffer;
import app.splitmint.expenses.ReceiptStorage;
import app.splitmint.security.RateLimiter;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.time.Duration;
import java.time.LocalDate;
import java.util.UUID;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

/**
 * Reads a photo of a bill and returns a draft expense. OCR is CPU-heavy, so at most two scans run
 * at once on an instance and each person gets 15 scans per 10 minutes. The photo is not kept:
 * the browser attaches it to the expense after saving, through the normal receipt upload.
 */
@Service
public class ScanService {
    static final int CONCURRENT = 2, PER_USER = 15;
    private static final Logger log = LoggerFactory.getLogger(ScanService.class);
    private final TesseractOcr ocr;
    private final RateLimiter limiter;
    private final Semaphore slots = new Semaphore(CONCURRENT);

    public ScanService(TesseractOcr ocr, RateLimiter limiter) {
        this.ocr = ocr;
        this.limiter = limiter;
    }

    public boolean enabled() { return ocr.available(); }

    public ReceiptParser.Result scan(UUID me, byte[] data) {
        if (!ocr.available())
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "scan_unavailable", "Receipt scanning isn't set up on this server");
        if (data.length == 0) throw ApiException.badRequest("empty_file", "That file is empty");
        if (data.length > ReceiptStorage.MAX_BYTES) throw new ApiException(HttpStatus.CONTENT_TOO_LARGE, "file_too_large", "Files can be at most 5 MB");
        String type = FileSniffer.detect(data).orElse("");
        if (!type.startsWith("image/"))
            throw new ApiException(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "unsupported_file",
                    "Scanning works with photos (JPEG or PNG). You can still attach a PDF to the expense.");
        if (limiter.tryConsume("scan:" + me, PER_USER, Duration.ofMinutes(10)) > 0)
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "scan_limit", "You've scanned a lot of receipts just now. Try again in a few minutes.");
        BufferedImage img = ReceiptStorage.decodeImage(data);
        boolean got = false;
        try {
            got = slots.tryAcquire(10, TimeUnit.SECONDS);
            if (!got) throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "scan_busy", "Scanning is busy right now. Try again in a moment.");
            String text = ocr.read(img);
            return ReceiptParser.parse(text, LocalDate.now());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "scan_failed", "Scanning stopped. Try again.");
        } catch (IOException e) {
            log.warn("OCR failed: {}", e.toString());
            throw new ApiException(HttpStatus.UNPROCESSABLE_CONTENT, "scan_failed", "That photo couldn't be read. Try a sharper, straight-on picture.");
        } finally {
            if (got) slots.release();
        }
    }
}
