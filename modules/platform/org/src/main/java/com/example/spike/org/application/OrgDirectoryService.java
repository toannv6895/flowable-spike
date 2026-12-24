package com.example.spike.org.application;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.example.spike.org.api.OrgModels.DelegateRequest;
import com.example.spike.org.api.OrgModels.DelegateView;
import com.example.spike.org.api.OrgModels.PositionRequest;
import com.example.spike.org.api.OrgModels.PositionView;
import com.example.spike.org.api.OrgModels.TreeNode;
import com.example.spike.org.api.OrgModels.UnitRequest;
import com.example.spike.org.api.OrgModels.UnitView;
import com.example.spike.org.api.OrgModels.UserRequest;
import com.example.spike.org.api.OrgModels.UserView;
import com.example.spike.org.api.OrgDefaults;
import com.example.spike.org.api.OrgException;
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
 * Org directory CRUD (units, positions, users, delegates) and the unit tree.
 * Every row is tenant-scoped; codes and user ids are unique per tenant and
 * immutable after creation. Updates are partial: a null field keeps the
 * stored value, an empty string clears a reference (manager, parent, unit).
 * Manager and unit-parent cycles are rejected with 422 ORG_CYCLE.
 */
@Service
@Transactional
public class OrgDirectoryService {

    private final OrgUnitRepository units;
    private final PositionRepository positions;
    private final UserProfileRepository users;
    private final UserPositionRepository userPositions;
    private final DelegateRuleRepository delegates;

    public OrgDirectoryService(OrgUnitRepository units, PositionRepository positions,
                               UserProfileRepository users, UserPositionRepository userPositions,
                               DelegateRuleRepository delegates) {
        this.units = units;
        this.positions = positions;
        this.users = users;
        this.userPositions = userPositions;
        this.delegates = delegates;
    }

    // ---------------------------------------------------------------- units

    @Transactional(readOnly = true)
    public List<UnitView> listUnits(String tenant) {
        String t = OrgDefaults.normalizeTenant(tenant);
        List<OrgUnit> all = units.findByTenantIdOrderBySortOrderAscNameAsc(t);
        Map<Long, OrgUnit> byId = indexUnits(all);
        Map<Long, Integer> childCounts = new HashMap<>();
        all.forEach(u -> {
            if (u.getParentId() != null) {
                childCounts.merge(u.getParentId(), 1, Integer::sum);
            }
        });
        Map<Long, Integer> userCounts = new HashMap<>();
        users.findByTenantIdOrderByUserIdAsc(t).forEach(u -> {
            if (u.getOrgUnitId() != null) {
                userCounts.merge(u.getOrgUnitId(), 1, Integer::sum);
            }
        });
        return all.stream()
                .map(u -> unitView(u, byId, childCounts.getOrDefault(u.getId(), 0),
                        userCounts.getOrDefault(u.getId(), 0)))
                .toList();
    }

    @Transactional(readOnly = true)
    public UnitView getUnit(String tenant, String idOrCode) {
        String t = OrgDefaults.normalizeTenant(tenant);
        OrgUnit unit = requireUnit(t, idOrCode);
        return unitView(unit, indexUnits(units.findByTenantIdOrderBySortOrderAscNameAsc(t)),
                units.findByTenantIdAndParentId(t, unit.getId()).size(),
                users.findByTenantIdAndOrgUnitId(t, unit.getId()).size());
    }

    public UnitView createUnit(String tenant, UnitRequest request) {
        String t = OrgDefaults.normalizeTenant(tenant);
        requireRequest(request);
        String code = requireCode(request.code(), "code");
        if (units.findByTenantIdAndCode(t, code).isPresent()) {
            throw OrgException.conflict("Org unit code already exists: " + code);
        }
        OrgUnit unit = new OrgUnit();
        unit.setTenantId(t);
        unit.setCode(code);
        unit.setName(requireText(request.name(), "name"));
        unit.setParentId(resolveParentId(t, request, null));
        unit.setManagerUserId(resolveManager(t, request.managerUserId()));
        unit.setType(blankToNull(request.type()));
        unit.setActive(request.active() == null || request.active());
        unit.setSortOrder(request.sortOrder());
        unit.setDescription(blankToNull(request.description()));
        unit.setValidFrom(parseInstant(request.validFrom(), false));
        unit.setValidTo(parseInstant(request.validTo(), true));
        return getUnit(t, String.valueOf(units.save(unit).getId()));
    }

