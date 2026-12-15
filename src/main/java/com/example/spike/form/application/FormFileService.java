package com.example.spike.form.application;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import com.example.spike.form.domain.ErrorCodes;
import com.example.spike.form.domain.FormDefaults;
import com.example.spike.form.domain.FormException;
import com.example.spike.form.domain.ProblemIds;
import com.example.spike.form.infrastructure.persistence.FormFileEntity;
import com.example.spike.form.infrastructure.persistence.FormFileRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

/**
 * Real form file storage: bytes on the filesystem under
 * {@code spike.form.files.directory} (default {@code ./data/form-files},
 * git-ignored, never committed), metadata in {@code form_file} with
 * tenant/actor. Uploads are capped by
 * {@code spike.form.files.max-size-bytes} (default 10 MB) and an extension
 * allowlist ({@code spike.form.files.allowed-extensions}); violations return
 * a stable problemId. Downloads, listing and deletion are tenant-checked
 * (other tenant = 404, same as an unknown file). The stored file name is
 * generated, never derived from the client name.
 */
@Service
public class FormFileService {

    /** Upload result returned to the client; fileId goes into form variables. */
    public record StoredFile(String fileId, String name, long size, String contentType) {
    }

    /** Download payload: metadata plus the resolved on-disk path. */
    public record DownloadedFile(String name, String contentType, long size, Path path) {
    }

    private final FormFileRepository repository;
    private final Path directory;
    private final long maxSizeBytes;
    private final Set<String> allowedExtensions;

    public FormFileService(FormFileRepository repository,
                           @Value("${" + FormDefaults.FILE_DIRECTORY_PROPERTY + ":"
                                   + FormDefaults.DEFAULT_FILE_DIRECTORY + "}") String directory,
                           @Value("${" + FormDefaults.FILE_MAX_SIZE_PROPERTY + ":"
                                   + FormDefaults.DEFAULT_FILE_MAX_SIZE_BYTES + "}") long maxSizeBytes,
                           @Value("${" + FormDefaults.FILE_ALLOWED_EXTENSIONS_PROPERTY + ":"
                                   + FormDefaults.DEFAULT_FILE_ALLOWED_EXTENSIONS + "}")
                           String allowedExtensions) {
        this.repository = repository;
        this.directory = Path.of(directory).toAbsolutePath().normalize();
        this.maxSizeBytes = maxSizeBytes;
        this.allowedExtensions = Stream.of(allowedExtensions.split(","))
                .map(e -> e.trim().toLowerCase(Locale.ROOT).replaceFirst("^\\.", ""))
                .filter(e -> !e.isBlank())
                .collect(Collectors.toUnmodifiableSet());
    }

    @Transactional
    public StoredFile store(String tenantId, MultipartFile file, String actor) {
        if (file == null || file.isEmpty()) {
            throw new FormException(ErrorCodes.FILE_INVALID, 400, ProblemIds.FILE_EMPTY,
                    "Uploaded file is empty");
        }
        if (file.getSize() > maxSizeBytes) {
            throw new FormException(ErrorCodes.FILE_INVALID, 413, ProblemIds.FILE_TOO_LARGE,
                    "File exceeds the maximum size of " + maxSizeBytes + " bytes");
        }
        String originalName = sanitizeName(file.getOriginalFilename());
        String extension = extensionOf(originalName);
        if (extension == null || !allowedExtensions.contains(extension)) {
            throw new FormException(ErrorCodes.FILE_INVALID, 400, ProblemIds.FILE_TYPE_NOT_ALLOWED,
                    "File type ." + extension + " is not allowed; allowed: "
                            + String.join(",", allowedExtensions.stream().sorted().toList()));
        }
        String tenant = tenantId == null || tenantId.isBlank() ? FormDefaults.DEFAULT_TENANT : tenantId;
        String fileId = UUID.randomUUID().toString();
        String storageName = fileId + "." + extension;
        Path target = directory.resolve(storageName);
        try {
            Files.createDirectories(directory);
            try (InputStream in = file.getInputStream()) {
                Files.copy(in, target);
            }
        } catch (IOException e) {
            throw new FormException(ErrorCodes.FILE_INVALID, 500,
                    "File cannot be stored: " + e.getMessage());
        }
        String contentType = file.getContentType() == null || file.getContentType().isBlank()
                ? "application/octet-stream" : file.getContentType();
        String effectiveActor = actor == null || actor.isBlank() ? FormDefaults.SYSTEM_ACTOR : actor;
        repository.save(new FormFileEntity(fileId, tenant, originalName, contentType, file.getSize(),
                storageName, effectiveActor, Instant.now()));
        return new StoredFile(fileId, originalName, file.getSize(), contentType);
    }

