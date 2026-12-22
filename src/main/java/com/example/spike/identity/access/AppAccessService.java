package com.example.spike.identity.access;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.example.spike.identity.domain.ErrorCodes;
import com.example.spike.identity.domain.IdentityException;
import com.example.spike.identity.sync.CanonicalGroup;
import com.example.spike.identity.sync.CanonicalGroupRepository;
import com.example.spike.identity.sync.GroupMember;
import com.example.spike.identity.sync.GroupMemberRepository;
import com.example.spike.notification.application.NotificationService;
import com.example.spike.org.infrastructure.persistence.DelegateRuleRepository;
import com.example.spike.org.infrastructure.persistence.OrgUnitRepository;
import com.example.spike.org.infrastructure.persistence.UserPositionRepository;
import com.example.spike.org.infrastructure.persistence.UserProfile;
import com.example.spike.org.infrastructure.persistence.UserProfileRepository;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Batch4 app-level access administration on top of the canonical
 * group/role read-model: local app group/role CRUD (source=local-app,
 * sync never overwrites it), role-&gt;permission bundles,
 * department-&gt;OrgUnit mapping, deprovision policy + incidents,
 * Bearer denylist, MFA step-up policy, directory sync schedule and
 * availability/OOO delegation. Provenance: extension of the project
 * (Flowable Enterprise docs do not prove these exact policies).
 */
@Service
public class AppAccessService {
    public static final String SOURCE_LOCAL_APP = "local-app";
    public static final List<String> KNOWN_PERMISSIONS = List.of(
            "admin", "access-forms", "access-slas", "access-design",
            "access-modeling", "access-modeling-write", "access-events",
            "access-channels", "access-identity-admin", "access-hub",
            "access-work", "access-inspect");
    public static final List<String> SENSITIVE_ACTIONS = List.of(
            "deploy", "rollback", "identity-config",
            "identity-rollback", "authority-large",
            "deprovision-policy", "token-propagation");
    /**
     * STEPUP R1 alias: a policy configured before rollback actions
     * existed (actions=[deploy] / [identity-config]) must keep
     * gating the rollback of the same consequence class, otherwise
     * the fix would only protect newly configured tenants. The
     * reverse does not hold: [rollback] alone does not gate deploy.
     */
    private static final Map<String, String> STEP_UP_ACTION_ALIASES =
            Map.of("rollback", "deploy",
                    "identity-rollback", "identity-config");
    /** Default max auth age when a PUT omits it / a legacy row is null. */
    public static final long DEFAULT_MAX_AUTH_AGE_SECONDS = 900L;
    /**
     * Hard cap on max auth age (24h, already 96x the default): a
     * step-up freshness window longer than a day defeats the gate,
     * and an uncapped value (Long.MAX) overflowed
     * authTime.plusSeconds(maxAge) into a 500 on every evaluate.
     * Writes above the cap are a 400; a legacy row already above
     * it evaluates clamped to the cap (never weaker, never 500).
     */
    public static final long MAX_MAX_AUTH_AGE_SECONDS = 86_400L;
    /** Serializes step-up policy writes within this instance. */
    private final Object stepUpPolicyLock = new Object();

    private final CanonicalGroupRepository groups;
    private final GroupMemberRepository members;
    private final AppRolePermissionRepository rolePermissions;
    private final DepartmentOrgUnitMappingRepository deptMappings;
    private final DeprovisionPolicyRepository policies;
    private final DeprovisionIncidentRepository incidents;
    private final BearerDenylistRepository denylist;
    private final StepUpPolicyRepository stepUpPolicies;
    private final SyncScheduleRepository schedules;
    private final UserAvailabilityRepository availability;
    private final UserProfileRepository profiles;
    private final OrgUnitRepository orgUnits;
    private final UserPositionRepository userPositions;
    private final DelegateRuleRepository delegates;
    private final NotificationService notifications;

    public AppAccessService(CanonicalGroupRepository groups,
            GroupMemberRepository members,
            AppRolePermissionRepository rolePermissions,
            DepartmentOrgUnitMappingRepository deptMappings,
            DeprovisionPolicyRepository policies,
            DeprovisionIncidentRepository incidents,
            BearerDenylistRepository denylist,
            StepUpPolicyRepository stepUpPolicies,
            SyncScheduleRepository schedules,
            UserAvailabilityRepository availability,
            UserProfileRepository profiles,
            OrgUnitRepository orgUnits,
            UserPositionRepository userPositions,
            DelegateRuleRepository delegates,
            ObjectProvider<NotificationService> notifications) {
        this.groups = groups; this.members = members;
        this.rolePermissions = rolePermissions;
        this.deptMappings = deptMappings; this.policies = policies;
        this.incidents = incidents; this.denylist = denylist;
        this.stepUpPolicies = stepUpPolicies; this.schedules = schedules;
        this.availability = availability; this.profiles = profiles;
        this.orgUnits = orgUnits; this.userPositions = userPositions;
        this.delegates = delegates;
        this.notifications = notifications == null ? null
                : notifications.getIfAvailable();
    }

    static String tenant(String t) {
        return t == null || t.isBlank() ? "default" : t.trim();
    }
    static String req(String v, String field) {
        if (v == null || v.isBlank()) {
            throw new IdentityException(ErrorCodes.VALIDATION, 400,
                    field + " is required");
        }
        return v.trim();
    }
    static List<String> csv(String v) {
        if (v == null || v.isBlank()) return List.of();
        List<String> out = new ArrayList<>();
        for (String p : v.split("[,;\\s]+")) if (!p.isBlank()) out.add(p.trim());
        return out;
    }
    static String joinCsv(List<String> v) {
        return v == null || v.isEmpty() ? null : String.join(",", v);
    }

