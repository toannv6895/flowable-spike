package com.example.spike.sla.application;

import java.util.Set;

import com.example.spike.sla.domain.ErrorCodes;
import com.example.spike.sla.api.SlaDefaults;
import com.example.spike.sla.api.SlaException;
import org.springframework.stereotype.Component;
import com.example.spike.web.api.HeaderIdentity;

/**
 * Permission checks for the SLA API. Identity comes from the same headers the
 * other modules use (X-User/X-Tenant/X-Groups standing in for OIDC).
 * Management endpoints require the access-slas permission, carried as a group
 * named "access-slas". An empty identity is never internal/system
 * (P0 DL-P0-03): it gets exactly the 403 a declared caller without the
 * permission gets. In-process system callers (timer/scheduler) do not
 * pass through this HTTP gate.
 */
@Component
public class SlaAccessControl {

    public record Identity(String userId, String tenantId, Set<String> groups) {
        /** Header-derived identity is never system (P0 DL-P0-03/04). */
        public boolean isSystem() {
            return false;
        }

        public String effectiveTenant() {
            return tenantId == null || tenantId.isBlank() ? SlaDefaults.DEFAULT_TENANT : tenantId;
        }
    }

    public Identity identity(String user, String tenant, String groupsHeader) {
        HeaderIdentity parsed = HeaderIdentity.parse(user, tenant,
                groupsHeader, HeaderIdentity.Policy.LEGACY_SET_OF);
        return new Identity(parsed.userId(), parsed.tenantId(),
                parsed.groups());
    }

    public void requireAccessSlas(Identity identity) {
        if (identity.groups() != null
                && identity.groups().contains(SlaDefaults.PERMISSION_ACCESS_SLAS)) {
            return;
        }
        throw new SlaException(ErrorCodes.FORBIDDEN, 403,
                "Permission " + SlaDefaults.PERMISSION_ACCESS_SLAS + " is required");
    }

}
