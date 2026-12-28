package com.example.spike;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import com.example.spike.audit.api.AuditTrail;
import com.example.spike.design.api.AppPackages;
import com.example.spike.design.application.SecurityPolicyService;
import com.example.spike.design.infrastructure.persistence.DesignSecurityPolicyEntity;
import com.example.spike.design.infrastructure.persistence.DesignSecurityPolicyRepository;
import com.example.spike.engineshared.api.EngineAccess;
import com.example.spike.engineshared.api.EngineException;
import com.example.spike.governance.api.GovernanceConstants;
import com.example.spike.governance.application.GovernanceService;
import com.example.spike.governance.application.StructuralDiff;
import com.example.spike.governance.infrastructure.persistence.GovApprovalCommentRepository;
import com.example.spike.governance.infrastructure.persistence.GovApprovalRepository;
import com.example.spike.governance.infrastructure.persistence.GovAssignmentEntity;
import com.example.spike.governance.infrastructure.persistence.GovAssignmentRepository;
import com.example.spike.governance.infrastructure.persistence.GovDesignerSeedRepository;
import com.example.spike.governance.infrastructure.persistence.GovPolicyRepository;
import com.example.spike.governance.infrastructure.persistence.GovRevisionRepository;
import com.example.spike.governance.infrastructure.persistence.GovRoleRepository;
import com.example.spike.kernel.error.ApiException;
import com.example.spike.notification.api.NotificationException;
import com.example.spike.notification.application.ApprovalLinkService;
import com.example.spike.notification.application.NotificationAccessControl;
import com.example.spike.notification.application.NotificationService;
import com.example.spike.notification.http.NotificationController;
import com.example.spike.security.api.ManagementAccessControl;
import org.junit.jupiter.api.Test;

/**
 * P0 gate family A-&gt;B (design DL-P0-03/04/11/12), Dev B slice:
 * management / security-policy / governance / engine-access /
 * notification. Every gate: empty identity receives exactly the
 * error a declared caller without the permission receives; tenant
 * from the body is never trusted; governance bootstrap
 * (assignments empty = full, DL-P0-12) is pinned as-is.
 * Event/SLA gates and the SLA SpEL sandbox have module tests
 * (P0EventGateTest, P0SlaGateAndExpressionTest).
 */
class P0GateFamilyBTest {

    // --- ManagementAccessControl ---

