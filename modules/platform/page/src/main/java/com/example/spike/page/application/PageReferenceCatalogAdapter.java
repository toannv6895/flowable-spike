package com.example.spike.page.application;

import com.example.spike.engineshared.api.ReferenceCatalogPort;
import com.example.spike.page.infrastructure.persistence.PageDefinitionRepository;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;

/**
 * Adapter for modeling's {@link ReferenceCatalogPort}, kind
 * {@link Kind#PAGE} (step 7c, cluster B): the one page file that
 * references the port. The check is byte-for-byte the CMMN
 * checker's pre-port read — latest version in the tenant exactly
 * as given (no normalisation), never writes, no catch, no
 * transaction annotation of its own. Pages have no seed, so every
 * seed policy is the same stored-only read; only
 * {@link SeedPolicy#STORED_ONLY} is measured.
 */
@Component
@Qualifier("pageReferenceCatalog")
public class PageReferenceCatalogAdapter implements ReferenceCatalogPort {

    private final PageDefinitionRepository repository;

    public PageReferenceCatalogAdapter(
            PageDefinitionRepository repository) {
        this.repository = repository;
    }

    @Override
    public boolean resolvable(String tenantId, String key, Kind kind,
                              SeedPolicy seedPolicy) {
        if (kind != Kind.PAGE) {
            throw new IllegalArgumentException(
                    "page catalog adapter serves PAGE, not " + kind);
        }
        return repository
                .findFirstByTenantIdAndPageKeyOrderByVersionDesc(
                        tenantId, key)
                .isPresent();
    }
}
