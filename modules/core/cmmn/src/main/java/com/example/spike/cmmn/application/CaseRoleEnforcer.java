package com.example.spike.cmmn.application;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.example.spike.engineshared.api.ErrorCodes;
import com.example.spike.engineshared.api.EngineDefaults;
import com.example.spike.engineshared.api.EngineDefinition;
import com.example.spike.engineshared.api.EngineException;
import com.example.spike.engineshared.api.JsonNodes;
import tools.jackson.databind.JsonNode;
import org.springframework.stereotype.Component;

/**
 * Runtime enforcement of CMMN case roles, which the OSS engine ignores.
 * The role-to-group mapping comes from the stored editor graph
 * ({@code caseProps.caseRoles}: {@code "reviewer:loan-reviewers,ops;
 * approver"}); the roles allowed to act on one plan item come from the
 * node's {@code props.authorizedRoleRefs} (planning-table / discretionary
 * item / user-event listener) and {@code props.performerRef} (human
 * task), each a comma/space separated list of role names. For a
 * discretionary item the planning-table owner's
 * {@code authorizedRoleRefs} (node {@code discretionaryParentId} or
 * {@code parentId}) also counts, mirroring CMMN where the table itself
 * carries authorized roles.
 *
 * <p>Semantics: no refs on the target means no case-role restriction.
 * With refs, the caller must belong to at least one group mapped to at
 * least one referenced role (403 {@code MODELING_CASE_ROLE_FORBIDDEN}
 * otherwise). A referenced role with no group mapping, or a role that is
 * not declared in {@code caseRoles} at all, grants nobody — the action
 * is refused and the message names the role, instead of failing open.
 * Only {@code admin} passes without a mapped group; a caller with no
 * declared groups is never a dev/system caller (P0 DL-P0-03) and is
 * refused like any caller without a mapped group. The admin bypass
 * is reported as a warning so it is never silent.
 */
@Component
public class CaseRoleEnforcer {

    /**
     * Enforces the case roles of one plan-item definition for a runtime
     * action (user-event trigger, discretionary planning). Returns
     * warnings (admin bypass); throws 403 when the caller's groups
     * do not include any group of any referenced role.
     */
    public List<String> enforce(EngineDefinition definition,
                                String planItemDefinitionId,
                                Set<String> callerGroups, String action) {
        Set<String> refs = roleRefs(definition, planItemDefinitionId);
        if (refs.isEmpty()) {
            return List.of();
        }
        Set<String> groups = callerGroups == null ? Set.of() : callerGroups;
        if (groups.contains(EngineDefaults.PERMISSION_ADMIN)) {
            return List.of("Case roles " + refs + " on plan item '"
                    + planItemDefinitionId + "' were not enforced for "
                    + action + ": admin caller (partial)");
        }
        Map<String, Set<String>> roleGroups = parseCaseRoles(definition);
        Set<String> allowedGroups = new LinkedHashSet<>();
        List<String> unmapped = new ArrayList<>();
        for (String ref : refs) {
            Set<String> mapped = roleGroups.get(ref);
            if (mapped == null || mapped.isEmpty()) {
                unmapped.add(ref);
            } else {
                allowedGroups.addAll(mapped);
            }
        }
        if (groups.stream().anyMatch(allowedGroups::contains)) {
            return List.of();
        }
        throw new EngineException(ErrorCodes.CASE_ROLE_FORBIDDEN, 403,
                "Case role check failed for " + action + " on plan item '"
                        + planItemDefinitionId + "': authorized roles "
                        + refs + " map to groups " + allowedGroups
                        + (unmapped.isEmpty() ? ""
                                : " (roles without a group mapping grant "
                                        + "nobody: " + unmapped + ")")
                        + "; caller groups " + groups + " do not include "
                        + "any of them");
    }

    /**
     * True when the caller may act on the target: no role refs, an
     * explicit admin group, or a group mapped to a referenced role.
     * Used to hide actions the caller cannot perform from case views.
     */
    public boolean canAct(EngineDefinition definition,
                          String planItemDefinitionId,
                          Set<String> callerGroups) {
        Set<String> refs = roleRefs(definition, planItemDefinitionId);
        if (refs.isEmpty()) {
            return true;
        }
        Set<String> groups = callerGroups == null ? Set.of() : callerGroups;
        if (groups.contains(EngineDefaults.PERMISSION_ADMIN)) {
            return true;
        }
        Map<String, Set<String>> roleGroups = parseCaseRoles(definition);
        return refs.stream()
                .flatMap(ref -> roleGroups.getOrDefault(ref, Set.of()).stream())
                .anyMatch(groups::contains);
    }

