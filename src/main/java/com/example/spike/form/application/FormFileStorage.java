package com.example.spike.form.application;

import java.io.IOException;
import java.io.InputStream;
import java.util.Optional;

/**
 * Byte storage for form file uploads. Metadata lives in {@code form_file};
 * implementations only move bytes under a generated storage name.
 * Filesystem is the default (local dev); S3 is selected on AWS with
 * {@code spike.form.files.storage=s3}.
 */
public interface FormFileStorage {

    void put(String storageName, InputStream content, long size, String contentType)
            throws IOException;

    /** Empty when the bytes are missing (orphaned metadata). */
    Optional<InputStream> open(String storageName) throws IOException;

    /** Missing bytes delete cleanly; real failures surface as IOException. */
    void delete(String storageName) throws IOException;
}
