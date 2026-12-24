package com.example.spike.form.application;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;
import com.example.spike.audit.api.AuditDefaults;
import com.example.spike.audit.api.AuditTrail;
import com.example.spike.content.api.ContentCaller;
import com.example.spike.content.api.ContentConstants;
import com.example.spike.content.api.ContentDefinitions;
import com.example.spike.content.api.ContentException;
import com.example.spike.content.api.ContentFileService;
import com.example.spike.content.api.ContentScopeService;
import com.example.spike.form.domain.AttachmentFields;
import com.example.spike.form.domain.ErrorCodes;
import com.example.spike.form.api.FormDefaults;
import com.example.spike.form.api.FormException;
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
 * anyone in the tenant could delete any file). List/download are
 * scoped the same way (adv-9): list returns only the actor's own
 * files (system sees the tenant), download requires creator, system,
 * or a user related to the file's work scope — another tenant user's
 * file reads as 404, so ids cannot be enumerated into downloads.
 */
@Service
public class FormFileService {

    /**
     * Upload result returned to the client; fileId goes into form
     * variables. DOC-06 adds the attached content type, metadata and
     * the scope the file landed in.
     */
    public record StoredFile(String fileId, String name, long size,
                             String contentType, String definitionId,
                             String definitionKey,
                             Map<String, Object> metadataProperties,
                             String scopeType, String scopeId) {
    }

    /**
     * DOC-06 upload options: work scope, content type by id or key,
     * metadata properties (JSON object string), and the form field
     * context ({@code formKey}+{@code componentId}) whose attachment
     * config the server enforces at upload time.
     */
    public record UploadOptions(String scopeType, String scopeId,
                                String definitionId, String definitionKey,
                                String metadataProperties,
                                String formKey, String componentId) {

        public static UploadOptions scope(String scopeType, String scopeId) {
            return new UploadOptions(scopeType, scopeId, null, null, null,
                    null, null);
        }
    }

    /** Download payload: metadata plus the byte stream (caller closes). */
    public record DownloadedFile(String name, String contentType, long size, InputStream content) {
    }

    private final ContentFileService contentService;
    private final ContentDefinitions definitionService;
    private final AttachmentComponentResolver componentResolver;
    private final ContentScopeService scopeResolver;
    private final AuditTrail auditTrail;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public FormFileService(ContentFileService contentService,
                           ContentDefinitions definitionService,
                           AttachmentComponentResolver componentResolver,
                           ContentScopeService scopeResolver,
                           AuditTrail auditTrail) {
        this.contentService = contentService;
        this.definitionService = definitionService;
        this.componentResolver = componentResolver;
        this.scopeResolver = scopeResolver;
        this.auditTrail = auditTrail;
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
        return store(tenantId, file, actor, system,
                UploadOptions.scope(scopeType, scopeId));
    }

    /**
     * DOC-06 upload: optional content type + metadata attached right
     * away (definition validated in the caller's tenant), and when a
     * form field context is given its validExtensions/maxSize/
     * allowedContentModels are enforced before anything is stored.
     * Scope handling is unchanged: task/case scope folder after the
     * case document config, else the actor's Personal folder.
     */
    @Transactional
    public StoredFile store(String tenantId, MultipartFile file, String actor,
                            boolean system, UploadOptions options) {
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
        String tenant = effectiveTenant(tenantId);
        ContentCaller caller = caller(tenant, actor, system);
        try {
            JsonNode component = componentResolver.resolve(tenant,
                    options.formKey(), options.componentId());
            AttachmentConfig config = component == null ? null
                    : AttachmentConfig.parse(component);
            String definitionId = resolveDefinitionId(tenant, options);
            String definitionKey = definitionId == null ? null
                    : definitionService.required(tenant, definitionId).key();
            if (config != null) {
                enforceUploadConfig(config, file.getOriginalFilename(),
                        bytes.length, definitionKey);
            }
            String metadataJson = metadataJson(options, definitionId);
            String parentFolderId;
            if (options.scopeType() != null && options.scopeId() != null
                    && !options.scopeId().isBlank()) {
                parentFolderId = contentService.uploadFolderForScope(caller,
                        options.scopeType(), options.scopeId());
            } else {
                parentFolderId = system ? null
                        : contentService.ensurePersonalFolder(caller);
            }
            ContentFileService.ItemView item = contentService.createFile(caller,
                    new ContentFileService.LegacyFileCommand(parentFolderId,
                            file.getOriginalFilename(), bytes, null,
                            file.getContentType(), ContentConstants.ORIGIN_FORM,
                            null, definitionId, metadataJson));
            return new StoredFile(item.id(), item.name(), item.size(),
                    item.mimeType(), item.definitionId(), definitionKey,
                    metadataView(item), item.scopeType(),
                    item.scopeId());
        } catch (ContentException e) {
            throw map(e);
        }
    }

