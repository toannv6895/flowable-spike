package com.example.spike.form.application;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.example.spike.content.application.ContentService;
import com.example.spike.content.application.LegacyContentMigrationService;
import com.example.spike.content.domain.ContentCaller;
import com.example.spike.content.domain.ContentConstants;
import com.example.spike.content.domain.ContentException;
import com.example.spike.content.infrastructure.persistence.ContentItemEntity;
import com.example.spike.form.domain.ErrorCodes;
import com.example.spike.form.domain.FormDefaults;
import com.example.spike.form.domain.FormException;
import com.example.spike.form.domain.ProblemIds;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

/**
 * Form file storage on top of the unified content store. The HTTP
 * contract is unchanged ({@code /api/forms/files}, problemIds
 * fileTooLarge/fileTypeNotAllowed/fileNotFound); underneath, an upload
 * creates a content item with origin {@code form} in the actor's
 * Personal folder (system uploads have no parent folder).
 *
 * <p>Legacy adapter rules (own-decision): the configured extension
 * allowlist stays ({@code spike.form.files.allowed-extensions}, txt/docx
 * keep working) unlike the strict Documents API, but pdf/png/jpg magic
 * bytes, empty (400) and the size cap (413) are enforced. Old
 * {@code form_file} rows migrate lazily into content items with the same
 * id on list/download/delete. Delete is creator-or-system only (403 for
 * other tenant users with access-forms; this closes the old hole where
 * anyone in the tenant could delete any file).
 */
@Service
public class FormFileService {

    /** Upload result returned to the client; fileId goes into form variables. */
    public record StoredFile(String fileId, String name, long size, String contentType) {
    }

    /** Download payload: metadata plus the byte stream (caller closes). */
    public record DownloadedFile(String name, String contentType, long size, InputStream content) {
    }

    private final ContentService contentService;
    private final LegacyContentMigrationService migrationService;

    public FormFileService(ContentService contentService,
                           LegacyContentMigrationService migrationService) {
        this.contentService = contentService;
        this.migrationService = migrationService;
    }

    @Transactional
    public StoredFile store(String tenantId, MultipartFile file, String actor,
                            boolean system) {
        return store(tenantId, file, actor, system, null, null);
    }

    /**
     * Store with optional work scope (task/case): when given, the file
     * lands in the scope folder after the case-model document config
     * (root instance + folder path) instead of Personal. Without scope
     * the previous Personal behaviour is unchanged.
     */
    @Transactional
    public StoredFile store(String tenantId, MultipartFile file, String actor,
                            boolean system, String scopeType, String scopeId) {
        if (file == null) {
            throw new FormException(ErrorCodes.FILE_INVALID, 400, ProblemIds.FILE_EMPTY,
                    "Uploaded file is empty");
        }
        byte[] bytes;
        try {
            bytes = file.getBytes();
        } catch (IOException e) {
            throw new FormException(ErrorCodes.FILE_INVALID, 500,
                    "File cannot be read: " + e.getMessage());
        }
        ContentCaller caller = caller(tenantId, actor, system);
        try {
            String parentFolderId;
            if (scopeType != null && scopeId != null && !scopeId.isBlank()) {
                parentFolderId = contentService
                        .uploadFolderForScope(caller, scopeType, scopeId).getId();
            } else {
                parentFolderId = system ? null
                        : contentService.ensurePersonalFolder(caller).getId();
            }
            ContentItemEntity item = contentService.createLegacyFile(caller,
                    new ContentService.LegacyFileCommand(parentFolderId,
                            file.getOriginalFilename(), bytes, null,
                            file.getContentType(), ContentConstants.ORIGIN_FORM,
                            null));
            return new StoredFile(item.getId(), item.getName(), item.getSize(),
                    item.getMimeType());
        } catch (ContentException e) {
            throw map(e);
        }
    }

    /** Metadata of the tenant's form files, newest first. Bytes stay stored. */
    @Transactional
    public Map<String, Object> list(String tenantId) {
        String tenant = effectiveTenant(tenantId);
        migrationService.migrateFormFiles(tenant);
        List<Map<String, Object>> items = contentService.listFormFiles(tenant)
                .stream().map(this::toView).toList();
        return Map.of("items", items);
    }

    /**
     * Delete a file's bytes and metadata. Another tenant's file and an
     * unknown file are both 404; a same-tenant non-creator is 403.
     */
    @Transactional
    public void delete(String tenantId, String fileId, String actor, boolean system) {
        String tenant = effectiveTenant(tenantId);
        migrationService.migrateFormFile(tenant, fileId);
        try {
            contentService.deleteFormFile(caller(tenant, actor, system), fileId);
        } catch (ContentException e) {
            throw map(e);
        }
    }

    @Transactional
    public DownloadedFile download(String tenantId, String fileId) {
        String tenant = effectiveTenant(tenantId);
        migrationService.migrateFormFile(tenant, fileId);
        try {
            ContentItemEntity item = contentService.requiredFormFile(tenant, fileId);
            byte[] bytes = contentService.formFileBytes(tenant, fileId);
            return new DownloadedFile(item.getName(), item.getMimeType(),
                    item.getSize(), new ByteArrayInputStream(bytes));
        } catch (ContentException e) {
            throw map(e);
        }
    }

    private Map<String, Object> toView(ContentItemEntity item) {
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("fileId", item.getId());
        view.put("name", item.getName());
        view.put("size", item.getSize());
        view.put("contentType", item.getMimeType());
        view.put("actor", item.getCreatedBy());
        view.put("tenantId", item.getTenantId());
        view.put("createdAt", item.getCreatedAt().toString());
        return view;
    }

    private ContentCaller caller(String tenantId, String actor, boolean system) {
        return new ContentCaller(effectiveTenant(tenantId), actor, Set.of(), system);
    }

    private String effectiveTenant(String tenantId) {
        return tenantId == null || tenantId.isBlank()
                ? FormDefaults.DEFAULT_TENANT : tenantId;
    }

    /** Preserve the form contract's problemIds and statuses. */
    private FormException map(ContentException e) {
        if (e.getStatus() == 404) {
            return new FormException(ErrorCodes.FILE_NOT_FOUND, 404,
                    ProblemIds.FILE_NOT_FOUND, e.getMessage());
        }
        if (e.getStatus() == 403) {
            return new FormException(ErrorCodes.FORBIDDEN, 403,
                    ProblemIds.FILE_DELETE_FORBIDDEN, e.getMessage());
        }
        return new FormException(ErrorCodes.FILE_INVALID, e.getStatus(),
                e.getProblemId(), e.getMessage());
    }
}