    // ---- app group / role CRUD -------------------------------------
    @Transactional(readOnly = true)
    public List<Map<String, Object>> listGroups(String tenant, String kind) {
        String t = tenant(tenant);
        List<Map<String, Object>> out = new ArrayList<>();
        for (CanonicalGroup g : groups
                .findByTenantIdAndActiveTrueOrderByKindAscGroupKeyAsc(t)) {
            if (kind != null && !kind.isBlank()
                    && !kind.equalsIgnoreCase(g.getKind())) continue;
            out.add(groupView(t, g));
        }
        return out;
    }

    private Map<String, Object> groupView(String t, CanonicalGroup g) {
        Map<String, Object> v = new LinkedHashMap<>();
        v.put("id", g.getId()); v.put("tenantId", t);
        v.put("kind", g.getKind()); v.put("key", g.getGroupKey());
        v.put("displayName", g.getDisplayName());
        v.put("externalId", g.getExternalId());
        v.put("source", g.getSource()); v.put("active", g.isActive());
        v.put("local", SOURCE_LOCAL_APP.equals(g.getSource()));
        List<String> memberIds = members
                .findByTenantIdAndKindAndGroupKey(t, g.getKind(), g.getGroupKey())
                .stream().map(GroupMember::getUserId).distinct().sorted().toList();
        v.put("members", memberIds);
        v.put("memberCount", memberIds.size());
        if (CanonicalGroup.KIND_ROLE.equals(g.getKind())) {
            v.put("permissions", rolePermissions
                    .findByTenantIdAndRoleKey(t, g.getGroupKey()).stream()
                    .map(AppRolePermission::getPermission).sorted().toList());
        }
        return v;
    }

    @Transactional
    public Map<String, Object> upsertGroup(String tenant, String kind,
            String key, String displayName, String externalId,
            List<String> memberIds, List<String> permissions) {
        String t = tenant(tenant);
        String k = kind == null || kind.isBlank() ? CanonicalGroup.KIND_GROUP
                : kind.trim().toUpperCase();
        if (!k.equals(CanonicalGroup.KIND_GROUP)
                && !k.equals(CanonicalGroup.KIND_ROLE)) {
            throw new IdentityException(ErrorCodes.VALIDATION, 400,
                    "kind must be GROUP or ROLE");
        }
        String groupKey = req(key, "key");
        CanonicalGroup g = groups.findByTenantIdAndKindAndGroupKey(t, k, groupKey)
                .orElseGet(CanonicalGroup::new);
        if (g.getId() != null && !SOURCE_LOCAL_APP.equals(g.getSource())
                && g.getSource() != null && !"local".equals(g.getSource())) {
            // Synced IdP group: members/permissions overlay is allowed,
            // identity fields stay IdP-owned.
            if (displayName != null && !displayName.isBlank()
                    && !displayName.trim().equals(g.getDisplayName())) {
                throw new IdentityException(ErrorCodes.VALIDATION, 409,
                        "Synced group displayName is IdP-owned; edit at IdP");
            }
        } else {
            g.setSource(SOURCE_LOCAL_APP);
            g.setDisplayName(displayName == null || displayName.isBlank()
                    ? groupKey : displayName.trim());
            if (externalId != null) g.setExternalId(externalId.trim());
        }
        g.setTenantId(t); g.setKind(k); g.setGroupKey(groupKey);
        g.setActive(true); g.touch();
        groups.save(g);
        if (memberIds != null) {
            // Replace only local-app membership edges; synced edges stay.
            members.findByTenantIdAndKindAndGroupKey(t, k, groupKey).stream()
                    .filter(m -> SOURCE_LOCAL_APP.equals(m.getSource()))
                    .forEach(members::delete);
            for (String userId : new LinkedHashSet<>(memberIds)) {
                if (userId == null || userId.isBlank()) continue;
                GroupMember m = new GroupMember();
                m.setTenantId(t); m.setKind(k); m.setGroupKey(groupKey);
                m.setUserId(userId.trim()); m.setSource(SOURCE_LOCAL_APP);
                m.setLastSyncAt(Instant.now());
                members.save(m);
            }
        }
        if (permissions != null && CanonicalGroup.KIND_ROLE.equals(k)) {
            rolePermissions.deleteByTenantIdAndRoleKey(t, groupKey);
            for (String p : new LinkedHashSet<>(permissions)) {
                if (p == null || p.isBlank()) continue;
                AppRolePermission rp = new AppRolePermission();
                rp.setTenantId(t); rp.setRoleKey(groupKey);
                rp.setPermission(p.trim());
                rolePermissions.save(rp);
            }
        }
        return groupView(t, g);
    }

    @Transactional
    public Map<String, Object> deleteGroup(String tenant, String kind, String key) {
        String t = tenant(tenant);
        String k = kind == null ? CanonicalGroup.KIND_GROUP
                : kind.trim().toUpperCase();
        CanonicalGroup g = groups.findByTenantIdAndKindAndGroupKey(t, k, req(key, "key"))
                .orElseThrow(() -> new IdentityException(
                        ErrorCodes.VALIDATION, 404, "group/role not found"));
        if (!SOURCE_LOCAL_APP.equals(g.getSource())) {
            throw new IdentityException(ErrorCodes.VALIDATION, 409,
                    "Only local-app group/role can be deleted here; synced "
                    + "entries are deprovisioned at the IdP");
        }
        g.setActive(false); g.touch(); groups.save(g);
        members.findByTenantIdAndKindAndGroupKey(t, k, g.getGroupKey()).stream()
                .filter(m -> SOURCE_LOCAL_APP.equals(m.getSource()))
                .forEach(members::delete);
        if (CanonicalGroup.KIND_ROLE.equals(k)) {
            rolePermissions.deleteByTenantIdAndRoleKey(t, g.getGroupKey());
        }
        return Map.of("deleted", true, "kind", k, "key", g.getGroupKey());
    }

