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
 * naming the two pre-6a hub controllers keeps the boundary.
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
                HubController.class, AuditSiloBackfillController.class);
        assertThat(annotation.basePackages()).isEmpty();
        assertThat(annotation.basePackageClasses()).isEmpty();
    }
}
