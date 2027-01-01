package com.example.spike.content.infrastructure.storage;

import java.net.URI;
import java.time.Duration;

import software.amazon.awssdk.core.client.config.ClientOverrideConfiguration;
import software.amazon.awssdk.core.retry.RetryPolicy;

import com.example.spike.content.api.ContentConstants;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.S3ClientBuilder;

/**
 * Selects the content file byte storage: filesystem by default (local dev),
 * S3 on AWS via {@code spike.form.files.storage=s3} with the bucket
 * Terraform injects as {@code FORM_FILES_S3_BUCKET}.
 */
@Configuration
public class ContentFileStorageConfiguration {

    @Bean
    @ConditionalOnProperty(name = ContentConstants.FILE_STORAGE_PROPERTY,
            havingValue = ContentConstants.FILE_STORAGE_FILESYSTEM, matchIfMissing = true)
    public ContentFileStorage filesystemFormFileStorage(
            @Value("${" + ContentConstants.FILE_DIRECTORY_PROPERTY + ":"
                    + ContentConstants.DEFAULT_FILE_DIRECTORY + "}") String directory) {
        return new FilesystemContentFileStorage(directory);
    }

    @Bean
    @ConditionalOnProperty(name = ContentConstants.FILE_STORAGE_PROPERTY,
            havingValue = ContentConstants.FILE_STORAGE_S3)
    public ContentFileStorage s3FormFileStorage(
            @Value("${" + ContentConstants.FILE_S3_BUCKET_PROPERTY + ":}") String bucket,
            @Value("${" + ContentConstants.FILE_S3_PREFIX_PROPERTY + ":"
                    + ContentConstants.DEFAULT_FILE_S3_PREFIX + "}") String prefix,
            @Value("${" + ContentConstants.FILE_S3_REGION_PROPERTY + ":}") String region,
            @Value("${" + ContentConstants.FILE_S3_ENDPOINT_PROPERTY + ":}") String endpoint) {
        if (bucket == null || bucket.isBlank()) {
            throw new IllegalStateException(ContentConstants.FILE_STORAGE_PROPERTY + "=s3 requires "
                    + ContentConstants.FILE_S3_BUCKET_PROPERTY + " (FORM_FILES_S3_BUCKET)");
        }
        // L76: explicit SDK deadline/retry instead of SDK defaults
        // (unbounded-feeling retries against a sick endpoint).
        S3ClientBuilder builder = S3Client.builder()
                .overrideConfiguration(ClientOverrideConfiguration.builder()
                        .apiCallTimeout(Duration.ofSeconds(30))
                        .apiCallAttemptTimeout(Duration.ofSeconds(10))
                        .retryPolicy(RetryPolicy.builder()
                                .numRetries(2).build())
                        .build());
        if (region != null && !region.isBlank()) {
            builder.region(Region.of(region.trim()));
        }
        if (endpoint != null && !endpoint.isBlank()) {
            // LocalStack / S3-compatible endpoint override for testing.
            builder.endpointOverride(URI.create(endpoint.trim()))
                    .forcePathStyle(true);
        }
        return new S3ContentFileStorage(builder.build(), bucket.trim(), prefix);
    }
}
