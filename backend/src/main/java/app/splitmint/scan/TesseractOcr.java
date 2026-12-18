package app.splitmint.scan;

import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.List;
import java.util.concurrent.TimeUnit;
import javax.imageio.ImageIO;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Runs the Tesseract OCR program on this machine. Nothing leaves the server and no paid API is
 * involved. The program runs with a fixed argument list (no shell), one CPU thread, a time limit
 * and a cap on how much output is read; the image is a PNG we wrote ourselves after decoding
 * and re-encoding the upload, never the uploaded bytes.
 */
@Component
public class TesseractOcr {
    static final int MAX_OUTPUT = 64 * 1024, TARGET_LONG_SIDE = 2000;
    private static final Logger log = LoggerFactory.getLogger(TesseractOcr.class);
    private final String binary;
    private final boolean available;
    private final int timeoutSeconds;

    public TesseractOcr(@Value("${splitmint.ocr.tesseract-path:tesseract}") String binary) { this(binary, true, 20); }

    /** @param enabled false switches scanning off (OCR_ENABLED=false); @param timeoutSeconds longer on slow shared CPUs */
    @org.springframework.beans.factory.annotation.Autowired
    public TesseractOcr(@Value("${splitmint.ocr.tesseract-path:tesseract}") String binary,
                        @Value("${splitmint.ocr.enabled:true}") boolean enabled,
                        @Value("${splitmint.ocr.timeout-seconds:20}") int timeoutSeconds) {
        this.binary = binary;
        this.timeoutSeconds = timeoutSeconds;
        this.available = enabled && probe(binary);
        if (!enabled) { log.info("Receipt scanning is switched off (OCR_ENABLED=false)"); return; }
        if (!available) log.warn("Tesseract not found at '{}': receipt scanning is switched off", binary);
    }

    public boolean available() { return available; }

    public String read(BufferedImage source) throws IOException, InterruptedException {
        Path dir = Files.createTempDirectory("splitmint-ocr", PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------")));
        Path png = dir.resolve("receipt.png");
        try {
            ImageIO.write(prepare(source), "png", png.toFile());
            ProcessBuilder pb = new ProcessBuilder(List.of(binary, png.toString(), "stdout", "-l", "eng", "--psm", "4"))
                    .redirectError(ProcessBuilder.Redirect.DISCARD)
                    .directory(dir.toFile());
            pb.environment().put("OMP_THREAD_LIMIT", "1");
            Process p = pb.start();
            try (InputStream out = p.getInputStream()) {
                byte[] text = readCapped(out);
                if (!p.waitFor(timeoutSeconds, TimeUnit.SECONDS)) throw new IOException("OCR timed out");
                if (p.exitValue() != 0) throw new IOException("OCR failed with exit code " + p.exitValue());
                return new String(text, StandardCharsets.UTF_8);
            } finally {
                p.destroyForcibly();
            }
        } finally {
            Files.deleteIfExists(png);
            Files.deleteIfExists(dir);
        }
    }

    /** Grayscale, scaled so text is a size Tesseract reads well (very small photos are enlarged). */
    static BufferedImage prepare(BufferedImage src) {
        int w = src.getWidth(), h = src.getHeight();
        double scale = (double) TARGET_LONG_SIDE / Math.max(w, h);
        if (scale > 1 && scale < 1.2) scale = 1;    // close enough; don't blur for nothing
        if (scale > 3) scale = 3;
        int nw = Math.max(1, (int) Math.round(w * scale)), nh = Math.max(1, (int) Math.round(h * scale));
        BufferedImage out = new BufferedImage(nw, nh, BufferedImage.TYPE_BYTE_GRAY);
        Graphics2D g = out.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
        g.drawImage(src, 0, 0, nw, nh, java.awt.Color.WHITE, null);
        g.dispose();
        return out;
    }

    private static byte[] readCapped(InputStream in) throws IOException {
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        byte[] chunk = new byte[8192];
        int n;
        while ((n = in.read(chunk)) > 0) {
            if (buf.size() < MAX_OUTPUT) buf.write(chunk, 0, Math.min(n, MAX_OUTPUT - buf.size()));
        }
        return buf.toByteArray();
    }

    private static boolean probe(String binary) {
        try {
            Process p = new ProcessBuilder(List.of(binary, "--version")).redirectErrorStream(true).start();
            p.getInputStream().readAllBytes();
            return p.waitFor(10, TimeUnit.SECONDS) && p.exitValue() == 0;
        } catch (IOException e) {
            return false;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }
}
