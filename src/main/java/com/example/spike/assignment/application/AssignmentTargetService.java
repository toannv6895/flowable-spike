package com.example.spike.assignment.application;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.example.spike.assignment.api.AssignmentModels.AssignmentContext;
import com.example.spike.assignment.api.AssignmentModels.AssignmentTarget;
import com.example.spike.assignment.api.AssignmentModels.OptionView;
import com.example.spike.assignment.api.AssignmentModels.Problem;
import com.example.spike.assignment.api.AssignmentModels.ResolveView;
import com.example.spike.assignment.api.AssignmentModels.ValidateView;
import com.example.spike.assignment.domain.AssignmentDefaults;
import com.example.spike.identity.sync.CanonicalGroup;
import com.example.spike.identity.sync.CanonicalMembershipService;
import com.example.spike.org.application.OrgRoutingService;
import com.example.spike.org.domain.OrgDefaults;
import com.example.spike.org.infrastructure.persistence.OrgUnit;
import com.example.spike.org.infrastructure.persistence.OrgUnitRepository;
import com.example.spike.org.infrastructure.persistence.Position;
import com.example.spike.org.infrastructure.persistence.PositionRepository;
import com.example.spike.org.infrastructure.persistence.UserPosition;
import com.example.spike.org.infrastructure.persistence.UserPositionRepository;
import com.example.spike.org.infrastructure.persistence.UserProfile;
import com.example.spike.org.infrastructure.persistence.UserProfileRepository;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;

/**
 * Resolves {@link AssignmentTarget}s against the canonical group/role
 * read-model and the org directory (unit/position/manager/authority/
 * delegate), case-role context and a safe expression subset
 * ({@code ${var}} or a bare variable name — no method calls or operators).
 *
 * <p>Queue targets (group/role/orgUnit/position) stay dynamic: they
 * resolve to candidate groups ({@code <groupKey>}, {@code role:<key>},
 * {@code org:unit:<code>}, {@code org:position:<code>}) and Work
 * inbox/claim expands the same virtual groups for the caller via
 * {@link #virtualGroupsForUser}. Personal targets (user, managerOf,
 * orgUnitManager, authority, caseRole person, expression person) snapshot
 * one assignee with time-active delegation applied. An empty primary
 * target falls through to its {@code fallback}. Runtime resolutions write
 * an audit row; preview/dry-run does not.</p>
 */
@Service
public class AssignmentTargetService {

    /** Safe expression subset: ${identifier} or a bare identifier. */
    private static final Pattern SAFE_EXPRESSION = Pattern.compile(
            "^(?:\\$\\{\\s*)?([A-Za-z_][A-Za-z0-9_]*)(?:\\s*\\})?$");

    private record Outcome(String assignee, List<String> candidateUsers,
                           List<String> candidateGroups, List<String> warnings,
                           boolean empty) {
        static Outcome person(String assignee, List<String> warnings) {
            return new Outcome(assignee, List.of(), List.of(), warnings,
                    assignee == null || assignee.isBlank());
        }

        static Outcome queue(String candidateGroup, boolean empty,
                             List<String> warnings) {
            return new Outcome(null, List.of(), List.of(candidateGroup), warnings, empty);
        }

        static Outcome empty(List<String> warnings) {
            return new Outcome(null, List.of(), List.of(), warnings, true);
        }
    }

    private final CanonicalMembershipService membership;
    private final OrgRoutingService orgRouting;
    private final OrgUnitRepository units;
    private final PositionRepository positions;
    private final UserProfileRepository users;
    private final UserPositionRepository userPositions;
    private final AssignmentAuditService audit;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public AssignmentTargetService(CanonicalMembershipService membership,
                                   OrgRoutingService orgRouting,
                                   OrgUnitRepository units,
                                   PositionRepository positions,
                                   UserProfileRepository users,
                                   UserPositionRepository userPositions,
                                   AssignmentAuditService audit) {
        this.membership = membership;
        this.orgRouting = orgRouting;
        this.units = units;
        this.positions = positions;
        this.users = users;
        this.userPositions = userPositions;
        this.audit = audit;
    }

    // -------------------------------------------------------------- resolve

