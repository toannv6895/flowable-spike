package com.example.spike.content.api;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * Form/task file capability of the content store (step 4 contract):
 * the part of the content service form and work use, including lazy
 * migration of the legacy stores. Consumer modules are allowlisted in
 * ArchitectureRatchetTest (form, work); transaction attributes live on
 * the content service behind this contract exactly as before the
 * refactor (migrate-on-touch is a write, requiredFormFile/formFileBytes
 * are read-only), and the synchronized folder-creation lock is the
 * content service's own.
 */
public interface ContentFileService {

    /** One content item as form/work callers read it (no entity leak). */
    record ItemView(String id, String tenantId, String name, String mimeType,
                    long size, String scopeType, String scopeId, String taskId,
                    String processInstanceId, String origin, String definitionId,
                    String metadataJson, String description, String url,
                    String createdBy, Instant createdAt, Instant submittedAt) {
    }

    /**
     * Legacy adapter write (form file / task document) with optional
     * content type + metadata attached at upload time; {@code definitionId}
     * is validated against the caller's tenant.
     */
    record LegacyFileCommand(String parentFolderId, String name, byte[] bytes,
                             String url, String contentTypeHint, String origin,
                             String description, String definitionId,
                             String metadataJson) {

        public LegacyFileCommand(String parentFolderId, String name, byte[] bytes,
                                 String url, String contentTypeHint, String origin,
                                 String description) {
            this(parentFolderId, name, bytes, url, contentTypeHint, origin,
                    description, null, null);
        }
    }

    /**
     * Attachment delete policy from the form definition: {@code NONE}
     * blocks every non-system delete, {@code NEW_ONLY} blocks deleting a
     * file a successful submission already referenced, {@code ALL} keeps
     * the creator rule only. Form maps its schema string onto this enum;
     * an unknown value maps to {@code ALL}, as before.
     */
    enum DeletePolicy {
        NONE, NEW_ONLY, ALL
    }

    /** Folder uploads for a scope land in; returns the folder id. */
    String uploadFolderForScope(ContentCaller caller, String scopeType,
                                String scopeId);

    /** The caller's Personal folder id, created on first use. */
    String ensurePersonalFolder(ContentCaller caller);

    ItemView createFile(ContentCaller caller, LegacyFileCommand command);

    /** Latest form-origin files of the tenant, newest first. */
    List<ItemView> listFormFiles(String tenant);

    /** Form-origin item or 404 (library items are not form files). */
    ItemView requiredFormFile(String tenant, String fileId);

    /** Creator-or-system delete under the field's delete policy. */
    void deleteFormFile(ContentCaller caller, String fileId,
                        DeletePolicy policy);

    byte[] formFileBytes(String tenant, String fileId);

    /** Document Gallery query over the content store. */
    Map<String, Object> queryGallery(ContentCaller caller, String scopeType,
                                     String scopeId,
                                     List<String> definitionKeys,
                                     String nameLike, String mimeType,
                                     int maxRows);

    /** Latest files attached to a task (any origin), newest first. */
    List<ItemView> listTaskDocuments(String tenant, String taskId);

    /** Bytes of a task document by content id or legacy attachment id. */
    byte[] taskDocumentBytes(String tenant, String taskId, String documentId);

    /** Full content item view for a task document row. */
    Map<String, Object> itemViewFor(ContentCaller caller, String itemId);

    /** Lazy-migrate every legacy form file of the tenant. */
    void migrateFormFiles(String tenant);

    /** Lazy-migrate one legacy form file, keeping its id. */
    void migrateFormFile(String tenant, String fileId);

    /** Lazy-migrate a task's engine attachments. */
    void migrateTaskAttachments(ContentCaller caller, String taskId);
}
