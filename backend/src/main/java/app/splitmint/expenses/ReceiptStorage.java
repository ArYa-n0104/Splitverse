package app.splitmint.expenses;

import app.splitmint.common.ApiException;
import app.splitmint.common.Tokens;
import app.splitmint.storage.BlobStore;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.FileNotFoundException;
import java.util.Iterator;
import java.util.UUID;
import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

/**
 * Stores receipts under random names in a {@link BlobStore} (a private folder or a private bucket). Images are decoded and re-encoded,
 * which throws away EXIF data (including GPS location) and anything smuggled after the pixels.
 */
@Component
public class ReceiptStorage {
    public static final long MAX_BYTES = 5L * 1024 * 1024;
    private static final int MAX_PIXELS_SIDE = 8000;
    private static final Logger log = LoggerFactory.getLogger(ReceiptStorage.class);
    private final BlobStore blobs;
    private final int maxImageSide;

    public ReceiptStorage(BlobStore blobs) { this(blobs, 0); }

    /** @param maxImageSide when above 0, larger photos are scaled down to this many pixels on the long side (saves space on small free databases) */
    @org.springframework.beans.factory.annotation.Autowired
    public ReceiptStorage(BlobStore blobs, @org.springframework.beans.factory.annotation.Value("${splitmint.receipts.max-image-side:0}") int maxImageSide) {
        this.blobs = blobs;
        this.maxImageSide = maxImageSide;
    }

    public record Stored(String storageKey, String contentType, long size, String sha256) {}

    public Stored store(byte[] data) {
        if (data.length == 0) throw ApiException.badRequest("empty_file", "That file is empty");
        if (data.length > MAX_BYTES) throw new ApiException(HttpStatus.CONTENT_TOO_LARGE, "file_too_large", "Files can be at most 5 MB");
        String type = FileSniffer.detect(data).orElseThrow(() ->
                new ApiException(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "unsupported_file", "Upload a JPEG, PNG or PDF"));
        byte[] clean = type.startsWith("image/") ? reencode(data, type.equals("image/png") ? "png" : "jpg", maxImageSide) : data;
        String key = UUID.randomUUID().toString();
        try {
            blobs.put(key, clean, type);
        } catch (app.splitmint.storage.DbBlobStore.StorageFullException e) {
            throw new ApiException(HttpStatus.INSUFFICIENT_STORAGE, "storage_full",
                    "Receipt space on this server is full. You can still add expenses without a receipt.");
        } catch (IOException e) {
            throw new IllegalStateException("could not store receipt", e);
        }
        return new Stored(key, type, clean.length, Tokens.sha256Hex(clean));
    }

    public byte[] read(String key) {
        try {
            return blobs.get(key);
        } catch (FileNotFoundException e) {
            throw ApiException.notFound("Receipt");
        } catch (IOException e) {
            throw new IllegalStateException("could not read receipt", e);
        }
    }

    public void delete(String key) {
        try {
            blobs.delete(key);
        } catch (IOException e) {
            // an orphaned object is harmless; it is never served without a database row
            log.warn("could not delete receipt object: {}", e.toString());
        }
    }

    /** Decodes an image after checking its declared size, so a tiny file claiming 100k x 100k pixels can't exhaust memory. */
    public static BufferedImage decodeImage(byte[] data) {
        try (ImageInputStream in = ImageIO.createImageInputStream(new ByteArrayInputStream(data))) {
            Iterator<ImageReader> readers = ImageIO.getImageReaders(in);
            if (!readers.hasNext()) throw badImage();
            ImageReader r = readers.next();
            try {
                r.setInput(in, true, true);
                if (r.getWidth(0) > MAX_PIXELS_SIDE || r.getHeight(0) > MAX_PIXELS_SIDE) throw badImage();
                return r.read(0);
            } finally {
                r.dispose();
            }
        } catch (IOException | RuntimeException e) {
            if (e instanceof ApiException a) throw a;
            throw badImage();
        }
    }

    private static byte[] reencode(byte[] data, String format, int maxSide) {
        BufferedImage img = decodeImage(data);
        try {
            if (maxSide > 0 && Math.max(img.getWidth(), img.getHeight()) > maxSide) img = shrink(img, maxSide);
            if ("jpg".equals(format) && img.getColorModel().hasAlpha()) {
                BufferedImage rgb = new BufferedImage(img.getWidth(), img.getHeight(), BufferedImage.TYPE_INT_RGB);
                rgb.getGraphics().drawImage(img, 0, 0, null);
                img = rgb;
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            if (!ImageIO.write(img, format, out)) throw badImage();
            return out.toByteArray();
        } catch (IOException | RuntimeException e) {
            if (e instanceof ApiException a) throw a;
            throw badImage();
        }
    }

    private static BufferedImage shrink(BufferedImage src, int maxSide) {
        double scale = (double) maxSide / Math.max(src.getWidth(), src.getHeight());
        int w = Math.max(1, (int) Math.round(src.getWidth() * scale)), h = Math.max(1, (int) Math.round(src.getHeight() * scale));
        int type = src.getColorModel().hasAlpha() ? BufferedImage.TYPE_INT_ARGB : BufferedImage.TYPE_INT_RGB;
        BufferedImage out = new BufferedImage(w, h, type);
        java.awt.Graphics2D g = out.createGraphics();
        g.setRenderingHint(java.awt.RenderingHints.KEY_INTERPOLATION, java.awt.RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        g.setRenderingHint(java.awt.RenderingHints.KEY_RENDERING, java.awt.RenderingHints.VALUE_RENDER_QUALITY);
        g.drawImage(src, 0, 0, w, h, null);
        g.dispose();
        return out;
    }

    private static ApiException badImage() {
        return new ApiException(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "unsupported_file", "That image couldn't be read. Try a JPEG or PNG under 8000 pixels wide.");
    }
}