    /** Effective permissions: direct groups + role->permission expansion. */
    @Transactional(readOnly = true)
    public Set<String> effectivePermissions(String tenant,
            java.util.Collection<String> authorities) {
        String t = tenant(tenant);
        Set<String> out = new LinkedHashSet<>();
        if (authorities != null) out.addAll(authorities);
        for (AppRolePermission rp : rolePermissions.findByTenantId(t)) {
            if (out.contains(rp.getRoleKey())) out.add(rp.getPermission());
        }
        return out;
    }

    // ---- department -> OrgUnit mapping ------------------------------
    @Transactional(readOnly = true)
    public List<Map<String, Object>> deptMappings(String tenant) {
        return deptMappings.findByTenantId(tenant(tenant)).stream()
                .map(m -> {
                    Map<String, Object> v = new LinkedHashMap<>();
                    v.put("id", m.getId()); v.put("department", m.getDepartment());
                    v.put("orgUnitCode", m.getOrgUnitCode());
                    v.put("enabled", Boolean.TRUE.equals(m.getEnabled()));
                    return v;
                }).toList();
    }

    @Transactional
    public Map<String, Object> upsertDeptMapping(String tenant,
            String department, String orgUnitCode, Boolean enabled) {
        String t = tenant(tenant);
        String dept = req(department, "department");
        String code = req(orgUnitCode, "orgUnitCode");
        orgUnits.findByTenantIdAndCode(t, code).orElseThrow(() ->
                new IdentityException(ErrorCodes.VALIDATION, 404,
                        "OrgUnit code not found: " + code));
        DepartmentOrgUnitMapping m = deptMappings
                .findByTenantIdAndDepartmentIgnoreCase(t, dept)
                .orElseGet(DepartmentOrgUnitMapping::new);
        m.setTenantId(t); m.setDepartment(dept); m.setOrgUnitCode(code);
        m.setEnabled(enabled == null || enabled); m.touch();
        deptMappings.save(m);
        int applied = applyDeptMapping(t, m);
        Map<String, Object> v = new LinkedHashMap<>();
        v.put("id", m.getId()); v.put("department", dept);
        v.put("orgUnitCode", code); v.put("enabled", m.getEnabled());
        v.put("usersApplied", applied);
        return v;
    }

    /** Sets orgUnit for profiles whose department matches (overlay wins). */
    @Transactional
    public int applyDeptMappings(String tenant) {
        String t = tenant(tenant);
        int total = 0;
        for (DepartmentOrgUnitMapping m : deptMappings.findByTenantId(t)) {
            if (Boolean.TRUE.equals(m.getEnabled())) total += applyDeptMapping(t, m);
        }
        return total;
    }

    private int applyDeptMapping(String t, DepartmentOrgUnitMapping m) {
        var unit = orgUnits.findByTenantIdAndCode(t, m.getOrgUnitCode());
        if (unit.isEmpty()) return 0;
        int n = 0;
        for (UserProfile p : profiles.findByTenantIdOrderByUserIdAsc(t)) {
            if (p.getDepartment() != null
                    && p.getDepartment().equalsIgnoreCase(m.getDepartment())
                    && !unit.get().getId().equals(p.getOrgUnitId())) {
                p.setOrgUnitId(unit.get().getId()); p.touch();
                profiles.save(p); n++;
            }
        }
        return n;
    }

    @Transactional
    public void deleteDeptMapping(String tenant, Long id) {
        deptMappings.findById(id)
                .filter(m -> tenant(tenant).equals(m.getTenantId()))
                .ifPresent(deptMappings::delete);
    }

    // ---- deprovision policy -----------------------------------------
    public record PolicyView(String strategy, String fallbackType,
            String fallbackRef, List<String> notifyTargets,
            boolean notifyEnabled, String appKey) {}

    @Transactional(readOnly = true)
    public PolicyView resolvePolicy(String tenant, String appKey) {
        String t = tenant(tenant);
        DeprovisionPolicy p = null;
        if (appKey != null && !appKey.isBlank()) {
            p = policies.findByTenantIdAndAppKey(t, appKey.trim()).orElse(null);
        }
        if (p == null) p = policies.findByTenantIdAndAppKey(t, null).orElse(null);
        if (p == null) {
            return new PolicyView("POOL", "MANAGER", null, List.of(), false, appKey);
        }
        return new PolicyView(p.getStrategy(), p.getFallbackType(),
                p.getFallbackRef(), csv(p.getNotifyTargets()),
                Boolean.TRUE.equals(p.getNotifyEnabled()), p.getAppKey());
    }

    @Transactional(readOnly = true)
    public List<Map<String, Object>> listPolicies(String tenant) {
        return policies.findByTenantId(tenant(tenant)).stream().map(p -> {
            Map<String, Object> v = new LinkedHashMap<>();
            v.put("id", p.getId()); v.put("appKey", p.getAppKey());
            v.put("strategy", p.getStrategy());
            v.put("fallbackType", p.getFallbackType());
            v.put("fallbackRef", p.getFallbackRef());
            v.put("notifyTargets", csv(p.getNotifyTargets()));
            v.put("notifyEnabled", Boolean.TRUE.equals(p.getNotifyEnabled()));
            return v;
        }).toList();
    }