    /** Metadata of the tenant's files, newest first. Bytes stay on disk. */
    public Map<String, Object> list(String tenantId) {
        String tenant = effectiveTenant(tenantId);
        List<Map<String, Object>> items = repository
                .findByTenantIdOrderByCreatedAtDescFileIdDesc(tenant).stream()
                .map(this::toView)
                .toList();
        return Map.of("items", items);
    }

    /**
     * Delete a file's bytes and metadata. Another tenant's file and an
     * unknown file are both 404. Missing bytes (orphaned metadata) still
     * delete cleanly; a filesystem failure keeps the metadata so the
     * delete can be retried.
     */
    @Transactional
    public void delete(String tenantId, String fileId) {
        FormFileEntity entity = required(effectiveTenant(tenantId), fileId);
        Path path = directory.resolve(entity.getStorageName()).normalize();
        if (path.startsWith(directory)) {
            try {
                Files.deleteIfExists(path);
            } catch (IOException e) {
                throw new FormException(ErrorCodes.FILE_INVALID, 500,
                        "File cannot be deleted: " + e.getMessage());
            }
        }
        repository.delete(entity);
    }

    public DownloadedFile download(String tenantId, String fileId) {
        FormFileEntity entity = required(effectiveTenant(tenantId), fileId);
        Path path = directory.resolve(entity.getStorageName()).normalize();
        if (!path.startsWith(directory) || !Files.isRegularFile(path)) {
            throw new FormException(ErrorCodes.FILE_NOT_FOUND, 404, ProblemIds.FILE_NOT_FOUND,
                    "File " + fileId + " not found");
        }
        return new DownloadedFile(entity.getName(), entity.getContentType(), entity.getSize(), path);
    }

    private FormFileEntity required(String tenant, String fileId) {
        return repository.findByFileIdAndTenantId(fileId, tenant)
                .orElseThrow(() -> new FormException(ErrorCodes.FILE_NOT_FOUND, 404,
                        ProblemIds.FILE_NOT_FOUND, "File " + fileId + " not found"));
    }

    private Map<String, Object> toView(FormFileEntity entity) {
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("fileId", entity.getFileId());
        item.put("name", entity.getName());
        item.put("size", entity.getSize());
        item.put("contentType", entity.getContentType());
        item.put("actor", entity.getActor());
        item.put("tenantId", entity.getTenantId());
        item.put("createdAt", entity.getCreatedAt().toString());
        return item;
    }

    private String effectiveTenant(String tenantId) {
        return tenantId == null || tenantId.isBlank() ? FormDefaults.DEFAULT_TENANT : tenantId;
    }

    /** Strip any client-supplied path; keep a plain display name. */
    private String sanitizeName(String originalFilename) {
        if (originalFilename == null || originalFilename.isBlank()) {
            return "file";
        }
        String name = originalFilename.replace('\\', '/');
        name = name.substring(name.lastIndexOf('/') + 1).trim();
        return name.isBlank() ? "file" : name;
    }

    private String extensionOf(String name) {
        int dot = name.lastIndexOf('.');
        if (dot <= 0 || dot == name.length() - 1) {
            return null;
        }
        return name.substring(dot + 1).toLowerCase(Locale.ROOT);
    }
}
