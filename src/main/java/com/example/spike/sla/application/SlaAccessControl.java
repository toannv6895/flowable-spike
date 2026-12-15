package com.example.spike.sla.application;

import java.util.Set;

import com.example.spike.sla.domain.ErrorCodes;
import com.example.spike.sla.domain.SlaDefaults;
import com.example.spike.sla.domain.SlaException;
import org.springframework.stereotype.Component;

/**
 * Permission checks for the SLA API. Identity comes from the same headers the
 * other modules use (X-User/X-Tenant/X-Groups standing in for OIDC).
 * Management endpoints require the access-slas permission, carried as a group
 * named "access-slas"; when no identity headers are present at all the call
 * is treated as internal/system, matching CurrentUserContext semantics.
 */
@Component
public class SlaAccessControl {

    public record Identity(String userId, String tenantId, Set<String> groups) {
        public boolean isSystem() {
            return userId == null && tenantId == null && (groups == null || groups.isEmpty());
        }

        public String effectiveTenant() {
            return tenantId == null || tenantId.isBlank() ? SlaDefaults.DEFAULT_TENANT : tenantId;
        }
    }

    public Identity identity(String user, String tenant, String groupsHeader) {
        Set<String> groups = groupsHeader == null || groupsHeader.isBlank()
                ? Set.of()
                : Set.of(groupsHeader.split("\\s*,\\s*"));
        return new Identity(blankToNull(user), blankToNull(tenant), groups);
    }

    public void requireAccessSlas(Identity identity) {
        if (identity.isSystem() || identity.groups().contains(SlaDefaults.PERMISSION_ACCESS_SLAS)) {
            return;
        }
        throw new SlaException(ErrorCodes.FORBIDDEN, 403,
                "Permission " + SlaDefaults.PERMISSION_ACCESS_SLAS + " is required");
    }

    private String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value;
    }
}
