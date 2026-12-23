package com.example.spike.content.application;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

import com.example.spike.content.api.ContentQuery;
import com.example.spike.content.infrastructure.persistence.ContentItemEntity;
import com.example.spike.content.infrastructure.persistence.ContentItemRepository;
import com.example.spike.content.infrastructure.persistence.ContentRenditionRepository;
import org.springframework.stereotype.Component;

/**
 * Adapter for the content-item read contract (step 6b B4):
 * repository queries verbatim, rows mapped field by field.
 */
@Component
public class ContentQueryAdapter implements ContentQuery {

    private final ContentItemRepository items;
    private final ContentRenditionRepository renditions;

    public ContentQueryAdapter(ContentItemRepository items,
                               ContentRenditionRepository renditions) {
        this.items = items;
        this.renditions = renditions;
    }

    @Override
    public List<Item> byTenant(String tenant) {
        return map(items.findByTenantId(tenant));
    }

    @Override
    public Optional<Item> byIdAndTenant(String id, String tenant) {
        return items.findByIdAndTenantId(id, tenant)
                .map(ContentQueryAdapter::toItem);
    }

    @Override
    public List<Item> byTenantAndVersionParentId(
            String tenant, String versionParentId) {
        return map(items
                .findByTenantIdAndVersionParentIdOrderByVersionDesc(
                        tenant, versionParentId));
    }

    @Override
    public List<Item> byTenantAndScopeId(String tenant,
                                         String scopeId) {
        return map(items.findByTenantIdAndScopeId(tenant, scopeId));
    }

    @Override
    public List<Item> byTenantAndProcessInstanceId(
            String tenant, String processInstanceId) {
        return map(items.findByTenantIdAndProcessInstanceId(tenant,
                processInstanceId));
    }

    @Override
    public List<Item> byTenantAndTaskIdIn(
            String tenant, Collection<String> taskIds) {
        return map(items.findByTenantIdAndTaskIdIn(tenant, taskIds));
    }

    @Override
    public List<Item> byTenantAndTaskId(String tenant, String taskId) {
        return map(items.findByTenantIdAndTaskId(tenant, taskId));
    }

    @Override
    public List<Rendition> renditionsByTenantAndContentItemIdIn(
            String tenant, Collection<String> contentItemIds) {
        return renditions
                .findByTenantIdAndContentItemIdIn(tenant,
                        contentItemIds)
                .stream()
                .map(r -> new Rendition(r.getId(),
                        r.getContentItemId(), r.getKind(),
                        r.getMimeType(), r.getSize(), r.getCreatedAt()))
                .toList();
    }

    private List<Item> map(List<ContentItemEntity> rows) {
        return rows.stream().map(ContentQueryAdapter::toItem).toList();
    }

    private static Item toItem(ContentItemEntity e) {
        return new Item(e.getId(), e.getTenantId(), e.getName(),
                e.getMimeType(), e.getSize(), e.getParentFolderId(),
                e.isFolder(), e.isSpecial(), e.getScopeType(),
                e.getScopeId(), e.getTaskId(),
                e.getProcessInstanceId(), e.getDefinitionId(),
                e.getMetadataJson(), e.getVersion(),
                e.getVersionParentId(), e.getOrigin(), e.getUrl(),
                e.getDescription(), e.getCreatedBy(), e.getCreatedAt(),
                e.getLastModifiedBy(), e.getLastModifiedAt());
    }
}