    /**
     * Resolves one target. {@code dryRun} (preview) writes no audit row and
     * returns a null auditId; a runtime resolve always audits, empty or not.
     */
    public ResolveView resolve(String tenantId, String actor, AssignmentTarget target,
                               AssignmentContext context, boolean dryRun) {
        String tenant = AssignmentDefaults.normalizeTenant(tenantId);
        AssignmentContext ctx = context == null ? AssignmentContext.empty() : context;
        Outcome outcome = resolveTarget(tenant, target, ctx, 0);
        Long auditId = dryRun ? null : audit.recordResolve(tenant, actor,
                targetJson(target), outcome.assignee(), outcome.candidateUsers(),
                outcome.candidateGroups(), outcome.warnings(), outcome.empty());
        return new ResolveView(outcome.assignee(), outcome.candidateUsers(),
                outcome.candidateGroups(), outcome.warnings(), outcome.empty(), auditId);
    }

    private Outcome resolveTarget(String tenant, AssignmentTarget target,
                                  AssignmentContext ctx, int depth) {
        if (target == null || target.type() == null
                || !AssignmentDefaults.TYPES.contains(target.type().trim())) {
            return Outcome.empty(List.of("Unknown assignment target type: "
                    + (target == null ? null : target.type())));
        }
        String type = target.type().trim();
        String key = trimToNull(target.key());
        Outcome outcome = switch (type) {
            case AssignmentDefaults.TYPE_USER -> resolveUser(tenant, key);
            case AssignmentDefaults.TYPE_GROUP -> resolveGroup(tenant, key,
                    CanonicalGroup.KIND_GROUP, key);
            case AssignmentDefaults.TYPE_ROLE -> resolveGroup(tenant, key,
                    CanonicalGroup.KIND_ROLE,
                    key == null ? null : AssignmentDefaults.GROUP_PREFIX_ROLE + key);
            case AssignmentDefaults.TYPE_ORG_UNIT -> resolveOrgUnit(tenant, key);
            case AssignmentDefaults.TYPE_POSITION -> resolvePosition(tenant, key);
            case AssignmentDefaults.TYPE_MANAGER_OF -> resolveManagerOf(tenant, key, ctx);
            case AssignmentDefaults.TYPE_ORG_UNIT_MANAGER ->
                    resolveOrgUnitManager(tenant, key, ctx);
            case AssignmentDefaults.TYPE_AUTHORITY -> resolveAuthority(tenant, target, ctx);
            case AssignmentDefaults.TYPE_CASE_ROLE -> resolveCaseRole(tenant, key, ctx);
            case AssignmentDefaults.TYPE_EXPRESSION ->
                    resolveExpression(tenant, target, ctx);
            default -> Outcome.empty(List.of("Unknown assignment target type: " + type));
        };
        if (outcome.empty() && target.fallback() != null) {
            if (depth >= AssignmentDefaults.MAX_FALLBACK_DEPTH) {
                List<String> warnings = new ArrayList<>(outcome.warnings());
                warnings.add("Fallback chain too deep; not followed");
                return new Outcome(outcome.assignee(), outcome.candidateUsers(),
                        outcome.candidateGroups(), warnings, true);
            }
            Outcome fallback = resolveTarget(tenant, target.fallback(), ctx, depth + 1);
            List<String> warnings = new ArrayList<>(outcome.warnings());
            warnings.add("Primary target " + type + " is empty; fallback applied");
            warnings.addAll(fallback.warnings());
            return new Outcome(fallback.assignee(), fallback.candidateUsers(),
                    fallback.candidateGroups(), warnings, fallback.empty());
        }
        return outcome;
    }

    private Outcome resolveUser(String tenant, String key) {
        if (key == null) {
            return Outcome.empty(List.of("user target requires key (userId)"));
        }
        UserProfile profile = users.findByTenantIdAndUserId(tenant, key).orElse(null);
        if (profile != null && !profile.isActive()) {
            return Outcome.empty(List.of("User " + key + " is inactive"));
        }
        List<String> warnings = new ArrayList<>();
        if (profile == null) {
            warnings.add("User " + key + " has no org profile; assigned as-is");
        }
        return Outcome.person(delegated(tenant, key, warnings), warnings);
    }

