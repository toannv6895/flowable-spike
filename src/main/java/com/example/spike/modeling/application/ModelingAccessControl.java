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
 * (or {@code admin}). Two deliberate dev-mode allowances keep the seeded
 * local setup working until real OIDC lands, and both are explicit:
 * <ul>
 *   <li>no X-Groups header at all (empty groups) is the internal/system
 *       dev caller, matching the other modules;</li>
 *   <li>the current frontend seed identity sends
 *       {@code access-forms,access-slas,access-events,access-channels}
 *       (plus approvers/managers) and no modeling group yet; a caller
 *       carrying that whole legacy seed bundle is treated as the seeded
 *       dev operator. Remove {@link #LEGACY_SEED_GROUPS} once the
 *       frontend seed sends {@code access-modeling-write}.</li>
 * </ul>
 * Any other declared groups without the required permission get 403.
 * Tenant isolation is separate: every lookup is scoped to the caller's
 * effective tenant.
 */
@Component
public class ModelingAccessControl {

    /** Legacy frontend seed bundle (see class javadoc). */
    static final Set<String> LEGACY_SEED_GROUPS = Set.of(
            "access-forms", "access-slas", "access-events", "access-channels");

    private static final Set<String> READ_PERMISSIONS = Set.of(
            ModelingDefaults.PERMISSION_ACCESS_DESIGN,
            ModelingDefaults.PERMISSION_ACCESS_MODELING,
            ModelingDefaults.PERMISSION_ACCESS_MODELING_WRITE,
            ModelingDefaults.PERMISSION_ADMIN);

    private static final Set<String> WRITE_PERMISSIONS = Set.of(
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

        /** No groups declared: internal/system dev caller. */
        public boolean isDevMode() {
            return groups == null || groups.isEmpty();
        }

        public boolean isAdmin() {
            return groups != null
                    && groups.contains(ModelingDefaults.PERMISSION_ADMIN);
        }
    }

    public Identity identity(String user, String tenant, String groupsHeader) {
        Set<String> groups = groupsHeader == null || groupsHeader.isBlank()
                ? Set.of()
                : Set.of(groupsHeader.split("\\s*,\\s*"));
        return new Identity(blankToNull(user), blankToNull(tenant), groups);
    }

    /** Read gate: access-design / access-modeling / admin (dev mode passes). */
    public void requireRead(Identity identity) {
        require(identity, READ_PERMISSIONS,
                ModelingDefaults.PERMISSION_ACCESS_DESIGN + " or "
                        + ModelingDefaults.PERMISSION_ACCESS_MODELING);
    }

    /** Write/deploy gate: access-modeling-write / admin (dev mode passes). */
    public void requireWrite(Identity identity) {
        require(identity, WRITE_PERMISSIONS,
                ModelingDefaults.PERMISSION_ACCESS_MODELING_WRITE);
    }

    private void require(Identity identity, Set<String> permissions, String label) {
        if (identity.isDevMode()
                || identity.groups().containsAll(LEGACY_SEED_GROUPS)
                || identity.groups().stream().anyMatch(permissions::contains)) {
            return;
        }
        throw new ModelingException(ErrorCodes.FORBIDDEN, 403,
                "Permission " + label + " is required for modeling/design; "
                        + "caller groups " + identity.groups() + " do not grant it");
    }

    private String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value;
    }
}
