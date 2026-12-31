package com.example.spike.form.application;

import java.util.Set;

import com.example.spike.form.api.FormDefaults;
import com.example.spike.form.api.FormException;
import com.example.spike.form.api.FormFields;
import com.example.spike.form.domain.ErrorCodes;
import com.example.spike.form.domain.ValidationActionTypes;

import tools.jackson.databind.JsonNode;

/**
 * One group check for every permission layer of Page/Form (Wave B):
 * definition {@code allowedGroups}, tab/section {@code permissionGroups},
 * field/component {@code permissionGroups} and outcome
 * {@code permissionGroups} all resolve here, so the layers cannot drift
 * (before this class five copies disagreed on whether admin passes).
 *
 * <p>Semantics, identical at every layer:
 * <ul>
 *   <li>absent/null/empty group list = everyone (the surface gate, e.g.
 *       access-forms, still applies on top);</li>
 *   <li>declared groups = caller must belong to at least one;</li>
 *   <li>admin and internal system callers always pass (admin is the
 *       recovery path for a definition whose groups lock its author
 *       out);</li>
 *   <li>a malformed declaration (not an array, blank/non-string entry)
 *       fails closed for everyone but admin/system instead of silently
 *       opening: the definition validator rejects it at deploy time, so
 *       a stored malformed value is legacy/manual data and must not
 *       become an open door.</li>
 * </ul>
 */
public final class GroupAccess {

    private GroupAccess() {
    }

    public static boolean isAdmin(Set<String> callerGroups) {
        return callerGroups != null
                && callerGroups.contains(FormDefaults.PERMISSION_ADMIN);
    }

    /** Core check over a raw groups JSON node. */
    public static boolean allows(JsonNode groupsNode,
                                 Set<String> callerGroups,
                                 boolean system) {
        if (system || isAdmin(callerGroups)) {
            return true;
        }
        if (groupsNode == null || groupsNode.isNull()) {
            return true;
        }
        if (!groupsNode.isArray()) {
            return false;
        }
        if (groupsNode.isEmpty()) {
            return true;
        }
        Set<String> caller = callerGroups == null ? Set.of() : callerGroups;
        for (JsonNode group : groupsNode) {
            if (group == null || !group.isString()
                    || group.asString().isBlank()) {
                return false;
            }
        }
        for (JsonNode group : groupsNode) {
            if (caller.contains(group.asString().trim())) {
                return true;
            }
        }
        return false;
    }

    /** Check a named groups field on an owner node (component/tab/...). */
    public static boolean allowsField(JsonNode owner, String field,
                                      Set<String> callerGroups,
                                      boolean system) {
        if (owner == null || !owner.isObject()) {
            return system || isAdmin(callerGroups);
        }
        return allows(owner.get(field), callerGroups, system);
    }

    /** Definition-level {@code allowedGroups}. */
    public static boolean definitionAllows(JsonNode definition,
                                           Set<String> callerGroups,
                                           boolean system) {
        return allowsField(definition, FormFields.ALLOWED_GROUPS,
                callerGroups, system);
    }

    /** Outcome-level {@code permissionGroups}. */
    public static boolean outcomeAllows(JsonNode outcome,
                                        Set<String> callerGroups,
                                        boolean system) {
        return allowsField(outcome, FormFields.PERMISSION_GROUPS,
                callerGroups, system);
    }

    /** 403 (human message, no internal group names) when denied. */
    public static void requireDefinition(JsonNode definition,
                                         Set<String> callerGroups,
                                         boolean system) {
        if (!definitionAllows(definition, callerGroups, system)) {
            throw new FormException(ErrorCodes.FORBIDDEN, 403,
                    FormDefaults.FORBIDDEN_MESSAGE);
        }
    }

    /** 403 when the chosen outcome is protected from this caller. */
    public static void requireOutcome(JsonNode outcome,
                                      Set<String> callerGroups,
                                      boolean system) {
        if (!outcomeAllows(outcome, callerGroups, system)) {
            throw new FormException(ErrorCodes.FORBIDDEN, 403,
                    FormDefaults.FORBIDDEN_MESSAGE);
        }
    }

    /**
     * Deploy-time shape rule shared by allowedGroups/permissionGroups
     * validators: absent/null is fine; otherwise an array of at most
     * {@link ValidationActionTypes#MAX_PERMISSION_GROUPS} non-blank
     * group-name strings without control characters.
     */
    public static boolean isWellFormedGroups(JsonNode groupsNode) {
        if (groupsNode == null || groupsNode.isNull()) {
            return true;
        }
        if (!groupsNode.isArray()
                || groupsNode.size()
                        > ValidationActionTypes.MAX_PERMISSION_GROUPS) {
            return false;
        }
        for (JsonNode group : groupsNode) {
            if (group == null || !group.isString()
                    || group.asString().isBlank()
                    || group.asString().length() > 100
                    || group.asString().chars()
                            .anyMatch(c -> c < ' ' || c == 0x7f)) {
                return false;
            }
        }
        return true;
    }
}
