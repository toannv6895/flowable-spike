package com.example.spike.assignment.application;

import java.util.ArrayList;
import java.util.List;

import com.example.spike.assignment.api.AssignmentTargets;
import com.example.spike.engineshared.api.AssignmentValidationPort;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/**
 * Adapter for modeling's {@link AssignmentValidationPort}
 * (step 7c, cluster C): the assignment file that references
 * the port. Runs the same scan + target validation core ran
 * before, in the same order, and maps problems exactly as the
 * validation service mapped them: target problems first
 * (error -&gt; {@code ASSIGNMENT_TARGET_INVALID}, otherwise
 * warning {@code ASSIGNMENT_TARGET_EMPTY}), then scan warnings
 * ({@code AUTHORITY_CONFIG_INCOMPLETE}). No catch, no
 * transaction annotation of its own; tenant verbatim.
 */
@Component
public class AssignmentValidationPortAdapter
        implements AssignmentValidationPort {

    private final AssignmentModelScanner assignmentScanner;
    private final AssignmentTargets assignmentTargets;

    public AssignmentValidationPortAdapter(
            AssignmentModelScanner assignmentScanner,
            AssignmentTargets assignmentTargets) {
        this.assignmentScanner = assignmentScanner;
        this.assignmentTargets = assignmentTargets;
    }

    @Override
    public List<Problem> validate(String tenantId, JsonNode content,
                                  String xml) {
        var scan = assignmentScanner.scan(content, xml);
        List<Problem> problems = new ArrayList<>();
        for (var problem : assignmentTargets.validate(tenantId, scan.targets())
                .problems()) {
            problems.add("error".equals(problem.severity())
                    ? new Problem(ASSIGNMENT_TARGET_INVALID,
                            "error", problem.message())
                    : new Problem(ASSIGNMENT_TARGET_EMPTY,
                            "warning", problem.message()));
        }
        for (String warning : scan.warnings()) {
            problems.add(new Problem(AUTHORITY_CONFIG_INCOMPLETE,
                    "warning", warning));
        }
        return problems;
    }
}
