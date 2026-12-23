package com.example.spike.content.api;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

/**
 * Tenant-scoped content-item read rows (step 6b B4 contract) for
 * Hub browsing, housekeeping and search indexing. Rows mirror the
 * stored fields those consumers read, in repository order; no
 * storage name or legacy id crosses the boundary. Consumer modules
 * are allowlisted in ArchitectureRatchetTest (content, hub,
 * history, search).
 */
public interface ContentQuery {

    List<Item> byTenant(String tenant);

    Optional<Item> byIdAndTenant(String id, String tenant);

    List<Item> byTenantAndVersionParentId(String tenant,
                                          String versionParentId);

    List<Item> byTenantAndScopeId(String tenant, String scopeId);

    List<Item> byTenantAndProcessInstanceId(String tenant,
                                            String processInstanceId);

    List<Item> byTenantAndTaskIdIn(String tenant,
                                   Collection<String> taskIds);

    List<Item> byTenantAndTaskId(String tenant, String taskId);

    List<Rendition> renditionsByTenantAndContentItemIdIn(
            String tenant, Collection<String> contentItemIds);

    record Item(String id, String tenantId, String name,
                String mimeType, long size, String parentFolderId,
                boolean folder, boolean special, String scopeType,
                String scopeId, String taskId,
                String processInstanceId, String definitionId,
                String metadataJson, int version,
                String versionParentId, String origin, String url,
                String description, String createdBy,
                Instant createdAt, String lastModifiedBy,
                Instant lastModifiedAt) {
    }

    record Rendition(String id, String contentItemId, String kind,
                     String mimeType, long size, Instant createdAt) {
    }
}
