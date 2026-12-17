package com.example.spike.serviceregistry.application;

import java.util.Set;

import com.example.spike.serviceregistry.domain.ErrorCodes;
import com.example.spike.serviceregistry.domain.RegistryDefaults;
import com.example.spike.serviceregistry.domain.ServiceDefinition;
import com.example.spike.serviceregistry.domain.ServiceRegistryException;
import org.springframework.stereotype.Component;

/**
 * Minimal stand-in for the platform security context (OIDC user + groups +
 * tenant). Set by the API layer from authenticated identity; unset means a
 * system/internal execution (e.g. engine job) which bypasses group checks.
 */
@Component
public class CurrentUserContext {

    public record Principal(String userId, String tenantId, Set<String> groups) {
    }

    private final ThreadLocal<Principal> current = new ThreadLocal<>();
    /**
     * Caller's access token for on-behalf-of / token-exchange
     * propagation. Set by the security filters (BFF session token or
     * Bearer), never exposed through any API response or log.
     */
    private final ThreadLocal<String> userAccessToken = new ThreadLocal<>();

    public void setUserAccessToken(String token) {
        if (token == null || token.isBlank()) userAccessToken.remove();
        else userAccessToken.set(token);
    }
    public String userAccessToken() { return userAccessToken.get(); }
    public void clearUserAccessToken() { userAccessToken.remove(); }

    /** Per-call propagation override (form datasource audience/scope). */
    public record PropagationOverride(String mode, String audience,
            String scope) {}
    private final ThreadLocal<PropagationOverride> propagation =
            new ThreadLocal<>();
    public void setPropagationOverride(PropagationOverride o) {
        if (o == null) propagation.remove(); else propagation.set(o);
    }
    public PropagationOverride propagationOverride() {
        return propagation.get();
    }
    public void clearPropagationOverride() { propagation.remove(); }

    public void set(Principal principal) {
        current.set(principal);
    }

    public Principal get() {
        return current.get();
    }

    public void clear() {
        current.remove();
    }

    public String tenantOrDefault() {
        Principal p = current.get();
        return p == null || p.tenantId() == null || p.tenantId().isBlank() ? RegistryDefaults.DEFAULT_TENANT : p.tenantId();
    }

    public void checkAllowed(ServiceDefinition definition) {
        Principal p = current.get();
        if (p == null || definition.allowedGroups() == null || definition.allowedGroups().isEmpty()) {
            return;
        }
        boolean allowed = definition.allowedGroups().stream().anyMatch(p.groups()::contains);
        if (!allowed) {
            throw new ServiceRegistryException(ErrorCodes.SERVICE_FORBIDDEN, 403,
                    "User " + p.userId() + " is not in an allowed group for service " + definition.key());
        }
    }
}
