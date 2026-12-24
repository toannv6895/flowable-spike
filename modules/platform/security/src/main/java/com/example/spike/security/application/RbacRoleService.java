package com.example.spike.security.application;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;
import java.util.regex.Pattern;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.annotation.Transactional;

import com.example.spike.security.api.RbacAccess;
import com.example.spike.security.api.RbacException;
import com.example.spike.security.api.RbacModels;
import com.example.spike.security.api.RbacModels.AssignmentView;
import com.example.spike.security.api.RbacModels.Decision;
import com.example.spike.security.api.RbacModels.Grant;
import com.example.spike.security.api.RbacModels.PermissionDef;
import com.example.spike.security.api.RbacModels.RoleDefinition;
import com.example.spike.security.api.RbacModels.RoleView;
import com.example.spike.security.api.RbacModels.Scope;
import com.example.spike.security.api.RbacModels.ShadowDecisionView;
import com.example.spike.security.api.RbacModels.ShadowResult;
import com.example.spike.security.application.RbacStore.RoleRow;
import com.example.spike.security.domain.RbacDecisionEngine;
import com.example.spike.security.domain.RbacDecisionEngine.EffectiveGrant;

/**
 * Use-case RBAC nền: vòng đời role draft/publish/retire đóng băng
 * hash, gán user/group, quyết định + mô phỏng qua cùng một
 * engine, shadow differential mặc định không phá enforce hiện
 * tại, và guard quản trị viên cuối cùng của tenant.
 *
 * <p>Chỉ bản published mới có hiệu lực quyết định; draft/retired
 * không cấp quyền. Retire không xoá assignment — publish lại một
 * draft mới khôi phục hiệu lực cho các gán còn nguyên.
 */
@Service
public class RbacRoleService implements RbacAccess {

    private static final Logger LOG =
            LoggerFactory.getLogger(RbacRoleService.class);
    private static final Pattern ROLE_KEY =
            Pattern.compile("[a-z][a-z0-9-]{0,63}");
    private static final Pattern SCOPE_TYPE =
            Pattern.compile("[a-z][a-zA-Z0-9-]{0,31}");
    private static final int MAX_GRANTS = 256;
    private static final int MAX_TEXT = 512;

    private final java.util.Map<String, ReentrantLock> tenantLocks =
            new ConcurrentHashMap<>();
    private final RbacStore store;
    private final PermissionRegistry registry;
    private final RbacDecisionEngine engine = new RbacDecisionEngine();
    private final boolean shadowEnabled;

    public RbacRoleService(RbacStore store,
                           PermissionRegistry registry,
                           @Value("${spike.rbac.shadow-enabled:true}")
                           boolean shadowEnabled) {
        this.store = store;
        this.registry = registry;
        this.shadowEnabled = shadowEnabled;
    }

    // ---- registry + quyết định ------------------------------------

    @Override
    public List<PermissionDef> permissions() {
        return registry.permissions();
    }

    public boolean isRegistered(String permission) {
        return registry.isRegistered(permission);
    }

    @Override
    @Transactional(readOnly = true)
    public Decision decide(String tenantId, String userId,
                           Set<String> groups, String permission,
                           List<Scope> scopePath) {
        if (tenantId == null || tenantId.isBlank() || userId == null
                || userId.isBlank()) {
            return deny(permission, "empty-identity");
        }
        if (!registry.isRegistered(permission)) {
            return deny(permission, "unknown-permission");
        }
        return engine.decide(
                effectiveGrants(tenantId, userId, groups, null, null),
                permission, scopePath);
    }

    /** Mô phỏng dùng chính engine quyết định, không logic riêng. */
    public Decision simulate(String tenantId, String userId,
                             Set<String> groups, String permission,
                             List<Scope> scopePath) {
        return decide(tenantId, userId, groups, permission, scopePath);
    }

    /** Permission hiệu lực của chủ thể trên một đường scope. */
    @Transactional(readOnly = true)
    public List<String> effectivePermissions(String tenantId,
                                             String userId,
                                             Set<String> groups,
                                             List<Scope> scopePath) {
        List<EffectiveGrant> grants = effectiveGrants(tenantId, userId,
                groups, null, null);
        return registry.permissions().stream()
                .map(PermissionDef::key)
                .filter(key -> engine.decide(grants, key, scopePath)
                        .allowed())
                .toList();
    }

