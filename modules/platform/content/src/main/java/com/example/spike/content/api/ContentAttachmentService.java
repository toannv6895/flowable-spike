package com.example.spike.content.api;

import java.time.Instant;
import java.util.Collection;
import java.util.Optional;

/**
 * Attachment-file resolution for form submit validation: a fileId
 * resolves by content-item id, then by legacy id, migrating a legacy
 * form file on first touch. Tenant-scoped: another tenant's file is
 * indistinguishable from a made-up id. Consumer modules are
 * allowlisted in ArchitectureRatchetTest (form).
 */
public interface ContentAttachmentService {

    record AttachmentView(String fileId, String name, long size,
                          String mimeType, String definitionId,
                          String definitionKey, String createdBy,
                          String scopeType, String scopeId, String taskId,
                          String processInstanceId, String origin,
                          Instant submittedAt) {
    }

    /** Latest version of the file in this tenant, or empty. */
    Optional<AttachmentView> find(String tenantId, String fileId);

    /**
     * Mark files as referenced by a successful submission (the "new"
     * boundary for the newOnly delete policy).
     */
    void markSubmitted(String tenantId, Collection<String> fileIds,
                       String actor);
}
