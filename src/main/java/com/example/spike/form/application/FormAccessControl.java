package com.example.spike.form.application;

import java.util.Set;

import com.example.spike.form.domain.ErrorCodes;
import com.example.spike.form.api.FormAccessService;
import com.example.spike.form.api.FormDefaults;
import com.example.spike.form.api.FormException;
import org.springframework.stereotype.Component;

/**
 * Permission checks for the Form API. Identity comes from the same headers the
 * other modules use (X-User/X-Tenant/X-Groups standing in for OIDC).
 * Management endpoints require the access-forms permission, carried as a group
 * named "access-forms". Fail-closed (wave-2 finding form-page-qa-adversarial-2):
 * a call with no identity headers is unauthenticated and grants nothing, the
 * same semantics as modeling/audit; internal system callers never arrive
 * through these headers.
 */
@Component
public class FormAccessControl implements FormAccessService {

    public record Identity(String userId, String tenantId, Set<String> groups)
            implements FormAccessService.Identity {
        /**
         * Header-derived identities are never system: absent headers mean
         * unauthenticated, not privileged. Kept so callers that pass a
         * "system" flag into services stay fail-closed.
         */
        @Override
        public boolean isSystem() {
            return false;
        }

        @Override
        public boolean isUnauthenticated() {
            return userId == null && tenantId == null
                    && (groups == null || groups.isEmpty());
        }

        @Override
        public String effectiveTenant() {
            return tenantId == null || tenantId.isBlank() ? FormDefaults.DEFAULT_TENANT : tenantId;
        }
    }

    @Override
    public Identity identity(String user, String tenant, String groupsHeader) {
        Set<String> groups = groupsHeader == null || groupsHeader.isBlank()
                ? Set.of()
                : java.util.Arrays.stream(groupsHeader.split(","))
                        .map(String::trim).filter(g -> !g.isEmpty())
                        .collect(java.util.stream.Collectors.toCollection(
                                java.util.LinkedHashSet::new));
        return new Identity(blankToNull(user), blankToNull(tenant), groups);
    }

    /**
     * True when the access-forms permission group is present, or the
     * caller is admin: admin passes every other gate (Design/modeling),
     * so the Work gate must not be the one place it is refused
     * (dmn-qa-adversarial-3).
     */
    @Override
    public boolean hasAccessForms(FormAccessService.Identity identity) {
        return identity.groups() != null
                && (identity.groups().contains(
                        FormDefaults.PERMISSION_ACCESS_FORMS)
                        || identity.groups().contains(
                                FormDefaults.PERMISSION_ADMIN));
    }

    @Override
    public void requireAccessForms(FormAccessService.Identity identity) {
        if (hasAccessForms(identity)) {
            return;
        }
        // Human message: internal permission names never reach the UI.
        throw new FormException(ErrorCodes.FORBIDDEN, 403,
                FormDefaults.FORBIDDEN_MESSAGE);
    }

    private String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value;
    }
}
