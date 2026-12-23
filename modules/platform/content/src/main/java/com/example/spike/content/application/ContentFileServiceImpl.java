package com.example.spike.content.application;

import java.util.List;
import java.util.Map;

import com.example.spike.content.api.ContentCaller;
import com.example.spike.content.api.ContentFileService;
import com.example.spike.content.infrastructure.persistence.ContentItemEntity;
import org.springframework.stereotype.Service;

/**
 * {@link ContentFileService} over the content service core. No
 * transaction annotation of its own: every method delegates to the
 * content/migration service, whose transaction attributes (including
 * read-only reads, write migrate-on-touch and the synchronized
 * folder-creation lock) are exactly the pre-refactor ones.
 */
@Service
public class ContentFileServiceImpl implements ContentFileService {

    private final ContentService contentService;
    private final LegacyContentMigrationService migrationService;

    public ContentFileServiceImpl(ContentService contentService,
                                  LegacyContentMigrationService migrationService) {
        this.contentService = contentService;
        this.migrationService = migrationService;
    }

    @Override
    public String uploadFolderForScope(ContentCaller caller, String scopeType,
                                       String scopeId) {
        return contentService.uploadFolderForScope(caller, scopeType, scopeId)
                .getId();
    }

    @Override
    public String ensurePersonalFolder(ContentCaller caller) {
        return contentService.ensurePersonalFolder(caller).getId();
    }

    @Override
    public ItemView createFile(ContentCaller caller, LegacyFileCommand command) {
        return toView(contentService.createLegacyFile(caller, command));
    }

    @Override
    public List<ItemView> listFormFiles(String tenant) {
        return contentService.listFormFiles(tenant).stream()
                .map(ContentFileServiceImpl::toView).toList();
    }

    @Override
    public ItemView requiredFormFile(String tenant, String fileId) {
        return toView(contentService.requiredFormFile(tenant, fileId));
    }

    @Override
    public void deleteFormFile(ContentCaller caller, String fileId,
                               DeletePolicy policy) {
        contentService.deleteFormFile(caller, fileId, policy);
    }

    @Override
    public byte[] formFileBytes(String tenant, String fileId) {
        return contentService.formFileBytes(tenant, fileId);
    }

    @Override
    public Map<String, Object> queryGallery(ContentCaller caller,
                                            String scopeType, String scopeId,
                                            List<String> definitionKeys,
                                            String nameLike, String mimeType,
                                            int maxRows) {
        return contentService.queryGallery(caller, scopeType, scopeId,
                definitionKeys, nameLike, mimeType, maxRows);
    }

    @Override
    public List<ItemView> listTaskDocuments(String tenant, String taskId) {
        return contentService.listTaskDocuments(tenant, taskId).stream()
                .map(ContentFileServiceImpl::toView).toList();
    }

    @Override
    public byte[] taskDocumentBytes(String tenant, String taskId,
                                    String documentId) {
        return contentService.taskDocumentBytes(tenant, taskId, documentId);
    }

    @Override
    public Map<String, Object> itemViewFor(ContentCaller caller, String itemId) {
        return contentService.itemViewFor(caller, itemId);
    }

    @Override
    public void migrateFormFiles(String tenant) {
        migrationService.migrateFormFiles(tenant);
    }

    @Override
    public void migrateFormFile(String tenant, String fileId) {
        migrationService.migrateFormFile(tenant, fileId);
    }

    @Override
    public void migrateTaskAttachments(ContentCaller caller, String taskId) {
        migrationService.migrateTaskAttachments(caller, taskId);
    }

    static ItemView toView(ContentItemEntity item) {
        return new ItemView(item.getId(), item.getTenantId(), item.getName(),
                item.getMimeType(), item.getSize(), item.getScopeType(),
                item.getScopeId(), item.getTaskId(),
                item.getProcessInstanceId(), item.getOrigin(),
                item.getDefinitionId(), item.getMetadataJson(),
                item.getDescription(), item.getUrl(), item.getCreatedBy(),
                item.getCreatedAt(), item.getSubmittedAt());
    }
}
