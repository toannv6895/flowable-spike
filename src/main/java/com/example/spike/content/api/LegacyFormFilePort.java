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
 * fileId desc, as the queries they replace. Step 6a:
 * {@code deleteById} takes the tenant explicitly and deletes only a
 * row of that tenant (closing the step-4 carry-over where a legacy
 * row of another tenant could be deleted by primary key).
 */
public interface LegacyFormFilePort {

    record LegacyFile(String fileId, String name, String contentType,
                      long size, String storageName, String actor,
                      Instant createdAt) {
    }

    Optional<LegacyFile> find(String tenantId, String fileId);

    List<LegacyFile> listByTenant(String tenantId);

    void deleteById(String tenantId, String legacyId);
}
