package com.example.spike.decisionservice.application;

import java.util.List;

import com.example.spike.decisionservice.api.DecisionServiceConstants;
import com.example.spike.decisionservice.infrastructure.persistence.DecisionServiceDefinitionRepository;
import com.example.spike.engineshared.api.DecisionServiceCatalogPort;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

/**
 * Adapter for modeling's {@link DecisionServiceCatalogPort}
 * (step 7c, cluster A): a decisionservice file that references
 * the port. Semantics are byte-for-byte the lookup the CMMN
 * reference checker and the referenced-DMN ensurer ran before
 * the port existed, combined into one DTO (see the port
 * contract for which caller reads which field): latest version,
 * soft-delete honoured; the seed counts as existing before its
 * first materialisation with its default packaged DMN; broken
 * stored content reports exists with no packaged decisions.
 * Tenant passed verbatim — the checker passes its effective
 * tenant, the ensurer the raw tenant, exactly as before — no
 * write, no seed materialisation, no catch beyond the
 * unreadable-content case both callers already handled, no
 * transaction annotation of its own.
 */
@Component
public class DecisionServiceCatalogAdapter
        implements DecisionServiceCatalogPort {

    private final DecisionServiceDefinitionRepository repository;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public DecisionServiceCatalogAdapter(
            DecisionServiceDefinitionRepository repository) {
        this.repository = repository;
    }

    @Override
    public DecisionServiceReference lookup(String tenantId,
                                           String key) {
        var versions = repository
                .findByTenantIdAndDecisionServiceKeyOrderByVersionDesc(
                        tenantId, key);
        boolean seed = DecisionServiceConstants.SEED_KEY.equals(key);
        if (versions == null || versions.isEmpty()) {
            // Runtime seeds the loan decision service on first
            // read, so referencing it in a fresh tenant is not
            // dangling — its packaged DMN may still be missing,
            // checked by the caller.
            return seed
                    ? new DecisionServiceReference(true, List.of(
                            new PackagedDecision(
                                    DecisionServiceConstants
                                            .SEED_DECISION_KEY, null)),
                            true)
                    : new DecisionServiceReference(false, List.of(),
                            false);
        }
        var latest = versions.get(0);
        if (latest.isDeleted()) {
            // Validate: not exists. Ensurer: a soft-deleted seed
            // still falls back to the seed DMN it would evaluate
            // on materialisation (seedFallback), as before.
            return new DecisionServiceReference(false, List.of(),
                    seed);
        }
        try {
            var content = objectMapper.readTree(
                    latest.getContentJson());
            List<PackagedDecision> packaged =
                    DecisionServiceDefinitionService.entries(content)
                            .stream()
                            .map(entry -> new PackagedDecision(
                                    entry.decisionKey(),
                                    entry.decisionId()))
                            .toList();
            return new DecisionServiceReference(true, packaged,
                    false);
        } catch (RuntimeException e) {
            // Unreadable stored content fails at runtime too;
            // report as a service with no runnable decisions.
            return new DecisionServiceReference(true, List.of(),
                    false);
        }
    }
}
