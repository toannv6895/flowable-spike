package com.example.spike.sla.application;

import com.example.spike.engineshared.api.SlaReferencePort;
import com.example.spike.sla.api.SlaDefaults;
import com.example.spike.sla.infrastructure.persistence.SlaDefinitionRepository;
import org.springframework.stereotype.Component;

/**
 * Adapter for modeling's {@link SlaReferencePort} (step 5): the one
 * sla file that references the port. Semantics are byte-for-byte the
 * checks the two validators ran before the port existed — tenant
 * passed verbatim to both the seed materialisation and the
 * repository read, no tenant normalisation here, no catch, no audit
 * row added, no transaction annotation of its own (the repository
 * read joins the caller's transaction; seed materialisation keeps
 * its own REQUIRES_NEW insert-only transaction inside
 * {@link SlaDefinitionService#ensureSeed}).
 */
@Component
public class SlaReferencePortAdapter implements SlaReferencePort {

    private final SlaDefinitionRepository repository;
    private final SlaDefinitionService definitionService;

    public SlaReferencePortAdapter(SlaDefinitionRepository repository,
                                   SlaDefinitionService definitionService) {
        this.repository = repository;
        this.definitionService = definitionService;
    }

    @Override
    public boolean definitionExists(String tenantId, String key,
                                    SeedPolicy seedPolicy) {
        boolean seedKey = SlaDefaults.SEED_SLA_KEY.equals(key);
        switch (seedPolicy) {
            case COUNT_AS_EXISTING -> {
                if (seedKey) {
                    return true;
                }
            }
            case MATERIALISE -> {
                if (seedKey) {
                    definitionService.ensureSeed(tenantId);
                }
            }
            case STORED_ONLY -> {
                // Hand-built wiring: no materialisation, no
                // count-as-existing; the stored row decides.
            }
        }
        return repository
                .findFirstByTenantIdAndSlaKeyOrderByVersionDesc(
                        tenantId, key)
                .isPresent();
    }
}
