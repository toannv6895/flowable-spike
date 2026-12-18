package com.example.spike.content.application;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import com.example.spike.content.domain.ContentConstants;
import com.example.spike.content.infrastructure.persistence.ContentItemEntity;
import org.springframework.stereotype.Component;

/**
 * Entity -> API item view. Field names are the frontend contract; do not
 * rename. Folder views add path[] + content[] in ContentService.
 */
@Component
public class ContentViewMapper {

    private final ContentPermissionService permissionService;
    private final FileTypeDetector fileTypeDetector;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public ContentViewMapper(ContentPermissionService permissionService,
                             FileTypeDetector fileTypeDetector) {
        this.permissionService = permissionService;
        this.fileTypeDetector = fileTypeDetector;
    }

    public Map<String, Object> itemView(ContentPermissionService.Context ctx,
                                        ContentItemEntity item,
                                        Map<String, String> definitionNames) {
        return itemView(ctx, item, definitionNames, Map.of());
    }

    public Map<String, Object> itemView(ContentPermissionService.Context ctx,
                                        ContentItemEntity item,
                                        Map<String, String> definitionNames,
                                        Map<String, String> definitionKeys) {
        List<String> permissions = permissionService.permissions(ctx, item);
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("id", item.getId());
        view.put("name", item.getName());
        view.put("mimeType", item.getMimeType());
        view.put("simpleType",
                fileTypeDetector.simpleType(item.getMimeType(), item.isFolder()));
        view.put("size", item.getSize());
        view.put("version", item.getVersion());
        view.put("versionParentId", item.getVersionParentId());
        view.put("parentFolderId", parentFolderId(item));
        view.put("scopeType", item.getScopeType());
        view.put("scopeId", item.getScopeId());
        view.put("taskId", item.getTaskId());
        view.put("processInstanceId", item.getProcessInstanceId());
        view.put("definitionId", item.getDefinitionId());
        view.put("definitionName", item.getDefinitionId() == null ? null
                : definitionNames.get(item.getDefinitionId()));
        view.put("definitionKey", item.getDefinitionId() == null ? null
                : definitionKeys.get(item.getDefinitionId()));
        // DOC-06: false while the file is still "new" (newOnly delete).
        view.put("submitted", item.getSubmittedAt() != null);
        view.put("created", item.getCreatedAt() == null ? null
                : item.getCreatedAt().toString());
        view.put("createdBy", item.getCreatedBy());
        view.put("lastModified", item.getLastModifiedAt() == null ? null
                : item.getLastModifiedAt().toString());
        view.put("lastModifiedBy", item.getLastModifiedBy());
        view.put("readOnly", readOnly(item, permissions));
        view.put("folder", item.isFolder());
        view.put("special", item.isSpecial());
        view.put("type", item.isFolder()
                ? ContentConstants.TYPE_FOLDER : ContentConstants.TYPE_FILE);
        view.put("permissions", permissions);
        view.put("metadataProperties", metadataProperties(item));
        view.put("url", item.getUrl());
        view.put("downloadUrl", item.isFolder() ? null
                : "/api/content-api/content-service/content-items/"
                        + item.getId() + "/data/latest");
        // DOC-08 rendition fields. Flag names are observed; locally they
        // mean "convertible, generates lazily on first call" (the demo
        // also generates lazily when its flag is false). pdfUrl for a
        // PDF original is the original data, as observed; previewUrl is
        // what a drawer embeds (original for PDF/image, PDF rendition
        // for docx/text, null when nothing previewable).
        boolean thumbnailAvailable = !item.isFolder()
                && RenditionService.thumbnailConvertible(item.getMimeType());
        boolean pdfAvailable = !item.isFolder()
                && RenditionService.pdfConvertible(item.getMimeType());
        String thumbnailUrl = thumbnailAvailable
                ? "/api/platform-api/content-items/" + item.getId()
                        + "/thumbnail"
                : null;
        String pdfUrl = pdfAvailable
                ? "/api/platform-api/content-items/" + item.getId() + "/pdf"
                : ContentConstants.MIME_PDF.equals(item.getMimeType())
                        && !item.isFolder()
                        ? (String) view.get("downloadUrl") : null;
        view.put("thumbnailRenditionAvailable", thumbnailAvailable);
        view.put("pdfRenditionAvailable", pdfAvailable);
        view.put("thumbnailUrl", thumbnailUrl);
        view.put("pdfUrl", pdfUrl);
        view.put("previewUrl", pdfAvailable ? pdfUrl
                : thumbnailAvailable ? view.get("downloadUrl") : null);
        return view;
    }

    /** Synthetic Top folder view; content is filled by the service. */
    public Map<String, Object> topView(List<Map<String, Object>> content) {
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("id", ContentConstants.TOP_ID);
        view.put("name", ContentConstants.TOP_NAME);
        view.put("mimeType", ContentConstants.MIME_FOLDER);
        view.put("simpleType", ContentConstants.TYPE_FOLDER);
        view.put("size", 0L);
        view.put("version", 1);
        view.put("versionParentId", null);
        view.put("parentFolderId", null);
        view.put("scopeType", null);
        view.put("scopeId", null);
        view.put("taskId", null);
        view.put("processInstanceId", null);
        view.put("definitionId", null);
        view.put("definitionName", null);
        view.put("created", null);
        view.put("createdBy", null);
        view.put("lastModified", null);
        view.put("lastModifiedBy", null);
        view.put("readOnly", true);
        view.put("folder", true);
        view.put("special", true);
        view.put("type", ContentConstants.TYPE_FOLDER);
        view.put("permissions", List.of(ContentConstants.PERM_VIEW));
        view.put("metadataProperties", Map.of());
        view.put("url", null);
        view.put("downloadUrl", null);
        view.put("thumbnailRenditionAvailable", false);
        view.put("pdfRenditionAvailable", false);
        view.put("thumbnailUrl", null);
        view.put("pdfUrl", null);
        view.put("previewUrl", null);
        view.put("path", List.of(pathEntry(ContentConstants.TOP_ID,
                ContentConstants.TOP_NAME)));
        view.put("content", content);
        return view;
    }

    public Map<String, Object> pathEntry(String id, String name) {
        Map<String, Object> entry = new LinkedHashMap<>();
        entry.put("id", id);
        entry.put("name", name);
        return entry;
    }

    public Map<String, Object> metadataProperties(ContentItemEntity item) {
        String json = item.getMetadataJson();
        if (json == null || json.isBlank()) {
            return new LinkedHashMap<>();
        }
        try {
            JsonNode node = objectMapper.readTree(json);
            if (node != null && node.isObject()) {
                @SuppressWarnings("unchecked")
                Map<String, Object> map = objectMapper.convertValue(node, Map.class);
                return new LinkedHashMap<>(map);
            }
        } catch (RuntimeException ignored) {
            // Corrupt metadata reads as empty rather than failing the view.
        }
        return new LinkedHashMap<>();
    }

    private String parentFolderId(ContentItemEntity item) {
        if (item.getParentFolderId() != null) {
            return item.getParentFolderId();
        }
        // Personal/Work roots hang under the synthetic Top folder.
        if (item.isFolder() && item.isSpecial()) {
            return ContentConstants.TOP_ID;
        }
        return null;
    }

    private boolean readOnly(ContentItemEntity item, List<String> permissions) {
        if (permissionService.isWorkRoot(item)) {
            return true;
        }
        if (item.isFolder()) {
            return !permissions.contains(ContentConstants.PERM_CREATE);
        }
        return !permissions.contains(ContentConstants.PERM_EDIT);
    }
}
