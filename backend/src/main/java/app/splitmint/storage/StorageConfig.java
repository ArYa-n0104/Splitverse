package app.splitmint.storage;

import app.splitmint.config.AppProperties;
import java.io.IOException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** S3_BUCKET set means bucket storage; otherwise receipts go to UPLOAD_DIR on disk. */
@Configuration
public class StorageConfig {
    @Bean
    BlobStore blobStore(AppProperties props,
                        @Value("${splitmint.s3.bucket:}") String bucket,
                        @Value("${splitmint.s3.endpoint:}") String endpoint,
                        @Value("${splitmint.s3.region:}") String region,
                        @Value("${splitmint.s3.access-key:}") String accessKey,
                        @Value("${splitmint.s3.secret-key:}") String secretKey,
                        @Value("${splitmint.s3.path-style:false}") boolean pathStyle,
                        @Value("${splitmint.s3.encrypt:true}") boolean encrypt,
                        @Value("${splitmint.s3.create-bucket:false}") boolean createBucket) throws IOException {
        if (bucket != null && !bucket.isBlank())
            return new S3BlobStore(endpoint, region, bucket, accessKey, secretKey, pathStyle, encrypt, createBucket);
        return new FileBlobStore(props.uploadDir());
    }
}
