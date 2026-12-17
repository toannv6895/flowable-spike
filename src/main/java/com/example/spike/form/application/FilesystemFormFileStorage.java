package com.example.spike.form.application;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;

/** Form file bytes on the local filesystem (default, local dev). */
public class FilesystemFormFileStorage implements FormFileStorage {

    private final Path directory;

    public FilesystemFormFileStorage(String directory) {
        this.directory = Path.of(directory).toAbsolutePath().normalize();
    }

    @Override
    public void put(String storageName, InputStream content, long size, String contentType)
            throws IOException {
        Files.createDirectories(directory);
        Files.copy(content, resolve(storageName));
    }

    @Override
    public Optional<InputStream> open(String storageName) throws IOException {
        Path path = resolve(storageName);
        if (!path.startsWith(directory) || !Files.isRegularFile(path)) {
            return Optional.empty();
        }
        return Optional.of(Files.newInputStream(path));
    }

    @Override
    public void delete(String storageName) throws IOException {
        Path path = resolve(storageName);
        if (path.startsWith(directory)) {
            Files.deleteIfExists(path);
        }
    }

    private Path resolve(String storageName) {
        return directory.resolve(storageName).normalize();
    }
}
