package com.example.spike.security.abac;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.example.spike.assignment.api.AssignmentModels.AssignmentTarget;
import com.fasterxml.jackson.annotation.JsonIgnore;

/**
 * ABAC policy model. A policy (design security-policy registry) keeps
 * the legacy {@code allowedGroups} + {@code assignmentTargets} (apply
 * to every action) and adds action-scoped {@link Rule}s:
 * <pre>{effect:"allow|deny", actions:["view","complete",...],
 *  subject:{AssignmentTarget}, relation:"owner|assignee|candidate|
 *  participant|watcher|initiator|managerChain|orgSubtree",
 *  orgUnit:"branch", position:"credit-manager",
 *  amountVariable:"loanAmount", amount:..., sod:true, authority:true}</pre>
 * A rule matches when every present condition matches (subject AND
 * relation AND org subtree AND position AND authority AND SoD).
 * Deny wins; when a policy has rules for an action, an allow rule (or
 * a legacy match) is required; a policy with rules but none for the
 * action and no legacy match denies that action.
 */
public final class AbacModels {
    private AbacModels() {
    }

    public static final Set<String> ACTIONS = Set.of("view", "edit",
            "assign", "document", "comment", "complete", "start",
            "approve", "admin");
    public static final Set<String> RELATIONS = Set.of("owner", "assignee",
            "candidate", "participant", "watcher", "initiator",
            "managerChain", "orgSubtree");

    public record Rule(String effect, List<String> actions,
                       AssignmentTarget subject, String relation,
                       String orgUnit, String position,
                       String amountVariable, BigDecimal amount,
                       Boolean sod, Boolean authority) {
        @JsonIgnore
        public boolean isDeny() {
            return "deny".equalsIgnoreCase(effect == null ? "" : effect);
        }

        public boolean appliesTo(String action) {
            return actions == null || actions.isEmpty()
                    || actions.stream().anyMatch(a -> action.equals(
                            normalizeAction(a)) || "*".equals(a));
        }

        @JsonIgnore
        public boolean hasCondition() {
            return subject != null || relation != null && !relation.isBlank()
                    || orgUnit != null && !orgUnit.isBlank()
                    || position != null && !position.isBlank()
                    || Boolean.TRUE.equals(sod)
                    || Boolean.TRUE.equals(authority);
        }
    }

    /**
     * Parent instance relations (task in a case/process) for the
     * security-policy validate-in-parent flags [observed flags,
     * inferred semantics].
     */
    public record ParentContext(String resourceType, String resourceId,
                                String owner, String assignee,
                                List<String> candidateUsers,
                                List<String> candidateGroups,
                                List<String> participants,
                                List<String> watchers, String initiator) {
    }

    /** Instance relations + variables a policy evaluates against. */
    public record ResourceContext(String resourceType, String resourceId,
                                  String definitionKey, String owner,
                                  String assignee,
                                  List<String> candidateUsers,
                                  List<String> candidateGroups,
                                  List<String> participants,
                                  List<String> watchers, String initiator,
                                  Map<String, Object> variables,
                                  Set<String> policyKeys,
                                  ParentContext parent) {
        /** Pre-parent-flags constructor (parent unknown/none). */
        public ResourceContext(String resourceType, String resourceId,
                               String definitionKey, String owner,
                               String assignee,
                               List<String> candidateUsers,
                               List<String> candidateGroups,
                               List<String> participants,
                               List<String> watchers, String initiator,
                               Map<String, Object> variables,
                               Set<String> policyKeys) {
            this(resourceType, resourceId, definitionKey, owner, assignee,
                    candidateUsers, candidateGroups, participants, watchers,
                    initiator, variables, policyKeys, null);
        }

        public static ResourceContext empty(String resourceType,
                                            String resourceId) {
            return new ResourceContext(resourceType, resourceId, null, null,
                    null, List.of(), List.of(), List.of(), List.of(), null,
                    Map.of(), Set.of());
        }

        public BigDecimal amount(String amountVariable) {
            Object value = null;
            if (variables != null) {
                if (amountVariable != null) {
                    value = variables.get(amountVariable);
                }
                if (value == null) {
                    value = variables.get("amount");
                }
                if (value == null) {
                    value = variables.get("loanAmount");
                }
            }
            if (value instanceof Number number) {
                return BigDecimal.valueOf(number.doubleValue());
            }
            if (value instanceof String text && !text.isBlank()) {
                try {
                    return new BigDecimal(text.trim());
                } catch (NumberFormatException e) {
                    return null;
                }
            }
            return null;
        }
    }

    public record Decision(boolean allowed, String policyKey, String action,
                           String reason, boolean devBypass) {
    }

    /** "process start" -> start, "claim" -> assign, case-insensitive. */
    public static String normalizeAction(String action) {
        if (action == null || action.isBlank()) {
            return "view";
        }
        String value = action.trim().toLowerCase();
        if (value.endsWith(" start") || value.equals("start")) {
            return "start";
        }
        if (value.contains("claim")) {
            return "assign";
        }
        if (value.contains("complete") || value.contains("submit")) {
            return "complete";
        }
        if (value.contains("comment")) {
            return "comment";
        }
        if (value.contains("document") || value.contains("attachment")) {
            return "document";
        }
        if (value.contains("assign")) {
            return "assign";
        }
        if (value.contains("edit") || value.contains("trigger")
                || value.contains("plan")) {
            return "edit";
        }
        return value;
    }
}
