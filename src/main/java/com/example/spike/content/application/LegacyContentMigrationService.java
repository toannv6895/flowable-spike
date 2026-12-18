package com.example.spike.content.application;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.time.Instant;
import java.util.UUID;

import com.example.spike.content.domain.ContentCaller;
import com.example.spike.content.domain.ContentConstants;
import com.example.spike.content.infrastructure.persistence.ContentItemEntity;
import com.example.spike.content.infrastructure.persistence.ContentItemRepository;
import com.example.spike.form.application.FormFileStorage;
import com.example.spike.form.infrastructure.persistence.FormFileEntity;
import com.example.spike.form.infrastructure.persistence.FormFileRepository;
import org.flowable.engine.TaskService;
import org.flowable.engine.task.Attachment;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Lazy migration of the two legacy stores into the content store, on
 * first touch (list/download/delete):
 *
 * <ul>
 *   <li>{@code form_file} rows become content items with the SAME id
 *       (form variables keep working), origin form, scope null, sharing
 *       the existing storage name. The form_file row stays as the legacy
 *       link and is removed when the content item is deleted, so a
 *       deleted file never resurrects.</li>
 *   <li>Engine task attachments become content items with
 *       legacyId = attachment id, origin legacy, in the task's scope
 *       folder; bytes are copied into the shared storage, URL
 *       attachments keep their url and have no bytes.</li>
 * </ul>
 */
@Service
public class LegacyContentMigrationService {

    private final ContentItemRepository repository;
    private final FormFileRepository formFileRepository;
    private final FormFileStorage storage;
    private final FileTypeDetector fileTypeDetector;
    private final ContentService contentService;
    private final TaskService taskService;

    public LegacyContentMigrationService(ContentItemRepository repository,
                                         FormFileRepository formFileRepository,
                                         FormFileStorage storage,
                                         FileTypeDetector fileTypeDetector,
                                         ContentService contentService,
                                         TaskService taskService) {
        this.repository = repository;
        this.formFileRepository = formFileRepository;
        this.storage = storage;
        this.fileTypeDetector = fileTypeDetector;
        this.contentService = contentService;
        this.taskService = taskService;
    }

    @Transactional
    public void migrateFormFiles(String tenant) {
        for (FormFileEntity legacy : formFileRepository
                .findByTenantIdOrderByCreatedAtDescFileIdDesc(tenant)) {
            migrateFormFile(tenant, legacy.getFileId());
        }
    }

    @Transactional
    public void migrateFormFile(String tenant, String fileId) {
        if (repository.findByIdAndTenantId(fileId, tenant).isPresent()) {
            return;
        }
        formFileRepository.findByFileIdAndTenantId(fileId, tenant)
                .ifPresent(legacy -> {
                    ContentItemEntity item = new ContentItemEntity();
                    item.setId(legacy.getFileId());
                    item.setTenantId(tenant);
                    item.setName(legacy.getName());
                    item.setMimeType(fileTypeDetector.mimeForExtension(
                            fileTypeDetector.extensionOf(legacy.getName()),
                            legacy.getContentType()));
                    item.setSize(legacy.getSize());
                    item.setParentFolderId(null);
                    item.setFolder(false);
                    item.setSpecial(false);
                    item.setScopeType(null);
                    item.setScopeId(null);
                    item.setMetadataJson("{}");
                    item.setVersion(1);
                    item.setVersionParentId(legacy.getFileId());
                    item.setStorageName(legacy.getStorageName());
                    item.setOrigin(ContentConstants.ORIGIN_FORM);
                    item.setLegacyId(legacy.getFileId());
                    item.setCreatedBy(legacy.getActor());
                    item.setCreatedAt(legacy.getCreatedAt());
                    item.setLastModifiedBy(legacy.getActor());
                    item.setLastModifiedAt(legacy.getCreatedAt());
                    repository.save(item);
                });
    }

    @Transactional
    public void migrateTaskAttachments(ContentCaller caller, String taskId) {
        String tenant = caller.effectiveTenant();
        var attachments = taskService.getTaskAttachments(taskId);
        if (attachments.isEmpty()) {
            return;
        }
        ContentItemEntity folder = null;
        for (Attachment attachment : attachments) {
            if (repository.existsByTenantIdAndLegacyId(tenant, attachment.getId())) {
                continue;
            }
            if (folder == null) {
                folder = contentService.ensureScopeFolder(caller,
                        ContentConstants.SCOPE_TASK, taskId);
            }
            repository.save(migrateAttachment(tenant, folder, attachment));
        }
    }

    private ContentItemEntity migrateAttachment(String tenant,
                                                ContentItemEntity folder,
                                                Attachment attachment) {
        ContentItemEntity item = new ContentItemEntity();
        item.setId(UUID.randomUUID().toString());
        item.setTenantId(tenant);
        item.setName(attachment.getName() == null ? "attachment"
                : attachment.getName());
        item.setMimeType(fileTypeDetector.mimeForExtension(
                fileTypeDetector.extensionOf(item.getName()),
                attachment.getType()));
        item.setParentFolderId(folder.getId());
        item.setFolder(false);
        item.setSpecial(false);
        item.setScopeType(ContentConstants.SCOPE_TASK);
        item.setScopeId(attachment.getTaskId());
        item.setTaskId(attachment.getTaskId());
        item.setProcessInstanceId(attachment.getProcessInstanceId());
        item.setMetadataJson("{}");
        item.setVersion(1);
        item.setVersionParentId(item.getId());
        item.setOrigin(ContentConstants.ORIGIN_LEGACY);
        item.setLegacyId(attachment.getId());
        item.setDescription(attachment.getDescription());
        String creator = attachment.getUserId() == null
                ? ContentConstants.SYSTEM_USER : attachment.getUserId();
        Instant created = attachment.getTime() == null ? Instant.now()
                : attachment.getTime().toInstant();
        item.setCreatedBy(creator);
        item.setCreatedAt(created);
        item.setLastModifiedBy(creator);
        item.setLastModifiedAt(created);
        if (attachment.getUrl() != null && !attachment.getUrl().isBlank()) {
            item.setUrl(attachment.getUrl());
            item.setSize(0);
            return item;
        }
        byte[] bytes = readAttachmentBytes(attachment.getId());
        item.setSize(bytes.length);
        if (bytes.length > 0) {
            String extension = fileTypeDetector.extensionOf(item.getName());
            String storageName = item.getId()
                    + (extension == null ? "" : "." + extension);
            try {
                storage.put(storageName, new ByteArrayInputStream(bytes),
                        bytes.length, item.getMimeType());
                item.setStorageName(storageName);
            } catch (IOException e) {
                // Bytes stay only in the engine; download will 404 clearly
                // instead of failing the whole documents list.
                item.setStorageName(null);
            }
        }
        return item;
    }

    private byte[] readAttachmentBytes(String attachmentId) {
        try {
            InputStream in = taskService.getAttachmentContent(attachmentId);
            if (in == null) {
                return new byte[0];
            }
            try (in) {
                return in.readAllBytes();
            }
        } catch (IOException | RuntimeException e) {
            return new byte[0];
        }
    }
}