    private Outcome resolveGroup(String tenant, String key, String kind,
                                 String candidateGroup) {
        String label = CanonicalGroup.KIND_ROLE.equals(kind) ? "Role" : "Group";
        if (key == null) {
            return Outcome.empty(List.of(label.toLowerCase(Locale.ROOT)
                    + " target requires key"));
        }
        CanonicalGroup def = membership.findGroup(tenant, kind, key);
        List<String> members = membership.membersOf(tenant, kind, key);
        List<String> warnings = new ArrayList<>();
        if (def == null) {
            warnings.add(label + " " + key + " is not in the canonical directory");
        } else if (members.isEmpty()) {
            warnings.add(label + " " + key + " currently has no members");
        }
        // Queue stays dynamic even when currently empty: the candidate
        // group is kept so later members match without touching the task.
        return Outcome.queue(candidateGroup, def == null || members.isEmpty(), warnings);
    }

    private Outcome resolveOrgUnit(String tenant, String key) {
        if (key == null) {
            return Outcome.empty(List.of("orgUnit target requires key (unit code)"));
        }
        OrgUnit unit = units.findByTenantIdAndCode(tenant, key).orElse(null);
        String candidateGroup = AssignmentDefaults.GROUP_PREFIX_ORG_UNIT + key;
        if (unit == null || !unit.isActive()) {
            return Outcome.queue(candidateGroup, true,
                    List.of("Org unit " + key + " not found or inactive"));
        }
        int members = unitMemberIds(tenant, unit).size();
        return Outcome.queue(candidateGroup, members == 0,
                members == 0 ? List.of("Org unit " + key + " currently has no members")
                        : List.of());
    }

    private Outcome resolvePosition(String tenant, String key) {
        if (key == null) {
            return Outcome.empty(List.of("position target requires key (position code)"));
        }
        Position position = positions.findByTenantIdAndCode(tenant, key).orElse(null);
        String candidateGroup = AssignmentDefaults.GROUP_PREFIX_ORG_POSITION + key;
        if (position == null || !position.isActive()) {
            return Outcome.queue(candidateGroup, true,
                    List.of("Position " + key + " not found or inactive"));
        }
        int holders = orgRouting.positionHolders(tenant, key).size();
        return Outcome.queue(candidateGroup, holders == 0,
                holders == 0 ? List.of("Position " + key + " currently has no holder")
                        : List.of());
    }

    private Outcome resolveManagerOf(String tenant, String key, AssignmentContext ctx) {
        String subject = firstNonBlank(key, ctx.assignee(), ctx.initiator());
        if (subject == null) {
            return Outcome.empty(List.of(
                    "managerOf needs key (subject user) or context assignee/initiator"));
        }
        OrgRoutingService.Resolution resolution = orgRouting.resolve(tenant,
                OrgDefaults.RULE_ASSIGNEE_MANAGER, subject, null, null);
        return Outcome.person(resolution.userId(), auditWarnings(resolution));
    }

    private Outcome resolveOrgUnitManager(String tenant, String key,
                                          AssignmentContext ctx) {
        if (key != null) {
            OrgUnit unit = units.findByTenantIdAndCode(tenant, key).orElse(null);
            if (unit == null) {
                return Outcome.empty(List.of("Org unit " + key + " not found"));
            }
            List<String> warnings = new ArrayList<>();
            String manager = unitManagerWalkingUp(tenant, unit, warnings);
            if (manager == null) {
                return Outcome.empty(warnings);
            }
            return Outcome.person(delegated(tenant, manager, warnings), warnings);
        }
        String subject = firstNonBlank(ctx.assignee(), ctx.initiator());
        if (subject == null) {
            return Outcome.empty(List.of(
                    "orgUnitManager needs key (unit code) or context assignee/initiator"));
        }
        OrgRoutingService.Resolution resolution = orgRouting.resolve(tenant,
                OrgDefaults.RULE_ORG_UNIT_MANAGER, subject, null, null);
        return Outcome.person(resolution.userId(), auditWarnings(resolution));
    }

