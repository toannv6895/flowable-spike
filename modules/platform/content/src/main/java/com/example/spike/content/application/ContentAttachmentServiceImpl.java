package com.example.spike.content.application;

import java.time.Instant;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

import com.example.spike.content.api.ContentAttachmentService;
import com.example.spike.content.infrastructure.persistence.ContentDefinitionEntity;
import com.example.spike.content.infrastructure.persistence.ContentDefinitionRepository;
import com.example.spike.content.infrastructure.persistence.ContentItemEntity;
import com.example.spike.content.infrastructure.persistence.ContentItemRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * {@link ContentAttachmentService} on the unified content store
 * (step 4: logic moved unchanged from form's content attachment
 * lookup). A fileId resolves by content-item id, then by legacy id
 * (old form_file / engine attachment), migrating a legacy form file
 * on first touch like the form-file adapter does. Folders never
 * resolve as attachment files. The returned row is the latest version
 * of the chain, so extension/size/content-type checks see the current
 * file. Both methods are write transactions: find migrates on touch.
 */
@Service
public class ContentAttachmentServiceImpl implements ContentAttachmentService {

    private final ContentItemRepository items;
    private final ContentDefinitionRepository definitions;
    private final LegacyContentMigrationService migrationService;

    public ContentAttachmentServiceImpl(ContentItemRepository items,
                                        ContentDefinitionRepository definitions,
                                        LegacyContentMigrationService migrationService) {
        this.items = items;
        this.definitions = definitions;
        this.migrationService = migrationService;
    }

    @Override
    @Transactional
    public Optional<AttachmentView> find(String tenantId, String fileId) {
        if (tenantId == null || fileId == null || fileId.isBlank()) {
            return Optional.empty();
        }
        migrationService.migrateFormFile(tenantId, fileId);
        return resolve(tenantId, fileId).map(item -> toView(tenantId, item));
    }

    @Override
    @Transactional
    public void markSubmitted(String tenantId, Collection<String> fileIds,
                              String actor) {
        if (tenantId == null || fileIds == null) {
            return;
        }
        Instant now = Instant.now();
        for (String fileId : fileIds) {
            resolve(tenantId, fileId).ifPresent(item -> {
                for (ContentItemEntity row : chain(tenantId, item)) {
                    if (row.getSubmittedAt() == null) {
                        row.setSubmittedAt(now);
                        row.setSubmittedBy(actor);
                        items.save(row);
                    }
                }
            });
        }
    }

    private Optional<ContentItemEntity> resolve(String tenantId, String fileId) {
        Optional<ContentItemEntity> found = items
                .findByIdAndTenantId(fileId, tenantId)
                .or(() -> items.findByTenantIdAndLegacyId(tenantId, fileId));
        return found.filter(item -> !item.isFolder())
                .map(item -> latest(tenantId, item));
    }

    private ContentItemEntity latest(String tenantId, ContentItemEntity item) {
        return chain(tenantId, item).stream()
                .max(Comparator.comparingInt(ContentItemEntity::getVersion))
                .orElse(item);
    }

    private List<ContentItemEntity> chain(String tenantId,
                                          ContentItemEntity item) {
        String parentId = item.getVersionParentId() == null
                ? item.getId() : item.getVersionParentId();
        List<ContentItemEntity> rows = items
                .findByTenantIdAndVersionParentIdOrderByVersionDesc(
                        tenantId, parentId);
        return rows.isEmpty() ? List.of(item) : rows;
    }

    private AttachmentView toView(String tenantId, ContentItemEntity item) {
        String definitionKey = null;
        if (item.getDefinitionId() != null) {
            definitionKey = definitions
                    .findByIdAndTenantId(item.getDefinitionId(), tenantId)
                    .map(ContentDefinitionEntity::getDefinitionKey)
                    .orElse(null);
        }
        return new AttachmentView(item.getId(), item.getName(), item.getSize(),
                item.getMimeType(), item.getDefinitionId(), definitionKey,
                item.getCreatedBy(), item.getScopeType(), item.getScopeId(),
                item.getTaskId(), item.getProcessInstanceId(),
                item.getOrigin(), item.getSubmittedAt());
    }
}
