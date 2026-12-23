package com.example.spike.hub;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Set;

import com.example.spike.history.application.HousekeepingService;
import com.example.spike.history.api.HistoryException;
import com.example.spike.history.api.Housekeeping;
import com.example.spike.hub.application.HubAccessControl;
import com.example.spike.hub.domain.HubConstants;
import org.junit.jupiter.api.Test;

/**
 * Wave1 fresh findings (dev round): housekeeping manual gate,
 * instance action taxonomy, overview least-privilege areas.
 */
class HubAuditWave1FreshUnitTest {

    private static Housekeeping.RunFilter filter(
            String scope, String definitionKey) {
        return new Housekeeping.RunFilter(scope, definitionKey,
                null, null);
    }

    @Test
    void manualHousekeepingRequiresStatedFilter() {
        assertThatThrownBy(() -> HousekeepingService
                .requireManualFilter(filter(null, null)))
                .isInstanceOf(HistoryException.class);
        assertThatThrownBy(() -> HousekeepingService
                .requireManualFilter(filter(null, null)))
                .isInstanceOf(HistoryException.class);
        // Preview/dry-run too: scope "all" alone is not a filter
        // (wave1 regression adversarial-2).
        assertThatThrownBy(() -> HousekeepingService
                .requireManualFilter(filter("all", null)))
                .isInstanceOf(HistoryException.class);
        // Narrowing filter: process/case scope or a definition.
        assertThatThrownBy(() -> HousekeepingService
                .requireManualFilter(filter("all", null)))
                .isInstanceOf(HistoryException.class);
        assertThatCode(() -> HousekeepingService
                .requireManualFilter(filter("process", null)))
                .doesNotThrowAnyException();
        assertThatCode(() -> HousekeepingService
                .requireManualFilter(filter("case", null)))
                .doesNotThrowAnyException();
        assertThatCode(() -> HousekeepingService
                .requireManualFilter(filter("all", "loanCase")))
                .doesNotThrowAnyException();
        assertThatCode(() -> HousekeepingService
                .requireManualFilter(filter(null, "loanCase")))
                .doesNotThrowAnyException();
    }

    @Test
    void instanceActionTaxonomyIsClosed() {
        // Task-only assign/unassign/delegate joined the closed
        // taxonomy with the Hub P0 merge; bulk stays the four below.
        assertThat(HubConstants.INSTANCE_ACTIONS).containsExactlyInAnyOrder(
                "suspend", "activate", "terminate", "delete",
                "assign", "unassign", "delegate");
        assertThat(HubConstants.BULK_INSTANCE_ACTIONS)
                .containsExactlyInAnyOrder("suspend", "activate",
                        "terminate", "delete");
        assertThat(HubConstants.INSTANCE_ACTIONS)
                .doesNotContain("completed", "explode-qa3");
    }

    @Test
    void overviewAreasFollowReadPermissions() {
        Set<String> jobOnly = Set.of(HubAccessControl.PERM_JOB_READ);
        assertThat(HubAccessControl.canRead(jobOnly,
                HubAccessControl.PERM_JOB_READ)).isTrue();
        assertThat(HubAccessControl.canRead(jobOnly,
                HubAccessControl.PERM_INSTANCE_READ)).isFalse();
        assertThat(HubAccessControl.canRead(jobOnly,
                HubAccessControl.PERM_CONTENT_READ)).isFalse();
        assertThat(HubAccessControl.canRead(jobOnly,
                HubAccessControl.PERM_INDEX_READ)).isFalse();

        Set<String> auditOnly = Set.of(HubAccessControl.PERM_AUDIT_READ);
        assertThat(HubAccessControl.canRead(auditOnly,
                HubAccessControl.PERM_INSTANCE_READ)).isFalse();
        assertThat(HubAccessControl.canRead(auditOnly,
                HubAccessControl.PERM_JOB_READ)).isFalse();

        Set<String> housekeepingOnly = Set.of(
                HubAccessControl.PERM_HOUSEKEEPING_EXECUTE);
        assertThat(HubAccessControl.canRead(housekeepingOnly,
                HubAccessControl.PERM_INSTANCE_READ)).isFalse();
        assertThat(HubAccessControl.canRead(housekeepingOnly,
                HubAccessControl.PERM_CONTENT_READ)).isFalse();

        // Operator / reader still read every area.
        assertThat(HubAccessControl.canRead(Set.of("access-hub"),
                HubAccessControl.PERM_INSTANCE_READ)).isTrue();
        assertThat(HubAccessControl.canRead(
                Set.of("access-hub-readonly"),
                HubAccessControl.PERM_INDEX_READ)).isTrue();
    }
}