    private Outcome resolveAuthority(String tenant, AssignmentTarget target,
                                     AssignmentContext ctx) {
        BigDecimal amount = target.amount() != null ? target.amount() : ctx.amount();
        if (amount == null && target.amountVariable() != null) {
            amount = parseAmount(variables(ctx).get(target.amountVariable()));
        }
        if (amount == null) {
            return Outcome.empty(List.of(
                    "authority target needs amount, amountVariable or context amount"));
        }
        if (amount.signum() < 0) {
            return Outcome.empty(List.of("authority amount must not be negative"));
        }
        OrgRoutingService.Resolution resolution = orgRouting.resolve(tenant,
                OrgDefaults.RULE_AUTHORITY, trimToNull(ctx.initiator()), null, amount);
        List<String> warnings = auditWarnings(resolution);
        if (resolution.userId() == null) {
            return Outcome.empty(warnings);
        }
        if (resolution.limit() == null || resolution.limit().compareTo(amount) < 0) {
            // Highest holder still cannot approve this amount: effectively
            // empty so a configured fallback (or a human) takes over.
            warnings.add("Amount " + amount.toPlainString()
                    + " exceeds every authority limit (highest holder "
                    + resolution.userId() + ", limit "
                    + (resolution.limit() == null ? "none"
                            : resolution.limit().toPlainString()) + ")");
            return Outcome.empty(warnings);
        }
        return Outcome.person(resolution.userId(), warnings);
    }

    private Outcome resolveCaseRole(String tenant, String key, AssignmentContext ctx) {
        if (key == null) {
            return Outcome.empty(List.of("caseRole target requires key (role name)"));
        }
        Map<String, String> caseRoles = ctx.caseRoles() == null ? Map.of() : ctx.caseRoles();
        String value = trimToNull(caseRoles.get(key));
        if (value == null) {
            return Outcome.empty(List.of(
                    "Case role " + key + " is not bound in the context"));
        }
        if (value.startsWith("user:")) {
            return resolveUser(tenant, value.substring("user:".length()).trim());
        }
        if (value.startsWith("group:")) {
            String group = value.substring("group:".length()).trim();
            return resolveGroup(tenant, group, CanonicalGroup.KIND_GROUP, group);
        }
        // CMMN case roles normally bind to groups; a value naming an org
        // user is a person, anything else is treated as a candidate group.
        if (users.findByTenantIdAndUserId(tenant, value).isPresent()) {
            return resolveUser(tenant, value);
        }
        return resolveGroup(tenant, value, CanonicalGroup.KIND_GROUP, value);
    }

    private Outcome resolveExpression(String tenant, AssignmentTarget target,
                                      AssignmentContext ctx) {
        String expression = firstNonBlank(target.expression(), target.key());
        String variable = safeVariable(expression);
        if (variable == null) {
            return Outcome.empty(List.of("Expression '" + expression
                    + "' is outside the safe subset ${var} / var"));
        }
        Object value = variables(ctx).get(variable);
        if (value == null && "initiator".equals(variable)) {
            value = ctx.initiator();
        }
        if (value == null && "assignee".equals(variable)) {
            value = ctx.assignee();
        }
        String text = value == null ? null : trimToNull(String.valueOf(value));
        if (text == null) {
            return Outcome.empty(List.of(
                    "Variable " + variable + " is not set in the context"));
        }
        if (membership.findGroup(tenant, CanonicalGroup.KIND_GROUP, text) != null
                && users.findByTenantIdAndUserId(tenant, text).isEmpty()) {
            return resolveGroup(tenant, text, CanonicalGroup.KIND_GROUP, text);
        }
        return resolveUser(tenant, text);
    }

    // ------------------------------------------------------------- validate

    /**
     * Structural + directory validation without a runtime context: unknown
     * keys and malformed targets are errors, known-but-currently-empty
     * queues are warnings (members may arrive before runtime).
     */
    public ValidateView validate(String tenantId, List<AssignmentTarget> targets) {
        String tenant = AssignmentDefaults.normalizeTenant(tenantId);
        List<Problem> problems = new ArrayList<>();
        if (targets != null) {
            for (AssignmentTarget target : targets) {
                validateTarget(tenant, target, problems, 0);
            }
        }
        boolean valid = problems.stream().noneMatch(p -> "error".equals(p.severity()));
        return new ValidateView(valid, problems);
    }