    public UnitView updateUnit(String tenant, String idOrCode, UnitRequest request) {
        String t = OrgDefaults.normalizeTenant(tenant);
        requireRequest(request);
        OrgUnit unit = requireUnit(t, idOrCode);
        rejectCodeChange(unit.getCode(), request.code());
        if (request.name() != null) {
            unit.setName(requireText(request.name(), "name"));
        }
        if (request.parentId() != null || request.parentCode() != null) {
            unit.setParentId(resolveParentId(t, request, unit));
        }
        if (request.managerUserId() != null) {
            unit.setManagerUserId(resolveManager(t, request.managerUserId()));
        }
        if (request.type() != null) {
            unit.setType(blankToNull(request.type()));
        }
        if (request.active() != null) {
            unit.setActive(request.active());
        }
        if (request.sortOrder() != null) {
            unit.setSortOrder(request.sortOrder());
        }
        if (request.description() != null) {
            unit.setDescription(blankToNull(request.description()));
        }
        if (request.validFrom() != null) {
            unit.setValidFrom(parseInstant(request.validFrom(), false));
        }
        if (request.validTo() != null) {
            unit.setValidTo(parseInstant(request.validTo(), true));
        }
        unit.touch();
        units.save(unit);
        return getUnit(t, String.valueOf(unit.getId()));
    }

    public void deleteUnit(String tenant, String idOrCode) {
        String t = OrgDefaults.normalizeTenant(tenant);
        OrgUnit unit = requireUnit(t, idOrCode);
        if (units.existsByTenantIdAndParentId(t, unit.getId())) {
            throw OrgException.inUse("Org unit has child units: " + unit.getCode());
        }
        if (users.existsByTenantIdAndOrgUnitId(t, unit.getId())) {
            throw OrgException.inUse("Org unit still has users: " + unit.getCode());
        }
        if (positions.existsByTenantIdAndOrgUnitId(t, unit.getId())) {
            throw OrgException.inUse("Org unit still has positions: " + unit.getCode());
        }
        units.delete(unit);
    }

    /** Parent must exist in the tenant and must not create a cycle. */
    private Long resolveParentId(String tenant, UnitRequest request, OrgUnit self) {
        Long parentId = request.parentId();
        if (parentId == null && request.parentCode() != null && !request.parentCode().isBlank()) {
            parentId = units.findByTenantIdAndCode(tenant, request.parentCode().trim())
                    .orElseThrow(() -> OrgException.invalid(
                            "Parent org unit not found: " + request.parentCode()))
                    .getId();
        }
        if (parentId == null || parentId == 0L
                || (request.parentCode() != null && request.parentCode().isBlank())) {
            return null;
        }
        Long requestedParentId = parentId;
        OrgUnit parent = units.findByTenantIdAndId(tenant, requestedParentId)
                .orElseThrow(() -> OrgException.invalid(
                        "Parent org unit not found: " + requestedParentId));
        if (self != null) {
            Set<Long> seen = new HashSet<>();
            OrgUnit cursor = parent;
            while (cursor != null && seen.add(cursor.getId())) {
                if (cursor.getId().equals(self.getId())) {
                    throw OrgException.cycle("Org unit parent would create a cycle: "
                            + self.getCode() + " under " + parent.getCode());
                }
                cursor = cursor.getParentId() == null ? null
                        : units.findByTenantIdAndId(tenant, cursor.getParentId()).orElse(null);
            }
        }
        return parent.getId();
    }

    // ------------------------------------------------------------ positions

    @Transactional(readOnly = true)
    public List<PositionView> listPositions(String tenant) {
        String t = OrgDefaults.normalizeTenant(tenant);
        Map<Long, OrgUnit> byId = indexUnits(units.findByTenantIdOrderBySortOrderAscNameAsc(t));
        Map<String, List<String>> holders = holdersByPosition(t);
        return positions.findByTenantIdOrderByLevelAscCodeAsc(t).stream()
                .map(p -> positionView(p, byId, holders.getOrDefault(p.getCode(), List.of())))
                .toList();
    }

    @Transactional(readOnly = true)
    public PositionView getPosition(String tenant, String idOrCode) {
        String t = OrgDefaults.normalizeTenant(tenant);
        Position position = requirePosition(t, idOrCode);
        return positionView(position,
                indexUnits(units.findByTenantIdOrderBySortOrderAscNameAsc(t)),
                holdersByPosition(t).getOrDefault(position.getCode(), List.of()));
    }

