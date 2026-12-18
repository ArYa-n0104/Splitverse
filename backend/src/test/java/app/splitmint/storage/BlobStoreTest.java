package app.splitmint.storage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.FileNotFoundException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

/**
 * The same contract checked on disk storage and, when S3_TEST_ENDPOINT points at an S3-compatible
 * server (the compose file's SeaweedFS works), on bucket storage.
 */
class BlobStoreTest {
    static List<BlobStore> stores() throws Exception {
        List<BlobStore> list = new ArrayList<>();
        list.add(new FileBlobStore(Files.createTempDirectory("blobs").toString()));
        String endpoint = System.getenv("S3_TEST_ENDPOINT");
        if (endpoint != null && !endpoint.isBlank())
            list.add(new S3BlobStore(endpoint, "us-east-1", System.getenv().getOrDefault("S3_TEST_BUCKET", "splitmint-test"),
                    System.getenv().getOrDefault("S3_TEST_ACCESS_KEY", "splitmint"),
                    System.getenv().getOrDefault("S3_TEST_SECRET_KEY", "splitmint-secret"), true, false, true));
        return list;
    }

    @Test
    void storesReadsAndDeletes() throws Exception {
        for (BlobStore s : stores()) {
            String key = UUID.randomUUID().toString();
            byte[] data = ("receipt " + key).getBytes();
            s.put(key, data, "image/png");
            assertThat(s.get(key)).as(s.kind()).isEqualTo(data);
            s.delete(key);
            assertThatThrownBy(() -> s.get(key)).as(s.kind()).isInstanceOf(FileNotFoundException.class);
            s.delete(key); // deleting twice is fine
        }
    }

    @Test
    void keysThatCouldEscapeAreRefused() throws Exception {
        for (BlobStore s : stores())
            for (String bad : new String[] {"../../etc/passwd", "a/b", "", "receipts/../x"})
                assertThatThrownBy(() -> s.get(bad)).as(s.kind() + " " + bad).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void s3RunsOnlyWhenConfigured() throws Exception {
        Assumptions.assumeTrue(stores().size() > 1, "S3_TEST_ENDPOINT not set");
        assertThat(stores().get(1).kind()).isEqualTo("s3");
    }
}
