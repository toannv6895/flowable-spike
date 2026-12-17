package com.example.spike.security.abac;

import java.math.BigDecimal;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import com.example.spike.assignment.api.AssignmentModels.AssignmentContext;
import com.example.spike.assignment.api.AssignmentModels.AssignmentTarget;
import com.example.spike.assignment.application.AssignmentTargetService;
import com.example.spike.org.application.OrgRoutingService;
import com.example.spike.org.infrastructure.persistence.OrgUnit;
import com.example.spike.org.infrastructure.persistence.OrgUnitRepository;
import com.example.spike.org.infrastructure.persistence.UserProfile;
import com.example.spike.org.infrastructure.persistence.UserProfileRepository;
import com.example.spike.security.abac.AbacModels.ResourceContext;
import com.example.spike.security.abac.AbacModels.Rule;
import org.springframework.stereotype.Component;

/**
 * Evaluates one ABAC rule against a caller + instance resource:
 * subject AssignmentTarget, instance relation (owner/assignee/
 * candidate/participant/watcher/initiator), manager chain, org
 * subtree, position, authority limit and segregation of duties.
 * Every present condition must match.
 */
@Component
public class AbacEvaluator {

    private final AssignmentTargetService assignmentTargets;
    private final OrgRoutingService orgRouting;
    private final OrgUnitRepository units;
    private final UserProfileRepository users;

    public AbacEvaluator(AssignmentTargetService assignmentTargets,
                         OrgRoutingService orgRouting,
                         OrgUnitRepository units,
                         UserProfileRepository users) {
        this.assignmentTargets = assignmentTargets;
        this.orgRouting = orgRouting;
        this.units = units;
        this.users = users;
    }

    public boolean matches(String tenant, String userId,
                           Set<String> callerGroups, Rule rule,
                           ResourceContext resource) {
        if (rule == null || !rule.hasCondition()) {
            return false;
        }
        Set<String> groups = effectiveGroups(tenant, userId, callerGroups);
        if (rule.subject() != null
                && !subjectMatches(tenant, userId, groups, rule.subject(),
                        resource)) {
            return false;
        }
        if (rule.relation() != null && !rule.relation().isBlank()
                && !relationMatches(tenant, userId, groups, rule,
                        resource)) {
            return false;
        }
        if (rule.orgUnit() != null && !rule.orgUnit().isBlank()
                && !groups.contains("org:unit:" + rule.orgUnit().trim())) {
            return false;
        }
        if (rule.position() != null && !rule.position().isBlank()
                && !groups.contains(
                        "org:position:" + rule.position().trim())
                && !orgRouting.positionHolders(tenant,
                        rule.position().trim()).contains(userId)) {
            return false;
        }
        if (Boolean.TRUE.equals(rule.authority())
                && !authorityMatches(tenant, userId, rule, resource)) {
            return false;
        }
        if (Boolean.TRUE.equals(rule.sod())) {
            String initiator = resource == null ? null
                    : resource.initiator();
            if (initiator == null || initiator.isBlank()
                    || initiator.equals(userId)) {
                return false;
            }
        }
        return true;
    }

    private boolean subjectMatches(String tenant, String userId,
                                   Set<String> groups,
                                   AssignmentTarget subject,
                                   ResourceContext resource) {
        AssignmentContext context = new AssignmentContext(
                resource == null ? null : resource.initiator(),
                resource == null ? null : resource.assignee(),
                resource == null ? null : resource.amount(
                        subject.amountVariable()),
                java.util.Map.of(),
                resource == null || resource.variables() == null
                        ? java.util.Map.of() : resource.variables());
        return assignmentTargets.subjectMatches(tenant, userId, groups,
                subject, context);
    }

