package com.example.spike;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import com.example.spike.content.infrastructure.storage.S3ContentFileStorage;
import org.junit.jupiter.api.Test;
import software.amazon.awssdk.core.ResponseInputStream;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest;
import software.amazon.awssdk.services.s3.model.DeleteObjectResponse;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectResponse;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.model.PutObjectResponse;

/**
 * S3 form-file storage against an in-memory fake S3Client seam: key prefix,
 * bucket, content round-trip, missing key and delete semantics. Real S3 is
 * verified after the infra apply (no AWS resources exist yet).
 */
class S3ContentFileStorageTest {

    private final Map<String, byte[]> objects = new ConcurrentHashMap<>();
    private String lastBucket;

    private S3Client fakeClient() {
        return (S3Client) Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[] {S3Client.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "putObject" -> {
                        PutObjectRequest request = (PutObjectRequest) args[0];
                        lastBucket = request.bucket();
                        objects.put(request.key(),
                                ((RequestBody) args[1]).contentStreamProvider()
                                        .newStream().readAllBytes());
                        yield PutObjectResponse.builder().build();
                    }
                    case "getObject" -> {
                        GetObjectRequest request = (GetObjectRequest) args[0];
                        byte[] bytes = objects.get(request.key());
                        if (bytes == null) {
                            throw NoSuchKeyException.builder().build();
                        }
                        yield new ResponseInputStream<>(
                                GetObjectResponse.builder().build(),
                                new ByteArrayInputStream(bytes));
                    }
                    case "deleteObject" -> {
                        objects.remove(((DeleteObjectRequest) args[0]).key());
                        yield DeleteObjectResponse.builder().build();
                    }
                    case "close" -> null;
                    case "toString" -> "fake-s3";
                    default -> throw new UnsupportedOperationException(method.getName());
                });
    }

    @Test
    void putOpenDeleteRoundTripWithPrefix() throws Exception {
        var storage = new S3ContentFileStorage(fakeClient(), "form-bucket", "form-files");
        byte[] content = "hello s3".getBytes(StandardCharsets.UTF_8);

        storage.put("abc.pdf", new ByteArrayInputStream(content), content.length,
                "application/pdf");
        assertEquals("form-bucket", lastBucket);
        assertTrue(objects.containsKey("form-files/abc.pdf"));

        try (var in = storage.open("abc.pdf").orElseThrow()) {
            assertArrayEquals(content, in.readAllBytes());
        }

        storage.delete("abc.pdf");
        assertTrue(storage.open("abc.pdf").isEmpty());
        // Deleting missing bytes is a no-op, same as filesystem storage.
        storage.delete("abc.pdf");
    }
}
