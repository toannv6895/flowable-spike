package com.example.spike.engineshared.application;

import com.example.spike.engineshared.api.SrReferenceKeySyntax;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;

import com.example.spike.decisionservice.api.DecisionServiceConstants;
import com.example.spike.decisionservice.infrastructure.persistence.DecisionServiceDefinitionEntity;
import com.example.spike.decisionservice.infrastructure.persistence.DecisionServiceDefinitionRepository;
import com.example.spike.engineshared.api.ReferenceCatalogPort;
import com.example.spike.notification.api.NotificationModelConstants;
import com.example.spike.engineshared.api.SrReferenceKeys;
import com.example.spike.notification.infrastructure.persistence.NotificationDefinitionEntity;
import com.example.spike.notification.infrastructure.persistence.NotificationDefinitionRepository;
import org.junit.jupiter.api.Test;

/**
 * Step 7c cluster A contract pins: the core-side vocabulary
 * constants stay equal to the platform modules' frozen strings
 * (DL7-11), and the catalog adapters keep the exact
 * seed/soft-delete/broken-content semantics the validators and
 * ensurer had before the ports (design §4.1/§4.2).
 */
class Step7cDevAContractTest {

    @Test
    void coreVocabularyConstantsPinPlatformStrings() {
        assertThat(SrReferenceKeySyntax.DECISION_SERVICE_KEY)
                .isEqualTo(SrReferenceKeys.DECISION_SERVICE_KEY);
        assertThat(ReferenceCatalogPort.DECISION_SEED_DMN_KEY)
                .isEqualTo(DecisionServiceConstants.SEED_DMN_KEY);
    }

    @Test
    void notificationSeedSoftDeleteAndGhost() {
        NotificationDefinitionRepository repository =
                mock(NotificationDefinitionRepository.class);
        var catalog = Step7cDevAFakes.notificationCatalog(repository);
        when(repository
                .findByTenantIdAndNotificationKeyOrderByVersionDesc(
                        anyString(), anyString()))
                .thenReturn(List.of());
        // Seed unmaterialised counts; ghost does not.
        assertThat(catalog.resolvable("acme",
                NotificationModelConstants.SEED_KEY,
                ReferenceCatalogPort.Kind.NOTIFICATION,
                ReferenceCatalogPort.SeedPolicy.COUNT_AS_EXISTING))
                .isTrue();
        assertThat(catalog.resolvable("acme", "ghostNotification",
                ReferenceCatalogPort.Kind.NOTIFICATION,
                ReferenceCatalogPort.SeedPolicy.COUNT_AS_EXISTING))
                .isFalse();
        // Soft-deleted seed no longer resolves.
        var deleted = new NotificationDefinitionEntity("id-1",
                "acme", NotificationModelConstants.SEED_KEY, "Seed",
                1, "{}", Instant.now());
        deleted.setDeleted(true);
        when(repository
                .findByTenantIdAndNotificationKeyOrderByVersionDesc(
                        anyString(), anyString()))
                .thenReturn(List.of(deleted));
        assertThat(catalog.resolvable("acme",
                NotificationModelConstants.SEED_KEY,
                ReferenceCatalogPort.Kind.NOTIFICATION,
                ReferenceCatalogPort.SeedPolicy.COUNT_AS_EXISTING))
                .isFalse();
        // Structural nulls read as resolvable.
        assertThat(catalog.resolvable(null, "x",
                ReferenceCatalogPort.Kind.NOTIFICATION,
                ReferenceCatalogPort.SeedPolicy.COUNT_AS_EXISTING))
                .isTrue();
        assertThat(catalog.resolvable("acme", null,
                ReferenceCatalogPort.Kind.NOTIFICATION,
                ReferenceCatalogPort.SeedPolicy.COUNT_AS_EXISTING))
                .isTrue();
    }

    @Test
    void decisionSeedNeedsItsDmn() {
        DecisionServiceDefinitionRepository repository =
                mock(DecisionServiceDefinitionRepository.class);
        var catalog = Step7cDevAFakes.decisionCatalog(repository);
        when(repository
                .findByTenantIdAndDecisionServiceKeyOrderByVersionDesc(
                        anyString(), anyString()))
                .thenReturn(List.of());
        String seed = DecisionServiceConstants.SEED_KEY;
        assertThat(resolvable(catalog, seed, Boolean.TRUE)).isTrue();
        assertThat(resolvable(catalog, seed, Boolean.FALSE))
                .isFalse();
        // No definition directory: seed exempt, as before.
        assertThat(resolvable(catalog, seed, null)).isTrue();
        assertThat(resolvable(catalog, "ghostService", Boolean.TRUE))
                .isFalse();
    }