    @Transactional
    public Map<String, Object> upsertPolicy(String tenant, String appKey,
            String strategy, String fallbackType, String fallbackRef,
            List<String> notifyTargets, Boolean notifyEnabled) {
        String t = tenant(tenant);
        String s = strategy == null ? "POOL" : strategy.trim().toUpperCase();
        if (!Set.of("POOL", "MANAGER", "INCIDENT").contains(s)) {
            throw new IdentityException(ErrorCodes.VALIDATION, 400,
                    "strategy must be POOL|MANAGER|INCIDENT");
        }
        String app = appKey == null || appKey.isBlank() ? null : appKey.trim();
        DeprovisionPolicy p = policies.findByTenantIdAndAppKey(t, app)
                .orElseGet(DeprovisionPolicy::new);
        p.setTenantId(t); p.setAppKey(app); p.setStrategy(s);
        p.setFallbackType(fallbackType == null ? "MANAGER"
                : fallbackType.trim().toUpperCase());
        p.setFallbackRef(fallbackRef == null || fallbackRef.isBlank()
                ? null : fallbackRef.trim());
        p.setNotifyTargets(joinCsv(notifyTargets));
        p.setNotifyEnabled(notifyEnabled != null && notifyEnabled);
        p.touch(); policies.save(p);
        return listPolicies(t).stream()
                .filter(v -> java.util.Objects.equals(v.get("id"), p.getId()))
                .findFirst().orElse(Map.of());
    }

    /**
     * Fallback assignee for a deprovisioned user: explicit delegate /
     * position holder / manager, skipping inactive users and the
     * deprovisioned user themself. Null = pool.
     */
    @Transactional(readOnly = true)
    public String fallbackAssignee(String tenant, String userId, PolicyView policy) {
        String t = tenant(tenant);
        List<String> candidates = new ArrayList<>();
        String type = policy.fallbackType() == null ? "MANAGER"
                : policy.fallbackType().toUpperCase();
        switch (type) {
            case "DELEGATE" -> {
                if (policy.fallbackRef() != null) candidates.add(policy.fallbackRef());
                delegates.findByTenantIdAndDelegatorUserId(t, userId).stream()
                        .filter(d -> d.activeAt(Instant.now()))
                        .forEach(d -> candidates.add(d.getDelegateUserId()));
                String ooo = availabilityDelegate(t, userId, Instant.now());
                if (ooo != null) candidates.add(ooo);
            }
            case "POSITION" -> {
                String code = policy.fallbackRef();
                if (code != null) {
                    userPositions.findByTenantIdAndPositionCode(t, code).stream()
                            .filter(up -> up.isActive())
                            .forEach(up -> candidates.add(up.getUserId()));
                }
            }
            default -> { /* MANAGER below */ }
        }
        profiles.findByTenantIdAndUserId(t, userId)
                .map(UserProfile::getManagerUserId)
                .ifPresent(candidates::add);
        for (String c : candidates) {
            if (c == null || c.isBlank() || c.equals(userId)) continue;
            var profile = profiles.findByTenantIdAndUserId(t, c.trim());
            if (profile.isEmpty() || profile.get().isActive()) return c.trim();
        }
        return null;
    }

    @Transactional
    public void recordIncident(String tenant, String userId, String appKey,
            String taskId, String engine, String reason) {
        DeprovisionIncident i = new DeprovisionIncident();
        i.setTenantId(tenant(tenant)); i.setUserId(userId);
        i.setAppKey(appKey); i.setTaskId(taskId); i.setEngine(engine);
        i.setReason(reason); i.setStatus("OPEN");
        incidents.save(i);
    }

    @Transactional(readOnly = true)
    public List<Map<String, Object>> listIncidents(String tenant) {
        return incidents.findByTenantIdOrderByIdDesc(tenant(tenant)).stream()
                .limit(100).map(i -> {
                    Map<String, Object> v = new LinkedHashMap<>();
                    v.put("id", i.getId()); v.put("userId", i.getUserId());
                    v.put("appKey", i.getAppKey()); v.put("taskId", i.getTaskId());
                    v.put("engine", i.getEngine()); v.put("reason", i.getReason());
                    v.put("status", i.getStatus());
                    v.put("createdAt", String.valueOf(i.getCreatedAt()));
                    return v;
                }).toList();
    }

    /** Notify policy targets (emails or user ids resolved to email). */
    public int notifyDeprovision(String tenant, String userId, PolicyView policy,
            String detail) {
        if (!policy.notifyEnabled() || notifications == null
                || policy.notifyTargets().isEmpty()) return 0;
        List<String> emails = new ArrayList<>();
        for (String target : policy.notifyTargets()) {
            if (target.contains("@")) emails.add(target);
            else profiles.findByTenantIdAndUserId(tenant(tenant), target)
                    .map(UserProfile::getEmail)
                    .filter(e -> e != null && e.contains("@"))
                    .ifPresent(emails::add);
        }
        if (emails.isEmpty()) return 0;
        try {
            notifications.enqueueRendered(tenant(tenant), emails, List.of(),
                    "Deprovision: " + userId,
                    "User " + userId + " deprovisioned. " + detail,
                    null, "identity-deprovision", null, null);
            return emails.size();
        } catch (RuntimeException e) {
            return 0;
        }
    }