    /**
     * Case-level access: when the model declares case roles, reading or
     * terminating the case requires membership in at least one mapped
     * role group (admin passes). No declared roles = no restriction.
     */
    public boolean canAccessCase(EngineDefinition definition,
                                 Set<String> callerGroups) {
        Map<String, Set<String>> roleGroups = parseCaseRoles(definition);
        if (roleGroups.isEmpty()) {
            return true;
        }
        Set<String> groups = callerGroups == null ? Set.of() : callerGroups;
        if (groups.contains(EngineDefaults.PERMISSION_ADMIN)) {
            return true;
        }
        return roleGroups.values().stream().flatMap(Set::stream)
                .anyMatch(groups::contains);
    }

    /** Throws 403 when {@link #canAccessCase} is false. */
    public void enforceCaseAccess(EngineDefinition definition,
                                  Set<String> callerGroups, String action) {
        if (!canAccessCase(definition, callerGroups)) {
            throw new EngineException(ErrorCodes.CASE_ROLE_FORBIDDEN, 403,
                    "Case role check failed for " + action
                            + ": caller is not in any case role of this case");
        }
    }

    /** Role names referenced by the target node (and its table owner). */
    Set<String> roleRefs(EngineDefinition definition, String nodeId) {
        Set<String> refs = new LinkedHashSet<>();
        if (definition == null || nodeId == null) {
            return refs;
        }
        JsonNode nodes = JsonNodes.array(definition.content(), "nodes");
        if (nodes == null) {
            return refs;
        }
        JsonNode target = null;
        Map<String, JsonNode> byId = new LinkedHashMap<>();
        for (JsonNode node : nodes) {
            String id = JsonNodes.text(node, "id");
            if (id != null) {
                byId.put(id, node);
                if (id.equals(nodeId)) {
                    target = node;
                }
            }
        }
        if (target == null) {
            return refs;
        }
        addRefs(refs, target);
        // Planning-table level authorized roles live on the owner node.
        String ownerId = firstText(target, "discretionaryParentId", "parentId");
        JsonNode owner = ownerId == null ? null : byId.get(ownerId);
        if (owner != null && owner != target) {
            addRefText(refs, propsText(owner, "authorizedRoleRefs"));
            addRefText(refs, propsText(owner, "authorizedRoles"));
        }
        return refs;
    }

    /** {@code caseProps.caseRoles} parsed to role -> groups. */
    Map<String, Set<String>> parseCaseRoles(EngineDefinition definition) {
        Map<String, Set<String>> roles = new LinkedHashMap<>();
        JsonNode content = definition == null ? null : definition.content();
        JsonNode caseProps = content != null && content.hasNonNull("caseProps")
                ? content.get("caseProps") : null;
        String text = JsonNodes.text(caseProps, "caseRoles");
        if (text == null) {
            return roles;
        }
        for (String part : text.split(";")) {
            String trimmed = part.trim();
            if (trimmed.isEmpty()) {
                continue;
            }
            String[] nameAndGroups = trimmed.split(":", 2);
            String role = nameAndGroups[0].trim();
            if (role.isEmpty()) {
                continue;
            }
            Set<String> groups = roles.computeIfAbsent(role,
                    key -> new LinkedHashSet<>());
            if (nameAndGroups.length > 1) {
                for (String group : nameAndGroups[1].split(",")) {
                    String trimmedGroup = group.trim();
                    if (!trimmedGroup.isEmpty()) {
                        groups.add(trimmedGroup);
                    }
                }
            }
        }
        return roles;
    }

    private void addRefs(Set<String> refs, JsonNode node) {
        addRefText(refs, propsText(node, "authorizedRoleRefs"));
        addRefText(refs, propsText(node, "authorizedRoles"));
        addRefText(refs, propsText(node, "performerRef"));
        addRefText(refs, propsText(node, "performer"));
    }

    private void addRefText(Set<String> refs, String text) {
        if (text == null) {
            return;
        }
        for (String ref : text.split("[,\\s]+")) {
            String trimmed = ref.trim();
            if (!trimmed.isEmpty()) {
                refs.add(trimmed);
            }
        }
    }

    private String firstText(JsonNode node, String... fields) {
        for (String field : fields) {
            String value = propsText(node, field);
            if (value != null) {
                return value;
            }
        }
        return null;
    }

    /** Field flat on the node or under {@code props}. */
    private String propsText(JsonNode node, String field) {
        String value = JsonNodes.text(node, field);
        if (value == null && node != null && node.hasNonNull("props")) {
            value = JsonNodes.text(node.get("props"), field);
        }
        return value;
    }
}