    public PositionView createPosition(String tenant, PositionRequest request) {
        String t = OrgDefaults.normalizeTenant(tenant);
        requireRequest(request);
        String code = requireCode(request.code(), "code");
        if (positions.findByTenantIdAndCode(t, code).isPresent()) {
            throw OrgException.conflict("Position code already exists: " + code);
        }
        Position position = new Position();
        position.setTenantId(t);
        position.setCode(code);
        position.setName(requireText(request.name(), "name"));
        position.setOrgUnitId(resolveOrgUnitId(t, request.orgUnitId(), request.orgUnitCode()));
        position.setLevel(request.level() == null ? 0 : request.level());
        position.setAuthorityLimit(requireNonNegative(request.authorityLimit(), "authorityLimit"));
        position.setCurrency(request.currency() == null || request.currency().isBlank()
                ? OrgDefaults.DEFAULT_CURRENCY : request.currency().trim());
        position.setActive(request.active() == null || request.active());
        position.setDescription(blankToNull(request.description()));
        return getPosition(t, String.valueOf(positions.save(position).getId()));
    }

    public PositionView updatePosition(String tenant, String idOrCode, PositionRequest request) {
        String t = OrgDefaults.normalizeTenant(tenant);
        requireRequest(request);
        Position position = requirePosition(t, idOrCode);
        rejectCodeChange(position.getCode(), request.code());
        if (request.name() != null) {
            position.setName(requireText(request.name(), "name"));
        }
        if (request.orgUnitId() != null || request.orgUnitCode() != null) {
            position.setOrgUnitId(resolveOrgUnitId(t, request.orgUnitId(), request.orgUnitCode()));
        }
        if (request.level() != null) {
            position.setLevel(request.level());
        }
        if (request.authorityLimit() != null) {
            position.setAuthorityLimit(requireNonNegative(request.authorityLimit(), "authorityLimit"));
        }
        if (request.currency() != null) {
            position.setCurrency(blankToNull(request.currency()));
        }
        if (request.active() != null) {
            position.setActive(request.active());
        }
        if (request.description() != null) {
            position.setDescription(blankToNull(request.description()));
        }
        position.touch();
        positions.save(position);
        return getPosition(t, String.valueOf(position.getId()));
    }

    public void deletePosition(String tenant, String idOrCode) {
        String t = OrgDefaults.normalizeTenant(tenant);
        Position position = requirePosition(t, idOrCode);
        if (userPositions.existsByTenantIdAndPositionCode(t, position.getCode())) {
            throw OrgException.inUse("Position still has holders: " + position.getCode());
        }
        positions.delete(position);
    }

    // ---------------------------------------------------------------- users

    @Transactional(readOnly = true)
    public List<UserView> listUsers(String tenant) {
        String t = OrgDefaults.normalizeTenant(tenant);
        Map<Long, OrgUnit> byId = indexUnits(units.findByTenantIdOrderBySortOrderAscNameAsc(t));
        Map<String, Position> positionByCode = indexPositions(t);
        Map<String, List<UserPosition>> assignments = assignmentsByUser(t);
        return users.findByTenantIdOrderByUserIdAsc(t).stream()
                .map(u -> userView(u, byId, positionByCode,
                        assignments.getOrDefault(u.getUserId(), List.of())))
                .toList();
    }

    @Transactional(readOnly = true)
    public UserView getUser(String tenant, String idOrUserId) {
        String t = OrgDefaults.normalizeTenant(tenant);
        UserProfile user = requireUser(t, idOrUserId);
        return userView(user, indexUnits(units.findByTenantIdOrderBySortOrderAscNameAsc(t)),
                indexPositions(t), userPositions.findByTenantIdAndUserId(t, user.getUserId()));
    }

    public UserView createUser(String tenant, UserRequest request) {
        String t = OrgDefaults.normalizeTenant(tenant);
        requireRequest(request);
        String userId = requireCode(request.userId(), "userId");
        if (users.findByTenantIdAndUserId(t, userId).isPresent()) {
            throw OrgException.conflict("User already exists: " + userId);
        }
        UserProfile user = new UserProfile();
        user.setTenantId(t);
        user.setUserId(userId);
        user.setDisplayName(request.displayName() == null || request.displayName().isBlank()
                ? userId : request.displayName().trim());
        user.setEmail(blankToNull(request.email()));
        user.setEmployeeId(resolveEmployeeId(t, userId,
                request.employeeId()));
        user.setOrgUnitId(resolveOrgUnitId(t, request.orgUnitId(), request.orgUnitCode()));
        user.setManagerUserId(resolveUserManager(t, userId, request.managerUserId()));
        user.setActive(request.active() == null || request.active());
        users.save(user);
        replacePositions(t, user, requestedPositionCodes(request), request);
        return getUser(t, userId);
    }

