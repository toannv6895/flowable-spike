package com.example.spike.form.application;

import java.net.URI;

import com.example.spike.form.domain.FormDefaults;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.S3ClientBuilder;

/**
 * Selects the form file byte storage: filesystem by default (local dev),
 * S3 on AWS via {@code spike.form.files.storage=s3} with the bucket
 * Terraform injects as {@code FORM_FILES_S3_BUCKET}.
 */
@Configuration
public class FormFileStorageConfiguration {

    @Bean
    @ConditionalOnProperty(name = FormDefaults.FILE_STORAGE_PROPERTY,
            havingValue = FormDefaults.FILE_STORAGE_FILESYSTEM, matchIfMissing = true)
    public FormFileStorage filesystemFormFileStorage(
            @Value("${" + FormDefaults.FILE_DIRECTORY_PROPERTY + ":"
                    + FormDefaults.DEFAULT_FILE_DIRECTORY + "}") String directory) {
        return new FilesystemFormFileStorage(directory);
    }

    @Bean
    @ConditionalOnProperty(name = FormDefaults.FILE_STORAGE_PROPERTY,
            havingValue = FormDefaults.FILE_STORAGE_S3)
    public FormFileStorage s3FormFileStorage(
            @Value("${" + FormDefaults.FILE_S3_BUCKET_PROPERTY + ":}") String bucket,
            @Value("${" + FormDefaults.FILE_S3_PREFIX_PROPERTY + ":"
                    + FormDefaults.DEFAULT_FILE_S3_PREFIX + "}") String prefix,
            @Value("${" + FormDefaults.FILE_S3_REGION_PROPERTY + ":}") String region,
            @Value("${" + FormDefaults.FILE_S3_ENDPOINT_PROPERTY + ":}") String endpoint) {
        if (bucket == null || bucket.isBlank()) {
            throw new IllegalStateException(FormDefaults.FILE_STORAGE_PROPERTY + "=s3 requires "
                    + FormDefaults.FILE_S3_BUCKET_PROPERTY + " (FORM_FILES_S3_BUCKET)");
        }
        S3ClientBuilder builder = S3Client.builder();
        if (region != null && !region.isBlank()) {
            builder.region(Region.of(region.trim()));
        }
        if (endpoint != null && !endpoint.isBlank()) {
            // LocalStack / S3-compatible endpoint override for testing.
            builder.endpointOverride(URI.create(endpoint.trim()))
                    .forcePathStyle(true);
        }
        return new S3FormFileStorage(builder.build(), bucket.trim(), prefix);
    }
}
