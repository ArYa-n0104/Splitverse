package app.splitmint.storage;

import java.io.IOException;

/** Where receipt bytes live. Keys are random UUIDs chosen by the app, never by a user. */
public interface BlobStore {
    void put(String key, byte[] data, String contentType) throws IOException;

    /** @throws java.io.FileNotFoundException when the key doesn't exist */
    byte[] get(String key) throws IOException;

    void delete(String key) throws IOException;

    String kind();

    static void checkKey(String key) {
        if (key == null || !key.matches("[0-9a-f-]{36}")) throw new IllegalArgumentException("bad key");
    }
}
