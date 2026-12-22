package com.example.spike.modeling.application;

import java.util.List;

import com.example.spike.decisionservice.domain.DecisionServiceConstants;
import com.example.spike.decisionservice.infrastructure.persistence.DecisionServiceDefinitionEntity;
import com.example.spike.decisionservice.infrastructure.persistence.DecisionServiceDefinitionRepository;
import com.example.spike.notification.domain.NotificationModelConstants;
import com.example.spike.notification.infrastructure.persistence.NotificationDefinitionEntity;
import com.example.spike.notification.infrastructure.persistence.NotificationDefinitionRepository;

/**
 * Whether an sr:reference notification/decision key will resolve
 * at runtime in a tenant — the same semantics the runtime
 * {@code latestRequired} checks use, so validate and start agree
 * (§7.1, W2-BPMN-REV-IDREF14):
 * <ul>
 *   <li>the latest version must exist and not be soft-deleted
 *       (a derived {@code exists} query still counts deleted
 *       rows, which is how a deleted reference validated clean
 *       and failed at start);</li>
 *   <li>the notification seed materialises unconditionally on
 *       first use, so it resolves while no version exists yet —
 *       but not after it was soft-deleted;</li>
 *   <li>the decision seed only materialises in tenants carrying
 *       the {@code loanDecision} DMN, so it resolves without a
 *       stored version only there; a stored seed version that
 *       still points at that DMN does not resolve where the DMN
 *       is missing either.</li>
 * </ul>
 * Cross-tenant keys read as missing: every lookup is scoped to
 * the tenant, so existence elsewhere never leaks.
 */
final class SrReferenceExistence {

    private SrReferenceExistence() {
    }

    static boolean notificationResolvable(
            NotificationDefinitionRepository repository,
            String tenantId, String key) {
        if (repository == null || tenantId == null || key == null) {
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

    /**
     * @param seedDmnPresent whether the tenant carries the DMN
     *        the decision seed evaluates; {@code null} when the
     *        caller has no definition directory (structural
     *        validation only, seed exempt as before)
     */
    static boolean decisionServiceResolvable(
            DecisionServiceDefinitionRepository repository,
            String tenantId, String key, Boolean seedDmnPresent) {
        if (repository == null || tenantId == null || key == null) {
            return true;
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
            return com.example.spike.decisionservice.application
                    .DecisionServiceDefinitionService.entries(content)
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
