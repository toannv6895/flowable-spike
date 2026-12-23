package com.example.spike.form.application;

import java.util.List;
import java.util.Optional;

import com.example.spike.content.api.LegacyFormFilePort;
import com.example.spike.form.infrastructure.persistence.FormFileEntity;
import com.example.spike.form.infrastructure.persistence.FormFileRepository;
import org.springframework.stereotype.Component;

/**
 * Adapter for content's {@link LegacyFormFilePort} over the legacy
 * {@code form_file} repository: exact-tenant lookups, list order
 * createdAt desc / fileId desc, tenant-bound delete (step 6a). No
 * transaction annotation
 * of its own; repository calls join the caller's transaction, so the
 * delete keeps its position in the content delete order.
 */
@Component
public class LegacyFormFileAdapter implements LegacyFormFilePort {

    private final FormFileRepository formFiles;

    public LegacyFormFileAdapter(FormFileRepository formFiles) {
        this.formFiles = formFiles;
    }

    @Override
    public Optional<LegacyFile> find(String tenantId, String fileId) {
        return formFiles.findByFileIdAndTenantId(fileId, tenantId)
                .map(LegacyFormFileAdapter::toLegacyFile);
    }

    @Override
    public List<LegacyFile> listByTenant(String tenantId) {
        return formFiles.findByTenantIdOrderByCreatedAtDescFileIdDesc(tenantId)
                .stream().map(LegacyFormFileAdapter::toLegacyFile).toList();
    }

    @Override
    public void deleteById(String tenantId, String legacyId) {
        formFiles.findByFileIdAndTenantId(legacyId, tenantId)
                .ifPresent(formFiles::delete);
    }

    private static LegacyFile toLegacyFile(FormFileEntity entity) {
        return new LegacyFile(entity.getFileId(), entity.getName(),
                entity.getContentType(), entity.getSize(),
                entity.getStorageName(), entity.getActor(),
                entity.getCreatedAt());
    }
}
