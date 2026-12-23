package com.example.spike.content.api;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * Driven port (step 4): content's access to the legacy {@code form_file}
 * rows during lazy migration and delete cleanup, without depending on
 * form. Only the owning module (content) and the adapter module (form)
 * may reference this port; ArchitectureRatchetTest enforces the
 * allowlist. Lookups are exact-tenant and list order is createdAt desc,
 * fileId desc, as the queries they replace. {@code deleteById} deletes
 * by primary key without a tenant predicate, exactly as before: the row
 * is already tenant-scoped through the content item being deleted
 * (carry-over, step4-adversarial-review m6).
 */
public interface LegacyFormFilePort {

    record LegacyFile(String fileId, String name, String contentType,
                      long size, String storageName, String actor,
                      Instant createdAt) {
    }

    Optional<LegacyFile> find(String tenantId, String fileId);

    List<LegacyFile> listByTenant(String tenantId);

    void deleteById(String legacyId);
}