    public UserView updateUser(String tenant, String idOrUserId, UserRequest request) {
        String t = OrgDefaults.normalizeTenant(tenant);
        requireRequest(request);
        UserProfile user = requireUser(t, idOrUserId);
        rejectCodeChange(user.getUserId(), request.userId());
        if (request.displayName() != null) {
            user.setDisplayName(requireText(request.displayName(), "displayName"));
        }
        if (request.email() != null) {
            user.setEmail(blankToNull(request.email()));
        }
        if (request.employeeId() != null) {
            user.setEmployeeId(resolveEmployeeId(t, user.getUserId(),
                    request.employeeId()));
        }
        if (request.orgUnitId() != null || request.orgUnitCode() != null) {
            user.setOrgUnitId(resolveOrgUnitId(t, request.orgUnitId(), request.orgUnitCode()));
        }
        if (request.managerUserId() != null) {
            user.setManagerUserId(resolveUserManager(t, user.getUserId(), request.managerUserId()));
        }
        if (request.active() != null) {
            user.setActive(request.active());
        }
        user.touch();
        users.save(user);
        List<String> codes = requestedPositionCodes(request);
        if (codes != null) {
            replacePositions(t, user, codes, request);
        }
        return getUser(t, user.getUserId());
    }

    public void deleteUser(String tenant, String idOrUserId) {
        String t = OrgDefaults.normalizeTenant(tenant);
        UserProfile user = requireUser(t, idOrUserId);
        if (users.existsByTenantIdAndManagerUserId(t, user.getUserId())) {
            throw OrgException.inUse("User is manager of other users: " + user.getUserId());
        }
        boolean unitManager = units.findByTenantIdOrderBySortOrderAscNameAsc(t).stream()
                .anyMatch(u -> user.getUserId().equals(u.getManagerUserId()));
        if (unitManager) {
            throw OrgException.inUse("User manages an org unit: " + user.getUserId());
        }
        if (delegates.existsByTenantIdAndDelegatorUserId(t, user.getUserId())
                || delegates.existsByTenantIdAndDelegateUserId(t, user.getUserId())) {
            throw OrgException.inUse("User appears in delegate rules: " + user.getUserId());
        }
        userPositions.deleteByTenantIdAndUserId(t, user.getUserId());
        users.delete(user);
    }

    /**
     * Mã nhân viên overlay: trống = gỡ gắn; một mã chỉ gắn một
     * tài khoản trong tenant (hai tài khoản cùng mã là mạo danh
     * trong data policy tự phục vụ).
     */
    private String resolveEmployeeId(String tenant, String userId,
                                     String employeeId) {
        String cleaned = blankToNull(employeeId);
        if (cleaned == null) {
            return null;
        }
        if (cleaned.length() > 128) {
            throw OrgException.invalid(
                    "employeeId tối đa 128 ký tự");
        }
        users.findByTenantIdAndEmployeeId(tenant, cleaned)
                .filter(other -> !other.getUserId().equals(userId))
                .ifPresent(other -> {
                    throw OrgException.conflict("employeeId "
                            + cleaned + " đã gắn tài khoản "
                            + other.getUserId());
                });
        return cleaned;
    }

    /** Manager must exist, not be the user, and not close a reporting cycle. */
    private String resolveUserManager(String tenant, String userId, String managerUserId) {
        String manager = resolveManager(tenant, managerUserId);
        if (manager == null) {
            return null;
        }
        if (manager.equals(userId)) {
            throw OrgException.cycle("User cannot be their own manager: " + userId);
        }
        Set<String> seen = new HashSet<>();
        String cursor = manager;
        while (cursor != null && seen.add(cursor)) {
            if (cursor.equals(userId)) {
                throw OrgException.cycle("Manager assignment would create a cycle: "
                        + userId + " -> " + manager);
            }
            cursor = users.findByTenantIdAndUserId(tenant, cursor)
                    .map(UserProfile::getManagerUserId).orElse(null);
        }
        return manager;
    }

    private List<String> requestedPositionCodes(UserRequest request) {
        if (request.positionCodes() != null) {
            return request.positionCodes();
        }
        return request.positionCode() == null ? null : List.of(request.positionCode());
    }

    /** Replaces the user's position assignments; first code is primary. */
    private void replacePositions(String tenant, UserProfile user, List<String> codes,
            UserRequest request) {
        if (codes == null) {
            return;
        }
        List<String> cleaned = new ArrayList<>(new LinkedHashSet<>(
                codes.stream().filter(c -> c != null && !c.isBlank()).map(String::trim).toList()));
        for (String code : cleaned) {
            if (positions.findByTenantIdAndCode(tenant, code).isEmpty()) {
                throw OrgException.invalid("Position not found: " + code);
            }
        }
        userPositions.deleteByTenantIdAndUserId(tenant, user.getUserId());
        userPositions.flush();
        for (int i = 0; i < cleaned.size(); i++) {
            UserPosition assignment = new UserPosition();
            assignment.setTenantId(tenant);
            assignment.setUserId(user.getUserId());
            assignment.setPositionCode(cleaned.get(i));
            assignment.setOrgUnitId(user.getOrgUnitId());
            assignment.setPrimaryPosition(i == 0);
            assignment.setActive(true);
            if (request != null) {
                assignment.setValidFrom(parseInstant(
                        request.positionValidFrom(), false));
                assignment.setValidTo(parseInstant(
                        request.positionValidTo(), true));
            }
            userPositions.save(assignment);
        }
    }

