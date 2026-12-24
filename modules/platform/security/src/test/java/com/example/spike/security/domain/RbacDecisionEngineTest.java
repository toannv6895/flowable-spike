package com.example.spike.security.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.Test;

import com.example.spike.security.api.RbacModels.Grant;
import com.example.spike.security.api.RbacModels.Scope;
import com.example.spike.security.domain.RbacDecisionEngine.EffectiveGrant;

/**
 * Luật quyết định RBAC: deny thắng allow cùng scope, scope hẹp
 * thắng scope rộng, không khớp thì deny, wildcard một segment.
 */
class RbacDecisionEngineTest {

    private final RbacDecisionEngine engine = new RbacDecisionEngine();
    private static final Scope WS = new Scope("workspace", "ws-1");
    private static final Scope APP = new Scope("app", "app-1");

    private static EffectiveGrant grant(String permission, String effect,
                                        Scope grantScope,
                                        Scope assignmentScope) {
        return new EffectiveGrant(
                new Grant(permission, effect, grantScope), "role-a",
                "group", "sales", assignmentScope);
    }

    @Test
    void noMatchingGrantDeniesByDefault() {
        var decision = engine.decide(List.of(), "work:case:view",
                List.of());
        assertThat(decision.allowed()).isFalse();
        assertThat(decision.reason()).isEqualTo("no-matching-grant");
    }

    @Test
    void denyWinsOverAllowAtSameScope() {
        var decision = engine.decide(List.of(
                grant("work:case:view", "allow", Scope.tenant(),
                        Scope.tenant()),
                grant("work:case:view", "deny", Scope.tenant(),
                        Scope.tenant())),
                "work:case:view", List.of());
        assertThat(decision.allowed()).isFalse();
        assertThat(decision.matchedEffect()).isEqualTo("deny");
    }

    @Test
    void narrowAllowBeatsBroadDeny() {
        var decision = engine.decide(List.of(
                grant("work:case:view", "deny", Scope.tenant(),
                        Scope.tenant()),
                grant("work:case:view", "allow", APP, Scope.tenant())),
                "work:case:view", List.of(WS, APP));
        assertThat(decision.allowed()).isTrue();
        assertThat(decision.specificity()).isEqualTo(2);
        assertThat(decision.matchedScope()).isEqualTo(APP);
    }

    @Test
    void narrowDenyBeatsBroadAllow() {
        var decision = engine.decide(List.of(
                grant("work:case:delete", "allow", Scope.tenant(),
                        Scope.tenant()),
                grant("work:case:delete", "deny", WS, Scope.tenant())),
                "work:case:delete", List.of(WS, APP));
        assertThat(decision.allowed()).isFalse();
        assertThat(decision.specificity()).isEqualTo(1);
    }

    @Test
    void narrowGrantDoesNotApplyOutsideItsScope() {
        var decision = engine.decide(List.of(
                grant("work:case:view", "allow", APP, Scope.tenant())),
                "work:case:view", List.of(WS, new Scope("app", "app-2")));
        assertThat(decision.allowed()).isFalse();
    }

    @Test
    void assignmentScopeNarrowsRole() {
        var grants = List.of(grant("work:case:view", "allow",
                Scope.tenant(), APP));
        assertThat(engine.decide(grants, "work:case:view",
                List.of(WS, APP)).allowed()).isTrue();
        assertThat(engine.decide(grants, "work:case:view",
                List.of(WS)).allowed()).isFalse();
    }

    @Test
    void wildcardMatchesOneSegmentOnly() {
        var grants = List.of(grant("hub:*:read", "allow",
                Scope.tenant(), Scope.tenant()));
        assertThat(engine.decide(grants, "hub:oauth:read", List.of())
                .allowed()).isTrue();
        assertThat(engine.decide(grants, "hub:oauth:write", List.of())
                .allowed()).isFalse();
        assertThat(RbacDecisionEngine.permissionMatches("hub:*",
                "hub:oauth:read")).isFalse();
    }
}