    @Override
    public ShadowResult shadowCompare(String tenantId, String userId,
                                      Set<String> groups,
                                      String permission,
                                      List<Scope> scopePath,
                                      boolean legacyAllowed) {
        Decision decision;
        try {
            decision = decide(tenantId, userId, groups, permission,
                    scopePath);
        } catch (RuntimeException e) {
            // Shadow không bao giờ phá đường enforce hiện tại.
            LOG.warn("RBAC shadow decide failed tenant={} permission={}",
                    tenantId, permission, e);
            decision = deny(permission, "shadow-error");
        }
        boolean matched = decision.allowed() == legacyAllowed;
        recordDecision(tenantId, userId, permission, legacyAllowed,
                decision.allowed(), decision.reason());
        return new ShadowResult(legacyAllowed, decision.allowed(),
                matched, legacyAllowed, decision);
    }

    @Override
    public void recordDecision(String tenantId, String userId,
                               String permission,
                               boolean legacyAllowed,
                               boolean rbacAllowed, String reason) {
        if (!shadowEnabled) {
            return;
        }
        try {
            store.insertShadowDecision(tenantId, userId, permission,
                    legacyAllowed, rbacAllowed, reason,
                    Instant.now());
        } catch (RuntimeException e) {
            LOG.warn("RBAC shadow record failed tenant={} "
                    + "permission={}", tenantId, permission, e);
        }
    }

    @Transactional(readOnly = true)
    public List<ShadowDecisionView> shadowDecisions(
            String tenantId, boolean mismatchesOnly, int limit) {
        int bounded = Math.max(1, Math.min(limit, 500));
        return store.listShadowDecisions(tenantId, mismatchesOnly,
                bounded);
    }

    // ---- vòng đời role ---------------------------------------------

    @Transactional(readOnly = true)
    public List<RoleView> listRoles(String tenantId) {
        // Danh sách hiện bản hiệu lực: published thắng draft chưa
        // publish (UI không mô phỏng theo draft), draft chỉ hiện
        // khi role chưa từng publish.
        Map<String, RoleRow> latest = new TreeMap<>();
        for (RoleRow row : store.listRoles(tenantId)) {
            RoleRow current = latest.get(row.roleKey());
            if (current == null
                    || rank(row) > rank(current)
                    || rank(row) == rank(current)
                            && row.version() > current.version()) {
                latest.put(row.roleKey(), row);
            }
        }
        return latest.values().stream().map(this::view).toList();
    }

    private static int rank(RoleRow row) {
        return switch (row.status()) {
            case RbacModels.STATUS_PUBLISHED -> 3;
            case RbacModels.STATUS_DRAFT -> 2;
            default -> 1;
        };
    }

    @Transactional(readOnly = true)
    public RoleView getRole(String tenantId, String roleKey,
                            Integer version) {
        RoleRow row = version != null
                ? store.findRole(tenantId, roleKey, version)
                        .orElseThrow(RbacException::notFound)
                : store.findByStatus(tenantId, roleKey,
                        RbacModels.STATUS_DRAFT)
                        .or(() -> store.findByStatus(tenantId, roleKey,
                                RbacModels.STATUS_PUBLISHED))
                        .orElseThrow(RbacException::notFound);
        return view(row);
    }

    @Transactional(readOnly = true)
    public List<RoleView> listVersions(String tenantId,
                                       String roleKey) {
        List<RoleView> versions = store.listRoles(tenantId).stream()
                .filter(row -> row.roleKey().equals(roleKey))
                .sorted(Comparator.comparingInt(RoleRow::version))
                .map(this::view).toList();
        if (versions.isEmpty()) {
            throw RbacException.notFound();
        }
        return versions;
    }

    @Transactional
    public RoleView saveDraft(String tenantId, String actor,
                              String roleKey,
                              RoleDefinition definition) {
        requireRoleKey(roleKey);
        if (definition != null
                && definition.expectedVersion() != null
                && definition.expectedVersion() != store
                        .maxVersion(tenantId, roleKey)) {
            throw RbacException.conflict(
                    "expectedVersion lệch bản hiện tại");
        }
        RoleDefinition normalized = normalize(definition);
        Instant now = Instant.now();
        var draft = store.findByStatus(tenantId, roleKey,
                RbacModels.STATUS_DRAFT);
        if (draft.isPresent()) {
            store.updateDraft(tenantId, roleKey, draft.get().version(),
                    normalized, actor, now);
            return view(store.findRole(tenantId, roleKey,
                    draft.get().version()).orElseThrow());
        }
        int version = store.maxVersion(tenantId, roleKey) + 1;
        RoleRow row = new RoleRow(tenantId, roleKey, version,
                RbacModels.STATUS_DRAFT, null, normalized, actor, actor,
                null, now, now, null);
        store.insertRole(row);
        return view(row);
    }