    @Test
    void managementEmptyIdentityGetsDeclaredForbiddenError() {
        ManagementAccessControl gate = new ManagementAccessControl();
        var empty = gate.identity(null, null, null);
        assertThat(empty.isSystem()).isFalse();

        java.util.function.Supplier<RuntimeException> forbidden = () ->
                new ApiException("DESIGN_FORBIDDEN", 403,
                        "Design permission is required");
        assertThatThrownBy(() -> gate.requireDesign(empty, forbidden))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.getErrorCode()).isEqualTo("DESIGN_FORBIDDEN");
                    assertThat(e.getStatus()).isEqualTo(403);
                    assertThat(e.getMessage())
                            .isEqualTo("Design permission is required");
                });

        var declaredNoPermission =
                gate.identity("alice", "tenant-a", "access-forms");
        assertThatThrownBy(() -> gate.requireDesign(declaredNoPermission,
                forbidden))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.getErrorCode()).isEqualTo("DESIGN_FORBIDDEN");
                    assertThat(e.getStatus()).isEqualTo(403);
                    assertThat(e.getMessage())
                            .isEqualTo("Design permission is required");
                });

        for (String group : new String[] {
                "access-design", "access-modeling-write", "admin"}) {
            var identity = gate.identity("alice", "tenant-a", group);
            assertThatCode(() -> gate.requireDesign(identity, forbidden))
                    .doesNotThrowAnyException();
        }
    }

    @Test
    void managementTenantNeverComesFromBodyOrHeader() {
        ManagementAccessControl gate = new ManagementAccessControl();
        // Empty identity + spoofed body/header tenant: not trusted.
        var empty = gate.identity(null, null, null);
        assertThat(gate.tenantForWrite(empty, "victim-tenant", "default"))
                .isEqualTo("default");
        assertThat(gate.tenantForRead(empty, "victim-tenant", "default"))
                .isEqualTo("default");
        // Declared identity: body/header tenant never wins either.
        var declared = gate.identity("alice", "tenant-a", "access-design");
        assertThat(gate.tenantForWrite(declared, "victim-tenant", "default"))
                .isEqualTo("tenant-a");
        assertThat(gate.tenantForRead(declared, "victim-tenant", "default"))
                .isEqualTo("tenant-a");
    }

    // --- EngineAccess.isDevMode (design lock + governance rely on it) ---

    @Test
    void engineIdentityIsNeverDevMode() {
        assertThat(new EngineAccess.Identity(null, null, null).isDevMode())
                .isFalse();
        assertThat(new EngineAccess.Identity(null, null, Set.of()).isDevMode())
                .isFalse();
        assertThat(new EngineAccess.Identity("alice", "t", Set.of())
                .isDevMode()).isFalse();
        assertThat(new EngineAccess.Identity("alice", "t", Set.of("admin"))
                .isAdmin()).isTrue();
    }

    // --- SecurityPolicyService devBypass removal ---

    private SecurityPolicyService securityPolicies() {
        DesignSecurityPolicyRepository policies =
                mock(DesignSecurityPolicyRepository.class);
        DesignSecurityPolicyEntity row = new DesignSecurityPolicyEntity(
                "tenant-a", "policy1", "loan-approvers", 1, Instant.now());
        when(policies.findFirstByTenantIdAndPolicyKeyOrderByVersionDesc(
                anyString(), anyString())).thenReturn(Optional.of(row));
        return new SecurityPolicyService(policies, mock(
                com.example.spike.assignment.api.AssignmentTargets.class),
                mock(com.example.spike.security.api.AbacEvaluator.class),
                mock(AuditTrail.class),
                mock(com.example.spike.design.application
                        .ModelReferenceScanner.class));
    }

    @Test
    void securityPolicyEmptyCallerIsDeniedNotBypassed() {
        SecurityPolicyService service = securityPolicies();

        // Empty user + empty groups: previously dev/system bypass.
        var emptyDecision = service.evaluate("tenant-a", null, Set.of(),
                "policy1", "read", null, false);
        assertThat(emptyDecision.allowed()).isFalse();
        assertThat(emptyDecision.devBypass()).isFalse();

        // Declared user, no groups: same denial.
        var declaredDecision = service.evaluate("tenant-a", "alice",
                Set.of(), "policy1", "read", null, false);
        assertThat(declaredDecision.allowed()).isFalse();
        assertThat(declaredDecision.devBypass()).isFalse();

        // enforce() throws the same 403 for the empty caller, and
        // produces no dev-bypass warning.
        assertThatThrownBy(() -> service.enforce("tenant-a", null, Set.of(),
                Set.of("policy1"), "read"))
                .isInstanceOfSatisfying(EngineException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(403);
                });

        // Caller in the allowed group still passes, no warnings.
        assertThat(service.enforce("tenant-a", "alice",
                Set.of("loan-approvers"), Set.of("policy1"), "read"))
                .isEmpty();
        var allowed = service.evaluate("tenant-a", "alice",
                Set.of("loan-approvers"), "policy1", "read", null, false);
        assertThat(allowed.allowed()).isTrue();
        assertThat(allowed.devBypass()).isFalse();
    }

    // --- GovernanceService.appPermissions (+ DL-P0-12 bootstrap pin) ---

    private GovernanceService governance(
            GovAssignmentRepository assignments, GovRoleRepository roles) {
        AppPackages packages = mock(AppPackages.class);
        when(packages.appWorkspace(anyString(), anyString(), any()))
                .thenReturn("ws1");
        return new GovernanceService(packages, mock(StructuralDiff.class),
                mock(GovRevisionRepository.class),
                mock(GovPolicyRepository.class),
                mock(GovApprovalRepository.class),
                mock(GovApprovalCommentRepository.class),
                roles, assignments,
                mock(GovDesignerSeedRepository.class),
                mock(AuditTrail.class),
                "/tmp/flowable-governance-p0-test-git", "",
                "group:admin");
    }

    @Test
    void governanceEmptyIdentityGetsNothingOnceAssignmentsExist() {
        GovAssignmentRepository assignments =
                mock(GovAssignmentRepository.class);
        GovAssignmentEntity assignment = new GovAssignmentEntity();
        assignment.setSubjectType("group");
        assignment.setSubjectKey("app-editors");
        assignment.setRoleKey("editor");
        when(assignments.findByTenantIdAndWorkspaceKeyAndAppKey(
                anyString(), anyString(), anyString()))
                .thenReturn(List.of(assignment));
        GovRoleRepository roles = mock(GovRoleRepository.class);
        when(roles.findByTenantIdAndWorkspaceKeyAndAppKeyOrderByRoleKeyAsc(
                anyString(), anyString(), anyString())).thenReturn(List.of());
        GovernanceService service = governance(assignments, roles);

        var empty = new EngineAccess.Identity(null, "tenant-a", Set.of());
        assertThat(service.appPermissions(empty, "ws1", "app1")).isEmpty();

        var declaredNoGrant = new EngineAccess.Identity(
                "alice", "tenant-a", Set.of("access-design"));
        assertThat(service.appPermissions(declaredNoGrant, "ws1", "app1"))
                .isEmpty();

        var admin = new EngineAccess.Identity(
                "root", "tenant-a", Set.of("admin"));
        assertThat(service.appPermissions(admin, "ws1", "app1"))
                .containsExactlyInAnyOrderElementsOf(
                        GovernanceConstants.PERMISSIONS);
    }

    @Test
    void governanceAssignmentsEmptyGrantsNothingFailClosed() {
        // DL-P0-12 superseded 2026-12-23 (governance fail-open
        // closure): assignments-empty no longer grants full
        // permissions. Ownership comes from explicit bootstrap at
        // app create/import or the legacy reconciler seed; this pin
        // keeps the fail-closed rule from regressing silently.
        GovAssignmentRepository assignments =
                mock(GovAssignmentRepository.class);
        when(assignments.findByTenantIdAndWorkspaceKeyAndAppKey(
                anyString(), anyString(), anyString()))
                .thenReturn(List.of());
        GovernanceService service =
                governance(assignments, mock(GovRoleRepository.class));

        var declared = new EngineAccess.Identity(
                "alice", "tenant-a", Set.of("access-design"));
        assertThat(service.appPermissions(declared, "ws1", "app1"))
                .isEmpty();
    }

    // --- NotificationAccessControl / controller ---

    @Test
    void notificationMissingUserIs403DeclaredUserPasses() {
        NotificationAccessControl gate = new NotificationAccessControl();

        var empty = gate.identity(null, null, null);
        assertThatThrownBy(() -> gate.requireDeclaredUser(empty))
                .isInstanceOfSatisfying(NotificationException.class, e -> {
                    assertThat(e.getErrorCode())
                            .isEqualTo("NOTIFICATION_FORBIDDEN");
                    assertThat(e.getStatus()).isEqualTo(403);
                });
        // Tenant/groups without a user do not satisfy the gate.
        var noUser = gate.identity(null, "tenant-a", "admin");
        assertThatThrownBy(() -> gate.requireDeclaredUser(noUser))
                .isInstanceOf(NotificationException.class);
        var blankUser = gate.identity("  ", "tenant-a", null);
        assertThatThrownBy(() -> gate.requireDeclaredUser(blankUser))
                .isInstanceOf(NotificationException.class);

        var declared = gate.identity("alice", "tenant-a", null);
        assertThatCode(() -> gate.requireDeclaredUser(declared))
                .doesNotThrowAnyException();
        assertThat(declared.effectiveTenant()).isEqualTo("tenant-a");
    }

    @Test
    void notificationControllerGatesQueueButNotApprovalLink() {
        NotificationService notifications = mock(NotificationService.class);
        when(notifications.list(anyString(), any(), any(), anyInt()))
                .thenReturn(List.of());
        ApprovalLinkService links = mock(ApprovalLinkService.class);
        when(links.status(anyString())).thenReturn(null);
        NotificationController controller = new NotificationController(
                notifications, links, new NotificationAccessControl());

        assertThatThrownBy(() -> controller.listEmails(
                null, null, null, null, null, 10))
                .isInstanceOfSatisfying(NotificationException.class, e -> {
                    assertThat(e.getErrorCode())
                            .isEqualTo("NOTIFICATION_FORBIDDEN");
                    assertThat(e.getStatus()).isEqualTo(403);
                });
        assertThat(controller.listEmails(
                "alice", "tenant-a", null, null, null, 10)).isEmpty();

        // Public approval-link status stays public (token is the
        // credential); the gate must not be applied there.
        assertThatCode(() -> controller.approvalLinkStatus("token"))
                .doesNotThrowAnyException();
    }
}
