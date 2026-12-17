package com.example.spike.org.application;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import com.example.spike.org.api.OrgModels.ApprovalCheckView;
import com.example.spike.org.api.OrgModels.ResolveView;
import com.example.spike.org.domain.ErrorCodes;
import com.example.spike.org.domain.OrgDefaults;
import com.example.spike.org.domain.OrgException;
import com.example.spike.org.infrastructure.persistence.DelegateRule;
import com.example.spike.org.infrastructure.persistence.DelegateRuleRepository;
import com.example.spike.org.infrastructure.persistence.OrgUnit;
import com.example.spike.org.infrastructure.persistence.OrgUnitRepository;
import com.example.spike.org.infrastructure.persistence.Position;
import com.example.spike.org.infrastructure.persistence.PositionRepository;
import com.example.spike.org.infrastructure.persistence.UserPosition;
import com.example.spike.org.infrastructure.persistence.UserPositionRepository;
import com.example.spike.org.infrastructure.persistence.UserProfile;
import com.example.spike.org.infrastructure.persistence.UserProfileRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Org routing: resolves a target user from a rule (manager, unit manager,
 * position holder, authority limit), applies time-active delegation, and
 * checks approval authority with segregation of duties.
 *
 * <p>Exposed to BPMN/CMMN expressions as the {@code orgRouting} bean, for
 * example {@code ${orgRouting.managerOf(initiator)}},
 * {@code ${orgRouting.positionHolder('manager')}} and
 * {@code ${orgRouting.authority(amount)}}. Bean methods without a tenant use
 * the default tenant; tenant-aware overloads take the tenant first.
 * Unresolvable routing returns null (task stays unassigned) instead of
 * failing the process; {@link #resolve} carries the audit trace.</p>
 */
@Service("orgRouting")
@Transactional(readOnly = true)
public class OrgRoutingService {

    /** Full resolution outcome, also consumed by the SLA org-rule target. */
    public record Resolution(String userId, String rule, boolean fallback, String audit,
                             String originalUserId, boolean delegateApplied,
                             BigDecimal limit, Integer level) {
        public ResolveView toView(String requestedUserId, String positionCode, BigDecimal amount) {
            return new ResolveView(userId, rule, fallback, audit, requestedUserId, originalUserId,
                    delegateApplied, positionCode, amount, limit, level);
        }
    }

    private record Candidate(String userId, boolean fallback, BigDecimal limit, Integer level,
                             List<String> audit) {
    }

    private final OrgUnitRepository units;
    private final PositionRepository positions;
    private final UserProfileRepository users;
    private final UserPositionRepository userPositions;
    private final DelegateRuleRepository delegates;
    private com.example.spike.identity.access.UserAvailabilityRepository availability;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setAvailability(com.example.spike.identity.access
            .UserAvailabilityRepository availability) {
        this.availability = availability;
    }

    public OrgRoutingService(OrgUnitRepository units, PositionRepository positions,
                             UserProfileRepository users, UserPositionRepository userPositions,
                             DelegateRuleRepository delegates) {
        this.units = units;
        this.positions = positions;
        this.users = users;
        this.userPositions = userPositions;
        this.delegates = delegates;
    }

    // ------------------------------------------------------- expression bean

    /** Direct manager of a user (delegate applied), or null. */
    public String managerOf(String userId) {
        return managerOf(OrgDefaults.DEFAULT_TENANT, userId);
    }

    public String managerOf(String tenant, String userId) {
        if (userId == null || userId.isBlank()) {
            return null;
        }
        return resolve(tenant, OrgDefaults.RULE_ASSIGNEE_MANAGER, userId, null, null).userId();
    }

    /** Manager of the user's org unit (delegate applied), or null. */
    public String orgUnitManagerOf(String userId) {
        if (userId == null || userId.isBlank()) {
            return null;
        }
        return resolve(OrgDefaults.DEFAULT_TENANT, OrgDefaults.RULE_ORG_UNIT_MANAGER, userId,
                null, null).userId();
    }

    /**
     * Manager of an org unit by code, walking up parents (delegate
     * applied), or null. Expression bean for AssignmentTarget
     * {@code orgUnitManager} with a unit-code key; distinct from
     * {@link #orgUnitManagerOf(String)} whose argument is a user id.
     */
    public String orgUnitManagerOfUnit(String unitCode) {
        if (unitCode == null || unitCode.isBlank()) {
            return null;
        }
        String tenant = OrgDefaults.DEFAULT_TENANT;
        OrgUnit unit = units.findByTenantIdAndCode(tenant, unitCode.trim())
                .orElse(null);
        if (unit == null) {
            return null;
        }
        List<String> audit = new ArrayList<>();
        String manager = unitManagerWalkingUp(tenant, unit.getId(), null, audit);
        if (manager == null) {
            return null;
        }
        return applyDelegation(tenant, manager,
                OrgDefaults.SCOPE_ASSIGNMENT, audit).userId();
    }

    /** Current holder of a position code (delegate applied), or null. */
    public String positionHolder(String positionCode) {
        return positionHolder(OrgDefaults.DEFAULT_TENANT, positionCode);
    }

    public String positionHolder(String tenant, String positionCode) {
        if (positionCode == null || positionCode.isBlank()) {
            return null;
        }
        return resolve(tenant, OrgDefaults.RULE_POSITION, null, positionCode, null).userId();
    }

    /**
     * Lowest-authority holder whose limit covers the amount. Accepts any
     * numeric variable type (Number or numeric string).
     */
    public String authority(Object amount) {
        return authorityFor(amount, null);
    }

    /** Authority holder for an amount, never the initiator themselves. */
    public String authorityFor(Object amount, String initiatorId) {
        BigDecimal parsed = parseAmount(amount);
        if (parsed == null) {
            return null;
        }
        return resolve(OrgDefaults.DEFAULT_TENANT, OrgDefaults.RULE_AUTHORITY, initiatorId,
                null, parsed).userId();
    }

    public String authority(String tenant, Object amount, String initiatorId) {
        BigDecimal parsed = parseAmount(amount);
        if (parsed == null) {
            return null;
        }
        return resolve(tenant, OrgDefaults.RULE_AUTHORITY, initiatorId, null, parsed).userId();
    }

    /** Email of a user profile, or null (SLA email org target). */
    public String emailOf(String tenant, String userId) {
        if (userId == null) {
            return null;
        }
        return users.findByTenantIdAndUserId(OrgDefaults.normalizeTenant(tenant), userId)
                .map(UserProfile::getEmail).orElse(null);
    }

    // -------------------------------------------------------------- resolve

    public Resolution resolve(String tenant, String rule, String userId, String positionCode,
                              BigDecimal amount) {
        String t = OrgDefaults.normalizeTenant(tenant);
        if (rule == null || !OrgDefaults.RULES.contains(rule.trim())) {
            throw new OrgException(ErrorCodes.INVALID_RULE, 400,
                    "rule must be one of assigneeManager, orgUnitManager, position, authority");
        }
        String effectiveRule = rule.trim();
        Candidate candidate = switch (effectiveRule) {
            case OrgDefaults.RULE_ASSIGNEE_MANAGER -> assigneeManager(t, requireUserId(userId, effectiveRule));
            case OrgDefaults.RULE_ORG_UNIT_MANAGER -> orgUnitManager(t, userId, positionCode);
            case OrgDefaults.RULE_POSITION -> positionHolderCandidate(t, userId,
                    requirePositionCode(positionCode));
            case OrgDefaults.RULE_AUTHORITY -> authorityCandidate(t, userId, requireAmount(amount));
            default -> throw new OrgException(ErrorCodes.INVALID_RULE, 400, "Unknown rule " + rule);
        };
        List<String> audit = new ArrayList<>(candidate.audit());
        boolean fallback = candidate.fallback();
        String original = candidate.userId();
        boolean delegateApplied = false;
        String resolved = original;
        if (resolved != null) {
            String scope = OrgDefaults.RULE_AUTHORITY.equals(effectiveRule)
                    ? OrgDefaults.SCOPE_APPROVAL : OrgDefaults.SCOPE_ASSIGNMENT;
            DelegateOutcome outcome = applyDelegation(t, resolved, scope, audit);
            resolved = outcome.userId();
            delegateApplied = outcome.applied();
            fallback = fallback || outcome.degraded();
        }
        if (resolved == null) {
            fallback = true;
            audit.add("no target resolved");
        }
        return new Resolution(resolved, effectiveRule, fallback, String.join("; ", audit),
                original, delegateApplied, candidate.limit(), candidate.level());
    }

    private Candidate assigneeManager(String tenant, String userId) {
        List<String> audit = new ArrayList<>();
        UserProfile user = findUser(tenant, userId);
        if (user == null) {
            audit.add("user not found: " + userId);
            return new Candidate(null, true, null, null, audit);
        }
        String manager = activeUserId(tenant, user.getManagerUserId());
        if (manager != null && !manager.equals(userId)) {
            audit.add("manager of " + userId + " is " + manager);
            return new Candidate(manager, false, limitOf(tenant, manager),
                    levelOf(tenant, manager), audit);
        }
        audit.add(user.getManagerUserId() == null
                ? userId + " has no manager"
                : "manager " + user.getManagerUserId() + " is missing or inactive");
        String unitManager = unitManagerWalkingUp(tenant, user.getOrgUnitId(), userId, audit);
        if (unitManager != null) {
            audit.add("fallback to org unit manager " + unitManager);
            return new Candidate(unitManager, true, limitOf(tenant, unitManager),
                    levelOf(tenant, unitManager), audit);
        }
        return new Candidate(null, true, null, null, audit);
    }

    private Candidate orgUnitManager(String tenant, String userId, String positionCode) {
        List<String> audit = new ArrayList<>();
        Long unitId = null;
        String exclude = null;
        if (userId != null && !userId.isBlank()) {
            UserProfile user = findUser(tenant, userId.trim());
            if (user == null) {
                audit.add("user not found: " + userId);
                return new Candidate(null, true, null, null, audit);
            }
            unitId = user.getOrgUnitId();
            exclude = user.getUserId();
        } else if (positionCode != null && !positionCode.isBlank()) {
            Position position = positions.findByTenantIdAndCode(tenant, positionCode.trim())
                    .orElse(null);
            if (position == null) {
                audit.add("position not found: " + positionCode);
                return new Candidate(null, true, null, null, audit);
            }
            unitId = position.getOrgUnitId();
        } else {
            throw OrgException.invalid("orgUnitManager requires userId or positionCode");
        }
        if (unitId == null) {
            audit.add("no org unit to take the manager from");
            return new Candidate(null, true, null, null, audit);
        }
        OrgUnit own = units.findByTenantIdAndId(tenant, unitId).orElse(null);
        String ownManager = own == null ? null : activeUserId(tenant, own.getManagerUserId());
        if (ownManager != null && !ownManager.equals(exclude)) {
            audit.add("manager of unit " + own.getCode() + " is " + ownManager);
            return new Candidate(ownManager, false, limitOf(tenant, ownManager),
                    levelOf(tenant, ownManager), audit);
        }
        audit.add("unit " + (own == null ? unitId : own.getCode())
                + " has no other active manager");
        String parentManager = own == null ? null
                : unitManagerWalkingUp(tenant, own.getParentId(), exclude, audit);
        if (parentManager != null) {
            audit.add("fallback to parent unit manager " + parentManager);
            return new Candidate(parentManager, true, limitOf(tenant, parentManager),
                    levelOf(tenant, parentManager), audit);
        }
        return new Candidate(null, true, null, null, audit);
    }

    private Candidate positionHolderCandidate(String tenant, String userId, String positionCode) {
        List<String> audit = new ArrayList<>();
        Position position = positions.findByTenantIdAndCode(tenant, positionCode).orElse(null);
        if (position != null && position.isActive()) {
            List<String> holders = holders(tenant, positionCode, null, null);
            if (!holders.isEmpty()) {
                audit.add("holder of position " + positionCode + " is " + holders.get(0)
                        + (holders.size() > 1 ? " (of " + holders.size() + " holders)" : ""));
                return new Candidate(holders.get(0), false, position.getAuthorityLimit(),
                        position.getLevel(), audit);
            }
            audit.add("position " + positionCode + " has no active holder");
        } else {
            audit.add("position not found or inactive: " + positionCode);
        }
        if (userId != null && !userId.isBlank()) {
            Candidate manager = assigneeManager(tenant, userId.trim());
            audit.addAll(manager.audit());
            if (manager.userId() != null) {
                audit.add("fallback to manager " + manager.userId());
                return new Candidate(manager.userId(), true, manager.limit(), manager.level(),
                        audit);
            }
        }
        return new Candidate(null, true, null, null, audit);
    }

    private Candidate authorityCandidate(String tenant, String initiatorId, BigDecimal amount) {
        List<String> audit = new ArrayList<>();
        String initiator = initiatorId == null || initiatorId.isBlank() ? null : initiatorId.trim();
        Set<Long> preferredUnits = preferredUnitIds(tenant, initiator);
        List<Position> covering = positions.findByTenantIdOrderByLevelAscCodeAsc(tenant).stream()
                .filter(Position::isActive)
                .filter(p -> p.getAuthorityLimit() != null
                        && p.getAuthorityLimit().compareTo(amount) >= 0)
                .sorted(Comparator.comparingInt(Position::getLevel)
                        .thenComparing(Position::getAuthorityLimit)
                        .thenComparing(Position::getCode))
                .toList();
        for (Position position : covering) {
            List<String> holders = holders(tenant, position.getCode(), initiator, preferredUnits);
            if (!holders.isEmpty()) {
                audit.add("amount " + amount.toPlainString() + " within limit "
                        + position.getAuthorityLimit().toPlainString() + " of position "
                        + position.getCode() + " (level " + position.getLevel() + ") held by "
                        + holders.get(0));
                if (initiator != null) {
                    audit.add("initiator " + initiator + " excluded (segregation of duties)");
                }
                return new Candidate(holders.get(0), false, position.getAuthorityLimit(),
                        position.getLevel(), audit);
            }
            audit.add("position " + position.getCode() + " covers the amount but has no holder"
                    + (initiator == null ? "" : " other than the initiator"));
        }
        // Nothing covers the amount: escalate to the highest-limit holder.
        List<Position> byLimitDesc = positions.findByTenantIdOrderByLevelAscCodeAsc(tenant).stream()
                .filter(Position::isActive)
                .filter(p -> p.getAuthorityLimit() != null)
                .sorted(Comparator.comparing(Position::getAuthorityLimit).reversed()
                        .thenComparing(Comparator.comparingInt(Position::getLevel).reversed()))
                .toList();
        for (Position position : byLimitDesc) {
            List<String> holders = holders(tenant, position.getCode(), initiator, preferredUnits);
            if (!holders.isEmpty()) {
                audit.add("amount " + amount.toPlainString()
                        + " exceeds every authority limit; fallback to highest authority "
                        + holders.get(0) + " (position " + position.getCode() + ", limit "
                        + position.getAuthorityLimit().toPlainString() + ")");
                return new Candidate(holders.get(0), true, position.getAuthorityLimit(),
                        position.getLevel(), audit);
            }
        }
        audit.add("no position with an authority limit has an active holder");
        return new Candidate(null, true, null, null, audit);
    }

    // --------------------------------------------------------- approval check

    public ApprovalCheckView checkApproval(String tenant, String approverId, String initiatorId,
                                           BigDecimal amount) {
        String t = OrgDefaults.normalizeTenant(tenant);
        BigDecimal effectiveAmount = amount == null ? BigDecimal.ZERO : amount;
        if (effectiveAmount.signum() < 0) {
            throw OrgException.invalid("amount must not be negative");
        }
        List<String> reasons = new ArrayList<>();
        boolean allowed = true;
        String approver = approverId == null ? null : approverId.trim();
        String initiator = initiatorId == null ? null : initiatorId.trim();
        UserProfile approverProfile = approver == null ? null : findUser(t, approver);
        UserProfile initiatorProfile = initiator == null ? null : findUser(t, initiator);

        if (approver == null || approver.isBlank()) {
            allowed = false;
            reasons.add("APPROVER_REQUIRED: approverId is required");
        } else if (approverProfile == null) {
            allowed = false;
            reasons.add("APPROVER_NOT_FOUND: " + approver);
        } else if (!approverProfile.isActive()) {
            allowed = false;
            reasons.add("APPROVER_INACTIVE: " + approver);
        }
        if (initiator == null || initiator.isBlank()) {
            allowed = false;
            reasons.add("INITIATOR_REQUIRED: initiatorId is required");
        } else if (initiatorProfile == null) {
            reasons.add("INITIATOR_NOT_FOUND: " + initiator + " (checked by id only)");
        }
        if (approver != null && approver.equals(initiator)) {
            allowed = false;
            reasons.add("SEGREGATION_OF_DUTIES: approver must differ from initiator");
        }

        BigDecimal limit = approverProfile == null ? null : effectiveLimit(t, approver, reasons);
        if (approverProfile != null && approverProfile.isActive()) {
            if (limit == null) {
                allowed = false;
                reasons.add("NO_AUTHORITY: " + approver + " holds no position with a limit");
            } else if (effectiveAmount.compareTo(limit) > 0) {
                allowed = false;
                reasons.add("LIMIT_EXCEEDED: amount " + effectiveAmount.toPlainString()
                        + " exceeds authority limit " + limit.toPlainString()
                        + " of " + approver);
            } else {
                reasons.add("WITHIN_LIMIT: amount " + effectiveAmount.toPlainString()
                        + " within authority limit " + limit.toPlainString()
                        + " of " + approver);
            }
        }
        // A delegating approver's work belongs to their delegate right now.
        if (approverProfile != null) {
            List<String> delegateAudit = new ArrayList<>();
            DelegateOutcome outcome = applyDelegation(t, approver, OrgDefaults.SCOPE_APPROVAL,
                    delegateAudit);
            if (outcome.applied()) {
                reasons.add("DELEGATED: " + String.join("; ", delegateAudit));
            }
        }

        Integer requiredLevel = requiredLevel(t, effectiveAmount);
        if (requiredLevel == null && effectiveAmount.signum() > 0) {
            reasons.add("NO_POSITION_COVERS_AMOUNT: no position limit covers "
                    + effectiveAmount.toPlainString());
        }
        String suggested = null;
        if (!allowed && initiator != null && !initiator.isBlank()) {
            Resolution resolution = resolve(t, OrgDefaults.RULE_AUTHORITY, initiator, null,
                    effectiveAmount);
            if (resolution.userId() != null && !resolution.userId().equals(approver)) {
                suggested = resolution.userId();
            }
        }
        List<String> chain = initiator == null || initiator.isBlank()
                ? List.of() : managerChain(t, initiator);
        return new ApprovalCheckView(allowed, reasons, requiredLevel, limit, chain,
                approver, initiator, effectiveAmount, suggested);
    }

    /** Initiator's reporting line upward, direct manager first. */
    public List<String> managerChain(String tenant, String userId) {
        String t = OrgDefaults.normalizeTenant(tenant);
        List<String> chain = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        seen.add(userId);
        String cursor = findUser(t, userId) == null ? null
                : findUser(t, userId).getManagerUserId();
        while (cursor != null && seen.add(cursor)) {
            UserProfile manager = findUser(t, cursor);
            if (manager == null) {
                break;
            }
            chain.add(cursor);
            cursor = manager.getManagerUserId();
        }
        return chain;
    }

    /** Lowest position level whose limit covers the amount, or null. */
    public Integer requiredLevel(String tenant, BigDecimal amount) {
        String t = OrgDefaults.normalizeTenant(tenant);
        return positions.findByTenantIdOrderByLevelAscCodeAsc(t).stream()
                .filter(Position::isActive)
                .filter(p -> p.getAuthorityLimit() != null
                        && p.getAuthorityLimit().compareTo(amount) >= 0)
                .map(Position::getLevel)
                .min(Integer::compareTo)
                .orElse(null);
    }

    /**
     * Approver's effective limit: own positions plus the positions of anyone
     * currently delegating approval authority to them.
     */
    private BigDecimal effectiveLimit(String tenant, String userId, List<String> reasons) {
        BigDecimal limit = limitOf(tenant, userId);
        Instant now = Instant.now();
        for (DelegateRule rule : delegates.findByTenantIdAndDelegateUserId(tenant, userId)) {
            if (!rule.activeAt(now) || !scopeCovers(rule.getScope(), OrgDefaults.SCOPE_APPROVAL)) {
                continue;
            }
            BigDecimal delegated = limitOf(tenant, rule.getDelegatorUserId());
            if (delegated != null && (limit == null || delegated.compareTo(limit) > 0)) {
                limit = delegated;
                reasons.add("DELEGATED_AUTHORITY: limit inherited from delegator "
                        + rule.getDelegatorUserId());
            }
        }
        return limit;
    }

    // ------------------------------------------- assignment/authority helpers

    /** Final delegate for a user under a scope (the user themself if none). */
    public String delegatedUser(String tenant, String userId, String scope) {
        if (userId == null || userId.isBlank()) {
            return userId;
        }
        return applyDelegation(OrgDefaults.normalizeTenant(tenant), userId.trim(),
                scope, new ArrayList<>()).userId();
    }

    /** Effective approval limit incl. authority delegated to this user. */
    public BigDecimal effectiveAuthorityLimit(String tenant, String userId) {
        if (userId == null || userId.isBlank()) {
            return null;
        }
        return effectiveLimit(OrgDefaults.normalizeTenant(tenant), userId.trim(),
                new ArrayList<>());
    }

    /** True when an active org profile exists for the user. */
    public boolean isActiveUser(String tenant, String userId) {
        return activeUserId(OrgDefaults.normalizeTenant(tenant), userId) != null;
    }

    /** Active holders of a position code, primary first. */
    public List<String> positionHolders(String tenant, String positionCode) {
        return holders(OrgDefaults.normalizeTenant(tenant), positionCode, null, null);
    }

    // ------------------------------------------------------------- delegation

    private record DelegateOutcome(String userId, boolean applied, boolean degraded) {
    }

    /** Follows time-active delegate rules; cycle/inactive delegate degrades. */
    private DelegateOutcome applyDelegation(String tenant, String userId, String scope,
                                            List<String> audit) {
        Instant now = Instant.now();
        String current = userId;
        Set<String> seen = new HashSet<>();
        seen.add(current);
        boolean applied = false;
        for (int hop = 0; hop < 5; hop++) {
            String oooDelegate = oooDelegate(tenant, current, now);
            if (oooDelegate != null) {
                if (!seen.add(oooDelegate)) {
                    audit.add("OOO delegate cycle at " + oooDelegate);
                    return new DelegateOutcome(current, applied, true);
                }
                if (activeUserId(tenant, oooDelegate) == null) {
                    audit.add("OOO delegate " + oooDelegate + " of " + current
                            + " inactive; keeping " + current);
                    return new DelegateOutcome(current, applied, true);
                }
                audit.add(current + " OOO delegates to " + oooDelegate);
                current = oooDelegate;
                applied = true;
                continue;
            }
            DelegateRule rule = delegates.findByTenantIdAndDelegatorUserId(tenant, current).stream()
                    .filter(r -> r.activeAt(now) && scopeCovers(r.getScope(), scope))
                    .findFirst().orElse(null);
            if (rule == null) {
                return new DelegateOutcome(current, applied, false);
            }
            String next = rule.getDelegateUserId();
            if (!seen.add(next)) {
                audit.add("delegate cycle at " + next + "; keeping " + current);
                return new DelegateOutcome(current, applied, true);
            }
            if (activeUserId(tenant, next) == null) {
                audit.add("delegate " + next + " of " + current
                        + " is missing or inactive; keeping " + current);
                return new DelegateOutcome(current, applied, true);
            }
            audit.add(current + " delegates to " + next + " (rule #" + rule.getId()
                    + ", scope " + rule.getScope() + ")");
            current = next;
            applied = true;
        }
        audit.add("delegate chain too deep; stopping at " + current);
        return new DelegateOutcome(current, applied, true);
    }

    private String oooDelegate(String tenant, String userId, Instant now) {
        if (availability == null) return null;
        try {
            for (var a : availability
                    .findByTenantIdAndUserIdOrderByStartsAtAsc(tenant, userId)) {
                if (Boolean.TRUE.equals(a.getActive())
                        && Boolean.TRUE.equals(a.getAutoDelegate())
                        && a.getDelegateUserId() != null
                        && !now.isBefore(a.getStartsAt())
                        && !now.isAfter(a.getEndsAt())) {
                    return a.getDelegateUserId();
                }
            }
        } catch (RuntimeException ignored) {
            // availability table absent in slice tests: delegate rules only
        }
        return null;
    }

    static boolean scopeCovers(String ruleScope, String neededScope) {
        return OrgDefaults.SCOPE_ALL.equals(ruleScope) || ruleScope.equals(neededScope);
    }

    // ---------------------------------------------------------------- helpers

    /** Active holders of a position, primary first, preferred units first. */
    private List<String> holders(String tenant, String positionCode, String excludeUserId,
                                 Set<Long> preferredUnitIds) {
        List<UserPosition> assignments = userPositions
                .findByTenantIdAndPositionCode(tenant, positionCode).stream()
                .filter(a -> a.activeAt(Instant.now()))
                .filter(a -> excludeUserId == null || !excludeUserId.equals(a.getUserId()))
                .filter(a -> activeUserId(tenant, a.getUserId()) != null)
                .sorted(Comparator
                        .comparing((UserPosition a) -> preferredUnitIds == null
                                || preferredUnitIds.isEmpty() || a.getOrgUnitId() == null
                                || !preferredUnitIds.contains(a.getOrgUnitId()))
                        .thenComparing(a -> !a.isPrimaryPosition())
                        .thenComparing(UserPosition::getUserId))
                .toList();
        return assignments.stream().map(UserPosition::getUserId).distinct().toList();
    }

    /** User's unit plus ancestors, for preferring nearby authority holders. */
    private Set<Long> preferredUnitIds(String tenant, String userId) {
        Set<Long> ids = new HashSet<>();
        if (userId == null) {
            return ids;
        }
        UserProfile user = findUser(tenant, userId);
        Long cursor = user == null ? null : user.getOrgUnitId();
        while (cursor != null && ids.add(cursor)) {
            OrgUnit unit = units.findByTenantIdAndId(tenant, cursor).orElse(null);
            cursor = unit == null ? null : unit.getParentId();
        }
        return ids;
    }

    private String unitManagerWalkingUp(String tenant, Long unitId, String excludeUserId,
                                        List<String> audit) {
        Set<Long> seen = new HashSet<>();
        Long cursor = unitId;
        while (cursor != null && seen.add(cursor)) {
            OrgUnit unit = units.findByTenantIdAndId(tenant, cursor).orElse(null);
            if (unit == null) {
                return null;
            }
            String manager = unit.activeAt(Instant.now())
                    ? activeUserId(tenant, unit.getManagerUserId()) : null;
            if (manager != null && !manager.equals(excludeUserId)) {
                audit.add("manager of unit " + unit.getCode() + " is " + manager);
                return manager;
            }
            cursor = unit.getParentId();
        }
        return null;
    }

    private BigDecimal limitOf(String tenant, String userId) {
        BigDecimal limit = null;
        for (UserPosition assignment : userPositions.findByTenantIdAndUserId(tenant, userId)) {
            if (!assignment.activeAt(Instant.now())) {
                continue;
            }
            Position position = positions.findByTenantIdAndCode(tenant,
                    assignment.getPositionCode()).orElse(null);
            if (position != null && position.isActive() && position.getAuthorityLimit() != null) {
                limit = limit == null ? position.getAuthorityLimit()
                        : limit.max(position.getAuthorityLimit());
            }
        }
        return limit;
    }

    private Integer levelOf(String tenant, String userId) {
        Integer level = null;
        for (UserPosition assignment : userPositions.findByTenantIdAndUserId(tenant, userId)) {
            if (!assignment.activeAt(Instant.now())) {
                continue;
            }
            Position position = positions.findByTenantIdAndCode(tenant,
                    assignment.getPositionCode()).orElse(null);
            if (position != null && position.isActive()) {
                level = level == null ? position.getLevel()
                        : Math.max(level, position.getLevel());
            }
        }
        return level;
    }

    private UserProfile findUser(String tenant, String userId) {
        if (userId == null || userId.isBlank()) {
            return null;
        }
        return users.findByTenantIdAndUserId(tenant, userId.trim()).orElse(null);
    }

    /** The user id itself when the profile exists and is active, else null. */
    private String activeUserId(String tenant, String userId) {
        UserProfile user = findUser(tenant, userId);
        return user != null && user.isActive() ? user.getUserId() : null;
    }

    private String requireUserId(String userId, String rule) {
        if (userId == null || userId.isBlank()) {
            throw OrgException.invalid(rule + " requires userId");
        }
        return userId.trim();
    }

    private String requirePositionCode(String positionCode) {
        if (positionCode == null || positionCode.isBlank()) {
            throw OrgException.invalid("position rule requires positionCode");
        }
        return positionCode.trim();
    }

    private BigDecimal requireAmount(BigDecimal amount) {
        if (amount == null) {
            throw OrgException.invalid("authority rule requires amount");
        }
        if (amount.signum() < 0) {
            throw OrgException.invalid("amount must not be negative");
        }
        return amount;
    }

    private BigDecimal parseAmount(Object amount) {
        if (amount == null) {
            return null;
        }
        try {
            if (amount instanceof BigDecimal decimal) {
                return decimal;
            }
            if (amount instanceof Number number) {
                return new BigDecimal(number.toString());
            }
            String text = amount.toString().trim();
            return text.isEmpty() ? null : new BigDecimal(text);
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