    /**
     * Khoá theo tenant quanh guard + ghi, giữ qua commit (mở ở
     * afterCompletion) để hai thao tác bỏ admin đồng thời không
     * cùng qua guard (QA D-04 race). Không có transaction (test
     * dựng trực tiếp) thì caller mở khoá ở finally.
     */
    private ReentrantLock lockTenant(String tenantId) {
        ReentrantLock lock = tenantLocks.computeIfAbsent(tenantId,
                k -> new ReentrantLock());
        lock.lock();
        if (TransactionSynchronizationManager
                .isSynchronizationActive()) {
            TransactionSynchronizationManager
                    .registerSynchronization(
                            new TransactionSynchronization() {
                                @Override
                                public void afterCompletion(
                                        int status) {
                                    lock.unlock();
                                }
                            });
        }
        return lock;
    }

    private void unlockTenant(ReentrantLock lock) {
        if (!TransactionSynchronizationManager
                .isSynchronizationActive()) {
            lock.unlock();
        }
    }

    @Transactional
    public RoleView publish(String tenantId, String actor,
                            String roleKey) {
        ReentrantLock lock = lockTenant(tenantId);
        try {
            return doPublish(tenantId, actor, roleKey);
        } finally {
            unlockTenant(lock);
        }
    }

    private RoleView doPublish(String tenantId, String actor,
                               String roleKey) {
        RoleRow draft = store.findByStatus(tenantId, roleKey,
                RbacModels.STATUS_DRAFT)
                .orElseThrow(() -> RbacException.conflict(
                        "Vai trò không có bản nháp để phát hành"));
        guardLastAdmin(tenantId, roleKey, draft.definition(), null);
        Instant now = Instant.now();
        store.findByStatus(tenantId, roleKey,
                RbacModels.STATUS_PUBLISHED).ifPresent(published ->
                        store.updateStatus(tenantId, roleKey,
                                published.version(),
                                RbacModels.STATUS_RETIRED,
                                published.contentHash(),
                                published.publishedBy(),
                                published.publishedAt(), actor, now));
        String hash = contentHash(roleKey, draft.definition());
        store.updateStatus(tenantId, roleKey, draft.version(),
                RbacModels.STATUS_PUBLISHED, hash, actor, now, actor,
                now);
        return view(store.findRole(tenantId, roleKey, draft.version())
                .orElseThrow());
    }

    @Transactional
    public RoleView retire(String tenantId, String actor,
                           String roleKey) {
        ReentrantLock lock = lockTenant(tenantId);
        try {
            return doRetire(tenantId, actor, roleKey);
        } finally {
            unlockTenant(lock);
        }
    }

    private RoleView doRetire(String tenantId, String actor,
                              String roleKey) {
        RoleRow published = store.findByStatus(tenantId, roleKey,
                RbacModels.STATUS_PUBLISHED)
                .orElseThrow(() -> RbacException.conflict(
                        "Vai trò không có bản đang hiệu lực để thu hồi"));
        guardLastAdmin(tenantId, roleKey, null, null);
        Instant now = Instant.now();
        store.updateStatus(tenantId, roleKey, published.version(),
                RbacModels.STATUS_RETIRED, published.contentHash(),
                published.publishedBy(), published.publishedAt(), actor,
                now);
        return view(store.findRole(tenantId, roleKey,
                published.version()).orElseThrow());
    }

    @Transactional
    public void deleteDraft(String tenantId, String roleKey) {
        RoleRow draft = store.findByStatus(tenantId, roleKey,
                RbacModels.STATUS_DRAFT)
                .orElseThrow(() -> RbacException.conflict(
                        "Vai trò không có bản nháp để xoá"));
        store.deleteDraft(tenantId, roleKey, draft.version());
    }

