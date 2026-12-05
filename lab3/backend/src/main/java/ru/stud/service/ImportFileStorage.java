package ru.stud.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.core.checksums.RequestChecksumCalculation;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;

import jakarta.annotation.PreDestroy;
import java.net.URI;
import java.time.Duration;

@Component
public class ImportFileStorage {
    private final S3Client client;
    private final String bucket;

    public ImportFileStorage(
            @Value("${imports.s3.endpoint:http://127.0.0.1:9000}") URI endpoint,
            @Value("${imports.s3.bucket:lab3-imports}") String bucket,
            @Value("${RUSTFS_ACCESS_KEY:}") String accessKey,
            @Value("${RUSTFS_SECRET_KEY:}") String secretKey) {
        this.bucket = bucket;
        client = S3Client.builder()
                .endpointOverride(endpoint)
                .region(Region.US_EAST_1)
                .forcePathStyle(true)
                .requestChecksumCalculation(RequestChecksumCalculation.WHEN_REQUIRED)
                .overrideConfiguration(config -> config.apiCallTimeout(Duration.ofSeconds(8)))
                .credentialsProvider(() -> {
                    if (accessKey.isBlank() || secretKey.isBlank()) {
                        throw new IllegalStateException("Задайте RUSTFS_ACCESS_KEY и RUSTFS_SECRET_KEY");
                    }
                    return AwsBasicCredentials.create(accessKey, secretKey);
                })
                .build();
    }

    public void upload(String key, byte[] bytes) {
        client.putObject(request -> request.bucket(bucket).key(key).contentType("application/json"),
                RequestBody.fromBytes(bytes));
    }

    public byte[] download(String key) {
        return client.getObjectAsBytes(request -> request.bucket(bucket).key(key)).asByteArray();
    }

    public boolean exists(String key) {
        try {
            client.headObject(request -> request.bucket(bucket).key(key));
            return true;
        } catch (software.amazon.awssdk.services.s3.model.S3Exception ex) {
            if (ex.statusCode() == 404) {
                return false;
            }
            throw ex;
        }
    }

    public void copy(String sourceKey, String destinationKey) {
        client.copyObject(request -> request.sourceBucket(bucket).sourceKey(sourceKey)
                .destinationBucket(bucket).destinationKey(destinationKey));
    }

    public void delete(String key) {
        client.deleteObject(request -> request.bucket(bucket).key(key));
    }

    @PreDestroy
    public void close() {
        client.close();
    }
}
