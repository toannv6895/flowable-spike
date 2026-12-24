package com.example.spike.hub.api;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.ControllerAdviceBean;

/**
 * Permanent regression pin for the step 6a verifier major: the audit
 * controllers moved into {@code hub.api} must keep their pre-6a handler
 * chain (controller-local handlers + the global ApiErrorHandler), so a
 * FlowableException on {@code /api/audit/**} is not rewritten to
 * 400 HUB_INVALID by the hub handler. {@code basePackageClasses} scopes
 * by package and would capture them; only {@code assignableTypes}
 * naming the hub controllers explicitly keeps the boundary.
 * HubSecretController must stay listed (QA hub-inspect-2 §6.1: its
 * 403/404/400/503 errors escaped as 500 while it was missing; the
 * HTTP statuses themselves are pinned by HubSecretHttpTest).
 * HubOAuthClientController is listed for the same reason
 * (lát 1 2026-12-24: 403/404/400/409 keep status + stable
 * code, pinned by HubOAuthClientHttpTest). The parity
 * 2026-12-24 tenant-variable/panel/ops controllers are listed
 * for the same reason (pinned by HubParity20261224Test).
 */
class HubExceptionHandlerScopeTest {

    private final ControllerAdviceBean advice = adviceBean();

    private static ControllerAdviceBean adviceBean() {
        DefaultListableBeanFactory beanFactory =
                new DefaultListableBeanFactory();
        beanFactory.registerSingleton("hubExceptionHandler",
                new HubExceptionHandler());
        ControllerAdvice annotation = AnnotatedElementUtils
                .findMergedAnnotation(HubExceptionHandler.class,
                        ControllerAdvice.class);
        return new ControllerAdviceBean("hubExceptionHandler", beanFactory,
                annotation);
    }

    @Test
    void appliesToPreExistingHubControllers() {
        assertThat(advice.isApplicableToBeanType(HubController.class))
                .isTrue();
        assertThat(advice.isApplicableToBeanType(
                AuditSiloBackfillController.class)).isTrue();
        assertThat(advice.isApplicableToBeanType(
                HubSecretController.class)).isTrue();
        assertThat(advice.isApplicableToBeanType(
                HubOAuthClientController.class)).isTrue();
        assertThat(advice.isApplicableToBeanType(
                HubTenantVariableController.class)).isTrue();
        assertThat(advice.isApplicableToBeanType(
                HubPanelController.class)).isTrue();
        assertThat(advice.isApplicableToBeanType(
                HubOpsController.class)).isTrue();
    }

    @Test
    void doesNotApplyToAuditControllersSharingHubApiPackage() {
        assertThat(advice.isApplicableToBeanType(
                UnifiedAuditController.class)).isFalse();
        assertThat(advice.isApplicableToBeanType(
                ScopedAuditTrailController.class)).isFalse();
        assertThat(advice.isApplicableToBeanType(
                AuditQuickwitController.class)).isFalse();
    }

    @Test
    void scopeIsAssignableTypesNotPackageScope() {
        RestControllerAdvice annotation = HubExceptionHandler.class
                .getAnnotation(RestControllerAdvice.class);
        assertThat(annotation).isNotNull();
        assertThat(annotation.assignableTypes()).containsExactlyInAnyOrder(
                HubController.class, AuditSiloBackfillController.class,
                HubSecretController.class,
                HubOAuthClientController.class,
                HubTenantVariableController.class,
                HubPanelController.class, HubOpsController.class);
        assertThat(annotation.basePackages()).isEmpty();
        assertThat(annotation.basePackageClasses()).isEmpty();
    }
}
