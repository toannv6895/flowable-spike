package com.example.spike.form.application;

import com.example.spike.form.api.FormDefaults;
import com.example.spike.form.infrastructure.persistence.FormDefinitionRepository;
import com.example.spike.engineshared.api.ReferenceCatalogPort;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;

/**
 * Adapter for modeling's {@link ReferenceCatalogPort}, kind
 * {@link Kind#FORM} (step 7c, cluster B): the one form file that
 * references the port. Semantics are byte-for-byte the checks the
 * two validators ran before the port existed — tenant passed
 * verbatim to both the seed materialisation and the repository
 * read, no tenant normalisation here, no catch, no transaction
 * annotation of its own (the repository read joins the caller's
 * transaction; seed materialisation keeps its insert-only
 * behaviour inside {@link FormDefinitionService#ensureSeed}).
 *
 * <p>Only {@link SeedPolicy#MATERIALISE} may write, and only for
 * the seed key. {@link SeedPolicy#COUNT_AS_EXISTING} (BPMN
 * validate) and {@link SeedPolicy#STORED_ONLY} (hand-built CMMN
 * checker) are the same plain latest-version read the validators
 * ran before: an unmaterialised seed does not count as existing.
 */
@Component
@Qualifier("formReferenceCatalog")
public class FormReferenceCatalogAdapter implements ReferenceCatalogPort {

    private final FormDefinitionRepository repository;
    private final FormDefinitionService definitionService;

    public FormReferenceCatalogAdapter(
            FormDefinitionRepository repository,
            FormDefinitionService definitionService) {
        this.repository = repository;
        this.definitionService = definitionService;
    }

    @Override
    public boolean resolvable(String tenantId, String key, Kind kind,
                              SeedPolicy seedPolicy) {
        if (kind != Kind.FORM) {
            throw new IllegalArgumentException(
                    "form catalog adapter serves FORM, not " + kind);
        }
        // EXP-W5-5: seed form materialises lazily per tenant, and
        // only on the CMMN validate path (MATERIALISE).
        if (seedPolicy == SeedPolicy.MATERIALISE
                && FormDefaults.SEED_FORM_KEY.equals(key)) {
            definitionService.ensureSeed(tenantId);
        }
        return repository
                .findFirstByTenantIdAndFormKeyOrderByVersionDesc(
                        tenantId, key)
                .isPresent();
    }
}