    @Test
    void storedSeedStillEvaluatingMissingDmnDoesNotResolve() {
        DecisionServiceDefinitionRepository repository =
                mock(DecisionServiceDefinitionRepository.class);
        var catalog = Step7cDevAFakes.decisionCatalog(repository);
        String seed = DecisionServiceConstants.SEED_KEY;
        var untouched = new DecisionServiceDefinitionEntity("id-1",
                "acme", seed, "Seed", 1,
                "{\"outputDecisions\":[{\"decisionKey\":"
                        + "\"loanDecision\"}]}",
                Instant.now());
        when(repository
                .findByTenantIdAndDecisionServiceKeyOrderByVersionDesc(
                        anyString(), anyString()))
                .thenReturn(List.of(untouched));
        assertThat(resolvable(catalog, seed, Boolean.FALSE))
                .isFalse();
        assertThat(resolvable(catalog, seed, Boolean.TRUE)).isTrue();
        // Broken stored content is not exempt either.
        var broken = new DecisionServiceDefinitionEntity("id-2",
                "acme", seed, "Seed", 2, "{not json", Instant.now());
        when(repository
                .findByTenantIdAndDecisionServiceKeyOrderByVersionDesc(
                        anyString(), anyString()))
                .thenReturn(List.of(broken));
        assertThat(resolvable(catalog, seed, Boolean.FALSE))
                .isFalse();
    }

    @Test
    void catalogLookupSeedSoftDeleteBrokenAndPackaged() {
        DecisionServiceDefinitionRepository repository =
                mock(DecisionServiceDefinitionRepository.class);
        var catalog = Step7cDevAFakes.decisionServiceCatalog(
                repository);
        String seed = DecisionServiceConstants.SEED_KEY;
        when(repository
                .findByTenantIdAndDecisionServiceKeyOrderByVersionDesc(
                        anyString(), anyString()))
                .thenReturn(List.of());
        var absentSeed = catalog.lookup("acme", seed);
        assertThat(absentSeed.exists()).isTrue();
        assertThat(absentSeed.seedFallback()).isTrue();
        assertThat(absentSeed.packaged()).hasSize(1);
        assertThat(absentSeed.packaged().get(0).decisionKey())
                .isEqualTo(DecisionServiceConstants
                        .SEED_DECISION_KEY);
        assertThat(catalog.lookup("acme", "ghostService").exists())
                .isFalse();

        var deletedSeed = new DecisionServiceDefinitionEntity(
                "id-1", "acme", seed, "Seed", 1, "{}", Instant.now());
        deletedSeed.setDeleted(true);
        when(repository
                .findByTenantIdAndDecisionServiceKeyOrderByVersionDesc(
                        anyString(), anyString()))
                .thenReturn(List.of(deletedSeed));
        var deleted = catalog.lookup("acme", seed);
        // Validate reads not-exists; the ensurer still falls back
        // to the seed DMN (pre-port asymmetry, preserved).
        assertThat(deleted.exists()).isFalse();
        assertThat(deleted.packaged()).isEmpty();
        assertThat(deleted.seedFallback()).isTrue();

        var broken = new DecisionServiceDefinitionEntity("id-2",
                "acme", "svc", "Svc", 1, "{not json", Instant.now());
        when(repository
                .findByTenantIdAndDecisionServiceKeyOrderByVersionDesc(
                        anyString(), anyString()))
                .thenReturn(List.of(broken));
        var brokenLookup = catalog.lookup("acme", "svc");
        assertThat(brokenLookup.exists()).isTrue();
        assertThat(brokenLookup.packaged()).isEmpty();
        assertThat(brokenLookup.seedFallback()).isFalse();

        var stored = new DecisionServiceDefinitionEntity("id-3",
                "acme", "svc", "Svc", 1,
                "{\"outputDecisions\":[{\"decisionKey\":\"dmnA\","
                        + "\"decisionId\":\"decA\"},"
                        + "{\"decisionKey\":\"dmnB\"}]}",
                Instant.now());
        when(repository
                .findByTenantIdAndDecisionServiceKeyOrderByVersionDesc(
                        anyString(), anyString()))
                .thenReturn(List.of(stored));
        var storedLookup = catalog.lookup("acme", "svc");
        assertThat(storedLookup.exists()).isTrue();
        assertThat(storedLookup.packaged())
                .extracting(p -> p.decisionKey() + "/"
                        + p.decisionId())
                .containsExactly("dmnA/decA", "dmnB/null");
    }

    private static boolean resolvable(ReferenceCatalogPort catalog,
                                      String key,
                                      Boolean seedDmnPresent) {
        return catalog.resolvable("acme", key,
                ReferenceCatalogPort.Kind.DECISION_SERVICE,
                ReferenceCatalogPort.SeedPolicy.COUNT_AS_EXISTING,
                seedDmnPresent);
    }
}
