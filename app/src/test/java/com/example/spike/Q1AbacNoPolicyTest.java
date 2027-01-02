package com.example.spike;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.Optional;
import java.util.Set;

import org.junit.jupiter.api.Test;

import com.example.spike.audit.api.AuditTrail;
import com.example.spike.design.application.ModelReferenceScanner;
import com.example.spike.design.application.SecurityPolicyService;
import com.example.spike.design.infrastructure.persistence
        .DesignSecurityPolicyEntity;
import com.example.spike.design.infrastructure.persistence
        .DesignSecurityPolicyRepository;
import com.example.spike.engineshared.api.EngineException;

/**
 * Q1 ABAC no-policy fail-closed (2027-01-02): warn mode (default)
 * allows + counts would-deny; enforce mode denies no-policy while
 * a defined policy still allows its group and denies others.
 */
class Q1AbacNoPolicyTest {

    private SecurityPolicyService service(String mode) {
        DesignSecurityPolicyRepository policies =
                mock(DesignSecurityPolicyRepository.class);
        DesignSecurityPolicyEntity row = new DesignSecurityPolicyEntity(
                "tenant-a", "policy1", "loan-approvers", 1,
                Instant.now());
        when(policies.findFirstByTenantIdAndPolicyKeyOrderByVersionDesc(
                anyString(), anyString())).thenReturn(Optional.of(row));
        return new SecurityPolicyService(policies, mock(
                com.example.spike.assignment.api.AssignmentTargets.class),
                mock(com.example.spike.security.api.AbacEvaluator.class),
                mock(AuditTrail.class), mock(ModelReferenceScanner.class),
                mode);
    }

    @Test
    void warnModeAllowsNoPolicyAndCountsWouldDeny() {
        SecurityPolicyService s = service("warn");
        assertThat(s.allowsPermission("tenant-a", "alice", Set.of(),
                Set.of(), "task.view", null)).isTrue();
        assertThat(s.enforce("tenant-a", "alice", Set.of(), Set.of(),
                "read")).isEmpty();
        assertThat(s.permissionsFor("tenant-a", "alice", Set.of(),
                Set.of(), "task", null)).isNotEmpty();
        assertThat(s.noPolicyWouldDenyCount()).isEqualTo(3);
    }

    @Test
    void enforceModeDeniesNoPolicy() {
        SecurityPolicyService s = service("enforce");
        assertThat(s.allowsPermission("tenant-a", "alice", Set.of(),
                Set.of(), "task.view", null)).isFalse();
        assertThat(s.allows("tenant-a", "alice", Set.of(), Set.of(),
                "read", null)).isFalse();
        assertThat(s.permissionsFor("tenant-a", "alice", Set.of(),
                Set.of(), "task", null)).isEmpty();
        assertThatThrownBy(() -> s.enforce("tenant-a", "alice",
                Set.of(), Set.of(), "read"))
                .isInstanceOfSatisfying(EngineException.class,
                        e -> assertThat(e.getStatus()).isEqualTo(403));
        assertThatThrownBy(() -> s.enforcePermission("tenant-a",
                "alice", Set.of(), Set.of(), "task.view", null))
                .isInstanceOfSatisfying(EngineException.class,
                        e -> assertThat(e.getStatus()).isEqualTo(403));
    }

    @Test
    void enforceModeStillHonoursDefinedPolicy() {
        SecurityPolicyService s = service("enforce");
        // Policy allow: caller in allowed group passes.
        assertThat(s.enforce("tenant-a", "alice",
                Set.of("loan-approvers"), Set.of("policy1"), "read"))
                .isEmpty();
        // Policy deny: caller outside the group is denied.
        assertThatThrownBy(() -> s.enforce("tenant-a", "bob",
                Set.of("users"), Set.of("policy1"), "read"))
                .isInstanceOfSatisfying(EngineException.class,
                        e -> assertThat(e.getStatus()).isEqualTo(403));
        assertThat(s.allowsPermission("tenant-a", "bob", Set.of("users"),
                Set.of("policy1"), "task.view", null)).isFalse();
    }

    @Test
    void invalidModeFailsFastInsteadOfSilentWarn() {
        // QA2 minor: a typo like "enforced" must not silently warn.
        assertThatThrownBy(() -> service("enforced"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("warn")
                .hasMessageContaining("enforce");
        assertThatThrownBy(() -> service("off"))
                .isInstanceOf(IllegalStateException.class);
        // Case/whitespace variants of the real values still work.
        assertThat(service(" ENFORCE ").noPolicyAllows("tenant-a",
                "alice", "read")).isFalse();
        assertThat(service("").noPolicyAllows("tenant-a", "alice",
                "read")).isTrue();
    }

    @Test
    void defaultConstructorIsWarn() {
        DesignSecurityPolicyRepository policies =
                mock(DesignSecurityPolicyRepository.class);
        SecurityPolicyService s = new SecurityPolicyService(policies,
                mock(com.example.spike.assignment.api
                        .AssignmentTargets.class),
                mock(com.example.spike.security.api.AbacEvaluator.class),
                mock(AuditTrail.class), mock(ModelReferenceScanner.class));
        assertThat(s.noPolicyAllows("tenant-a", "alice", "read"))
                .isTrue();
    }
}
