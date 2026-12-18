package com.example.spike.form.application;

import java.time.Instant;
import java.util.Collection;
import java.util.Optional;

/**
 * Read/mark access to stored attachment files for submit validation,
 * kept behind an interface so {@link FormSubmissionValidator} stays
 * testable without the content store. The production implementation
 * resolves fileIds against the unified content store in the caller's
 * tenant only: another tenant's file is indistinguishable from a
 * made-up id.
 */
public interface AttachmentFileLookup {

    /** One stored file as the submit validator needs to see it. */
    record AttachmentFile(
            String fileId,
            String name,
            long size,
            String mimeType,
            String definitionId,
            String definitionKey,
            String createdBy,
            String scopeType,
            String scopeId,
            String taskId,
            String processInstanceId,
            String origin,
            Instant submittedAt) {
    }

    /** Latest version of the file in this tenant, or empty. */
    Optional<AttachmentFile> find(String tenantId, String fileId);

    /**
     * Mark files as referenced by a successful submission. This is the
     * "new" boundary for the {@code newOnly} delete policy: a file is
     * new while {@code submittedAt} is null.
     */
    void markSubmitted(String tenantId, Collection<String> fileIds, String actor);
}
