package app.splitmint.storage;

import java.io.FileNotFoundException;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;

/** Files in a folder outside the web root. Fine for one server; use S3 storage for several. */
public class FileBlobStore implements BlobStore {
    private final Path dir;

    public FileBlobStore(String dir) throws IOException {
        this.dir = Path.of(dir).toAbsolutePath().normalize();
        Files.createDirectories(this.dir);
    }

    @Override public void put(String key, byte[] data, String contentType) throws IOException { Files.write(resolve(key), data); }

    @Override public byte[] get(String key) throws IOException {
        try {
            return Files.readAllBytes(resolve(key));
        } catch (NoSuchFileException e) {
            throw new FileNotFoundException(key);
        }
    }

    @Override public void delete(String key) throws IOException { Files.deleteIfExists(resolve(key)); }

    @Override public String kind() { return "file"; }

    private Path resolve(String key) {
        BlobStore.checkKey(key);
        Path p = dir.resolve(key).normalize();
        if (!p.startsWith(dir)) throw new IllegalArgumentException("path escape");
        return p;
    }
}
