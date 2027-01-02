package com.example.spike.assignment.api;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

import tools.jackson.databind.JsonNode;

/** Wire models of the assignment API (see docs/archive/assignment-authority-status.md). */
public final class AssignmentModels {

    private AssignmentModels() {
    }

    /**
     * One assignment target. {@code key} names the directory entry for
     * user/group/role/orgUnit/position/caseRole, the subject user for
     * managerOf (optional), the org unit code for orgUnitManager
     * (optional). {@code amount}/{@code amountVariable} feed the authority
     * type. {@code fallback} resolves when this target is empty.
     */
    public record AssignmentTarget(String type, String key, String expression,
                                   BigDecimal amount, String amountVariable,
                                   AssignmentTarget fallback) {
    }

    /** Runtime context a target resolves against; every field optional. */
    public record AssignmentContext(String initiator, String assignee, BigDecimal amount,
                                    Map<String, String> caseRoles,
                                    Map<String, Object> variables) {
        public static AssignmentContext empty() {
            return new AssignmentContext(null, null, null, Map.of(), Map.of());
        }
    }

    /** POST /resolve and /preview body; preview implies dryRun. */
    public record ResolveRequest(AssignmentTarget target, AssignmentContext context,
                                 Boolean dryRun) {
    }

    public record ResolveView(String assignee, List<String> candidateUsers,
                              List<String> candidateGroups, List<String> warnings,
                              boolean empty, Long auditId) {
    }

    public record ValidateRequest(List<AssignmentTarget> targets) {
    }

    /** severity error blocks deploy; warning = known key, currently empty. */
    public record Problem(JsonNode target, String message, boolean empty,
                          String severity) {
    }

    public record ValidateView(boolean valid, List<Problem> problems) {
    }

    public record OptionView(String type, String key, String label, String source,
                             int memberCount, boolean empty) {
    }

    public record OptionsView(List<OptionView> items) {
    }
}
