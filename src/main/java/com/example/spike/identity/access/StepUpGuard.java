package com.example.spike.identity.access;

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
 * MFA step-up gate for sensitive actions (deploy, identity config,
 * large authority). Reads acr/amr/auth_time from the BFF session or
 * the mapped Bearer identity; when the tenant policy requires step-up
 * and it is not satisfied, throws 403 IDENTITY_STEP_UP_REQUIRED with
 * the step-up URL the frontend redirects to (IdP re-auth with
 * acr_values + prompt=login + max_age=0).
 */
@Component
public class StepUpGuard {
    private final AppAccessService access;

    public StepUpGuard(AppAccessService access) {
        this.access = access;
    }

    public void require(String tenant, String action,
            HttpServletRequest request) {
        require(tenant, action, request, null);
    }

    public void require(String tenant, String action,
            HttpServletRequest request, Double amount) {
        String acr = null;
        List<String> amr = List.of();
        java.time.Instant authTime = null;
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
        if (!authenticated) {
            // Dev-header / system caller: policy cannot evaluate MFA;
            // only enforce for real OIDC/SAML sessions and Bearers.
            return;
        }
        var decision = access.evaluateStepUp(tenant, action, acr, amr,
                authTime, amount);
        if (decision.required() && !decision.satisfied()) {
            throw new IdentityException(ErrorCodes.STEP_UP_REQUIRED, 403,
                    "MFA step-up required for " + action + ": "
                    + decision.reason() + " stepUpUrl=/api/identity/step-up"
                    + "?action=" + action);
        }
    }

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
