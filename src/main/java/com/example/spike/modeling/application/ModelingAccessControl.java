package com.example.spike.modeling.application;

import java.util.Set;

import com.example.spike.modeling.domain.ModelingDefaults;
import org.springframework.stereotype.Component;

/**
 * Identity resolution for the Modeling API from the same X-User/X-Tenant/
 * X-Groups headers the other modules use (OIDC stand-in). No permission gate
 * in this wave; tenant isolation is enforced by scoping every lookup to the
 * caller's effective tenant. No headers at all means internal/system on the
 * default tenant, matching the other modules.
 */
@Component
public class ModelingAccessControl {

    public record Identity(String userId, String tenantId, Set<String> groups) {
        public String effectiveTenant() {
            return tenantId == null || tenantId.isBlank()
                    ? ModelingDefaults.DEFAULT_TENANT : tenantId;
        }

        /** Caller for ownership checks (e.g. edit locks): no X-User means 'system'. */
        public String effectiveUser() {
            return userId == null || userId.isBlank()
                    ? ModelingDefaults.SYSTEM_USER : userId;
        }
    }

    public Identity identity(String user, String tenant, String groupsHeader) {
        Set<String> groups = groupsHeader == null || groupsHeader.isBlank()
                ? Set.of()
                : Set.of(groupsHeader.split("\\s*,\\s*"));
        return new Identity(blankToNull(user), blankToNull(tenant), groups);
    }

    private String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value;
    }
}
