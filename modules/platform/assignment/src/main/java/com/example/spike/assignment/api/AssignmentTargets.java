package com.example.spike.assignment.api;

import java.util.List;
import java.util.Set;

import com.example.spike.assignment.api.AssignmentModels.AssignmentContext;
import com.example.spike.assignment.api.AssignmentModels.AssignmentTarget;
import com.example.spike.assignment.api.AssignmentModels.OptionView;
import com.example.spike.assignment.api.AssignmentModels.ResolveView;
import com.example.spike.assignment.api.AssignmentModels.ValidateView;
import tools.jackson.databind.JsonNode;

/**
 * Assignment-target surface used outside assignment (step 6a
 * contract; implementation stays inside assignment). Target
 * resolution, validation and expression semantics are unchanged.
 */
public interface AssignmentTargets {

    ValidateView validate(String tenantId, List<AssignmentTarget> targets);

    boolean subjectMatches(String tenantId, String userId,
                           Set<String> callerGroups, AssignmentTarget target,
                           AssignmentContext context);

    Set<String> virtualGroupsForUser(String tenantId, String userId);

    /** Parses a target from JSON (model content, SLA config, policy). */
    AssignmentTarget parseTarget(JsonNode node);

    ResolveView resolve(String tenantId, String actor,
                        AssignmentTarget target, AssignmentContext context,
                        boolean dryRun);

    List<OptionView> options(String tenantId, String type, String query);

    String targetJson(AssignmentTarget target);
}
