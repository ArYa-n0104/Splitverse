package app.splitmint.storage;

import java.io.FileNotFoundException;
import java.io.IOException;
import java.net.URI;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.DefaultCredentialsProvider;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.core.exception.SdkException;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.NoSuchBucketException;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;
import software.amazon.awssdk.services.s3.model.ServerSideEncryption;

/**
 * Receipts in an S3-compatible bucket. The bucket stays private: the browser never gets a bucket
 * URL. The app reads the object and serves it itself, after its own access check, with the same
 * safe headers as file storage. Objects are written with server-side encryption where the server
 * supports it.
 */
public class S3BlobStore implements BlobStore, AutoCloseable {
    private final S3Client s3;
    private final String bucket, prefix;
    private final boolean encrypt;

    public S3BlobStore(String endpoint, String region, String bucket, String accessKey, String secretKey,
                       boolean pathStyle, boolean encrypt, boolean createBucket) {
        var b = S3Client.builder()
                .httpClient(UrlConnectionHttpClient.create())
                .region(Region.of(region == null || region.isBlank() ? "us-east-1" : region))
                .forcePathStyle(pathStyle)
                .credentialsProvider(accessKey == null || accessKey.isBlank()
                        ? DefaultCredentialsProvider.builder().build()
                        : StaticCredentialsProvider.create(AwsBasicCredentials.create(accessKey, secretKey)));
        if (endpoint != null && !endpoint.isBlank()) b.endpointOverride(URI.create(endpoint));
        this.s3 = b.build();
        this.bucket = bucket;
        this.prefix = "receipts/";
        this.encrypt = encrypt;
        if (createBucket) {
            // Local stacks only (compose sets S3_CREATE_BUCKET); in production the bucket is made once, private, outside the app.
            try {
                s3.headBucket(r -> r.bucket(bucket));
            } catch (NoSuchBucketException e) {
                s3.createBucket(r -> r.bucket(bucket));
            }
        }
    }

    @Override public void put(String key, byte[] data, String contentType) throws IOException {
        BlobStore.checkKey(key);
        try {
            s3.putObject(r -> {
                r.bucket(bucket).key(prefix + key).contentType(contentType);
                if (encrypt) r.serverSideEncryption(ServerSideEncryption.AES256);
            }, RequestBody.fromBytes(data));
        } catch (SdkException e) {
            throw new IOException("S3 put failed", e);
        }
    }

    @Override public byte[] get(String key) throws IOException {
        BlobStore.checkKey(key);
        try {
            return s3.getObjectAsBytes(r -> r.bucket(bucket).key(prefix + key)).asByteArray();
        } catch (NoSuchKeyException e) {
            throw new FileNotFoundException(key);
        } catch (SdkException e) {
            throw new IOException("S3 get failed", e);
        }
    }

    @Override public void delete(String key) throws IOException {
        BlobStore.checkKey(key);
        try {
            s3.deleteObject(r -> r.bucket(bucket).key(prefix + key));
        } catch (SdkException e) {
            throw new IOException("S3 delete failed", e);
        }
    }

    @Override public String kind() { return "s3"; }

    @Override public void close() { s3.close(); }
}