    // ------------------------------------------------------------ delegates

    @Transactional(readOnly = true)
    public List<DelegateView> listDelegates(String tenant) {
        String t = OrgDefaults.normalizeTenant(tenant);
        Instant now = Instant.now();
        return delegates.findByTenantIdOrderByIdAsc(t).stream()
                .map(d -> delegateView(d, now)).toList();
    }

    @Transactional(readOnly = true)
    public DelegateView getDelegate(String tenant, String id) {
        String t = OrgDefaults.normalizeTenant(tenant);
        return delegateView(requireDelegate(t, id), Instant.now());
    }

    public DelegateView createDelegate(String tenant, DelegateRequest request) {
        String t = OrgDefaults.normalizeTenant(tenant);
        requireRequest(request);
        DelegateRule rule = new DelegateRule();
        rule.setTenantId(t);
        applyDelegate(t, rule, request, true);
        return delegateView(delegates.save(rule), Instant.now());
    }

    public DelegateView updateDelegate(String tenant, String id, DelegateRequest request) {
        String t = OrgDefaults.normalizeTenant(tenant);
        requireRequest(request);
        DelegateRule rule = requireDelegate(t, id);
        applyDelegate(t, rule, request, false);
        rule.touch();
        return delegateView(delegates.save(rule), Instant.now());
    }

    public void deleteDelegate(String tenant, String id) {
        String t = OrgDefaults.normalizeTenant(tenant);
        delegates.delete(requireDelegate(t, id));
    }

    private void applyDelegate(String tenant, DelegateRule rule, DelegateRequest request,
                               boolean creating) {
        if (creating || request.delegatorUserId() != null) {
            rule.setDelegatorUserId(requireExistingUser(tenant, request.delegatorUserId(),
                    "delegatorUserId"));
        }
        if (creating || request.delegateUserId() != null) {
            rule.setDelegateUserId(requireExistingUser(tenant, request.delegateUserId(),
                    "delegateUserId"));
        }
        if (rule.getDelegatorUserId().equals(rule.getDelegateUserId())) {
            throw OrgException.invalid("Delegate must differ from delegator: "
                    + rule.getDelegatorUserId());
        }
        if (creating || request.scope() != null) {
            String scope = request.scope() == null || request.scope().isBlank()
                    ? OrgDefaults.SCOPE_ALL : request.scope().trim().toUpperCase();
            if (!OrgDefaults.SCOPES.contains(scope)) {
                throw OrgException.invalid("scope must be one of ALL, APPROVAL, ASSIGNMENT");
            }
            rule.setScope(scope);
        }
        if (request.reason() != null) {
            rule.setReason(blankToNull(request.reason()));
        }
        if (creating || request.startsAt() != null) {
            rule.setStartsAt(parseInstant(request.startsAt(), false));
        }
        if (creating || request.endsAt() != null) {
            rule.setEndsAt(parseInstant(request.endsAt(), true));
        }
        if (rule.getStartsAt() != null && rule.getEndsAt() != null
                && !rule.getEndsAt().isAfter(rule.getStartsAt())) {
            throw OrgException.invalid("endsAt must be after startsAt");
        }
        if (creating || request.active() != null) {
            rule.setActive(request.active() == null || request.active());
        }
        rejectOverlappingDelegate(tenant, rule);
    }

    /** One enabled delegate per delegator and overlapping scope/window. */
    private void rejectOverlappingDelegate(String tenant, DelegateRule candidate) {
        if (!candidate.isActive()) {
            return;
        }
        for (DelegateRule other : delegates.findByTenantIdAndDelegatorUserId(
                tenant, candidate.getDelegatorUserId())) {
            if (candidate.getId() != null && candidate.getId().equals(other.getId())) {
                continue;
            }
            if (!other.isActive() || !scopesOverlap(candidate.getScope(), other.getScope())) {
                continue;
            }
            if (windowsOverlap(candidate.getStartsAt(), candidate.getEndsAt(),
                    other.getStartsAt(), other.getEndsAt())) {
                throw OrgException.conflict("Delegator " + candidate.getDelegatorUserId()
                        + " already has an overlapping delegate rule #" + other.getId()
                        + " to " + other.getDelegateUserId());
            }
        }
    }