    private void validateTarget(String tenant, AssignmentTarget target,
                                List<Problem> problems, int depth) {
        JsonNode node = objectMapper.valueToTree(target);
        if (target == null || target.type() == null
                || !AssignmentDefaults.TYPES.contains(target.type().trim())) {
            problems.add(new Problem(node, "Unknown assignment target type: "
                    + (target == null ? null : target.type()), true, "error"));
            return;
        }
        String type = target.type().trim();
        String key = trimToNull(target.key());
        switch (type) {
            case AssignmentDefaults.TYPE_USER -> {
                if (key == null) {
                    problems.add(error(node, "user target requires key (userId)"));
                } else {
                    UserProfile profile =
                            users.findByTenantIdAndUserId(tenant, key).orElse(null);
                    if (profile != null && !profile.isActive()) {
                        problems.add(error(node, "User " + key + " is inactive"));
                    }
                    // No org profile is fine: IdP-only users can be assigned.
                }
            }
            case AssignmentDefaults.TYPE_GROUP ->
                    validateGroup(tenant, node, key, CanonicalGroup.KIND_GROUP, "Group",
                            problems);
            case AssignmentDefaults.TYPE_ROLE ->
                    validateGroup(tenant, node, key, CanonicalGroup.KIND_ROLE, "Role",
                            problems);
            case AssignmentDefaults.TYPE_ORG_UNIT -> {
                if (key == null) {
                    problems.add(error(node, "orgUnit target requires key (unit code)"));
                } else {
                    OrgUnit unit = units.findByTenantIdAndCode(tenant, key).orElse(null);
                    if (unit == null || !unit.isActive()) {
                        problems.add(error(node,
                                "Org unit " + key + " not found or inactive"));
                    } else if (unitMemberIds(tenant, unit).isEmpty()) {
                        problems.add(warning(node,
                                "Org unit " + key + " currently has no members"));
                    }
                }
            }
            case AssignmentDefaults.TYPE_POSITION -> {
                if (key == null) {
                    problems.add(error(node,
                            "position target requires key (position code)"));
                } else {
                    Position position =
                            positions.findByTenantIdAndCode(tenant, key).orElse(null);
                    if (position == null || !position.isActive()) {
                        problems.add(error(node,
                                "Position " + key + " not found or inactive"));
                    } else if (orgRouting.positionHolders(tenant, key).isEmpty()) {
                        problems.add(warning(node,
                                "Position " + key + " currently has no holder"));
                    }
                }
            }
            case AssignmentDefaults.TYPE_ORG_UNIT_MANAGER -> {
                if (key != null && units.findByTenantIdAndCode(tenant, key).isEmpty()) {
                    problems.add(error(node, "Org unit " + key + " not found"));
                }
            }
            case AssignmentDefaults.TYPE_AUTHORITY -> {
                if (target.amount() == null && trimToNull(target.amountVariable()) == null) {
                    problems.add(new Problem(node,
                            "authority target needs amount or amountVariable",
                            false, "error"));
                }
                if (target.amount() != null && target.amount().signum() < 0) {
                    problems.add(new Problem(node,
                            "authority amount must not be negative", false, "error"));
                }
            }
            case AssignmentDefaults.TYPE_CASE_ROLE -> {
                if (key == null) {
                    problems.add(error(node, "caseRole target requires key (role name)"));
                }
            }
            case AssignmentDefaults.TYPE_EXPRESSION -> {
                if (safeVariable(firstNonBlank(target.expression(), target.key())) == null) {
                    problems.add(new Problem(node,
                            "Expression is outside the safe subset ${var} / var",
                            false, "error"));
                }
            }
            default -> {
                // managerOf: subject comes from key or runtime context.
            }
        }
        if (target.fallback() != null && depth < AssignmentDefaults.MAX_FALLBACK_DEPTH) {
            validateTarget(tenant, target.fallback(), problems, depth + 1);
        }
    }

    private void validateGroup(String tenant, JsonNode node, String key, String kind,
                               String label, List<Problem> problems) {
        if (key == null) {
            problems.add(error(node, label.toLowerCase(Locale.ROOT)
                    + " target requires key"));
            return;
        }
        if (membership.findGroup(tenant, kind, key) == null) {
            problems.add(error(node, label + " " + key
                    + " is not in the canonical directory"));
        } else if (membership.membersOf(tenant, kind, key).isEmpty()) {
            problems.add(warning(node, label + " " + key + " currently has no members"));
        }
    }