    /** definitionId and/or definitionKey -> one validated definition id. */
    private String resolveDefinitionId(String tenant, UploadOptions options) {
        String byId = blankToNull(options.definitionId());
        String byKey = blankToNull(options.definitionKey());
        if (byId == null && byKey == null) {
            return null;
        }
        String fromKey = byKey == null ? null
                : definitionService.requiredByKey(tenant, byKey).id();
        if (byId != null) {
            definitionService.required(tenant, byId);
            if (fromKey != null && !fromKey.equals(byId)) {
                throw new FormException(ErrorCodes.FILE_INVALID, 400,
                        ContentConstants.PROBLEM_DEFINITION_NOT_FOUND,
                        "definitionId and definitionKey do not match");
            }
            return byId;
        }
        return fromKey;
    }

    /** Field config enforced at upload (submit re-checks everything). */
    private void enforceUploadConfig(AttachmentConfig config, String name,
                                     long size, String definitionKey) {
        if (!config.validExtensions().isEmpty()) {
            String extension = AttachmentConfig.extensionOf(name);
            boolean allowed = extension != null
                    && (config.validExtensions().contains(extension)
                            || ("jpg".equals(extension)
                                    && config.validExtensions()
                                            .contains("jpeg"))
                            || ("jpeg".equals(extension)
                                    && config.validExtensions()
                                            .contains("jpg")));
            if (!allowed) {
                throw new FormException(ErrorCodes.FILE_INVALID, 422,
                        ProblemIds.ATTACHMENT_EXTENSION_NOT_ALLOWED,
                        "File extension is not allowed for this field (valid: "
                                + String.join(", ",
                                        config.validExtensions()) + ")");
            }
        }
        if (config.maxSize() != null && size > config.maxSize()) {
            throw new FormException(ErrorCodes.FILE_INVALID, 413,
                    ProblemIds.ATTACHMENT_FILE_TOO_LARGE,
                    "File is " + size + " bytes, over the "
                            + config.maxSize() + " byte limit for this field");
        }
        if (definitionKey != null && !config.allowedContentModels().isEmpty()
                && !config.allowedContentModels().contains(definitionKey)) {
            throw new FormException(ErrorCodes.FILE_INVALID, 422,
                    ProblemIds.ATTACHMENT_CONTENT_MODEL_NOT_ALLOWED,
                    "Content type " + definitionKey
                            + " is not allowed for this field (allowed: "
                            + String.join(", ",
                                    config.allowedContentModels()) + ")");
        }
    }