    // ---- gán --------------------------------------------------------

    @Transactional(readOnly = true)
    public List<AssignmentView> listAssignments(String tenantId,
                                                String roleKey) {
        requireRoleExists(tenantId, roleKey);
        return store.listAssignments(tenantId, roleKey);
    }

    @Transactional
    public AssignmentView assign(String tenantId, String actor,
                                 String roleKey, String subjectType,
                                 String subjectId, Scope scope) {
        requireRoleExists(tenantId, roleKey);
        if (!RbacModels.SUBJECT_USER.equals(subjectType)
                && !RbacModels.SUBJECT_GROUP.equals(subjectType)) {
            throw RbacException.invalid(
                    "subjectType phải là user hoặc group");
        }
        String subject = requireText(subjectId, "subjectId");
        Scope normalizedScope = normalizeScope(scope);
        boolean duplicate = store.listAssignments(tenantId, roleKey)
                .stream().anyMatch(a -> a.subjectType().equals(subjectType)
                        && a.subjectId().equals(subject)
                        && a.scope().equals(normalizedScope));
        if (duplicate) {
            throw RbacException.conflict("Gán này đã tồn tại");
        }
        long id = store.insertAssignment(tenantId, roleKey, subjectType,
                subject, normalizedScope, actor, Instant.now());
        return store.listAssignments(tenantId, roleKey).stream()
                .filter(a -> a.id() == id).findFirst().orElseThrow();
    }

    @Transactional
    public void unassign(String tenantId, String roleKey,
                         long assignmentId) {
        ReentrantLock lock = lockTenant(tenantId);
        try {
            doUnassign(tenantId, roleKey, assignmentId);
        } finally {
            unlockTenant(lock);
        }
    }

    private void doUnassign(String tenantId, String roleKey,
                            long assignmentId) {
        requireRoleExists(tenantId, roleKey);
        AssignmentView target = store.listAssignments(tenantId, roleKey)
                .stream().filter(a -> a.id() == assignmentId)
                .findFirst().orElseThrow(RbacException::notFound);
        guardLastAdmin(tenantId, null, null, target.id());
        store.deleteAssignment(tenantId, roleKey, assignmentId);
    }

    // ---- nội bộ ------------------------------------------------------

    private List<EffectiveGrant> effectiveGrants(
            String tenantId, String userId, Set<String> groups,
            Map<String, RoleDefinition> definitionOverrides,
            Long excludedAssignmentId) {
        List<String> groupList = groups == null ? List.of()
                : groups.stream().filter(g -> g != null && !g.isBlank())
                        .toList();
        List<AssignmentView> assignments = userId == null
                ? store.listAllAssignments(tenantId)
                : store.listAssignmentsForSubjects(tenantId, userId,
                        groupList);
        Map<String, RoleDefinition> published = new TreeMap<>();
        for (RoleRow row : store.listRoles(tenantId)) {
            if (RbacModels.STATUS_PUBLISHED.equals(row.status())) {
                published.put(row.roleKey(), row.definition());
            }
        }
        if (definitionOverrides != null) {
            definitionOverrides.forEach((key, definition) -> {
                if (definition == null) {
                    published.remove(key);
                } else {
                    published.put(key, definition);
                }
            });
        }
        List<EffectiveGrant> grants = new ArrayList<>();
        for (AssignmentView assignment : assignments) {
            if (excludedAssignmentId != null
                    && assignment.id() == excludedAssignmentId) {
                continue;
            }
            RoleDefinition definition =
                    published.get(assignment.roleKey());
            if (definition == null || definition.grants() == null) {
                continue;
            }
            for (Grant grant : definition.grants()) {
                grants.add(new EffectiveGrant(grant,
                        assignment.roleKey(), assignment.subjectType(),
                        assignment.subjectId(), assignment.scope()));
            }
        }
        return grants;
    }