    private Problem error(JsonNode node, String message) {
        return new Problem(node, message, true, "error");
    }

    private Problem warning(JsonNode node, String message) {
        return new Problem(node, message, true, "warning");
    }

    // -------------------------------------------------------------- options

    /**
     * Picker options. Without a type, the keyed directory types
     * (user/group/role/orgUnit/position); a context type (managerOf,
     * orgUnitManager, authority, caseRole, expression) returns one
     * synthetic entry describing it. {@code q} filters key/label.
     */
    public List<OptionView> options(String tenantId, String type, String query) {
        String tenant = AssignmentDefaults.normalizeTenant(tenantId);
        String wanted = trimToNull(type);
        List<OptionView> items = new ArrayList<>();
        if (wanted == null || AssignmentDefaults.TYPE_USER.equals(wanted)) {
            for (UserProfile user : users.findByTenantIdOrderByUserIdAsc(tenant)) {
                if (user.isActive()) {
                    items.add(new OptionView(AssignmentDefaults.TYPE_USER, user.getUserId(),
                            user.getDisplayName(), "org", 1, false));
                }
            }
        }
        if (wanted == null || AssignmentDefaults.TYPE_GROUP.equals(wanted)
                || AssignmentDefaults.TYPE_ROLE.equals(wanted)) {
            for (CanonicalGroup group : membership.listGroups(tenant)) {
                String groupType = CanonicalGroup.KIND_ROLE.equals(group.getKind())
                        ? AssignmentDefaults.TYPE_ROLE : AssignmentDefaults.TYPE_GROUP;
                if (wanted != null && !wanted.equals(groupType)) {
                    continue;
                }
                int members = membership.membersOf(tenant, group.getKind(),
                        group.getGroupKey()).size();
                items.add(new OptionView(groupType, group.getGroupKey(),
                        group.getDisplayName(),
                        group.getSource() == null ? "canonical" : group.getSource(),
                        members, members == 0));
            }
        }
        if (wanted == null || AssignmentDefaults.TYPE_ORG_UNIT.equals(wanted)) {
            for (OrgUnit unit : units.findByTenantIdOrderBySortOrderAscNameAsc(tenant)) {
                if (unit.isActive()) {
                    int members = unitMemberIds(tenant, unit).size();
                    items.add(new OptionView(AssignmentDefaults.TYPE_ORG_UNIT,
                            unit.getCode(), unit.getName(), "org", members, members == 0));
                }
            }
        }
        if (wanted == null || AssignmentDefaults.TYPE_POSITION.equals(wanted)) {
            for (Position position : positions.findByTenantIdOrderByLevelAscCodeAsc(tenant)) {
                if (position.isActive()) {
                    int holders = orgRouting.positionHolders(tenant, position.getCode())
                            .size();
                    items.add(new OptionView(AssignmentDefaults.TYPE_POSITION,
                            position.getCode(), position.getName(), "org", holders,
                            holders == 0));
                }
            }
        }
        if (wanted != null && !AssignmentDefaults.KEYED_TYPES.contains(wanted)) {
            String label = switch (wanted) {
                case AssignmentDefaults.TYPE_MANAGER_OF -> "Manager of assignee/initiator";
                case AssignmentDefaults.TYPE_ORG_UNIT_MANAGER -> "Org unit manager";
                case AssignmentDefaults.TYPE_AUTHORITY -> "Authority by amount";
                case AssignmentDefaults.TYPE_CASE_ROLE -> "Case role";
                case AssignmentDefaults.TYPE_EXPRESSION -> "Variable expression";
                default -> null;
            };
            if (label != null) {
                items.add(new OptionView(wanted, null, label, "org", 0, false));
            }
        }
        String q = trimToNull(query);
        if (q != null) {
            String needle = q.toLowerCase(Locale.ROOT);
            items.removeIf(item -> !contains(item.key(), needle)
                    && !contains(item.label(), needle));
        }
        return items;
    }

    private boolean contains(String value, String needle) {
        return value != null && value.toLowerCase(Locale.ROOT).contains(needle);
    }

    // ------------------------------------------- virtual groups / matching