    // ---- Bearer denylist ---------------------------------------------
    public static String hash(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest
                    .getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) { throw new IllegalStateException(e); }
    }

    @Transactional
    public Map<String, Object> deny(String tenant, String kind, String value,
            Instant expiresAt, String reason) {
        String k = kind == null ? "JTI" : kind.trim().toUpperCase();
        if (!Set.of("JTI", "SUBJECT", "TOKEN").contains(k)) {
            throw new IdentityException(ErrorCodes.VALIDATION, 400,
                    "kind must be JTI|SUBJECT|TOKEN");
        }
        BearerDenylistEntry e = new BearerDenylistEntry();
        e.setTenantId(tenant == null || tenant.isBlank() ? null : tenant.trim());
        e.setKind(k); e.setValueHash(hash(req(value, "value")));
        e.setExpiresAt(expiresAt); e.setReason(reason);
        denylist.save(e);
        return Map.of("id", e.getId(), "kind", k, "denied", true);
    }

    /** True when jti/subject/token hash is denylisted (and unexpired). */
    @Transactional(readOnly = true)
    public boolean isDenied(String jti, String subject, String rawToken) {
        Instant now = Instant.now();
        Map<String, String> checks = new LinkedHashMap<>();
        if (jti != null && !jti.isBlank()) checks.put("JTI", jti);
        if (subject != null && !subject.isBlank()) checks.put("SUBJECT", subject);
        if (rawToken != null && !rawToken.isBlank()) checks.put("TOKEN", rawToken);
        for (var entry : checks.entrySet()) {
            for (BearerDenylistEntry e : denylist
                    .findByKindAndValueHash(entry.getKey(), hash(entry.getValue()))) {
                if (e.getExpiresAt() == null || e.getExpiresAt().isAfter(now)) {
                    return true;
                }
            }
        }
        return false;
    }

    @Transactional(readOnly = true)
    public List<Map<String, Object>> listDenylist(String tenant) {
        return denylist.findByTenantId(tenant(tenant)).stream().map(e -> {
            Map<String, Object> v = new LinkedHashMap<>();
            v.put("id", e.getId()); v.put("kind", e.getKind());
            v.put("valueHash", e.getValueHash().substring(0, 12) + "…");
            v.put("expiresAt", e.getExpiresAt() == null ? null
                    : e.getExpiresAt().toString());
            v.put("reason", e.getReason());
            return v;
        }).toList();
    }

    @Transactional
    public void removeDenylist(Long id) { denylist.deleteById(id); }

    // ---- MFA step-up policy ------------------------------------------
    @Transactional(readOnly = true)
    public Map<String, Object> stepUpPolicy(String tenant) {
        var p = stepUpPolicies.findByTenantId(tenant(tenant)).orElse(null);
        Map<String, Object> v = new LinkedHashMap<>();
        v.put("tenantId", tenant(tenant));
        v.put("enabled", p != null && Boolean.TRUE.equals(p.getEnabled()));
        v.put("requiredAcr", p == null ? List.of() : csv(p.getRequiredAcr()));
        v.put("requiredAmr", p == null ? List.of("mfa") : csv(p.getRequiredAmr()));
        // Null-safe: a legacy row with null max age reads back as the
        // default (the old ternary unboxed null -> 500).
        v.put("maxAuthAgeSeconds", p == null
                || p.getMaxAuthAgeSeconds() == null
                ? DEFAULT_MAX_AUTH_AGE_SECONDS : p.getMaxAuthAgeSeconds());
        v.put("actions", p == null ? SENSITIVE_ACTIONS : csv(p.getActions()));
        v.put("authorityThreshold", p == null ? null : p.getAuthorityThreshold());
        v.put("sensitiveActions", SENSITIVE_ACTIONS);
        return v;
    }

    /** Normalized proposed policy; every invalid field is a 400. */
    private record ProposedStepUpPolicy(boolean enabled,
            List<String> requiredAcr, List<String> requiredAmr,
            long maxAuthAgeSeconds, List<String> actions,
            Double threshold) {}

    private static ProposedStepUpPolicy normalizeStepUpPolicy(
            Boolean enabled, List<String> requiredAcr,
            List<String> requiredAmr, Long maxAuthAgeSeconds,
            List<String> actions, Double threshold) {
        // STEPUP R1: an unknown action must fail loudly (400) before
        // anything is stored; silently keeping it would report a
        // gate that no call-site enforces (reported != real).
        List<String> knownActions = validateStepUpActions(actions);
        long maxAge = maxAuthAgeSeconds == null
                ? DEFAULT_MAX_AUTH_AGE_SECONDS : maxAuthAgeSeconds;
        if (maxAge <= 0 || maxAge > MAX_MAX_AUTH_AGE_SECONDS) {
            throw new IdentityException(ErrorCodes.VALIDATION, 400,
                    "maxAuthAgeSeconds must be between 1 and "
                    + MAX_MAX_AUTH_AGE_SECONDS + " (got "
                    + maxAuthAgeSeconds + "); omit it for the default "
                    + DEFAULT_MAX_AUTH_AGE_SECONDS);
        }
        if (threshold != null && (!Double.isFinite(threshold)
                || threshold < 0)) {
            throw new IdentityException(ErrorCodes.VALIDATION, 400,
                    "authorityThreshold must be a finite number >= 0");
        }
        return new ProposedStepUpPolicy(enabled != null && enabled,
                validateStepUpValues(requiredAcr, "requiredAcr"),
                validateStepUpValues(requiredAmr, "requiredAmr"),
                maxAge, knownActions, threshold);
    }

    /** Trimmed, de-duplicated acr/amr values; blank/null entry = 400. */
    private static List<String> validateStepUpValues(
            List<String> values, String field) {
        if (values == null) return List.of();
        List<String> out = new ArrayList<>();
        for (String raw : values) {
            String value = raw == null ? "" : raw.trim();
            if (value.isEmpty()) {
                throw new IdentityException(ErrorCodes.VALIDATION, 400,
                        field + " must not contain blank entries");
            }
            if (!out.contains(value)) out.add(value);
        }
        return out;
    }

    private Map<String, Object> applyStepUpPolicy(String tenant,
            StepUpPolicy p, ProposedStepUpPolicy proposed) {
        p.setTenantId(tenant); p.setEnabled(proposed.enabled());
        p.setRequiredAcr(joinCsv(proposed.requiredAcr()));
        p.setRequiredAmr(joinCsv(proposed.requiredAmr()));
        p.setMaxAuthAgeSeconds(proposed.maxAuthAgeSeconds());
        p.setActions(joinCsv(proposed.actions()));
        p.setAuthorityThreshold(proposed.threshold());
        p.touch(); stepUpPolicies.save(p);
        return stepUpPolicy(tenant);
    }

    /**
     * Direct/system upsert (seeding, break-glass operations). The
     * admin HTTP path must use {@link #upsertStepUpPolicyGuarded}
     * so an enabled policy cannot be weakened by the session it
     * gates.
     */
    @Transactional
    public Map<String, Object> upsertStepUpPolicy(String tenant, Boolean enabled,
            List<String> requiredAcr, List<String> requiredAmr,
            Long maxAuthAgeSeconds, List<String> actions, Double threshold) {
        ProposedStepUpPolicy proposed = normalizeStepUpPolicy(enabled,
                requiredAcr, requiredAmr, maxAuthAgeSeconds, actions,
                threshold);
        String t = tenant(tenant);
        StepUpPolicy p = stepUpPolicies.findByTenantId(t)
                .orElseGet(StepUpPolicy::new);
        return applyStepUpPolicy(t, p, proposed);
    }

    /**
     * Admin HTTP upsert with the self-toggle gate: validation (400)
     * first, then — atomically against the locked current row —
     * if the proposal weakens an enabled policy, {@code weakeningGate}
     * must pass (fresh MFA against the CURRENT policy) or nothing
     * is stored. Strengthening, no-op and enabling from disabled
     * do not run the gate.
     */
    @Transactional
    public Map<String, Object> upsertStepUpPolicyGuarded(String tenant,
            Boolean enabled, List<String> requiredAcr,
            List<String> requiredAmr, Long maxAuthAgeSeconds,
            List<String> actions, Double threshold,
            Runnable weakeningGate) {
        ProposedStepUpPolicy proposed = normalizeStepUpPolicy(enabled,
                requiredAcr, requiredAmr, maxAuthAgeSeconds, actions,
                threshold);
        String t = tenant(tenant);
        synchronized (stepUpPolicyLock) {
            StepUpPolicy p = stepUpPolicies.findByTenantIdForUpdate(t)
                    .orElseGet(StepUpPolicy::new);
            if (isStepUpPolicyWeakening(p, proposed)) {
                weakeningGate.run();
            }
            return applyStepUpPolicy(t, p, proposed);
        }
    }

    /**
     * Weakening = the proposal lets some caller through that the
     * current enabled policy would gate: disabling, narrowing the
     * effective action set (empty list = all actions; deploy /
     * identity-config already imply their rollback alias), adding
     * an acceptable acr/amr value or emptying the requirement,
     * raising the max auth age, or raising/removing the authority
     * threshold. Compared on normalized values, so omitting
     * maxAuthAgeSeconds (default 900) weakens a stricter policy.
     */
    private static boolean isStepUpPolicyWeakening(StepUpPolicy current,
            ProposedStepUpPolicy proposed) {
        if (current.getTenantId() == null
                || !Boolean.TRUE.equals(current.getEnabled())) {
            return false;
        }
        if (!proposed.enabled()) return true;
        if (!effectiveStepUpActions(proposed.actions()).containsAll(
                effectiveStepUpActions(csv(current.getActions())))) {
            return true;
        }
        if (loosensStepUpValues(csv(current.getRequiredAcr()),
                proposed.requiredAcr())
                || loosensStepUpValues(csv(current.getRequiredAmr()),
                        proposed.requiredAmr())) {
            return true;
        }
        long currentMaxAge = current.getMaxAuthAgeSeconds() == null
                ? DEFAULT_MAX_AUTH_AGE_SECONDS
                : current.getMaxAuthAgeSeconds();
        if (proposed.maxAuthAgeSeconds() > currentMaxAge) return true;
        return current.getAuthorityThreshold() != null
                && (proposed.threshold() == null
                        || proposed.threshold()
                                > current.getAuthorityThreshold());
    }

    /** Empty list gates every action; aliases expand to their pair. */
    private static Set<String> effectiveStepUpActions(
            List<String> actions) {
        if (actions.isEmpty()) return Set.copyOf(SENSITIVE_ACTIONS);
        Set<String> out = new LinkedHashSet<>(actions);
        STEP_UP_ACTION_ALIASES.forEach((action, alias) -> {
            if (out.contains(alias)) out.add(action);
        });
        return out;
    }

    /**
     * Empty requirement accepts anything, so emptying a non-empty
     * requirement — or adding a value it did not accept — loosens.
     */
    private static boolean loosensStepUpValues(List<String> current,
            List<String> proposed) {
        if (current.isEmpty()) return false;
        return proposed.isEmpty() || !current.containsAll(proposed);
    }

    /** Trimmed, de-duplicated actions; unknown/blank entry = 400. */
    private static List<String> validateStepUpActions(
            List<String> actions) {
        if (actions == null) return List.of();
        List<String> out = new ArrayList<>();
        for (String raw : actions) {
            String action = raw == null ? "" : raw.trim();
            if (!SENSITIVE_ACTIONS.contains(action)) {
                throw new IdentityException(ErrorCodes.VALIDATION, 400,
                        "unknown step-up action: " + raw
                                + " (known: " + SENSITIVE_ACTIONS + ")");
            }
            if (!out.contains(action)) out.add(action);
        }
        return out;
    }

    public record StepUpDecision(boolean required, boolean satisfied,
            String reason, List<String> requiredAcr) {}

    /** acr/amr/auth_time evaluation; disabled policy = not required. */
    @Transactional(readOnly = true)
    public StepUpDecision evaluateStepUp(String tenant, String action,
            String acr, List<String> amr, Instant authTime, Double amount) {
        var p = stepUpPolicies.findByTenantId(tenant(tenant)).orElse(null);
        if (p == null || !Boolean.TRUE.equals(p.getEnabled())) {
            return new StepUpDecision(false, true, "policy disabled", List.of());
        }
        List<String> actions = csv(p.getActions());
        String alias = STEP_UP_ACTION_ALIASES.get(action);
        boolean applies = actions.isEmpty() || actions.contains(action)
                || (alias != null && actions.contains(alias))
                || ("authority-large".equals(action)
                        && p.getAuthorityThreshold() != null && amount != null
                        && amount >= p.getAuthorityThreshold());
        if (!applies) return new StepUpDecision(false, true, "action not sensitive", List.of());
        return evaluateStepUpRequirements(p, acr, amr, authTime);
    }

    /**
     * Evaluation for weakening the policy itself: an enabled policy
     * always requires its own acr/amr/auth-age, whatever actions it
     * lists — otherwise a policy gating only [deploy] could be
     * disabled by a pwd session that deploy would have blocked.
     */
    @Transactional(readOnly = true)
    public StepUpDecision evaluateStepUpPolicyChange(String tenant,
            String acr, List<String> amr, Instant authTime) {
        var p = stepUpPolicies.findByTenantId(tenant(tenant)).orElse(null);
        if (p == null || !Boolean.TRUE.equals(p.getEnabled())) {
            return new StepUpDecision(false, true, "policy disabled", List.of());
        }
        return evaluateStepUpRequirements(p, acr, amr, authTime);
    }

    private static StepUpDecision evaluateStepUpRequirements(
            StepUpPolicy p, String acr, List<String> amr,
            Instant authTime) {
        List<String> reqAcr = csv(p.getRequiredAcr());
        List<String> reqAmr = csv(p.getRequiredAmr());
        boolean acrOk = reqAcr.isEmpty()
                || (acr != null && reqAcr.contains(acr));
        boolean amrOk = reqAmr.isEmpty() || (amr != null
                && amr.stream().anyMatch(reqAmr::contains));
        long maxAge = p.getMaxAuthAgeSeconds() == null
                ? DEFAULT_MAX_AUTH_AGE_SECONDS
                : p.getMaxAuthAgeSeconds();
        boolean ageOk = isAuthAgeWithin(authTime, maxAge);
        boolean ok = acrOk && amrOk && ageOk;
        String reason = ok ? "satisfied"
                : !acrOk ? "acr " + acr + " not in " + reqAcr
                : !amrOk ? "amr " + amr + " lacks " + reqAmr
                : "auth_time too old";
        return new StepUpDecision(true, ok, reason, reqAcr);
    }

    /**
     * Overflow-safe auth-age check, same strict boundary as the
     * old authTime.plusSeconds(maxAge).isAfter(now): a legacy row
     * above the cap (e.g. Long.MAX written before the cap) clamps
     * to the cap instead of throwing ArithmeticException -> 500,
     * a non-positive legacy value never satisfies (fail-closed),
     * and extreme auth_time values (Instant.MIN/MAX) short-circuit
     * without arithmetic. A future auth_time still satisfies, as
     * before (IdP claim trusted, no skew check).
     */
    private static boolean isAuthAgeWithin(Instant authTime,
            long maxAge) {
        if (authTime == null || maxAge <= 0) return false;
        Instant now = Instant.now();
        if (authTime.isAfter(now)) return true;
        long effective = Math.min(maxAge, MAX_MAX_AUTH_AGE_SECONDS);
        return authTime.plusSeconds(effective).isAfter(now);
    }

    // ---- sync schedule ------------------------------------------------
    @Transactional(readOnly = true)
    public Map<String, Object> syncSchedule(String tenant) {
        var s = schedules.findByTenantId(tenant(tenant)).orElse(null);
        Map<String, Object> v = new LinkedHashMap<>();
        v.put("tenantId", tenant(tenant));
        v.put("enabled", s != null && Boolean.TRUE.equals(s.getEnabled()));
        v.put("intervalMinutes", s == null ? 15L : s.getIntervalMinutes());
        v.put("cron", s == null ? null : s.getCron());
        v.put("mode", s == null ? "incremental" : s.getMode());
        v.put("nextRunAt", s == null || s.getNextRunAt() == null ? null
                : s.getNextRunAt().toString());
        v.put("lastRunAt", s == null || s.getLastRunAt() == null ? null
                : s.getLastRunAt().toString());
        return v;
    }

    @Transactional
    public Map<String, Object> upsertSyncSchedule(String tenant, Boolean enabled,
            Long intervalMinutes, String cron, String mode) {
        String t = tenant(tenant);
        SyncScheduleConfig s = schedules.findByTenantId(t)
                .orElseGet(SyncScheduleConfig::new);
        s.setTenantId(t); s.setEnabled(enabled != null && enabled);
        s.setIntervalMinutes(intervalMinutes == null || intervalMinutes < 1
                ? 15L : intervalMinutes);
        s.setCron(cron == null || cron.isBlank() ? null : cron.trim());
        s.setMode(mode == null || mode.isBlank() ? "incremental" : mode.trim());
        s.setNextRunAt(Boolean.TRUE.equals(s.getEnabled())
                ? Instant.now().plusSeconds(s.getIntervalMinutes() * 60) : null);
        s.touch(); schedules.save(s);
        return syncSchedule(t);
    }

    @Transactional(readOnly = true)
    public List<SyncScheduleConfig> dueSchedules(Instant now) {
        return schedules.findByEnabledTrue().stream()
                .filter(s -> s.getNextRunAt() == null
                        || !s.getNextRunAt().isAfter(now))
                .toList();
    }

    @Transactional
    public void markScheduleRun(Long id) {
        schedules.findById(id).ifPresent(s -> {
            s.setLastRunAt(Instant.now());
            long mins = s.getIntervalMinutes() == null ? 15 : s.getIntervalMinutes();
            s.setNextRunAt(Instant.now().plusSeconds(mins * 60));
            s.touch(); schedules.save(s);
        });
    }

    // ---- availability / OOO -------------------------------------------
    @Transactional(readOnly = true)
    public List<Map<String, Object>> listAvailability(String tenant, String userId) {
        String t = tenant(tenant);
        var rows = userId == null || userId.isBlank()
                ? availability.findByTenantIdOrderByStartsAtAsc(t)
                : availability.findByTenantIdAndUserIdOrderByStartsAtAsc(t, userId);
        Instant now = Instant.now();
        return rows.stream().map(a -> availabilityView(a, now)).toList();
    }

    private Map<String, Object> availabilityView(UserAvailability a, Instant now) {
        Map<String, Object> v = new LinkedHashMap<>();
        v.put("id", a.getId()); v.put("userId", a.getUserId());
        v.put("delegateUserId", a.getDelegateUserId());
        v.put("startsAt", a.getStartsAt().toString());
        v.put("endsAt", a.getEndsAt().toString());
        v.put("reason", a.getReason());
        v.put("autoDelegate", Boolean.TRUE.equals(a.getAutoDelegate()));
        v.put("active", Boolean.TRUE.equals(a.getActive()));
        v.put("oooNow", Boolean.TRUE.equals(a.getActive())
                && !now.isBefore(a.getStartsAt()) && !now.isAfter(a.getEndsAt()));
        return v;
    }

    @Transactional
    public Map<String, Object> upsertAvailability(String tenant, Long id,
            String userId, String delegateUserId, Instant startsAt,
            Instant endsAt, String reason, Boolean autoDelegate, Boolean active) {
        String t = tenant(tenant);
        if (startsAt == null || endsAt == null || !endsAt.isAfter(startsAt)) {
            throw new IdentityException(ErrorCodes.VALIDATION, 400,
                    "endsAt must be after startsAt");
        }
        UserAvailability a = id == null ? new UserAvailability()
                : availability.findById(id).orElseGet(UserAvailability::new);
        a.setTenantId(t); a.setUserId(req(userId, "userId"));
        a.setDelegateUserId(delegateUserId == null || delegateUserId.isBlank()
                ? null : delegateUserId.trim());
        if (a.getUserId().equals(a.getDelegateUserId())) {
            throw new IdentityException(ErrorCodes.VALIDATION, 400,
                    "delegate must differ from user");
        }
        a.setStartsAt(startsAt); a.setEndsAt(endsAt); a.setReason(reason);
        a.setAutoDelegate(autoDelegate == null || autoDelegate);
        a.setActive(active == null || active);
        a.touch(); availability.save(a);
        return availabilityView(a, Instant.now());
    }

    @Transactional
    public void deleteAvailability(String tenant, Long id) {
        availability.findById(id)
                .filter(a -> tenant(tenant).equals(a.getTenantId()))
                .ifPresent(availability::delete);
    }

    /** OOO delegate active at {@code at}, or null. */
    @Transactional(readOnly = true)
    public String availabilityDelegate(String tenant, String userId, Instant at) {
        if (userId == null) return null;
        for (UserAvailability a : availability
                .findByTenantIdAndUserIdOrderByStartsAtAsc(tenant(tenant), userId)) {
            if (Boolean.TRUE.equals(a.getActive())
                    && Boolean.TRUE.equals(a.getAutoDelegate())
                    && a.getDelegateUserId() != null
                    && !at.isBefore(a.getStartsAt())
                    && !at.isAfter(a.getEndsAt())) {
                return a.getDelegateUserId();
            }
        }
        return null;
    }

    @Transactional(readOnly = true)
    public boolean isOoo(String tenant, String userId, Instant at) {
        if (userId == null) return false;
        return availability
                .findByTenantIdAndUserIdOrderByStartsAtAsc(tenant(tenant), userId)
                .stream().anyMatch(a -> Boolean.TRUE.equals(a.getActive())
                        && !at.isBefore(a.getStartsAt())
                        && !at.isAfter(a.getEndsAt()));
    }
}