    /**
     * Tenant đang có ít nhất một chủ thể giữ
     * {@code identity:role:admin} ở scope tenant thì thay đổi mô
     * phỏng (publish định nghĩa mới / retire / bỏ gán) không được
     * làm mất chủ thể cuối cùng. Tenant chưa có admin RBAC nào
     * (bootstrap bằng group admin cũ) không bị chặn.
     */
    private void guardLastAdmin(String tenantId, String overrideRoleKey,
                                RoleDefinition overrideDefinition,
                                Long excludedAssignmentId) {
        // Guard áp khi tenant đã có gán admin (kể cả admin đó đang
        // bị deny qua group nên chưa hiệu lực): sau thay đổi phải
        // còn admin hiệu lực, xét cả deny qua group (QA D-04).
        // Tenant chưa có gán admin nào thì bootstrap group admin
        // cũ, không chặn.
        if (!hasAdminAssignment(tenantId, null, null)
                && !hasTenantAdmin(tenantId, null, null)) {
            return;
        }
        Map<String, RoleDefinition> overrides = overrideRoleKey == null
                ? null
                : new TreeMap<>(Map.of(overrideRoleKey,
                        overrideDefinition == null
                                ? new RoleDefinition("", "", List.of())
                                : overrideDefinition));
        if (overrides != null && overrideDefinition == null) {
            overrides.put(overrideRoleKey, null);
        }
        if (!hasTenantAdmin(tenantId, overrides, excludedAssignmentId)) {
            throw RbacException.lastAdmin();
        }
    }

    /** Có gán nào tới role chứa allow admin (dù chưa hiệu lực). */
    private boolean hasAdminAssignment(
            String tenantId,
            Map<String, RoleDefinition> definitionOverrides,
            Long excludedAssignmentId) {
        return effectiveGrants(tenantId, null, null,
                definitionOverrides, excludedAssignmentId).stream()
                .anyMatch(g -> !g.grant().denyEffect()
                        && RbacDecisionEngine.permissionMatches(
                                g.grant().permission(),
                                RbacModels.ADMIN_PERMISSION));
    }

    /**
     * Admin hiệu lực: xét từng chủ thể kèm mọi group mang deny
     * admin (trường hợp xấu nhất về membership, vì guard không
     * có dữ liệu user thuộc group nào) — admin còn lại mà có thể
     * bị deny qua group thì không tính là admin hiệu lực.
     */
    private boolean hasTenantAdmin(
            String tenantId,
            Map<String, RoleDefinition> definitionOverrides,
            Long excludedAssignmentId) {
        List<EffectiveGrant> all = effectiveGrants(tenantId, null,
                null, definitionOverrides, excludedAssignmentId);
        Set<String> denyGroups = new LinkedHashSet<>();
        for (EffectiveGrant grant : all) {
            if (grant.grant().denyEffect()
                    && RbacModels.SUBJECT_GROUP.equals(
                            grant.subjectType())
                    && RbacDecisionEngine.permissionMatches(
                            grant.grant().permission(),
                            RbacModels.ADMIN_PERMISSION)) {
                denyGroups.add(grant.subjectId());
            }
        }
        Set<String> subjects = new LinkedHashSet<>();
        for (EffectiveGrant grant : all) {
            subjects.add(grant.subjectType() + ":"
                    + grant.subjectId());
        }
        List<com.example.spike.security.api.RbacModels.Scope> path =
                List.of(new com.example.spike.security.api.RbacModels
                        .Scope("surface", "hub"));
        for (String subject : subjects) {
            String[] parts = subject.split(":", 2);
            List<EffectiveGrant> grants = all.stream()
                    .filter(g -> (g.subjectType().equals(parts[0])
                            && g.subjectId().equals(parts[1]))
                            || RbacModels.SUBJECT_GROUP.equals(
                                    g.subjectType())
                                    && denyGroups.contains(
                                            g.subjectId()))
                    .toList();
            if (engine.decide(grants, RbacModels.ADMIN_PERMISSION,
                    path).allowed()) {
                return true;
            }
        }
        return false;
    }

    private RoleDefinition normalize(RoleDefinition definition) {
        if (definition == null) {
            throw RbacException.invalid("Thiếu định nghĩa vai trò");
        }
        String displayName = requireText(definition.displayName(),
                "displayName");
        String description = definition.description() == null ? ""
                : definition.description().trim();
        if (description.length() > MAX_TEXT) {
            throw RbacException.invalid("description quá dài");
        }
        List<Grant> grants = definition.grants() == null ? List.of()
                : definition.grants();
        if (grants.size() > MAX_GRANTS) {
            throw RbacException.invalid("Quá nhiều grant");
        }
        Set<Grant> unique = new LinkedHashSet<>();
        for (Grant grant : grants) {
            unique.add(normalizeGrant(grant));
        }
        List<Grant> sorted = unique.stream()
                .sorted(Comparator.comparing(Grant::permission)
                        .thenComparing(Grant::effect)
                        .thenComparing(g -> g.scope().type())
                        .thenComparing(g -> g.scope().key()))
                .toList();
        return new RoleDefinition(displayName, description, sorted,
                null);
    }