    /**
     * Virtual candidate groups the user currently belongs to: their org
     * unit and its ancestors (unit queues include sub-units), held
     * positions, and canonical roles under the {@code role:} prefix.
     * Canonical groups themselves are added by the membership service.
     */
    public Set<String> virtualGroupsForUser(String tenantId, String userId) {
        String tenant = AssignmentDefaults.normalizeTenant(tenantId);
        Set<String> groups = new LinkedHashSet<>();
        if (userId == null || userId.isBlank()) {
            return groups;
        }
        for (String role : membership.rolesForUser(tenant, userId)) {
            groups.add(AssignmentDefaults.GROUP_PREFIX_ROLE + role);
        }
        UserProfile profile = users.findByTenantIdAndUserId(tenant, userId).orElse(null);
        if (profile == null || !profile.isActive()) {
            return groups;
        }
        Set<Long> seen = new LinkedHashSet<>();
        Long unitId = profile.getOrgUnitId();
        while (unitId != null && seen.add(unitId)) {
            OrgUnit unit = units.findByTenantIdAndId(tenant, unitId).orElse(null);
            if (unit == null) {
                break;
            }
            if (unit.isActive()) {
                groups.add(AssignmentDefaults.GROUP_PREFIX_ORG_UNIT + unit.getCode());
            }
            unitId = unit.getParentId();
        }
        for (UserPosition assignment : userPositions.findByTenantIdAndUserId(tenant, userId)) {
            if (assignment.isActive()) {
                groups.add(AssignmentDefaults.GROUP_PREFIX_ORG_POSITION
                        + assignment.getPositionCode());
            }
        }
        return groups;
    }

    /**
     * True when the subject user satisfies the target (security-policy
     * check): queue membership, personal resolution landing on the user
     * (delegation included), or — for authority — an effective limit
     * covering the context amount (any limit when no amount is known).
     * Declared caller groups also count for group/role targets.
     */
    public boolean subjectMatches(String tenantId, String userId, Set<String> callerGroups,
                                  AssignmentTarget target, AssignmentContext context) {
        String tenant = AssignmentDefaults.normalizeTenant(tenantId);
        if (userId == null || userId.isBlank() || target == null || target.type() == null) {
            return false;
        }
        AssignmentContext ctx = context == null ? AssignmentContext.empty() : context;
        Set<String> declared = callerGroups == null ? Set.of() : callerGroups;
        String type = target.type().trim();
        String key = trimToNull(target.key());
        boolean matches = switch (type) {
            case AssignmentDefaults.TYPE_USER -> key != null && (key.equals(userId)
                    || userId.equals(orgRouting.delegatedUser(tenant, key,
                            OrgDefaults.SCOPE_ASSIGNMENT)));
            case AssignmentDefaults.TYPE_GROUP -> key != null && (declared.contains(key)
                    || membership.groupsForUser(tenant, userId).contains(key));
            case AssignmentDefaults.TYPE_ROLE -> key != null && (declared.contains(key)
                    || declared.contains(AssignmentDefaults.GROUP_PREFIX_ROLE + key)
                    || membership.rolesForUser(tenant, userId).contains(key));
            case AssignmentDefaults.TYPE_ORG_UNIT -> key != null
                    && virtualGroupsForUser(tenant, userId).contains(
                            AssignmentDefaults.GROUP_PREFIX_ORG_UNIT + key);
            case AssignmentDefaults.TYPE_POSITION -> key != null
                    && virtualGroupsForUser(tenant, userId).contains(
                            AssignmentDefaults.GROUP_PREFIX_ORG_POSITION + key);
            case AssignmentDefaults.TYPE_AUTHORITY -> {
                BigDecimal limit = orgRouting.effectiveAuthorityLimit(tenant, userId);
                BigDecimal amount = target.amount() != null ? target.amount()
                        : ctx.amount();
                yield limit != null && (amount == null || limit.compareTo(amount) >= 0);
            }
            case AssignmentDefaults.TYPE_MANAGER_OF,
                    AssignmentDefaults.TYPE_ORG_UNIT_MANAGER,
                    AssignmentDefaults.TYPE_CASE_ROLE,
                    AssignmentDefaults.TYPE_EXPRESSION -> {
                Outcome outcome = resolveTarget(tenant, target, ctx, 0);
                yield userId.equals(outcome.assignee())
                        || outcome.candidateGroups().stream().anyMatch(group ->
                                declared.contains(group)
                                        || virtualGroupsForUser(tenant, userId)
                                                .contains(group)
                                        || membership.groupsForUser(tenant, userId)
                                                .contains(group));
            }
            default -> false;
        };
        return matches || target.fallback() != null
                && subjectMatches(tenant, userId, declared, target.fallback(), ctx);
    }

