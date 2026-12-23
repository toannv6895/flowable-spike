package com.example.spike.hub.application;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.example.spike.content.api.ContentDocuments;
import com.example.spike.content.api.ContentException;
import com.example.spike.content.api.ContentQuery;
import com.example.spike.hub.domain.HubConstants;
import com.example.spike.hub.api.HubException;
import org.springframework.stereotype.Service;
import com.example.spike.web.api.HeaderAccessService;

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
    private final ContentQuery items;
    private final ContentDocuments documents;

    public HubContentService(HubSupport support,
                             ContentQuery items,
                             ContentDocuments documents) {
        this.support = support;
        this.items = items;
        this.documents = documents;
    }

    public record ListRequest(String query, String scopeType,
                              String mimeType, String definitionId,
                              String createdBy, int page, int perPage) {
    }

    public Map<String, Object> list(HeaderAccessService.Identity identity,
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
        for (ContentQuery.Item item : latestPerChain(
                items.byTenant(tenant))) {
            if (item.folder()) {
                continue;
            }
            if (!blankEq(request.scopeType(), item.scopeType())
                    || !blankEq(request.mimeType(), item.mimeType())
                    || !blankEq(request.definitionId(),
                            item.definitionId())
                    || !blankEq(request.createdBy(), item.createdBy())) {
                continue;
            }
            if (!support.matchesQuery(request.query(), item.name(),
                    item.scopeType(), item.scopeId(),
                    item.createdBy(), item.id())) {
                continue;
            }
            rows.add(row(item));
        }
        rows.sort(Comparator.comparing(
                (Map<String, Object> row) -> str(row.get("lastModifiedAt")),
                Comparator.nullsLast(Comparator.naturalOrder())).reversed());
        return support.page(rows, request.page(), request.perPage());
    }

    public Map<String, Object> detail(HeaderAccessService.Identity identity,
                                      String id) {
        String tenant = support.tenant(identity);
        ContentQuery.Item item = require(tenant, id);
        ContentQuery.Item latest = latest(tenant, item);
        Map<String, Object> body = new LinkedHashMap<>(row(latest));
        body.put("description", latest.description());
        body.put("origin", latest.origin());
        body.put("parentFolderId", latest.parentFolderId());
        body.put("metadataJson", latest.metadataJson());
        body.put("url", latest.url());
        body.put("versions", chain(tenant, item).stream()
                .map(this::row).toList());
        body.put("renditions", items
                .renditionsByTenantAndContentItemIdIn(tenant,
                        chain(tenant, item).stream()
                                .map(ContentQuery.Item::id).toList())
                .stream()
                .map(rendition -> support.map(
                        "id", rendition.id(),
                        "contentItemId", rendition.contentItemId(),
                        "kind", rendition.kind(),
                        "mimeType", rendition.mimeType(),
                        "size", rendition.size(),
                        "createdAt", support.iso(rendition.createdAt())))
                .toList());
        body.put("previewAvailable",
                documents.thumbnailConvertible(latest.mimeType()));
        body.put("pdfAvailable",
                documents.pdfConvertible(latest.mimeType()));
        String[] scope = auditScope(latest);
        support.auditViewScoped(identity, "content.view",
                HubConstants.RES_CONTENT, latest.id(),
                latest.name(), scope[0], scope[1]);
        return body;
    }

    public ContentDocuments.DownloadedFile download(
            HeaderAccessService.Identity identity, String id) {
        String tenant = support.tenant(identity);
        ContentQuery.Item item = require(tenant, id);
        String[] scope = auditScope(item);
        return support.auditedScoped(identity, "content.download",
                HubConstants.RES_CONTENT, id, item.name(),
                scope[0], scope[1], "document", "download",
                () -> translate(() -> documents.downloadForHub(tenant, id)));
    }

    public ContentDocuments.RenditionFile preview(
            HeaderAccessService.Identity identity, String id, String kind) {
        String tenant = support.tenant(identity);
        require(tenant, id);
        boolean pdf = "pdf".equalsIgnoreCase(kind == null ? "" : kind);
        return translate(() -> pdf
                ? documents.pdfForHub(tenant, id)
                : documents.thumbnailForHub(tenant, id));
    }

    public Map<String, Object> delete(HeaderAccessService.Identity identity,
                                      String id, String reason) {
        String tenant = support.tenant(identity);
        ContentQuery.Item item = require(tenant, id);
        String detail = item.name()
                + (reason == null || reason.isBlank() ? ""
                        : " · " + reason.trim());
        String[] scope = auditScope(item);
        return support.auditedScoped(identity, "content.delete",
                HubConstants.RES_CONTENT, id, detail,
                scope[0], scope[1], "document", "delete", () -> {
                    translate(() -> {
                        documents.deleteForHub(tenant, id);
                        return null;
                    });
                    return support.map("id", id, "deleted", true);
                });
    }

    public long count(String tenant) {
        return latestPerChain(items.byTenant(tenant)).stream()
                .filter(item -> !item.folder()).count();
    }

    /** Owning scope for the audit trail: the item's own scope,
     * else its process/task, so audit detail never shows a blank
     * scope for a document that belongs somewhere (adv-5). */
    private String[] auditScope(ContentQuery.Item item) {
        if (item.scopeType() != null && item.scopeId() != null) {
            return new String[] {item.scopeType(),
                    item.scopeId()};
        }
        if (item.processInstanceId() != null) {
            return new String[] {"bpmn", item.processInstanceId()};
        }
        if (item.taskId() != null) {
            return new String[] {"task", item.taskId()};
        }
        return new String[] {null, null};
    }

    // --- internals -----------------------------------------------------

    private ContentQuery.Item require(String tenant, String id) {
        if (id == null || id.isBlank()) {
            throw HubException.notFound("Content item");
        }
        return items.byIdAndTenant(id, tenant)
                .orElseThrow(() -> HubException.notFound("Content item"));
    }

    private List<ContentQuery.Item> chain(String tenant,
                                          ContentQuery.Item item) {
        String chainKey = item.versionParentId() == null
                ? item.id() : item.versionParentId();
        List<ContentQuery.Item> rows = items
.byTenantAndVersionParentId(tenant, chainKey);
        return rows.isEmpty() ? List.of(item) : rows;
    }

    private ContentQuery.Item latest(String tenant, ContentQuery.Item item) {
        return chain(tenant, item).get(0);
    }

    private List<ContentQuery.Item> latestPerChain(
            List<ContentQuery.Item> rows) {
        Map<String, ContentQuery.Item> byChain = new LinkedHashMap<>();
        for (ContentQuery.Item row : rows) {
            String chain = row.versionParentId() == null
                    ? row.id() : row.versionParentId();
            byChain.merge(chain, row,
                    (a, b) -> a.version() >= b.version() ? a : b);
        }
        return new ArrayList<>(byChain.values());
    }

    private Map<String, Object> row(ContentQuery.Item item) {
        return support.map(
                "id", item.id(), "name", item.name(),
                "mimeType", item.mimeType(), "size", item.size(),
                "folder", item.folder(), "special", item.special(),
                "scopeType", item.scopeType(), "scopeId", item.scopeId(),
                "taskId", item.taskId(),
                "processInstanceId", item.processInstanceId(),
                "definitionId", item.definitionId(),
                "version", item.version(),
                "createdBy", item.createdBy(),
                "createdAt", support.iso(item.createdAt()),
                "lastModifiedBy", item.lastModifiedBy(),
                "lastModifiedAt", support.iso(item.lastModifiedAt()),
                "tenantId", item.tenantId());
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
