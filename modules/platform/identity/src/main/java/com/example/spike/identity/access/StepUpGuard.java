package com.example.spike.identity.access;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import com.example.spike.identity.application.BffSessionService;
import com.example.spike.identity.application.IdentityClaimMapper;
import com.example.spike.identity.domain.ErrorCodes;
import com.example.spike.identity.domain.IdentityException;
import com.example.spike.identity.infrastructure.security.JwtIdentityBridgeFilter;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.stereotype.Component;

/**
 * MFA step-up gate for sensitive actions (deploy, package rollback,
 * identity config, identity rollback, deprovision policy) and for
 * weakening the step-up policy itself. Reads acr/amr/auth_time from
 * the BFF session or the mapped Bearer identity; when the tenant
 * policy requires step-up and it is not satisfied, throws 403
 * IDENTITY_STEP_UP_REQUIRED with the step-up URL the frontend
 * redirects to (IdP re-auth with acr_values + prompt=login +
 * max_age=0).
 *
 * <p>Break-glass (own-decision, narrowed by P0 DL-P0-03): a caller
 * with no OIDC/SAML session or Bearer identity cannot step up and is
 * not gated <b>only in the dev profile</b> (dev-header operations).
 * Outside dev an unauthenticated caller reaching a sensitive action
 * is rejected 401 {@code IDENTITY_UNAUTHENTICATED} — the filter chain
 * should already have stopped it; this is the second layer, and
 * there is no HTTP break-glass in production. A pwd-only
 * authenticated admin session is NOT break-glass and cannot weaken
 * an enabled policy.
 */
@Component
public class StepUpGuard
        implements com.example.spike.identity.api.StepUpGuard {
    private final AppAccessService access;
    private final org.springframework.core.env.Environment environment;

    public StepUpGuard(AppAccessService access,
            org.springframework.core.env.Environment environment) {
        this.access = access;
        this.environment = environment;
    }

    private boolean breakGlassAllowed() {
        return com.example.spike.identity.application
                .IdentityProperties.isDevProfile(environment);
    }

    private IdentityException unauthenticated() {
        return new IdentityException(ErrorCodes.UNAUTHENTICATED, 401,
                "Authentication required");
    }

    private record AuthContext(boolean authenticated, String acr,
            List<String> amr, Instant authTime) {}

    private static AuthContext authContext(HttpServletRequest request) {
        String acr = null;
        List<String> amr = List.of();
        Instant authTime = null;
        boolean authenticated = false;
        if (request != null) {
            Object session = request.getAttribute(
                    JwtIdentityBridgeFilter.SESSION_ATTRIBUTE);
            if (session instanceof BffSessionService.Session s) {
                authenticated = true;
                acr = s.getAcr(); amr = s.getAmr();
                authTime = s.getAuthTime();
            }
            Object mapped = request.getAttribute(
                    JwtIdentityBridgeFilter.MAPPED_ATTRIBUTE);
            if (mapped instanceof IdentityClaimMapper.MappedIdentity m) {
                authenticated = true;
                acr = m.acr(); amr = m.amr(); authTime = m.authTime();
            }
        }
        return new AuthContext(authenticated, acr, amr, authTime);
    }

    @Override
    public void require(String tenant, String action,
            HttpServletRequest request) {
        require(tenant, action, request, null);
    }

    @Override
    public void require(String tenant, String action,
            HttpServletRequest request, Double amount) {
        AuthContext auth = authContext(request);
        if (!auth.authenticated()) {
            // Dev-header caller in the dev profile: policy cannot
            // evaluate MFA. Outside dev there is no break-glass.
            if (breakGlassAllowed()) {
                return;
            }
            throw unauthenticated();
        }
        var decision = access.evaluateStepUp(tenant, action, auth.acr(),
                auth.amr(), auth.authTime(), amount);
        if (decision.required() && !decision.satisfied()) {
            throw stepUpRequired(action, decision.reason());
        }
    }

    /**
     * Gate for a PUT that weakens an enabled step-up policy:
     * evaluated against the CURRENT policy requirements regardless
     * of its action list, so the gated session cannot toggle the
     * gate off itself.
     */
    @Override
    public void requireStepUpPolicyChange(String tenant,
            HttpServletRequest request) {
        AuthContext auth = authContext(request);
        if (!auth.authenticated()) {
            if (breakGlassAllowed()) {
                return;
            }
            throw unauthenticated();
        }
        var decision = access.evaluateStepUpPolicyChange(tenant,
                auth.acr(), auth.amr(), auth.authTime());
        if (decision.required() && !decision.satisfied()) {
            throw stepUpRequired(POLICY_CHANGE_ACTION,
                    decision.reason());
        }
    }

    private static IdentityException stepUpRequired(String action,
            String reason) {
        return new IdentityException(ErrorCodes.STEP_UP_REQUIRED, 403,
                "MFA step-up required for " + action + ": " + reason,
                "/api/identity/step-up?action=" + action);
    }

    @Override
    public Map<String, Object> status(String tenant, String action,
            HttpServletRequest request) {
        try {
            require(tenant, action, request);
            return Map.of("action", action, "satisfied", true);
        } catch (IdentityException e) {
            return Map.of("action", action, "satisfied", false,
                    "errorCode", e.getErrorCode(),
                    "stepUpUrl", "/api/identity/step-up?action=" + action);
        }
    }
}