    // -------------------------------------------------------------- helpers

    /** Parses a target from JSON (model content, SLA config, policy). */
    public AssignmentTarget parseTarget(JsonNode node) {
        if (node == null || !node.isObject()) {
            return null;
        }
        try {
            return objectMapper.treeToValue(node, AssignmentTarget.class);
        } catch (Exception e) {
            return null;
        }
    }

    public String targetJson(AssignmentTarget target) {
        try {
            return target == null ? null : objectMapper.writeValueAsString(target);
        } catch (Exception e) {
            return String.valueOf(target);
        }
    }

    /** Variable name of a safe expression, or null when outside the subset. */
    public String safeVariable(String expression) {
        if (expression == null) {
            return null;
        }
        Matcher matcher = SAFE_EXPRESSION.matcher(expression.trim());
        return matcher.matches() ? matcher.group(1) : null;
    }

    /** Active users of a unit including sub-units. */
    private Set<String> unitMemberIds(String tenant, OrgUnit unit) {
        Set<Long> unitIds = new LinkedHashSet<>();
        collectUnitIds(tenant, unit.getId(), unitIds);
        Set<String> members = new LinkedHashSet<>();
        for (Long unitId : unitIds) {
            for (UserProfile user : users.findByTenantIdAndOrgUnitId(tenant, unitId)) {
                if (user.isActive()) {
                    members.add(user.getUserId());
                }
            }
        }
        return members;
    }

    private void collectUnitIds(String tenant, Long unitId, Set<Long> into) {
        if (unitId == null || !into.add(unitId)) {
            return;
        }
        for (OrgUnit child : units.findByTenantIdAndParentId(tenant, unitId)) {
            if (child.isActive()) {
                collectUnitIds(tenant, child.getId(), into);
            }
        }
    }

    private String unitManagerWalkingUp(String tenant, OrgUnit unit,
                                        List<String> warnings) {
        Set<Long> seen = new LinkedHashSet<>();
        OrgUnit cursor = unit;
        while (cursor != null && seen.add(cursor.getId())) {
            String manager = cursor.getManagerUserId();
            if (manager != null && orgRouting.isActiveUser(tenant, manager)) {
                return manager;
            }
            warnings.add("Org unit " + cursor.getCode()
                    + " has no active manager");
            cursor = cursor.getParentId() == null ? null
                    : units.findByTenantIdAndId(tenant, cursor.getParentId()).orElse(null);
        }
        return null;
    }

    private String delegated(String tenant, String userId, List<String> warnings) {
        String resolved = orgRouting.delegatedUser(tenant, userId,
                OrgDefaults.SCOPE_ASSIGNMENT);
        if (resolved != null && !resolved.equals(userId)) {
            warnings.add(userId + " delegates to " + resolved);
        }
        return resolved;
    }

    private List<String> auditWarnings(OrgRoutingService.Resolution resolution) {
        List<String> warnings = new ArrayList<>();
        if (resolution.audit() != null && !resolution.audit().isBlank()
                && (resolution.fallback() || resolution.delegateApplied()
                        || resolution.userId() == null)) {
            warnings.add(resolution.audit());
        }
        return warnings;
    }

    private Map<String, Object> variables(AssignmentContext ctx) {
        return ctx.variables() == null ? Map.of() : ctx.variables();
    }

    private BigDecimal parseAmount(Object value) {
        if (value == null) {
            return null;
        }
        try {
            return value instanceof Number number
                    ? new BigDecimal(number.toString())
                    : new BigDecimal(String.valueOf(value).trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private String trimToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    private String firstNonBlank(String... values) {
        for (String value : values) {
            String trimmed = trimToNull(value);
            if (trimmed != null) {
                return trimmed;
            }
        }
        return null;
    }
}
