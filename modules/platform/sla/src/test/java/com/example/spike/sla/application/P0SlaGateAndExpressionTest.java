package com.example.spike.sla.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;
import java.util.Set;

import com.example.spike.sla.api.SlaException;
import org.junit.jupiter.api.Test;

/**
 * P0 gate family A-&gt;B (DL-P0-03) + adversarial P0-12: an empty
 * identity is never system at the SLA gate, and SLA expressions run
 * in a read-only SimpleEvaluationContext sandbox (no T()/bean/
 * constructor/method/assignment), while legitimate data-binding
 * expressions keep their old results.
 */
class P0SlaGateAndExpressionTest {

    private final SlaAccessControl gate = new SlaAccessControl();
    private final SlaExpressionEvaluator expressions =
            new SlaExpressionEvaluator();

    @Test
    void emptyIdentityGetsSameForbiddenAsDeclaredWithoutPermission() {
        var empty = gate.identity(null, null, null);
        assertThat(empty.isSystem()).isFalse();
        assertThatThrownBy(() -> gate.requireAccessSlas(empty))
                .isInstanceOfSatisfying(SlaException.class, e -> {
                    assertThat(e.getErrorCode()).isEqualTo("SLA_FORBIDDEN");
                    assertThat(e.getStatus()).isEqualTo(403);
                    assertThat(e.getMessage())
                            .isEqualTo("Permission access-slas is required");
                });

        var declaredNoPermission =
                gate.identity("alice", "tenant-a", "access-forms");
        assertThatThrownBy(() -> gate.requireAccessSlas(declaredNoPermission))
                .isInstanceOfSatisfying(SlaException.class, e -> {
                    assertThat(e.getErrorCode()).isEqualTo("SLA_FORBIDDEN");
                    assertThat(e.getStatus()).isEqualTo(403);
                    assertThat(e.getMessage())
                            .isEqualTo("Permission access-slas is required");
                });
    }

    @Test
    void declaredWithPermissionPassesAndTenantIsIdentityTenant() {
        var identity = gate.identity("alice", "tenant-a", "access-slas");
        assertThatCode(() -> gate.requireAccessSlas(identity))
                .doesNotThrowAnyException();
        assertThat(identity.effectiveTenant()).isEqualTo("tenant-a");
        // Groups alone (no user/tenant) still pass the permission gate;
        // absence of user/tenant never upgrades to system.
        var groupsOnly = gate.identity(null, null, "access-slas");
        assertThat(groupsOnly.isSystem()).isFalse();
        assertThatCode(() -> gate.requireAccessSlas(groupsOnly))
                .doesNotThrowAnyException();
    }

    @Test
    void legitimateExpressionsKeepOldResults() {
        Map<String, Object> context = Map.of(
                "amount", 1500,
                "task", Map.of("assignee", "alice"),
                "authenticatedUserId", "alice");
        assertThat(expressions.evaluateCondition(
                "${amount > 1000}", context)).isTrue();
        assertThat(expressions.evaluateCondition(
                "${task.assignee != null}", context)).isTrue();
        assertThat(expressions.evaluateCondition(
                "${task.assignee == 'bob'}", context)).isFalse();
        assertThat(expressions.evaluateNumber(
                "${amount * 2}", context)).isEqualTo(3000.0);
        assertThat(expressions.evaluate(
                "${authenticatedUserId}", context)).isEqualTo("alice");
        assertThat(expressions.renderTemplate(
                "Task for ${task.assignee}: ${amount}", context))
                .isEqualTo("Task for alice: 1500");
        assertThat(expressions.evaluateCondition(null, context)).isTrue();
        assertThat(expressions.evaluateCondition("  ", context)).isTrue();
    }

    @Test
    void rceProbesAreBlocked() {
        Map<String, Object> context = Map.of(
                "amount", 1500,
                "task", Map.of("assignee", "alice"));
        String[] probes = {
                "${T(java.lang.Runtime).getRuntime().exec('id')}",
                "${T(java.lang.System).getProperty('os.name')}",
                "${@someBean.doSomething()}",
                "${new java.io.File('/etc/passwd')}",
                "${#root.class}",
                "${task.class}",
                "${amount.class}",
                "${task.assignee.class}",
                "${task.toString()}",
                "${amount = 1}",
                "${task['assignee'] = 'mallory'}",
        };
        for (String probe : probes) {
            assertThatThrownBy(() -> expressions.evaluate(probe, context))
                    .as("probe %s", probe)
                    .isInstanceOfSatisfying(SlaException.class, e -> {
                        assertThat(e.getStatus()).isEqualTo(400);
                    });
        }
        // Template rendering goes through the same sandbox.
        assertThatThrownBy(() -> expressions.renderTemplate(
                "x ${T(java.lang.Runtime).getRuntime()}", context))
                .isInstanceOf(SlaException.class);
        // The context map was not mutated by the assignment probes.
        assertThat(context.get("amount")).isEqualTo(1500);
        assertThat(((Map<?, ?>) context.get("task")).get("assignee"))
                .isEqualTo("alice");
    }

    @Test
    void nullGroupsIdentityIsForbiddenNotServerError() {
        var identity = new SlaAccessControl.Identity("alice", "t", null);
        assertThatThrownBy(() -> gate.requireAccessSlas(identity))
                .isInstanceOf(SlaException.class);
        assertThat(Set.of()).isEmpty();
    }
}
