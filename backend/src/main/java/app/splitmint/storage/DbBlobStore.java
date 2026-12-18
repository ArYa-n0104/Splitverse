package app.splitmint.storage;

import java.io.FileNotFoundException;
import java.io.IOException;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Receipts kept inside Postgres, for free hosts whose disk is wiped on every restart (Render's free
 * web service) and where a separate bucket would need a credit card. A total cap keeps receipts from
 * filling a small free database: past it, new receipts are refused with a clear message and
 * everything else keeps working.
 */
public class DbBlobStore implements BlobStore {
    private final JdbcClient jdbc;
    private final long maxTotalBytes;

    public DbBlobStore(JdbcClient jdbc, long maxTotalBytes) {
        this.jdbc = jdbc;
        this.maxTotalBytes = maxTotalBytes;
    }

    @Override public void put(String key, byte[] data, String contentType) throws IOException {
        BlobStore.checkKey(key);
        long used = jdbc.sql("SELECT COALESCE(SUM(size_bytes), 0) FROM receipt_blobs").query(Long.class).single();
        if (used + data.length > maxTotalBytes) throw new StorageFullException();
        jdbc.sql("INSERT INTO receipt_blobs(storage_key, content_type, size_bytes, data) VALUES (?, ?, ?, ?)")
                .params(UUID.fromString(key), contentType, data.length, data).update();
    }

    @Override public byte[] get(String key) throws IOException {
        BlobStore.checkKey(key);
        return jdbc.sql("SELECT data FROM receipt_blobs WHERE storage_key = ?").param(UUID.fromString(key))
                .query(byte[].class).optional().orElseThrow(() -> new FileNotFoundException(key));
    }

    @Override public void delete(String key) throws IOException {
        BlobStore.checkKey(key);
        jdbc.sql("DELETE FROM receipt_blobs WHERE storage_key = ?").param(UUID.fromString(key)).update();
    }

    @Override public String kind() { return "database"; }

    /** Thrown when the receipt space set by RECEIPTS_MAX_TOTAL_MB is used up. */
    public static class StorageFullException extends IOException {
        public StorageFullException() { super("receipt storage is full"); }
    }
}
