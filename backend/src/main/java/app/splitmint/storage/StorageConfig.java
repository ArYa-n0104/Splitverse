package app.splitmint.storage;

import app.splitmint.config.AppProperties;
import java.io.IOException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Where receipts go. RECEIPT_STORAGE=database keeps them in Postgres (for free hosts with no lasting disk).
 * Otherwise S3_BUCKET set means bucket storage, and with neither, files go to UPLOAD_DIR on disk.
 */
@Configuration
public class StorageConfig {
    @Bean
    BlobStore blobStore(AppProperties props, JdbcClient jdbc,
                        @Value("${splitmint.receipts.storage:auto}") String storage,
                        @Value("${splitmint.receipts.max-total-mb:300}") long maxTotalMb,
                        @Value("${splitmint.s3.bucket:}") String bucket,
                        @Value("${splitmint.s3.endpoint:}") String endpoint,
                        @Value("${splitmint.s3.region:}") String region,
                        @Value("${splitmint.s3.access-key:}") String accessKey,
                        @Value("${splitmint.s3.secret-key:}") String secretKey,
                        @Value("${splitmint.s3.path-style:false}") boolean pathStyle,
                        @Value("${splitmint.s3.encrypt:true}") boolean encrypt,
                        @Value("${splitmint.s3.create-bucket:false}") boolean createBucket) throws IOException {
        String kind = storage == null ? "auto" : storage.trim().toLowerCase();
        if (kind.equals("database")) return new DbBlobStore(jdbc, maxTotalMb * 1024 * 1024);
        if (kind.equals("s3") || (kind.equals("auto") && bucket != null && !bucket.isBlank()))
            return new S3BlobStore(endpoint, region, bucket, accessKey, secretKey, pathStyle, encrypt, createBucket);
        if (kind.equals("file") || kind.equals("auto")) return new FileBlobStore(props.uploadDir());
        throw new IllegalStateException("RECEIPT_STORAGE must be auto, file, s3 or database");
    }
}