    private boolean relationMatches(String tenant, String userId,
                                    Set<String> groups, Rule rule,
                                    ResourceContext resource) {
        if (userId == null || resource == null) {
            return false;
        }
        return switch (rule.relation().trim()) {
            case "owner" -> userId.equals(resource.owner());
            case "assignee" -> userId.equals(resource.assignee());
            case "initiator" -> userId.equals(resource.initiator());
            case "candidate" -> containsUserOrGroup(
                    resource.candidateUsers(), resource.candidateGroups(),
                    userId, groups);
            case "participant" -> containsUserOrGroup(
                    resource.participants(), List.of(), userId, groups);
            case "watcher" -> containsUserOrGroup(resource.watchers(),
                    List.of(), userId, groups);
            case "managerChain" -> managerChainMatches(tenant, userId,
                    resource);
            case "orgSubtree" -> orgSubtreeMatches(tenant, userId, rule,
                    resource);
            default -> false;
        };
    }

    private boolean containsUserOrGroup(List<String> usersList,
                                        List<String> groupsList,
                                        String userId, Set<String> groups) {
        if (usersList != null) {
            for (String entry : usersList) {
                if (entry == null) {
                    continue;
                }
                if (entry.equals(userId)
                        || entry.startsWith("group:")
                                && groups.contains(entry.substring(6))
                        || groups.contains(entry)) {
                    return true;
                }
            }
        }
        return groupsList != null
                && groupsList.stream().anyMatch(groups::contains);
    }

    private boolean managerChainMatches(String tenant, String userId,
                                        ResourceContext resource) {
        for (String subject : subjects(resource)) {
            if (subject != null && !subject.equals(userId)
                    && orgRouting.managerChain(tenant, subject)
                            .contains(userId)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Caller sits in the org subtree above (or at) the instance
     * subject's unit, or manages a unit on the way up. With
     * {@code rule.orgUnit} the separate orgUnit condition already
     * checks caller-in-subtree; here relation alone uses the subject.
     */
    private boolean orgSubtreeMatches(String tenant, String userId,
                                      Rule rule, ResourceContext resource) {
        if (rule.orgUnit() != null && !rule.orgUnit().isBlank()) {
            return true; // checked as its own condition in matches()
        }
        Long callerUnit = unitIdOf(tenant, userId);
        if (callerUnit == null) {
            return false;
        }
        for (String subject : subjects(resource)) {
            Long subjectUnit = unitIdOf(tenant, subject);
            Set<Long> seen = new LinkedHashSet<>();
            Long cursor = subjectUnit;
            while (cursor != null && seen.add(cursor)) {
                if (cursor.equals(callerUnit)) {
                    return true;
                }
                OrgUnit unit = units.findByTenantIdAndId(tenant, cursor)
                        .orElse(null);
                if (unit == null) {
                    break;
                }
                if (userId.equals(unit.getManagerUserId())) {
                    return true;
                }
                cursor = unit.getParentId();
            }
        }
        return false;
    }

    private boolean authorityMatches(String tenant, String userId,
                                     Rule rule, ResourceContext resource) {
        BigDecimal limit = orgRouting.effectiveAuthorityLimit(tenant, userId);
        if (limit == null) {
            return false;
        }
        BigDecimal amount = rule.amount() != null ? rule.amount()
                : resource == null ? null
                        : resource.amount(rule.amountVariable());
        return amount == null || limit.compareTo(amount) >= 0;
    }

    private List<String> subjects(ResourceContext resource) {
        return java.util.stream.Stream.of(resource.initiator(),
                        resource.assignee(), resource.owner())
                .filter(s -> s != null && !s.isBlank()).distinct().toList();
    }

    private Long unitIdOf(String tenant, String userId) {
        if (userId == null || userId.isBlank()) {
            return null;
        }
        UserProfile profile = users.findByTenantIdAndUserId(tenant, userId)
                .orElse(null);
        return profile == null || !profile.isActive() ? null
                : profile.getOrgUnitId();
    }

    private Set<String> effectiveGroups(String tenant, String userId,
                                        Set<String> callerGroups) {
        Set<String> groups = new LinkedHashSet<>(
                callerGroups == null ? Set.of() : callerGroups);
        groups.addAll(assignmentTargets.virtualGroupsForUser(tenant, userId));
        return groups;
    }
}
