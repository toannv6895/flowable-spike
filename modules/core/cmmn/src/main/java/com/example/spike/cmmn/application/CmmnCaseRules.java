package com.example.spike.cmmn.application;

import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import tools.jackson.databind.JsonNode;
import com.example.spike.engineshared.api.JsonNodes;
import com.example.spike.engineshared.api.ProblemIds;
import com.example.spike.engineshared.api.ValidationProblem;
import static com.example.spike.cmmn.application.CmmnValidationContext.KEY_PATTERN;
import static com.example.spike.cmmn.application.CmmnValidationContext.IDENT_PATTERN;
import static com.example.spike.cmmn.application.CmmnValidationContext.CONTRACT_TYPES;

/**
 * Case-level props, roles and data-contract rules (registry phase {@code graph}).
 * Method bodies moved verbatim from {@code CmmnValidator} (step 7f);
 * execution order lives only in the {@code CmmnValidator} rule
 * registry — never sort or regroup rules by phase.
 */
final class CmmnCaseRules {

    private CmmnCaseRules() {
    }

    /** Case-level props: security/sequence/status/case-view/initiator/groups. */
    static void validateCaseProps(CmmnValidationContext ctx) {
        if (!ctx.graphActive) {
            return;
        }
        String tenantId = ctx.tenantId;
        JsonNode content = ctx.content;
        List<ValidationProblem> problems = ctx.problems;
        JsonNode caseProps = content.hasNonNull("caseProps")
                ? content.get("caseProps") : null;
        if (caseProps == null || !caseProps.isObject()) {
            return;
        }
        CmmnNodeReferenceRules.validateCaseFields(ctx, tenantId, "Case", caseProps, problems);
        validateCaseRoles(caseProps, problems);
        String initiator = JsonNodes.text(caseProps, "initiator");
        if (initiator != null && !IDENT_PATTERN.matcher(initiator).matches()) {
            problems.add(ValidationProblem.warning(
                    ProblemIds.CMMN_DATA_CONTRACT_NAME_INVALID,
                    "Case initiator '" + initiator + "' is not a valid variable name"));
        }
        String groups = JsonNodes.text(caseProps, "candidateStarterGroups");
        if (groups != null) {
            for (String group : groups.split(",")) {
                String trimmed = group.trim();
                if (!trimmed.isEmpty() && !KEY_PATTERN.matcher(trimmed).matches()) {
                    problems.add(ValidationProblem.warning(
                            ProblemIds.CMMN_REFERENCE_KEY_INVALID,
                            "Case candidate starter group '" + trimmed
                                    + "' is not a valid key"));
                }
            }
        }
    }

    /**
     * Case roles ({@code caseProps.caseRoles}):
     * {@code "roleName:group1,group2; role2"} — role names and groups
     * must be valid keys, roles must not repeat. Roles deploy as
     * {@code cmmn:caseRoles} (reordered after the plan model for the
     * converter XSD) but the OSS engine has no case-role model, so the
     * group mapping is modeling only (partial, warned).
     */
    static void validateCaseRoles(JsonNode caseProps,
            List<ValidationProblem> problems) {
        String caseRoles = JsonNodes.text(caseProps, "caseRoles");
        if (caseRoles == null) {
            return;
        }
        Set<String> seen = new HashSet<>();
        for (String part : caseRoles.split(";")) {
            String trimmed = part.trim();
            if (trimmed.isEmpty()) {
                continue;
            }
            String[] nameAndGroups = trimmed.split(":", 2);
            String role = nameAndGroups[0].trim();
            if (!KEY_PATTERN.matcher(role).matches()) {
                problems.add(ValidationProblem.warning(
                        ProblemIds.CMMN_CASE_ROLES_INVALID,
                        "Case role '" + role + "' is not a valid key "
                                + "(format role:group1,group2; role2)"));
                continue;
            }
            if (!seen.add(role)) {
                problems.add(ValidationProblem.warning(
                        ProblemIds.CMMN_CASE_ROLE_DUPLICATE,
                        "Case role '" + role + "' is declared twice"));
            }
            if (nameAndGroups.length > 1) {
                for (String group : nameAndGroups[1].split(",")) {
                    String trimmedGroup = group.trim();
                    if (!trimmedGroup.isEmpty()
                            && !KEY_PATTERN.matcher(trimmedGroup).matches()) {
                        problems.add(ValidationProblem.warning(
                                ProblemIds.CMMN_CASE_ROLES_INVALID,
                                "Case role '" + role + "' group '"
                                        + trimmedGroup + "' is not a valid key"));
                    }
                }
            }
        }
        if (!seen.isEmpty()) {
            problems.add(ValidationProblem.warning(
                    ProblemIds.CMMN_CASE_ROLES_NOT_RUNTIME,
                    "Case roles " + seen + " apply when triggering "
                            + "events, planning discretionary items, "
                            + "reading and terminating the case. "
                            + "Deploy is still allowed"));
        }
    }

    /**
     * Data contract: {@code variables:[{name,type,required}]} and/or a
     * {@code dataContract} string of {@code name:type*} entries separated
     * by ';' or newlines (the editor's sr:reference form).
     */
    static void validateDataContract(CmmnValidationContext ctx) {
        if (!ctx.graphActive) {
            return;
        }
        JsonNode content = ctx.content;
        List<ValidationProblem> problems = ctx.problems;
        Set<String> seen = new HashSet<>();
        JsonNode variables = JsonNodes.array(content, "variables");
        if (variables != null) {
            for (JsonNode variable : variables) {
                if (variable.isString()) {
                    checkContractEntry(variable.asString(), seen, problems);
                } else {
                    checkContractVariable(JsonNodes.text(variable, "name"),
                            JsonNodes.text(variable, "type"), seen, problems);
                }
            }
        }
        String contract = JsonNodes.text(content, "dataContract");
        if (contract == null && content.hasNonNull("caseProps")) {
            contract = JsonNodes.text(content.get("caseProps"), "dataContract");
        }
        if (contract != null) {
            for (String entry : contract.split("[;\\n]")) {
                if (!entry.isBlank()) {
                    checkContractEntry(entry.trim(), seen, problems);
                }
            }
        }
    }

    static void checkContractEntry(String entry, Set<String> seen,
            List<ValidationProblem> problems) {
        String trimmed = entry.trim();
        boolean required = trimmed.endsWith("*");
        String body = required ? trimmed.substring(0, trimmed.length() - 1) : trimmed;
        String[] parts = body.split(":", 2);
        checkContractVariable(parts[0].trim(),
                parts.length > 1 ? parts[1].trim() : null, seen, problems);
    }

    static void checkContractVariable(String name, String type, Set<String> seen,
            List<ValidationProblem> problems) {
        if (name == null || !IDENT_PATTERN.matcher(name).matches()) {
            problems.add(ValidationProblem.warning(
                    ProblemIds.CMMN_DATA_CONTRACT_NAME_INVALID,
                    "Data contract variable '" + name + "' is not a valid name"));
            return;
        }
        if (!seen.add(name)) {
            problems.add(ValidationProblem.warning(
                    ProblemIds.CMMN_DATA_CONTRACT_DUPLICATE,
                    "Data contract variable '" + name + "' is declared twice"));
        }
        if (type != null && !type.isBlank()
                && !CONTRACT_TYPES.contains(type.toLowerCase(Locale.ROOT))) {
            problems.add(ValidationProblem.warning(
                    ProblemIds.CMMN_DATA_CONTRACT_TYPE_INVALID,
                    "Data contract variable '" + name + "' has unknown type '"
                            + type + "'"));
        }
    }
}
