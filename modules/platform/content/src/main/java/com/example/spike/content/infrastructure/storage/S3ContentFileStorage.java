package com.example.spike.content.infrastructure.storage;

import java.io.IOException;
import java.io.InputStream;
import java.util.Optional;

import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.model.S3Exception;

/**
 * Content file bytes in S3 (AWS deploy). Credentials come from the default
 * provider chain — on ECS that is the IAM task role; no keys in config.
 * The client is injected so tests can substitute a fake.
 */
public class S3ContentFileStorage implements ContentFileStorage {

    private final S3Client client;
    private final String bucket;
    private final String prefix;

    public S3ContentFileStorage(S3Client client, String bucket, String prefix) {
        this.client = client;
        this.bucket = bucket;
        this.prefix = prefix == null ? "" : prefix.replaceAll("^/+|/+$", "");
    }

    @Override
    public void put(String storageName, InputStream content, long size, String contentType)
            throws IOException {
        try {
            client.putObject(PutObjectRequest.builder()
                            .bucket(bucket)
                            .key(key(storageName))
                            .contentLength(size)
                            .contentType(contentType)
                            .build(),
                    RequestBody.fromInputStream(content, size));
        } catch (S3Exception e) {
            throw new IOException("S3 put failed: " + e.getMessage(), e);
        }
    }

    @Override
    public Optional<InputStream> open(String storageName) throws IOException {
        try {
            return Optional.of(client.getObject(GetObjectRequest.builder()
                    .bucket(bucket)
                    .key(key(storageName))
                    .build()));
        } catch (NoSuchKeyException e) {
            return Optional.empty();
        } catch (S3Exception e) {
            throw new IOException("S3 get failed: " + e.getMessage(), e);
        }
    }

    @Override
    public void delete(String storageName) throws IOException {
        try {
            client.deleteObject(DeleteObjectRequest.builder()
                    .bucket(bucket)
                    .key(key(storageName))
                    .build());
        } catch (S3Exception e) {
            throw new IOException("S3 delete failed: " + e.getMessage(), e);
        }
    }

    private String key(String storageName) {
        return prefix.isEmpty() ? storageName : prefix + "/" + storageName;
    }
}
