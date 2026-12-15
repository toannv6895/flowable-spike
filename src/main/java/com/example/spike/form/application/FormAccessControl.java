package com.example.spike.form.application;

import java.util.Set;

import com.example.spike.form.domain.ErrorCodes;
import com.example.spike.form.domain.FormDefaults;
import com.example.spike.form.domain.FormException;
import org.springframework.stereotype.Component;

/**
 * Permission checks for the Form API. Identity comes from the same headers the
 * other modules use (X-User/X-Tenant/X-Groups standing in for OIDC).
 * Management endpoints require the access-forms permission, carried as a group
 * named "access-forms"; when no identity headers are present at all the call
 * is treated as internal/system, matching the SLA module semantics.
 */
@Component
public class FormAccessControl {

    public record Identity(String userId, String tenantId, Set<String> groups) {
        public boolean isSystem() {
            return userId == null && tenantId == null && (groups == null || groups.isEmpty());
        }

        public String effectiveTenant() {
            return tenantId == null || tenantId.isBlank() ? FormDefaults.DEFAULT_TENANT : tenantId;
        }
    }

    public Identity identity(String user, String tenant, String groupsHeader) {
        Set<String> groups = groupsHeader == null || groupsHeader.isBlank()
                ? Set.of()
                : Set.of(groupsHeader.split("\\s*,\\s*"));
        return new Identity(blankToNull(user), blankToNull(tenant), groups);
    }

    /** True when the identity may use access-forms endpoints (system bypasses). */
    public boolean hasAccessForms(Identity identity) {
        return identity.isSystem() || identity.groups().contains(FormDefaults.PERMISSION_ACCESS_FORMS);
    }

    public void requireAccessForms(Identity identity) {
        if (identity.isSystem() || identity.groups().contains(FormDefaults.PERMISSION_ACCESS_FORMS)) {
            return;
        }
        throw new FormException(ErrorCodes.FORBIDDEN, 403,
                "Permission " + FormDefaults.PERMISSION_ACCESS_FORMS + " is required");
    }

    private String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value;
    }
}