    /**
     * Metadata JSON to store: the client's metadataProperties object
     * with {@code type} set to the definition id (observed shape), or
     * just {@code {type}} when only a definition was given.
     */
    private String metadataJson(UploadOptions options, String definitionId) {
        String raw = blankToNull(options.metadataProperties());
        if (raw == null && definitionId == null) {
            return null;
        }
        ObjectNode properties;
        if (raw == null) {
            properties = objectMapper.createObjectNode();
        } else {
            JsonNode parsed;
            try {
                parsed = objectMapper.readTree(raw);
            } catch (RuntimeException e) {
                throw new FormException(ErrorCodes.FILE_INVALID, 400,
                        "metadataProperties must be a JSON object");
            }
            if (parsed == null || !parsed.isObject()) {
                throw new FormException(ErrorCodes.FILE_INVALID, 400,
                        "metadataProperties must be a JSON object");
            }
            properties = (ObjectNode) parsed;
        }
        if (definitionId != null) {
            properties.put("type", definitionId);
        }
        return properties.toString();
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> metadataView(ContentFileService.ItemView item) {
        if (item.metadataJson() == null) {
            return Map.of();
        }
        try {
            return objectMapper.readValue(item.metadataJson(), Map.class);
        } catch (RuntimeException e) {
            return Map.of();
        }
    }

    private String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    /**
     * Metadata of the actor's own form files, newest first (adv-9:
     * never the whole tenant); system identity lists the tenant.
     * Bytes stay stored.
     */
    @Transactional
    public Map<String, Object> list(String tenantId, String actor,
                                    boolean system) {
        String tenant = effectiveTenant(tenantId);
        contentService.migrateFormFiles(tenant);
        List<Map<String, Object>> items = contentService.listFormFiles(tenant)
                .stream()
                .filter(item -> system
                        || (actor != null && actor.equals(item.createdBy())))
                .map(this::toView).toList();
        return Map.of("items", items);
    }

    /**
     * Delete a file's bytes and metadata. Another tenant's file and an
     * unknown file are both 404; a same-tenant non-creator is 403.
     */
    @Transactional
    public void delete(String tenantId, String fileId, String actor, boolean system) {
        delete(tenantId, fileId, actor, system, null, null);
    }

    /**
     * DOC-06 delete with the field's allowDelete policy, resolved from
     * the stored definition named by {@code formKey}+{@code componentId}
     * (never from a client-sent policy). Without a field context the
     * default {@code newOnly} applies. Non-creator stays 403, another
     * tenant's file stays 404.
     */
    @Transactional
    public void delete(String tenantId, String fileId, String actor,
                       boolean system, String formKey, String componentId) {
        String tenant = effectiveTenant(tenantId);
        contentService.migrateFormFile(tenant, fileId);
        JsonNode component = componentResolver.resolve(tenant, formKey,
                componentId);
        String policy = component == null
                ? AttachmentFields.DEFAULT_DELETE_POLICY
                : AttachmentConfig.deletePolicy(component);
        try {
            contentService.deleteFormFile(caller(tenant, actor, system),
                    fileId, deletePolicy(policy));
        } catch (ContentException e) {
            throw map(e);
        }
    }

    /**
     * DOC-06 Document Gallery query over the content store (scope /
     * definition keys / name / mime), view-permission filtered.
     */
    @Transactional
    public Map<String, Object> gallery(String tenantId, String actor,
                                       boolean system,
                                       java.util.Set<String> groups,
                                       String scopeType, String scopeId,
                                       List<String> definitionKeys,
                                       String nameLike, String mimeType,
                                       int maxRows) {
        String tenant = effectiveTenant(tenantId);
        contentService.migrateFormFiles(tenant);
        ContentCaller caller = new ContentCaller(tenant, actor,
                groups == null ? java.util.Set.of() : groups, system);
        return contentService.queryGallery(caller, scopeType, scopeId,
                definitionKeys, nameLike, mimeType, maxRows);
    }

    /**
     * Download bytes (adv-9): creator, system, or a user related to
     * the file's work scope (task assignee/candidate, case/process
     * starter via the content scope service). Anyone else in the tenant
     * gets the same 404 as an unknown file.
     */
    @Transactional
    public DownloadedFile download(String tenantId, String fileId,
                                   String actor, boolean system,
                                   Set<String> groups) {
        String tenant = effectiveTenant(tenantId);
        contentService.migrateFormFile(tenant, fileId);
        try {
            ContentFileService.ItemView item = contentService.requiredFormFile(tenant, fileId);
            if (!canDownload(tenant, item, actor, system, groups)) {
                throw new FormException(ErrorCodes.FILE_NOT_FOUND, 404,
                        ProblemIds.FILE_NOT_FOUND,
                        "File " + fileId + " not found");
            }
            byte[] bytes = contentService.formFileBytes(tenant, fileId);
            // P0 elements: form-file downloads (incl. preview fetches)
            // leave an audit row, same trail as upload/delete.
            if (auditTrail != null) {
                auditTrail.record(AuditTrail.AuditEvent.user(
                        tenant, AuditDefaults.CONTENT, "download",
                        system ? null : actor, "contentItem", item.id(),
                        AuditDefaults.SUCCESS, item.name()));
            }
            return new DownloadedFile(item.name(), item.mimeType(),
                    item.size(), new ByteArrayInputStream(bytes));
        } catch (ContentException e) {
            throw map(e);
        }
    }

    private boolean canDownload(String tenant, ContentFileService.ItemView item,
                                String actor, boolean system,
                                Set<String> groups) {
        if (system || (actor != null && actor.equals(item.createdBy()))) {
            return true;
        }
        if (actor == null || item.scopeType() == null
                || !ContentConstants.ENGINE_SCOPES.contains(item.scopeType())) {
            return false;
        }
        return scopeResolver.isRelated(tenant, item.scopeType(),
                item.scopeId(), actor,
                groups == null ? Set.of() : groups);
    }

    private Map<String, Object> toView(ContentFileService.ItemView item) {
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("fileId", item.id());
        view.put("name", item.name());
        view.put("size", item.size());
        view.put("contentType", item.mimeType());
        view.put("actor", item.createdBy());
        view.put("tenantId", item.tenantId());
        view.put("createdAt", item.createdAt().toString());
        view.put("definitionId", item.definitionId());
        view.put("scopeType", item.scopeType());
        view.put("scopeId", item.scopeId());
        view.put("submitted", item.submittedAt() != null);
        return view;
    }

    /**
     * Schema delete-policy string to the content enum; an unknown
     * value maps to ALL, exactly as the string comparison it replaces
     * (only none/newOnly blocked).
     */
    private ContentFileService.DeletePolicy deletePolicy(String policy) {
        if (AttachmentFields.DELETE_NONE.equals(policy)) {
            return ContentFileService.DeletePolicy.NONE;
        }
        if (AttachmentFields.DELETE_NEW_ONLY.equals(policy)) {
            return ContentFileService.DeletePolicy.NEW_ONLY;
        }
        return ContentFileService.DeletePolicy.ALL;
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
