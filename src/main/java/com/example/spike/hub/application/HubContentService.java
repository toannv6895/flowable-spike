package com.example.spike.hub.application;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.example.spike.content.application.ContentService;
import com.example.spike.content.application.RenditionService;
import com.example.spike.content.domain.ContentException;
import com.example.spike.content.infrastructure.persistence.ContentItemEntity;
import com.example.spike.content.infrastructure.persistence.ContentItemRepository;
import com.example.spike.content.infrastructure.persistence.ContentRenditionRepository;
import com.example.spike.form.application.FormAccessControl;
import com.example.spike.hub.domain.HubConstants;
import com.example.spike.hub.domain.HubException;
import org.springframework.stereotype.Service;

/**
 * Hub content items (DOC-11): tenant-wide admin browsing that does
 * not widen Work document permissions. The Hub gate ran in the
 * controller; every lookup here is tenant-scoped, so another tenant's
 * item is 404. Delete is an own-decision beyond the Enterprise Hub
 * docs (which show no content delete) and is audited, as is viewing
 * the detail of an item the operator may not own.
 */
@Service
public class HubContentService {

    /** Content scope filter vocabulary (UI select values). */
    static final java.util.Set<String> CONTENT_SCOPES =
            java.util.Set.of("user", "cmmn", "bpmn", "task",
                    "case", "process");

    private final HubSupport support;
    private final ContentItemRepository items;
    private final ContentRenditionRepository renditions;
    private final ContentService contentService;
    private final RenditionService renditionService;

    public HubContentService(HubSupport support,
                             ContentItemRepository items,
                             ContentRenditionRepository renditions,
                             ContentService contentService,
                             RenditionService renditionService) {
        this.support = support;
        this.items = items;
        this.renditions = renditions;
        this.contentService = contentService;
        this.renditionService = renditionService;
    }

    public record ListRequest(String query, String scopeType,
                              String mimeType, String definitionId,
                              String createdBy, int page, int perPage) {
    }

    public Map<String, Object> list(FormAccessControl.Identity identity,
                                    ListRequest request) {
        if (request.scopeType() != null
                && !request.scopeType().isBlank()
                && !CONTENT_SCOPES.contains(
                        request.scopeType().trim().toLowerCase())) {
            throw HubException.invalid("Unknown content scope: "
                    + request.scopeType().trim());
        }
        String tenant = support.tenant(identity);
        List<Map<String, Object>> rows = new ArrayList<>();
        for (ContentItemEntity item : latestPerChain(
                items.findByTenantId(tenant))) {
            if (item.isFolder()) {
                continue;
            }
            if (!blankEq(request.scopeType(), item.getScopeType())
                    || !blankEq(request.mimeType(), item.getMimeType())
                    || !blankEq(request.definitionId(),
                            item.getDefinitionId())
                    || !blankEq(request.createdBy(), item.getCreatedBy())) {
                continue;
            }
            if (!support.matchesQuery(request.query(), item.getName(),
                    item.getScopeType(), item.getScopeId(),
                    item.getCreatedBy(), item.getId())) {
                continue;
            }
            rows.add(row(item));
        }
        rows.sort(Comparator.comparing(
                (Map<String, Object> row) -> str(row.get("lastModifiedAt")),
                Comparator.nullsLast(Comparator.naturalOrder())).reversed());
        return support.page(rows, request.page(), request.perPage());
    }

    public Map<String, Object> detail(FormAccessControl.Identity identity,
                                      String id) {
        String tenant = support.tenant(identity);
        ContentItemEntity item = require(tenant, id);
        ContentItemEntity latest = latest(tenant, item);
        Map<String, Object> body = new LinkedHashMap<>(row(latest));
        body.put("description", latest.getDescription());
        body.put("origin", latest.getOrigin());
        body.put("parentFolderId", latest.getParentFolderId());
        body.put("metadataJson", latest.getMetadataJson());
        body.put("url", latest.getUrl());
        body.put("versions", chain(tenant, item).stream()
                .map(this::row).toList());
        body.put("renditions", renditions
                .findByTenantIdAndContentItemIdIn(tenant,
                        chain(tenant, item).stream()
                                .map(ContentItemEntity::getId).toList())
                .stream()
                .map(rendition -> support.map(
                        "id", rendition.getId(),
                        "contentItemId", rendition.getContentItemId(),
                        "kind", rendition.getKind(),
                        "mimeType", rendition.getMimeType(),
                        "size", rendition.getSize(),
                        "createdAt", support.iso(rendition.getCreatedAt())))
                .toList());
        body.put("previewAvailable",
                RenditionService.thumbnailConvertible(latest.getMimeType()));
        body.put("pdfAvailable",
                RenditionService.pdfConvertible(latest.getMimeType()));
        String[] scope = auditScope(latest);
        support.auditViewScoped(identity, "content.view",
                HubConstants.RES_CONTENT, latest.getId(),
                latest.getName(), scope[0], scope[1]);
        return body;
    }