    static boolean scopesOverlap(String a, String b) {
        return OrgDefaults.SCOPE_ALL.equals(a) || OrgDefaults.SCOPE_ALL.equals(b) || a.equals(b);
    }

    private boolean windowsOverlap(Instant aStart, Instant aEnd, Instant bStart, Instant bEnd) {
        Instant start = max(aStart, bStart);
        Instant end = min(aEnd, bEnd);
        return start == null || end == null || !start.isAfter(end);
    }

    private Instant max(Instant a, Instant b) {
        if (a == null) return b;
        if (b == null) return a;
        return a.isAfter(b) ? a : b;
    }

    private Instant min(Instant a, Instant b) {
        if (a == null) return b;
        if (b == null) return a;
        return a.isBefore(b) ? a : b;
    }

    /** Accepts instant, offset/local date-time, or a plain date (day bound). */
    static Instant parseInstant(String value, boolean endOfDay) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String text = value.trim();
        try {
            return Instant.parse(text);
        } catch (RuntimeException ignored) {
            // try the next shape
        }
        try {
            return OffsetDateTime.parse(text).toInstant();
        } catch (RuntimeException ignored) {
            // try the next shape
        }
        ZoneId zone = ZoneId.of(OrgDefaults.DEFAULT_TIMEZONE);
        try {
            return LocalDateTime.parse(text).atZone(zone).toInstant();
        } catch (RuntimeException ignored) {
            // try the next shape
        }
        try {
            LocalDate date = LocalDate.parse(text);
            return (endOfDay ? date.plusDays(1).atStartOfDay(zone).minusNanos(1)
                    : date.atStartOfDay(zone)).toInstant();
        } catch (RuntimeException e) {
            throw OrgException.invalid("Invalid date-time value: " + value);
        }
    }

    // ----------------------------------------------------------------- tree

    @Transactional(readOnly = true)
    public List<TreeNode> tree(String tenant) {
        String t = OrgDefaults.normalizeTenant(tenant);
        List<OrgUnit> all = units.findByTenantIdOrderBySortOrderAscNameAsc(t);
        Map<Long, OrgUnit> byId = indexUnits(all);
        Map<String, Position> positionByCode = indexPositions(t);
        Map<String, List<UserPosition>> assignments = assignmentsByUser(t);
        Map<String, List<String>> holders = holdersByPosition(t);
        Map<Long, List<UserView>> usersByUnit = new HashMap<>();
        for (UserProfile user : users.findByTenantIdOrderByUserIdAsc(t)) {
            if (user.getOrgUnitId() != null) {
                usersByUnit.computeIfAbsent(user.getOrgUnitId(), k -> new ArrayList<>())
                        .add(userView(user, byId, positionByCode,
                                assignments.getOrDefault(user.getUserId(), List.of())));
            }
        }
        Map<Long, List<PositionView>> positionsByUnit = new HashMap<>();
        for (Position position : positions.findByTenantIdOrderByLevelAscCodeAsc(t)) {
            if (position.getOrgUnitId() != null) {
                positionsByUnit.computeIfAbsent(position.getOrgUnitId(), k -> new ArrayList<>())
                        .add(positionView(position, byId,
                                holders.getOrDefault(position.getCode(), List.of())));
            }
        }
        Map<Long, List<OrgUnit>> children = new HashMap<>();
        List<OrgUnit> roots = new ArrayList<>();
        for (OrgUnit unit : all) {
            if (unit.getParentId() == null || !byId.containsKey(unit.getParentId())) {
                roots.add(unit);
            } else {
                children.computeIfAbsent(unit.getParentId(), k -> new ArrayList<>()).add(unit);
            }
        }
        Comparator<OrgUnit> order = Comparator
                .comparing(OrgUnit::getSortOrder, Comparator.nullsLast(Integer::compareTo))
                .thenComparing(OrgUnit::getName);
        roots.sort(order);
        children.values().forEach(list -> list.sort(order));
        return roots.stream()
                .map(root -> treeNode(root, byId, children, usersByUnit, positionsByUnit,
                        new HashSet<>()))
                .toList();
    }

    private TreeNode treeNode(OrgUnit unit, Map<Long, OrgUnit> byId,
                              Map<Long, List<OrgUnit>> children,
                              Map<Long, List<UserView>> usersByUnit,
                              Map<Long, List<PositionView>> positionsByUnit, Set<Long> seen) {
        List<TreeNode> childNodes = new ArrayList<>();
        if (seen.add(unit.getId())) {
            for (OrgUnit child : children.getOrDefault(unit.getId(), List.of())) {
                childNodes.add(treeNode(child, byId, children, usersByUnit, positionsByUnit, seen));
            }
        }
        OrgUnit parent = unit.getParentId() == null ? null : byId.get(unit.getParentId());
        return new TreeNode(unit.getId(), unit.getCode(), unit.getName(), unit.getParentId(),
                parent == null ? null : parent.getCode(), unit.getManagerUserId(), unit.getType(),
                unit.isActive(), unit.getSortOrder(),
                usersByUnit.getOrDefault(unit.getId(), List.of()),
                positionsByUnit.getOrDefault(unit.getId(), List.of()), childNodes);
    }

    // -------------------------------------------------------------- helpers

    private OrgUnit requireUnit(String tenant, String idOrCode) {
        Long id = parseId(idOrCode);
        if (id != null) {
            var byId = units.findByTenantIdAndId(tenant, id);
            if (byId.isPresent()) {
                return byId.get();
            }
        }
        return units.findByTenantIdAndCode(tenant, trim(idOrCode))
                .orElseThrow(() -> OrgException.notFound("Org unit not found: " + idOrCode));
    }

    private Position requirePosition(String tenant, String idOrCode) {
        Long id = parseId(idOrCode);
        if (id != null) {
            var byId = positions.findByTenantIdAndId(tenant, id);
            if (byId.isPresent()) {
                return byId.get();
            }
        }
        return positions.findByTenantIdAndCode(tenant, trim(idOrCode))
                .orElseThrow(() -> OrgException.notFound("Position not found: " + idOrCode));
    }

    private UserProfile requireUser(String tenant, String idOrUserId) {
        var byUserId = users.findByTenantIdAndUserId(tenant, trim(idOrUserId));
        if (byUserId.isPresent()) {
            return byUserId.get();
        }
        Long id = parseId(idOrUserId);
        if (id != null) {
            var byId = users.findByTenantIdAndId(tenant, id);
            if (byId.isPresent()) {
                return byId.get();
            }
        }
        throw OrgException.notFound("User not found: " + idOrUserId);
    }

    private DelegateRule requireDelegate(String tenant, String id) {
        Long parsed = parseId(id);
        if (parsed == null) {
            throw OrgException.notFound("Delegate rule not found: " + id);
        }
        return delegates.findByTenantIdAndId(tenant, parsed)
                .orElseThrow(() -> OrgException.notFound("Delegate rule not found: " + id));
    }

    private Long resolveOrgUnitId(String tenant, Long orgUnitId, String orgUnitCode) {
        if (orgUnitCode != null && !orgUnitCode.isBlank()) {
            return units.findByTenantIdAndCode(tenant, orgUnitCode.trim())
                    .orElseThrow(() -> OrgException.invalid("Org unit not found: " + orgUnitCode))
                    .getId();
        }
        if (orgUnitId == null || orgUnitId == 0L
                || (orgUnitCode != null && orgUnitCode.isBlank())) {
            return null;
        }
        return units.findByTenantIdAndId(tenant, orgUnitId)
                .orElseThrow(() -> OrgException.invalid("Org unit not found: " + orgUnitId))
                .getId();
    }

    private String resolveManager(String tenant, String managerUserId) {
        if (managerUserId == null || managerUserId.isBlank()) {
            return null;
        }
        return requireExistingUser(tenant, managerUserId, "managerUserId");
    }

    private String requireExistingUser(String tenant, String userId, String field) {
        String cleaned = requireText(userId, field);
        if (users.findByTenantIdAndUserId(tenant, cleaned).isEmpty()) {
            throw OrgException.invalid("User not found for " + field + ": " + cleaned);
        }
        return cleaned;
    }

    private Map<Long, OrgUnit> indexUnits(List<OrgUnit> all) {
        Map<Long, OrgUnit> byId = new HashMap<>();
        all.forEach(u -> byId.put(u.getId(), u));
        return byId;
    }

    private Map<String, Position> indexPositions(String tenant) {
        Map<String, Position> byCode = new HashMap<>();
        positions.findByTenantIdOrderByLevelAscCodeAsc(tenant)
                .forEach(p -> byCode.put(p.getCode(), p));
        return byCode;
    }

    private Map<String, List<UserPosition>> assignmentsByUser(String tenant) {
        Map<String, List<UserPosition>> byUser = new HashMap<>();
        for (UserPosition assignment : userPositions.findByTenantId(tenant)) {
            byUser.computeIfAbsent(assignment.getUserId(), k -> new ArrayList<>()).add(assignment);
        }
        return byUser;
    }

    private Map<String, List<String>> holdersByPosition(String tenant) {
        Map<String, List<String>> holders = new HashMap<>();
        for (UserPosition assignment : userPositions.findByTenantId(tenant)) {
            if (assignment.isActive()) {
                holders.computeIfAbsent(assignment.getPositionCode(), k -> new ArrayList<>())
                        .add(assignment.getUserId());
            }
        }
        holders.values().forEach(list -> list.sort(String::compareTo));
        return holders;
    }

    private UnitView unitView(OrgUnit unit, Map<Long, OrgUnit> byId, int childCount, int userCount) {
        OrgUnit parent = unit.getParentId() == null ? null : byId.get(unit.getParentId());
        return new UnitView(unit.getId(), unit.getTenantId(), unit.getCode(), unit.getName(),
                unit.getParentId(), parent == null ? null : parent.getCode(),
                unit.getManagerUserId(), unit.getType(), unit.isActive(), unit.getSortOrder(),
                unit.getDescription(), childCount, userCount,
                unit.getValidFrom() == null ? null : unit.getValidFrom().toString(),
                unit.getValidTo() == null ? null : unit.getValidTo().toString(),
                unit.activeAt(Instant.now()));
    }

    private PositionView positionView(Position position, Map<Long, OrgUnit> byId,
                                      List<String> holderUserIds) {
        OrgUnit unit = position.getOrgUnitId() == null ? null : byId.get(position.getOrgUnitId());
        return new PositionView(position.getId(), position.getTenantId(), position.getCode(),
                position.getName(), position.getOrgUnitId(), unit == null ? null : unit.getCode(),
                position.getLevel(), position.getAuthorityLimit(), position.getCurrency(),
                position.isActive(), position.getDescription(), holderUserIds);
    }

    private UserView userView(UserProfile user, Map<Long, OrgUnit> byId,
                              Map<String, Position> positionByCode,
                              List<UserPosition> assignments) {
        OrgUnit unit = user.getOrgUnitId() == null ? null : byId.get(user.getOrgUnitId());
        List<UserPosition> active = assignments.stream()
                .filter(a -> a.activeAt(Instant.now())).toList();
        List<String> codes = active.stream().map(UserPosition::getPositionCode).sorted().toList();
        String primary = active.stream().filter(UserPosition::isPrimaryPosition)
                .map(UserPosition::getPositionCode).findFirst()
                .orElse(codes.isEmpty() ? null : codes.get(0));
        Integer level = null;
        BigDecimal limit = null;
        for (String code : codes) {
            Position position = positionByCode.get(code);
            if (position != null && position.isActive()) {
                level = level == null ? position.getLevel() : Math.max(level, position.getLevel());
                if (position.getAuthorityLimit() != null) {
                    limit = limit == null ? position.getAuthorityLimit()
                            : limit.max(position.getAuthorityLimit());
                }
            }
        }
        return new UserView(user.getId(), user.getTenantId(), user.getUserId(),
                user.getDisplayName(), user.getDisplayName(), user.getEmail(),
                user.getOrgUnitId(), unit == null ? null : unit.getCode(), user.getManagerUserId(),
                codes, primary, level, limit, user.isActive(),
                user.getEmployeeId());
    }

    private DelegateView delegateView(DelegateRule rule, Instant now) {
        return new DelegateView(rule.getId(), rule.getTenantId(), rule.getDelegatorUserId(),
                rule.getDelegateUserId(), rule.getScope(), rule.getReason(),
                rule.getStartsAt() == null ? null : rule.getStartsAt().toString(),
                rule.getEndsAt() == null ? null : rule.getEndsAt().toString(),
                rule.isActive(), rule.isActive(), rule.activeAt(now));
    }

    private void requireRequest(Object request) {
        if (request == null) {
            throw OrgException.invalid("Request body is required");
        }
    }

    private String requireCode(String value, String field) {
        String cleaned = requireText(value, field);
        if (!cleaned.matches("[A-Za-z0-9][A-Za-z0-9._-]*")) {
            throw OrgException.invalid(field + " may only contain letters, digits, '.', '_' and '-'");
        }
        return cleaned;
    }

    private String requireText(String value, String field) {
        if (value == null || value.isBlank()) {
            throw OrgException.invalid(field + " is required");
        }
        return value.trim();
    }

    private void rejectCodeChange(String current, String requested) {
        if (requested != null && !requested.isBlank() && !current.equals(requested.trim())) {
            throw OrgException.conflict("Code/userId is immutable: " + current);
        }
    }

    private BigDecimal requireNonNegative(BigDecimal value, String field) {
        if (value != null && value.signum() < 0) {
            throw OrgException.invalid(field + " must not be negative");
        }
        return value;
    }

    private String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    private String trim(String value) {
        return value == null ? "" : value.trim();
    }

    private Long parseId(String value) {
        if (value == null) {
            return null;
        }
        try {
            return Long.parseLong(value.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
