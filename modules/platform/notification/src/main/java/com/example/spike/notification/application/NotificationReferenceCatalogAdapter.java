package com.example.spike.notification.application;

import java.util.List;

import com.example.spike.engineshared.api.ReferenceCatalogPort;
import com.example.spike.notification.api.NotificationModelConstants;
import com.example.spike.notification.infrastructure.persistence.NotificationDefinitionEntity;
import com.example.spike.notification.infrastructure.persistence.NotificationDefinitionRepository;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;

/**
 * Adapter for modeling's {@link ReferenceCatalogPort}, kind
 * {@link Kind#NOTIFICATION} (step 7c, cluster A): the one
 * notification file that references the catalog port. Semantics
 * are byte-for-byte the check the two validators ran before the
 * port existed (the old {@code SrReferenceExistence} in
 * modeling): the latest version must exist and not be
 * soft-deleted — a derived {@code exists} query still counts
 * deleted rows, which is how a deleted reference validated
 * clean and failed at start — and the seed counts as existing
 * while no version exists yet because it materialises
 * unconditionally on first runtime use, but not after it was
 * soft-deleted. Tenant passed verbatim (raw tenant, as both
 * validators did), no write under any seed policy, no catch,
 * no transaction annotation of its own (the repository read
 * joins the caller's transaction). Cross-tenant keys read as
 * missing: the lookup is tenant-scoped, so existence elsewhere
 * never leaks.
 */
@Component
@Qualifier("notificationReferenceCatalog")
public class NotificationReferenceCatalogAdapter
        implements ReferenceCatalogPort {

    private final NotificationDefinitionRepository repository;

    public NotificationReferenceCatalogAdapter(
            NotificationDefinitionRepository repository) {
        this.repository = repository;
    }

    @Override
    public boolean resolvable(String tenantId, String key, Kind kind,
                              SeedPolicy seedPolicy) {
        if (tenantId == null || key == null) {
            return true; // no directory: structural validation only
        }
        List<NotificationDefinitionEntity> versions = repository
                .findByTenantIdAndNotificationKeyOrderByVersionDesc(
                        tenantId, key);
        if (versions == null || versions.isEmpty()) {
            return NotificationModelConstants.SEED_KEY.equals(key);
        }
        return !versions.get(0).isDeleted();
    }
}
