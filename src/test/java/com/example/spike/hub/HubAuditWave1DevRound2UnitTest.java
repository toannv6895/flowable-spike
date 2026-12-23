package com.example.spike.hub;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;

import com.example.spike.history.application.HousekeepingService;
import com.example.spike.history.api.HistoryException;
import com.example.spike.history.api.Housekeeping;
import com.example.spike.hub.application.HubAccessControl;
import org.junit.jupiter.api.Test;

/**
 * Wave1 dev round2 regression (adv-11): fine-grained Hub
 * permissions hub:area:type:action [docs] and housekeeping wizard
 * filter validation. No Spring context needed.
 */
class HubAuditWave1DevRound2UnitTest {

    @Test
    void fineGrainedPermissionScopesWrites() {
        String execute = HubAccessControl.PERM_HOUSEKEEPING_EXECUTE;
        assertThat(HubAccessControl.canWrite(List.of(execute), execute))
                .isTrue();
        // One area's execute does not open another area's write.
        assertThat(HubAccessControl.canWrite(List.of(execute),
                HubAccessControl.instanceAction("terminate"))).isFalse();
        assertThat(HubAccessControl.canWrite(List.of(execute),
                HubAccessControl.jobAction("delete"))).isFalse();
        // Granting an action grants read of the same area/type.
        assertThat(HubAccessControl.canRead(List.of(execute),
                HubAccessControl.PERM_HOUSEKEEPING_READ)).isTrue();
        assertThat(HubAccessControl.canRead(List.of(execute),
                HubAccessControl.PERM_INSTANCE_READ)).isFalse();
    }

    @Test
    void wildcardReaderAndOperator() {
        assertThat(HubAccessControl.canWrite(List.of("hub:job:*"),
                HubAccessControl.jobAction("delete"))).isTrue();
        assertThat(HubAccessControl.canWrite(List.of("hub:*"),
                "hub:content:delete")).isTrue();
        assertThat(HubAccessControl.canRead(
                List.of("access-hub-readonly"),
                HubAccessControl.PERM_AUDIT_READ)).isTrue();
        assertThat(HubAccessControl.canWrite(
                List.of("access-hub-readonly"),
                HubAccessControl.PERM_HOUSEKEEPING_EXECUTE)).isFalse();
        assertThat(HubAccessControl.canWrite(List.of("access-hub"),
                HubAccessControl.PERM_HOUSEKEEPING_EXECUTE)).isTrue();
        assertThat(HubAccessControl.canWrite(List.of(),
                HubAccessControl.PERM_HOUSEKEEPING_EXECUTE)).isFalse();
        // Unknown action token: only the operator reaches the 400.
        assertThat(HubAccessControl.canWrite(
                List.of("hub:instance:work:terminate"),
                HubAccessControl.instanceAction("bogus action")))
                .isFalse();
    }

    @Test
    void housekeepingFilterValidation() {
        assertThatThrownBy(() -> new Housekeeping.RunFilter(
                "task", null, null, null).normalized())
                .isInstanceOf(HistoryException.class);
        assertThatThrownBy(() -> new Housekeeping.RunFilter(
                "process", null, 0, null).normalized())
                .isInstanceOf(HistoryException.class);
        assertThatThrownBy(() -> new Housekeeping.RunFilter(
                "case", null, 501, null).normalized())
                .isInstanceOf(HistoryException.class);
        var ok = new Housekeeping.RunFilter(
                " Process ", " loanApproval ", 100, " dọn tháng 12 ")
                .normalized();
        assertThat(ok.scopeType()).isEqualTo("process");
        assertThat(ok.definitionKey()).isEqualTo("loanApproval");
        assertThat(ok.name()).isEqualTo("dọn tháng 12");
    }
}
