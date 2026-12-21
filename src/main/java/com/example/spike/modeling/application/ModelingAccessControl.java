package com.example.spike.modeling.application;

import java.util.Set;

import com.example.spike.modeling.domain.ErrorCodes;
import com.example.spike.modeling.domain.ModelingDefaults;
import com.example.spike.modeling.domain.ModelingException;
import org.springframework.stereotype.Component;

/**
 * Identity resolution and permission gate for the Modeling/Design APIs
 * from the same X-User/X-Tenant/X-Groups headers the other modules use
 * (OIDC stand-in).
 *
 * <p>Read requires {@code access-design} or {@code access-modeling} (or
 * {@code admin}); write/deploy requires {@code access-modeling-write}
 * (or {@code admin}). No X-Groups header grants nothing: a tenant header
 * alone is only a selector, never proof of membership, so an
 * unauthenticated caller gets 403 like any caller without the required
 * permission. Tenant isolation is separate: every lookup is scoped to
 * the caller's effective tenant.
 */
@Component
public class ModelingAccessControl {

    private static final Set<String> READ_PERMISSIONS = Set.of(
            ModelingDefaults.PERMISSION_ACCESS_DESIGN,
            ModelingDefaults.PERMISSION_ACCESS_MODELING,
            ModelingDefaults.PERMISSION_ACCESS_MODELING_WRITE,
            ModelingDefaults.PERMISSION_ADMIN);

    private static final Set<String> WRITE_PERMISSIONS = Set.of(
            ModelingDefaults.PERMISSION_ACCESS_MODELING_WRITE,
            ModelingDefaults.PERMISSION_ADMIN);

    /** Case runtime data (variables) is Work data: design-read alone
     *  must not read it; Work/Inspect/modeling-write/admin may. */
    private static final Set<String> CASE_READ_PERMISSIONS = Set.of(
            ModelingDefaults.PERMISSION_ACCESS_WORK,
            ModelingDefaults.PERMISSION_ACCESS_INSPECT,
            ModelingDefaults.PERMISSION_ACCESS_MODELING_WRITE,
            ModelingDefaults.PERMISSION_ADMIN);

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

        /**
         * No groups declared. Kept for callers that distinguish an
         * unauthenticated caller; it grants no permission by itself.
         */
        public boolean isDevMode() {
            return groups == null || groups.isEmpty();
        }

        public boolean isAdmin() {
            return groups != null
                    && groups.contains(ModelingDefaults.PERMISSION_ADMIN);
        }
    }

    public Identity identity(String user, String tenant, String groupsHeader) {
        // Duplicate/blank entries in the header are caller noise, not a
        // 500: dedupe into a LinkedHashSet (Set.of throws on repeats).
        Set<String> groups = groupsHeader == null || groupsHeader.isBlank()
                ? Set.of()
                : java.util.Arrays.stream(groupsHeader.split(","))
                        .map(String::trim).filter(g -> !g.isEmpty())
                        .collect(java.util.stream.Collectors.toCollection(
                                java.util.LinkedHashSet::new));
        return new Identity(blankToNull(user), blankToNull(tenant), groups);
    }

    /** Read gate: access-design / access-modeling / admin. */
    public void requireRead(Identity identity) {
        require(identity, READ_PERMISSIONS,
                ModelingDefaults.PERMISSION_ACCESS_DESIGN + " or "
                        + ModelingDefaults.PERMISSION_ACCESS_MODELING);
    }

    /** Case-view gate: access-work / access-inspect / write / admin. */
    public void requireCaseRead(Identity identity) {
        require(identity, CASE_READ_PERMISSIONS,
                ModelingDefaults.PERMISSION_ACCESS_WORK);
    }

    /** Write/deploy gate: access-modeling-write / admin. */
    public void requireWrite(Identity identity) {
        require(identity, WRITE_PERMISSIONS,
                ModelingDefaults.PERMISSION_ACCESS_MODELING_WRITE);
    }

    private void require(Identity identity, Set<String> permissions, String label) {
        if (identity.groups() != null
                && identity.groups().stream().anyMatch(permissions::contains)) {
            return;
        }
        // No caller groups / internal permission names in the message:
        // it reaches the UI toast verbatim.
        throw new ModelingException(ErrorCodes.FORBIDDEN, 403,
                "You do not have permission for this action. "
                        + "Ask an administrator to grant access.");
    }

    private String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value;
    }
}
