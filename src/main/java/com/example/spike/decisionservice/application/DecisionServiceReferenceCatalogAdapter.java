package com.example.spike.decisionservice.application;

import java.util.List;

import com.example.spike.decisionservice.api.DecisionServiceConstants;
import com.example.spike.decisionservice.infrastructure.persistence.DecisionServiceDefinitionEntity;
import com.example.spike.decisionservice.infrastructure.persistence.DecisionServiceDefinitionRepository;
import com.example.spike.engineshared.api.ReferenceCatalogPort;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;

/**
 * Adapter for modeling's {@link ReferenceCatalogPort}, kind
 * {@link Kind#DECISION_SERVICE} (step 7c, cluster A): a
 * decisionservice file that references the catalog port.
 * Semantics are byte-for-byte the check the two validators ran
 * before the port existed (the old {@code SrReferenceExistence}
 * in modeling): the latest version must exist and not be
 * soft-deleted; the seed only materialises in tenants carrying
 * the {@code loanDecision} DMN, so it resolves without a stored
 * version only there (the caller reports that DMN's presence as
 * {@code seedDmnPresent}, {@code null} when it has no definition
 * directory and the seed stays exempt); a stored seed version
 * that still points at that DMN does not resolve where the DMN
 * is missing either. Tenant passed verbatim (raw tenant, as
 * both validators did), no write under any seed policy, no
 * catch, no transaction annotation of its own (the repository
 * read joins the caller's transaction). Cross-tenant keys read
 * as missing.
 */
@Component
@Qualifier("decisionServiceReferenceCatalog")
public class DecisionServiceReferenceCatalogAdapter
        implements ReferenceCatalogPort {

    private final DecisionServiceDefinitionRepository repository;

    public DecisionServiceReferenceCatalogAdapter(
            DecisionServiceDefinitionRepository repository) {
        this.repository = repository;
    }

    @Override
    public boolean resolvable(String tenantId, String key, Kind kind,
                              SeedPolicy seedPolicy) {
        return resolvable(tenantId, key, kind, seedPolicy, null);
    }

    @Override
    public boolean resolvable(String tenantId, String key, Kind kind,
                              SeedPolicy seedPolicy,
                              Boolean seedDmnPresent) {
        if (tenantId == null || key == null) {
            return true; // no directory: structural validation only
        }
        List<DecisionServiceDefinitionEntity> versions = repository
                .findByTenantIdAndDecisionServiceKeyOrderByVersionDesc(
                        tenantId, key);
        boolean seed = DecisionServiceConstants.SEED_KEY.equals(key);
        if (versions == null || versions.isEmpty()) {
            return seed && !Boolean.FALSE.equals(seedDmnPresent);
        }
        DecisionServiceDefinitionEntity latest = versions.get(0);
        if (latest.isDeleted()) {
            return false;
        }
        if (seed && Boolean.FALSE.equals(seedDmnPresent)
                && storedSeedEvaluatesSeedDmn(latest)) {
            // Stored seed still evaluating the loanDecision DMN
            // this tenant does not carry: ensureSeed retires an
            // untouched seed and evaluate fails on an edited one
            // that kept the reference, so it does not resolve.
            return false;
        }
        return true;
    }

    /**
     * True when a stored seed version's entries still evaluate
     * the seed DMN. Parses the entry decisionKeys (the same
     * normalization evaluate uses) instead of substring-matching
     * the whole content: a seed edited to another DMN whose
     * mappings or description still mention "loanDecision" was
     * blocked as a ghost even though it runs
     * (W2-BPMN-REV-IDREF20).
     */
    private static boolean storedSeedEvaluatesSeedDmn(
            DecisionServiceDefinitionEntity latest) {
        if (latest.getContentJson() == null) {
            return false;
        }
        try {
            var content = new tools.jackson.databind.ObjectMapper()
                    .readTree(latest.getContentJson());
            return DecisionServiceDefinitionService.entries(content)
                    .stream()
                    .anyMatch(entry -> DecisionServiceConstants
                            .SEED_DMN_KEY.equals(entry.decisionKey()));
        } catch (RuntimeException e) {
            // Unreadable stored content fails at evaluate; do not
            // exempt it here.
            return true;
        }
    }
}
