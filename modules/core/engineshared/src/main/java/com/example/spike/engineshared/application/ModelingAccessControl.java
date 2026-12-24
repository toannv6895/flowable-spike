package com.example.spike.engineshared.application;

import com.example.spike.engineshared.api.EngineAccess;

import java.util.Set;

import com.example.spike.engineshared.api.ErrorCodes;
import com.example.spike.engineshared.api.EngineDefaults;
import com.example.spike.engineshared.api.EngineException;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;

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
public class ModelingAccessControl implements EngineAccess {

    private static final Set<String> READ_PERMISSIONS = Set.of(
            EngineDefaults.PERMISSION_ACCESS_DESIGN,
            EngineDefaults.PERMISSION_ACCESS_MODELING,
            EngineDefaults.PERMISSION_ACCESS_MODELING_WRITE,
            EngineDefaults.PERMISSION_ADMIN);

    private static final Set<String> WRITE_PERMISSIONS = Set.of(
            EngineDefaults.PERMISSION_ACCESS_MODELING_WRITE,
            EngineDefaults.PERMISSION_ADMIN);

    /** Case runtime data (variables) is Work data: design-read alone
     *  must not read it; Work/Inspect/modeling-write/admin may. */
    private static final Set<String> CASE_READ_PERMISSIONS = Set.of(
            EngineDefaults.PERMISSION_ACCESS_WORK,
            EngineDefaults.PERMISSION_ACCESS_INSPECT,
            EngineDefaults.PERMISSION_ACCESS_MODELING_WRITE,
            EngineDefaults.PERMISSION_ADMIN);

    public Identity identity(String user, String tenant, String groupsHeader) {
        // Duplicate/blank entries in the header are caller noise, not a
        // 500: dedupe into a LinkedHashSet (Set.of throws on repeats).
        Set<String> groups = groupsHeader == null || groupsHeader.isBlank()
                ? Set.of()
                : java.util.Arrays.stream(groupsHeader.split(","))
                        .map(String::trim).filter(g -> !g.isEmpty())
                        .collect(java.util.stream.Collectors.toCollection(
                                java.util.LinkedHashSet::new));
        var attributes = RequestContextHolder.getRequestAttributes();
        Object extra = attributes == null ? null
                : attributes.getAttribute(
                        "rbac.gate.augmentedGroups",
                        RequestAttributes.SCOPE_REQUEST);
        return new Identity(blankToNull(user), blankToNull(tenant),
                mergeAugmented(extra, groups));
    }

    /** Read gate: access-design / access-modeling / admin. */
    public void requireRead(Identity identity) {
        require(identity, READ_PERMISSIONS,
                EngineDefaults.PERMISSION_ACCESS_DESIGN + " or "
                        + EngineDefaults.PERMISSION_ACCESS_MODELING);
    }

    /** Case-view gate: access-work / access-inspect / write / admin. */
    public void requireCaseRead(Identity identity) {
        require(identity, CASE_READ_PERMISSIONS,
                EngineDefaults.PERMISSION_ACCESS_WORK);
    }

    /** Write/deploy gate: access-modeling-write / admin. */
    public void requireWrite(Identity identity) {
        require(identity, WRITE_PERMISSIONS,
                EngineDefaults.PERMISSION_ACCESS_MODELING_WRITE);
    }

    private void require(Identity identity, Set<String> permissions, String label) {
        if (identity.groups() != null
                && identity.groups().stream().anyMatch(permissions::contains)) {
            return;
        }
        // No caller groups / internal permission names in the message:
        // it reaches the UI toast verbatim.
        throw new EngineException(ErrorCodes.FORBIDDEN, 403,
                "You do not have permission for this action. "
                        + "Ask an administrator to grant access.");
    }

    /** Group bổ sung từ cổng RBAC (attribute do interceptor đặt). */
    private static Set<String> mergeAugmented(Object extra,
                                              Set<String> groups) {
        if (!(extra instanceof Set<?> extraGroups)
                || extraGroups.isEmpty()) {
            return groups;
        }
        Set<String> merged = new java.util.LinkedHashSet<>(groups);
        for (Object group : extraGroups) {
            if (group instanceof String text && !text.isBlank()) {
                merged.add(text);
            }
        }
        return merged;
    }

    private String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value;
    }
}
