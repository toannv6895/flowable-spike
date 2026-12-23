package com.example.spike.form.application;

import java.util.Collection;
import java.util.Optional;

import com.example.spike.content.api.ContentAttachmentService;
import org.springframework.stereotype.Component;

/**
 * {@link AttachmentFileLookup} over the content attachment contract
 * (step 4: resolution/migration/mark logic lives in content now;
 * this adapter only maps the view record so submit validation and
 * its tests are unchanged). Transaction attributes live on the
 * content service: find migrates on touch, so it is a write.
 */
@Component
public class ContentAttachmentLookup implements AttachmentFileLookup {

    private final ContentAttachmentService attachmentService;

    public ContentAttachmentLookup(
            ContentAttachmentService attachmentService) {
        this.attachmentService = attachmentService;
    }

    @Override
    public Optional<AttachmentFile> find(String tenantId, String fileId) {
        return attachmentService.find(tenantId, fileId)
                .map(view -> new AttachmentFile(view.fileId(), view.name(),
                        view.size(), view.mimeType(), view.definitionId(),
                        view.definitionKey(), view.createdBy(),
                        view.scopeType(), view.scopeId(), view.taskId(),
                        view.processInstanceId(), view.origin(),
                        view.submittedAt()));
    }

    @Override
    public void markSubmitted(String tenantId, Collection<String> fileIds,
                              String actor) {
        attachmentService.markSubmitted(tenantId, fileIds, actor);
    }
}