    private Grant normalizeGrant(Grant grant) {
        if (grant == null || !registry.isGrantablePattern(
                grant.permission())) {
            throw RbacException.invalid(
                    "permission chưa đăng ký hoặc sai định dạng: "
                            + (grant == null ? "" : grant.permission()));
        }
        if (!RbacModels.EFFECT_ALLOW.equals(grant.effect())
                && !RbacModels.EFFECT_DENY.equals(grant.effect())) {
            throw RbacException.invalid(
                    "effect phải là allow hoặc deny");
        }
        return new Grant(grant.permission(), grant.effect(),
                normalizeScope(grant.scope()));
    }

    static Scope normalizeScope(Scope scope) {
        if (scope == null) {
            return Scope.tenant();
        }
        String rawType = scope.type() == null ? ""
                : scope.type().trim();
        String rawKey = scope.key() == null ? ""
                : scope.key().trim();
        // Scope malformed không được nới thành tenant (QA D-06):
        // ý định thu hẹp kèm key mà type rỗng/tenant là lỗi 400,
        // không phải cấp toàn tenant lặng lẽ.
        if (rawType.isEmpty() && !rawKey.isEmpty()) {
            throw RbacException.invalid(
                    "scope.type bắt buộc khi có scope.key");
        }
        if (RbacModels.SCOPE_TENANT.equals(rawType)
                && !rawKey.isEmpty()) {
            throw RbacException.invalid(
                    "scope tenant không kèm scope.key");
        }
        if (rawType.isEmpty() || scope.tenantScope()) {
            return Scope.tenant();
        }
        String type = scope.type().trim();
        if (!SCOPE_TYPE.matcher(type).matches()) {
            throw RbacException.invalid("scope.type sai định dạng");
        }
        String key = scope.key() == null ? "" : scope.key().trim();
        if (key.isEmpty() || key.length() > MAX_TEXT) {
            throw RbacException.invalid(
                    "scope.key bắt buộc với scope hẹp hơn tenant");
        }
        return new Scope(type, key);
    }

    private void requireRoleKey(String roleKey) {
        if (roleKey == null || !ROLE_KEY.matcher(roleKey).matches()) {
            throw RbacException.invalid(
                    "roleKey phải là chữ thường, số và dấu gạch ngang");
        }
    }

    private void requireRoleExists(String tenantId, String roleKey) {
        requireRoleKey(roleKey);
        if (store.maxVersion(tenantId, roleKey) == 0) {
            throw RbacException.notFound();
        }
    }

    private static String requireText(String value, String field) {
        if (value == null || value.isBlank()
                || value.trim().length() > MAX_TEXT) {
            throw RbacException.invalid(field + " bắt buộc");
        }
        return value.trim();
    }

    private RoleView view(RoleRow row) {
        return new RoleView(row.tenantId(), row.roleKey(), row.version(),
                row.status(), row.contentHash(), row.definition(),
                row.createdBy(), row.updatedBy(), row.publishedBy(),
                row.createdAt(), row.updatedAt(), row.publishedAt());
    }

    private static Decision deny(String permission, String reason) {
        return new Decision(false, permission, reason, null, null, null,
                null, -1, List.of("Deny fail-closed: " + reason));
    }

    /** Hash đóng băng nội dung publish, trên dạng chuẩn đã sắp xếp. */
    static String contentHash(String roleKey,
                              RoleDefinition definition) {
        StringBuilder canonical = new StringBuilder(roleKey).append('\n')
                .append(definition.displayName()).append('\n')
                .append(definition.description() == null ? ""
                        : definition.description());
        for (Grant grant : definition.grants()) {
            canonical.append('\n').append(grant.permission()).append('|')
                    .append(grant.effect()).append('|')
                    .append(grant.scope().type()).append('|')
                    .append(grant.scope().key());
        }
        try {
            return HexFormat.of().formatHex(MessageDigest
                    .getInstance("SHA-256").digest(canonical.toString()
                            .getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