    public ContentService.DownloadedFile download(
            FormAccessControl.Identity identity, String id) {
        String tenant = support.tenant(identity);
        ContentItemEntity item = require(tenant, id);
        String[] scope = auditScope(item);
        return support.auditedScoped(identity, "content.download",
                HubConstants.RES_CONTENT, id, item.getName(),
                scope[0], scope[1], "document", "download",
                () -> translate(() -> contentService.downloadForHub(tenant, id)));
    }

    public RenditionService.RenditionFile preview(
            FormAccessControl.Identity identity, String id, String kind) {
        String tenant = support.tenant(identity);
        require(tenant, id);
        boolean pdf = "pdf".equalsIgnoreCase(kind == null ? "" : kind);
        return translate(() -> pdf
                ? renditionService.pdfForHub(tenant, id)
                : renditionService.thumbnailForHub(tenant, id));
    }

    public Map<String, Object> delete(FormAccessControl.Identity identity,
                                      String id, String reason) {
        String tenant = support.tenant(identity);
        ContentItemEntity item = require(tenant, id);
        String detail = item.getName()
                + (reason == null || reason.isBlank() ? ""
                        : " · " + reason.trim());
        String[] scope = auditScope(item);
        return support.auditedScoped(identity, "content.delete",
                HubConstants.RES_CONTENT, id, detail,
                scope[0], scope[1], "document", "delete", () -> {
                    translate(() -> {
                        contentService.deleteForHub(tenant, id);
                        return null;
                    });
                    return support.map("id", id, "deleted", true);
                });
    }

    public long count(String tenant) {
        return latestPerChain(items.findByTenantId(tenant)).stream()
                .filter(item -> !item.isFolder()).count();
    }

    /** Owning scope for the audit trail: the item's own scope,
     * else its process/task, so audit detail never shows a blank
     * scope for a document that belongs somewhere (adv-5). */
    private String[] auditScope(ContentItemEntity item) {
        if (item.getScopeType() != null && item.getScopeId() != null) {
            return new String[] {item.getScopeType(),
                    item.getScopeId()};
        }
        if (item.getProcessInstanceId() != null) {
            return new String[] {"bpmn", item.getProcessInstanceId()};
        }
        if (item.getTaskId() != null) {
            return new String[] {"task", item.getTaskId()};
        }
        return new String[] {null, null};
    }

    // --- internals -----------------------------------------------------

    private ContentItemEntity require(String tenant, String id) {
        if (id == null || id.isBlank()) {
            throw HubException.notFound("Content item");
        }
        return items.findByIdAndTenantId(id, tenant)
                .orElseThrow(() -> HubException.notFound("Content item"));
    }

    private List<ContentItemEntity> chain(String tenant,
                                          ContentItemEntity item) {
        String chainKey = item.getVersionParentId() == null
                ? item.getId() : item.getVersionParentId();
        List<ContentItemEntity> rows = items
                .findByTenantIdAndVersionParentIdOrderByVersionDesc(tenant,
                        chainKey);
        return rows.isEmpty() ? List.of(item) : rows;
    }

    private ContentItemEntity latest(String tenant, ContentItemEntity item) {
        return chain(tenant, item).get(0);
    }

    private List<ContentItemEntity> latestPerChain(
            List<ContentItemEntity> rows) {
        Map<String, ContentItemEntity> byChain = new LinkedHashMap<>();
        for (ContentItemEntity row : rows) {
            String chain = row.getVersionParentId() == null
                    ? row.getId() : row.getVersionParentId();
            byChain.merge(chain, row,
                    (a, b) -> a.getVersion() >= b.getVersion() ? a : b);
        }
        return new ArrayList<>(byChain.values());
    }

    private Map<String, Object> row(ContentItemEntity item) {
        return support.map(
                "id", item.getId(), "name", item.getName(),
                "mimeType", item.getMimeType(), "size", item.getSize(),
                "folder", item.isFolder(), "special", item.isSpecial(),
                "scopeType", item.getScopeType(), "scopeId", item.getScopeId(),
                "taskId", item.getTaskId(),
                "processInstanceId", item.getProcessInstanceId(),
                "definitionId", item.getDefinitionId(),
                "version", item.getVersion(),
                "createdBy", item.getCreatedBy(),
                "createdAt", support.iso(item.getCreatedAt()),
                "lastModifiedBy", item.getLastModifiedBy(),
                "lastModifiedAt", support.iso(item.getLastModifiedAt()),
                "tenantId", item.getTenantId());
    }

    private <T> T translate(java.util.function.Supplier<T> supplier) {
        try {
            return supplier.get();
        } catch (ContentException e) {
            throw new HubException(e.getErrorCode(), e.getStatus(),
                    e.getMessage());
        }
    }

    private boolean blankEq(String filter, String value) {
        return filter == null || filter.isBlank()
                || filter.trim().equals(value);
    }

    private String str(Object value) {
        return value == null ? null : String.valueOf(value);
    }
}
