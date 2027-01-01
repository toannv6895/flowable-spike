package com.example.spike.security.application;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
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
import org.springframework.beans.factory.annotation.Autowired;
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
import com.example.spike.audit.api.AuditDefaults;
import com.example.spike.audit.api.AuditTrail;
import com.example.spike.identity.api.CanonicalMembership;
import com.example.spike.org.api.OrgDirectory;
import com.example.spike.security.application.RbacStore.PendingSubjectGrantView;
import com.example.spike.security.api.RbacModels.PermissionDef;
import com.example.spike.security.api.RbacModels.PublishApprovalView;
import com.example.spike.security.api.RbacModels.PublishOutcome;
import com.example.spike.security.api.RbacModels.RoleDefinition;
import com.example.spike.security.api.RbacModels.RoleView;
import com.example.spike.security.api.RbacModels.Scope;
import com.example.spike.security.api.RbacModels.ShadowDecisionView;
import com.example.spike.security.api.RbacModels.ShadowResult;
import com.example.spike.security.api.RbacModels.SodRuleView;
import com.example.spike.security.application.RbacStore.RoleRow;
import com.example.spike.security.domain.RbacDecisionEngine;
import com.example.spike.security.domain.RbacDecisionEngine.EffectiveGrant;

/**
 * Use-case RBAC nền: vòng đời role draft/publish/retire đóng băng
 * hash, gán user/group, quyết định + mô phỏng qua cùng một
 * engine, shadow differential mặc định không phá enforce hiện
 * tại, và guard quản trị viên cuối cùng của tenant.
 *
 * <p>Lát 2 cứng hoá: SoD tĩnh (cặp role xung đột theo tenant, kiểm
 * lúc gán + lúc publish + lúc tạo quy tắc), SoD động (cấm tự gán
 * role nhạy cảm cho mình, cấm tự duyệt publish/tự duyệt hành động
 * nhạy cảm của mình qua {@link #decideSensitive}), duyệt hai người
 * khi publish chạm permission nhạy cảm/admin, gán trực tiếp user
 * bắt buộc lý do + hạn dùng (hết hạn = không còn hiệu lực).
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
    /** Hạn tối đa của một lần gán trực tiếp user (own-decision). */
    static final Duration MAX_DIRECT_ASSIGNMENT = Duration.ofDays(366);
    /** Cửa sổ duyệt hai người cho một yêu cầu publish nhạy cảm. */
    static final Duration APPROVAL_WINDOW = Duration.ofHours(72);

    private final RbacStore store;
    private final PermissionRegistry registry;
    private final RbacDecisionEngine engine = new RbacDecisionEngine();
    private final boolean shadowEnabled;
    private CanonicalMembership membership;
    private OrgDirectory orgDirectory;
    /** Chống audit spam claim lạ: tenant\0user\0ignored -> mốc. */
    private final java.util.concurrent.ConcurrentHashMap<String,
            Long> ignoredClaimAuditAt =
            new java.util.concurrent.ConcurrentHashMap<>();
    private final KnownSubjectGuard subjectGuard =
            new KnownSubjectGuard();
    private AuditTrail auditTrail;
    private RbacSystemRoleSeeder seeder;

    /**
     * Khoá theo tenant quanh guard + ghi (D-04 race): hai thao tác
     * đồng thời bỏ gán/publish/retire không được cùng qua guard
     * admin cuối/SoD. Khoá JVM này đi cùng khoá hàng DB trong
     * transaction ({@code RbacStore.lockTenant}) cho đa node.
     */
    private static final java.util.concurrent.ConcurrentHashMap<
            String, java.util.concurrent.locks.ReentrantLock>
            TENANT_LOCKS = new java.util.concurrent
                    .ConcurrentHashMap<>();

    /**
     * Membership chuẩn từ identity (tuỳ chọn như StepUpGuard ở các
     * controller): có mặt thì SoD tĩnh xét cả role giữ qua group;
     * vắng mặt thì chỉ xét gán trực tiếp + cùng group (không mở
     * thêm quyền, chỉ hẹp phạm vi phát hiện xung đột).
     */
    @Autowired
    public void setMembership(CanonicalMembership membership) {
        this.membership = membership;
        subjectGuard.setMembership(membership);
    }

    /**
     * Directory org (tuỳ chọn): có mặt thì gán trực tiếp user phải
     * là hồ sơ org tồn tại + active, không gán cho user ma (D-09).
     */
    @Autowired
    public void setOrgDirectory(OrgDirectory orgDirectory) {
        this.orgDirectory = orgDirectory;
        subjectGuard.setOrgDirectory(orgDirectory);
    }

    /**
     * Audit thống nhất (tuỳ chọn ở unit test, luôn có trong app):
     * mọi thao tác quản trị RBAC để lại hàng AUTHORITY (D-07).
     */
    @Autowired(required = false)
    void setAuditTrail(AuditTrail auditTrail) {
        this.auditTrail = auditTrail;
    }

    @Autowired(required = false)
    void setSeeder(RbacSystemRoleSeeder seeder) {
        this.seeder = seeder;
    }

    @Override
    public void ensureSeeded(String tenantId) {
        if (seeder != null && tenantId != null
                && !tenantId.isBlank()) {
            seeder.ensureSeeded(tenantId.trim());
        }
    }

    private <T> T withTenantLock(String tenantId,
                                 java.util.function.Supplier<T> body) {
        var lock = TENANT_LOCKS.computeIfAbsent(tenantId,
                key -> new java.util.concurrent.locks
                        .ReentrantLock());
        lock.lock();
        boolean deferUnlock = TransactionSynchronizationManager
                .isSynchronizationActive();
        if (deferUnlock) {
            // Giu khoa qua commit (QA D-04 race): mo o
            // afterCompletion, khong mo ngay khi body xong trong
            // transaction chua commit.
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
        try {
            store.lockTenant(tenantId);
            return body.get();
        } finally {
            if (!deferUnlock) {
                lock.unlock();
            }
        }
    }

    private void audit(String tenantId, String actor, String action,
                       String resourceId, String outcome,
                       String detail) {
        if (auditTrail == null) {
            return;
        }
        try {
            auditTrail.recordInCallerTransaction(
                    AuditTrail.AuditEvent.user(tenantId,
                            AuditDefaults.AUTHORITY, action, actor,
                            "rbacRole", resourceId, outcome, detail)
                            .withContext(AuditTrail.Context.of(
                                    "security", "hub/roles")
                                    .withSensitive(true)));
        } catch (RuntimeException e) {
            LOG.warn("RBAC audit failed tenant={} action={}",
                    tenantId, action, e);
        }
    }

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

    /**
     * Decide không giao canonical — chỉ để preview-claims hiện
     * chênh lệch nếu tin nguyên chuỗi claim. Enforce thật
     * luôn qua {@link #decide} (giao canonical).
     */
    Decision decideRawClaims(String tenantId, String userId,
                             Set<String> groups, String permission,
                             List<Scope> scopePath) {
        if (tenantId == null || tenantId.isBlank() || userId == null
                || userId.isBlank()
                || !registry.isRegistered(permission)) {
            return deny(permission, "empty-identity");
        }
        return engine.decide(effectiveGrants(tenantId, userId,
                groups, null, null, false), permission, scopePath);
    }

    /** Mô phỏng dùng chính engine quyết định, không logic riêng. */
    public Decision simulate(String tenantId, String userId,
                             Set<String> groups, String permission,
                             List<Scope> scopePath) {
        return decide(tenantId, userId, groups, permission, scopePath);
    }

    @Override
    public boolean isSensitive(String permission) {
        return registry.isSensitive(permission);
    }

    /**
     * SoD động cho hành động nhạy cảm có phía đối tác: người thực
     * hiện trùng người tạo/yêu cầu thì deny kể cả khi role cho
     * phép; permission không nhạy cảm đi đường quyết định thường.
     */
    @Override
    public Decision decideSensitive(String tenantId, String userId,
                                    Set<String> groups,
                                    String permission,
                                    List<Scope> scopePath,
                                    String counterpartUserId) {
        if (registry.isSensitive(permission) && userId != null
                && userId.equals(counterpartUserId)) {
            return deny(permission, "sod-dynamic-self-approval");
        }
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

    /**
     * Grant hiệu lực của một persona mô phỏng (P1): gán thật của
     * user/group giả định (không giao canonical — persona là giả
     * định admin-only, đã audit ở tầng gọi) cộng grant của các
     * role nêu tên (chỉ bản published) thu hẹp theo scope
     * persona. Không dùng cho enforce thật.
     */
    private List<EffectiveGrant> personaGrants(String tenantId,
                                               String userId,
                                               Set<String> groups,
                                               List<String> roleKeys,
                                               Scope personaScope) {
        List<EffectiveGrant> grants = new ArrayList<>(
                effectiveGrants(tenantId, userId, groups, null, null,
                        false));
        if (roleKeys == null || roleKeys.isEmpty()) {
            return grants;
        }
        Map<String, RoleDefinition> published = new TreeMap<>();
        for (RoleRow row : store.listRoles(tenantId)) {
            if (RbacModels.STATUS_PUBLISHED.equals(row.status())) {
                published.put(row.roleKey(), row.definition());
            }
        }
        Scope assignmentScope = personaScope == null
                ? Scope.tenant() : personaScope;
        for (String roleKey : roleKeys) {
            RoleDefinition definition = published.get(roleKey);
            if (definition == null || definition.grants() == null) {
                continue;
            }
            for (Grant grant : definition.grants()) {
                grants.add(new EffectiveGrant(grant, roleKey,
                        "persona", roleKey, assignmentScope));
            }
        }
        return grants;
    }

    /** Permission hiệu lực của persona trên đường scope cho trước. */
    @Transactional(readOnly = true)
    public List<String> personaEffectivePermissions(
            String tenantId, String userId, Set<String> groups,
            List<String> roleKeys, Scope personaScope,
            List<Scope> scopePath) {
        List<EffectiveGrant> grants = personaGrants(tenantId, userId,
                groups, roleKeys, personaScope);
        return registry.permissions().stream()
                .map(PermissionDef::key)
                .filter(key -> engine.decide(grants, key, scopePath)
                        .allowed())
                .toList();
    }

    /** Quyết định mô phỏng cho persona, cùng engine enforce. */
    @Transactional(readOnly = true)
    public Decision personaDecide(String tenantId, String userId,
                                  Set<String> groups,
                                  List<String> roleKeys,
                                  Scope personaScope,
                                  String permission,
                                  List<Scope> scopePath) {
        if (!registry.isRegistered(permission)) {
            return deny(permission, "unknown-permission");
        }
        return engine.decide(personaGrants(tenantId, userId, groups,
                roleKeys, personaScope), permission, scopePath);
    }

    /** Role nêu tên có bản published trong tenant hay không. */
    @Transactional(readOnly = true)
    public boolean hasPublishedRole(String tenantId, String roleKey) {
        return store.findByStatus(tenantId, roleKey,
                RbacModels.STATUS_PUBLISHED).isPresent();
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

    /**
     * Danh sách role hiển thị bản published đang hiệu lực (D-09:
     * draft mới hơn không che bản published mà engine đang dùng);
     * chưa publish lần nào thì hiện bản mới nhất.
     */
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
        return saveDraft(tenantId, actor, roleKey, definition, null);
    }

    /**
     * Lưu draft kèm chống lost-update (D-09): {@code expectedVersion}
     * là version client đang dựa vào (draft hiện tại, hoặc bản
     * published khi tạo draft mới, hoặc 0 khi role chưa tồn tại);
     * lệch thì 409 thay vì đè lặng lẽ bản của admin khác. Null =
     * không kiểm (caller nội bộ cũ).
     */
    @Transactional
    public RoleView saveDraft(String tenantId, String actor,
                              String roleKey,
                              RoleDefinition definition,
                              Integer expectedVersion) {
        requireRoleKey(roleKey);
        Integer expected = expectedVersion != null ? expectedVersion
                : definition == null ? null
                        : definition.expectedVersion();
        if (expected != null) {
            int base = store.findByStatus(tenantId, roleKey,
                            RbacModels.STATUS_DRAFT)
                    .map(RoleRow::version)
                    .orElseGet(() -> store.maxVersion(tenantId,
                            roleKey));
            if (expected != base) {
                throw RbacException.conflict(
                        "Vai trò đã thay đổi (version hiện tại "
                                + base + "), tải lại trước khi lưu");
            }
        }
        RoleDefinition normalized = normalize(definition);
        Instant now = Instant.now();
        var draft = store.findByStatus(tenantId, roleKey,
                RbacModels.STATUS_DRAFT);
        if (draft.isPresent()) {
            store.updateDraft(tenantId, roleKey, draft.get().version(),
                    normalized, actor, now);
            // Nội dung draft đã đổi: yêu cầu duyệt hai người đang
            // chờ trên hash cũ hết hiệu lực, phải yêu cầu lại.
            store.supersedePublishApprovals(tenantId, roleKey, now);
            store.supersedePendingSubjectGrants(tenantId, roleKey,
                    now);
            audit(tenantId, actor, "rbac-role.update", roleKey,
                    AuditDefaults.SUCCESS,
                    "draft v" + draft.get().version());
            return view(store.findRole(tenantId, roleKey,
                    draft.get().version()).orElseThrow());
        }
        int version = store.maxVersion(tenantId, roleKey) + 1;
        RoleRow row = new RoleRow(tenantId, roleKey, version,
                RbacModels.STATUS_DRAFT, null, normalized, actor, actor,
                null, now, now, null);
        store.insertRole(row);
        audit(tenantId, actor, "rbac-role.create", roleKey,
                AuditDefaults.SUCCESS, "draft v" + version);
        return view(row);
    }

    /**
     * Publish draft. Draft chạm permission nhạy cảm/admin không
     * publish ngay: tạo (hoặc trả lại) yêu cầu duyệt hai người và
     * chỉ publish khi người thứ hai — khác người yêu cầu và khác
     * người sửa draft — duyệt qua {@link #approvePublish}.
     */
    @Transactional
    public PublishOutcome publish(String tenantId, String actor,
                                  String roleKey) {
        return publish(tenantId, actor, roleKey, false);
    }

    /**
     * Publish với yêu cầu duyệt MỚI luôn (cổng approval-binding):
     * tập gán chủ thể chờ duyệt đóng băng theo approval này,
     * không gắn thêm subject vào approval đang chờ của yêu cầu
     * trước (piggyback). Grant gửi sau tạo approval riêng và
     * được duyệt riêng.
     */
    @Transactional
    public PublishOutcome publishFreshApproval(String tenantId,
                                               String actor,
                                               String roleKey) {
        return publish(tenantId, actor, roleKey, true);
    }

    private PublishOutcome publish(String tenantId, String actor,
                                   String roleKey,
                                   boolean freshApproval) {
        RoleRow draft = store.findByStatus(tenantId, roleKey,
                RbacModels.STATUS_DRAFT)
                .orElseThrow(() -> RbacException.conflict(
                        "Vai trò không có bản nháp để phát hành"));
        if (!sensitiveDefinition(draft.definition())) {
            return new PublishOutcome(true,
                    publishDraft(tenantId, actor, roleKey, draft),
                    null);
        }
        String hash = contentHash(roleKey, draft.definition());
        Instant now = Instant.now();
        if (!freshApproval) {
        for (PublishApprovalView pending : store
                .listPublishApprovals(tenantId,
                        RbacModels.APPROVAL_PENDING)) {
            if (pending.roleKey().equals(roleKey)
                    && pending.draftVersion() == draft.version()
                    && hash.equals(pending.contentHash())
                    && pending.expiresAt().isAfter(now)) {
                return new PublishOutcome(false, null, pending);
            }
        }
        }
        long id = store.insertPublishApproval(tenantId, roleKey,
                draft.version(), hash, actor, now,
                now.plus(APPROVAL_WINDOW));
        audit(tenantId, actor, "rbac-role.approve", roleKey,
                AuditDefaults.SUCCESS,
                "publish approval requested id=" + id
                        + " draft v" + draft.version());
        return new PublishOutcome(false, null,
                store.findPublishApproval(tenantId, id)
                        .orElseThrow());
    }

    @Transactional(readOnly = true)
    public List<PublishApprovalView> listPublishApprovals(
            String tenantId, String status) {
        return store.listPublishApprovals(tenantId, status);
    }

    /**
     * Người thứ hai duyệt publish nhạy cảm. SoD động: người duyệt
     * phải khác người yêu cầu và khác người sửa draft gần nhất;
     * draft đã đổi nội dung hoặc yêu cầu quá hạn thì 409, không
     * publish trên nội dung chưa được duyệt.
     */
    @Transactional
    public RoleView approvePublish(String tenantId, String approver,
                                   long approvalId) {
        PublishApprovalView approval = pendingApproval(tenantId,
                approvalId);
        var draftOpt = store.findByStatus(tenantId,
                approval.roleKey(), RbacModels.STATUS_DRAFT);
        if (draftOpt.isEmpty()) {
            // Approval đóng băng tập grant riêng, duyệt sau khi
            // approval trước đã publish đúng nội dung hash này:
            // vẫn áp đúng tập grant của approval này.
            var published = store.findByStatus(tenantId,
                    approval.roleKey(),
                    RbacModels.STATUS_PUBLISHED);
            if (published.isEmpty()
                    || !approval.contentHash().equals(contentHash(
                            approval.roleKey(),
                            published.get().definition()))) {
                throw RbacException.conflict(
                        "Bản nháp đã thay đổi, yêu cầu duyệt hết "
                                + "hiệu lực");
            }
            if (approver == null
                    || approver.equals(approval.requestedBy())) {
                audit(tenantId, approver, "rbac-role.approve",
                        approval.roleKey(), AuditDefaults.DENIED,
                        "self-approval blocked id=" + approvalId);
                throw RbacException.sodDynamic(
                        "Người duyệt phải khác người yêu cầu");
            }
            claimApproval(tenantId, approvalId, approver);
            audit(tenantId, approver, "rbac-role.approve",
                    approval.roleKey(), AuditDefaults.SUCCESS,
                    "publish approved id=" + approvalId
                            + " requestedBy="
                            + approval.requestedBy()
                            + " alreadyPublished=true");
            applyPendingSubjectGrants(tenantId, approver,
                    approvalId);
            return view(published.get());
        }
        RoleRow draft = draftOpt.get();
        if (draft.version() != approval.draftVersion()
                || !approval.contentHash().equals(contentHash(
                        approval.roleKey(), draft.definition()))) {
            store.supersedePublishApprovals(tenantId,
                    approval.roleKey(), Instant.now());
            store.supersedePendingSubjectGrants(tenantId,
                    approval.roleKey(), Instant.now());
            throw RbacException.conflict(
                    "Bản nháp đã thay đổi, yêu cầu duyệt hết hiệu lực");
        }
        if (approver == null || approver.equals(approval.requestedBy())
                || approver.equals(draft.updatedBy())) {
            audit(tenantId, approver, "rbac-role.approve",
                    approval.roleKey(), AuditDefaults.DENIED,
                    "self-approval blocked id=" + approvalId);
            throw RbacException.sodDynamic(
                    "Người duyệt phải khác người yêu cầu và người "
                            + "sửa bản nháp");
        }
        claimApproval(tenantId, approvalId, approver);
        RoleView published = publishDraft(tenantId, approver,
                approval.roleKey(), draft);
        audit(tenantId, approver, "rbac-role.approve",
                approval.roleKey(), AuditDefaults.SUCCESS,
                "publish approved id=" + approvalId + " requestedBy="
                        + approval.requestedBy());
        // Lát matrix: gán chủ thể chờ theo yêu cầu duyệt này tự
        // áp dụng ngay, không bắt gửi lại subjectChange.
        applyPendingSubjectGrants(tenantId, approver, approvalId);
        return published;
    }

    /**
     * Chiếm approval nguyên tử pending -> approved: hai approver
     * đồng thời chỉ một người thắng, người còn lại 409 (approval
     * dùng một lần, kể cả khi cùng approver gửi hai request).
     */
    private void claimApproval(String tenantId, long approvalId,
                               String approver) {
        boolean claimed = store.decidePublishApproval(tenantId,
                approvalId, RbacModels.APPROVAL_APPROVED, approver,
                null, Instant.now());
        if (!claimed) {
            throw RbacException.conflict(
                    "Yêu cầu duyệt đã được xử lý");
        }
    }

    /** Gán chủ thể chờ duyệt hai người của tenant (lát matrix). */
    @Transactional(readOnly = true)
    public List<PendingSubjectGrantView> listPendingSubjectGrants(
                    String tenantId, String status) {
        return store.listPendingSubjectGrants(tenantId, status);
    }

    /**
     * Áp gán chờ duyệt sau khi publish được duyệt. Từng gán độc
     * lập: hết hạn dùng thì expired; chủ thể trùng người duyệt
     * hoặc người yêu cầu gán thì blocked (SoD động — người duyệt
     * không tự cấp cho mình, người yêu cầu thứ hai gắn vào cùng
     * yêu cầu duyệt không tự duyệt gán của mình); xung đột SoD
     * tĩnh/chủ thể không còn tồn tại cũng blocked kèm audit,
     * không làm hỏng publish đã duyệt.
     */
    private void applyPendingSubjectGrants(String tenantId,
                                           String approver,
                                           long approvalId) {
        Instant now = Instant.now();
        var grants = store.listPendingSubjectGrantsForApproval(
                tenantId, approvalId).stream()
                .filter(grant -> RbacStore.PENDING_GRANT_PENDING
                        .equals(grant.status())).toList();
        // Đóng băng tập grant: hash từng payload + hash tập phải
        // khớp đúng lúc tạo yêu cầu; grant gắn thêm/sửa payload
        // (subject/reason/expiry/requester) làm lệch hash và bị
        // blocked toàn tập, không áp một phần.
        boolean frozen = grants.stream().allMatch(grant ->
                grant.payloadHash() != null
                        && grant.payloadHash().equals(
                                PendingGrantHash.payloadHash(
                                        tenantId, approvalId,
                                        grant.permission(),
                                        grant.roleKey(),
                                        grant.subjectType(),
                                        grant.subjectId(),
                                        grant.effect(),
                                        grant.scopeType(),
                                        grant.scopeKey(),
                                        grant.reason(),
                                        grant.expiresAt(),
                                        grant.requestedBy())));
        String setHash = PendingGrantHash.setHash(grants.stream()
                .map(grant -> grant.payloadHash() == null ? ""
                        : grant.payloadHash()).toList());
        if (frozen && !grants.isEmpty()) {
            frozen = grants.stream().allMatch(grant ->
                    setHash.equals(grant.setHash()));
        }
        if (!frozen) {
            for (var grant : grants) {
                store.decidePendingSubjectGrant(tenantId,
                        grant.id(),
                        RbacStore.PENDING_GRANT_BLOCKED, null,
                        approver, "payload-hash-mismatch", now);
                audit(tenantId, approver, "rbac-role.approve",
                        grant.roleKey(), AuditDefaults.DENIED,
                        "pending subject grant blocked "
                                + "payload-hash-mismatch id="
                                + grant.id() + " subject="
                                + grant.subjectType() + ":"
                                + grant.subjectId()
                                + " payloadHash="
                                + grant.payloadHash()
                                + " setHash=" + grant.setHash()
                                + " requestedBy="
                                + grant.requestedBy());
            }
            return;
        }
        for (var grant : grants) {
            if (!RbacStore.PENDING_GRANT_PENDING
                    .equals(grant.status())) {
                continue;
            }
            if (grant.expiresAt() != null
                    && !grant.expiresAt().isAfter(now)) {
                store.decidePendingSubjectGrant(tenantId, grant.id(),
                        RbacStore.PENDING_GRANT_EXPIRED, null,
                        approver, "grant expiry passed", now);
                audit(tenantId, approver, "rbac-role.approve",
                        grant.roleKey(), AuditDefaults.DENIED,
                        "pending subject grant expired id="
                                + grant.id() + " subject="
                                + grant.subjectType() + ":"
                                + grant.subjectId());
                continue;
            }
            boolean selfGrant = approver != null
                    && (approver.equals(grant.requestedBy())
                            || RbacModels.SUBJECT_USER
                                    .equals(grant.subjectType())
                                    && approver.equals(
                                            grant.subjectId())
                            || RbacModels.SUBJECT_GROUP
                                    .equals(grant.subjectType())
                                    && membership != null
                                    && membership.groupsForUser(
                                            tenantId, approver)
                                            .contains(
                                                    grant.subjectId()));
            if (selfGrant) {
                store.decidePendingSubjectGrant(tenantId, grant.id(),
                        RbacStore.PENDING_GRANT_BLOCKED, null,
                        approver, "sod-dynamic-self-approval", now);
                audit(tenantId, approver, "rbac-role.approve",
                        grant.roleKey(), AuditDefaults.DENIED,
                        "pending subject grant blocked sod id="
                                + grant.id() + " subject="
                                + grant.subjectType() + ":"
                                + grant.subjectId()
                                + " requestedBy="
                                + grant.requestedBy());
                continue;
            }
            var existing = store.listAssignments(tenantId,
                    grant.roleKey()).stream()
                    .filter(a -> a.subjectType()
                            .equals(grant.subjectType())
                            && a.subjectId().equals(grant.subjectId())
                            && a.scope().tenantScope()
                            && a.activeAt(now))
                    .findFirst();
            if (existing.isPresent()) {
                store.decidePendingSubjectGrant(tenantId, grant.id(),
                        RbacStore.PENDING_GRANT_APPLIED,
                        existing.get().id(), approver,
                        "already assigned", now);
                continue;
            }
            try {
                AssignmentView assigned = assignApproved(tenantId,
                        approver, Set.of(), grant.roleKey(),
                        grant.subjectType(), grant.subjectId(),
                        new Scope(grant.scopeType() == null
                                ? "tenant" : grant.scopeType(),
                                grant.scopeKey()),
                        grant.expiresAt(), grant.reason());
                store.decidePendingSubjectGrant(tenantId, grant.id(),
                        RbacStore.PENDING_GRANT_APPLIED,
                        assigned.id(), approver,
                        "approved by second person", Instant.now());
                audit(tenantId, approver, "rbac-role.approve",
                        grant.roleKey(), AuditDefaults.SUCCESS,
                        "pending subject grant applied id="
                                + grant.id() + " subject="
                                + grant.subjectType() + ":"
                                + grant.subjectId()
                                + " permission=" + grant.permission()
                                + " requestedBy="
                                + grant.requestedBy()
                                + " approver=" + approver
                                + " payloadHash="
                                + grant.payloadHash()
                                + " setHash=" + grant.setHash()
                                + " expiresAt=" + grant.expiresAt()
                                + " reason=" + grant.reason()
                                + " assignment=" + assigned.id());
            } catch (RbacException e) {
                store.decidePendingSubjectGrant(tenantId, grant.id(),
                        RbacStore.PENDING_GRANT_BLOCKED, null,
                        approver, e.getErrorCode(), Instant.now());
                audit(tenantId, approver, "rbac-role.approve",
                        grant.roleKey(), AuditDefaults.DENIED,
                        "pending subject grant blocked id="
                                + grant.id() + " subject="
                                + grant.subjectType() + ":"
                                + grant.subjectId() + " error="
                                + e.getErrorCode());
            }
        }
    }

    /** Từ chối (hoặc người yêu cầu tự huỷ) yêu cầu duyệt publish. */
    @Transactional
    public PublishApprovalView rejectPublish(String tenantId,
                                             String actor,
                                             long approvalId,
                                             String reason) {
        String normalized = reason == null ? "" : reason.trim();
        if (normalized.isBlank()) {
            throw RbacException.invalid(
                    "Lý do từ chối duyệt là bắt buộc");
        }
        if (normalized.length() > MAX_TEXT) {
            throw RbacException.invalid("Lý do từ chối quá dài");
        }
        pendingApproval(tenantId, approvalId);
        boolean claimed = store.decidePublishApproval(tenantId,
                approvalId, RbacModels.APPROVAL_REJECTED, actor,
                normalized, Instant.now());
        if (!claimed) {
            throw RbacException.conflict(
                    "Yêu cầu duyệt đã được xử lý");
        }
        store.decidePendingSubjectGrantsForApproval(tenantId,
                approvalId, RbacStore.PENDING_GRANT_REJECTED, actor,
                normalized, Instant.now());
        audit(tenantId, actor, "rbac-role.reject", null,
                AuditDefaults.SUCCESS,
                "publish rejected id=" + approvalId
                        + " reason=" + normalized);
        return store.findPublishApproval(tenantId, approvalId)
                .orElseThrow();
    }

    private PublishApprovalView pendingApproval(String tenantId,
                                                long approvalId) {
        PublishApprovalView approval = store
                .findPublishApproval(tenantId, approvalId)
                .orElseThrow(RbacException::notFound);
        if (!RbacModels.APPROVAL_PENDING.equals(approval.status())) {
            throw RbacException.conflict(
                    "Yêu cầu duyệt đã được xử lý");
        }
        if (!approval.expiresAt().isAfter(Instant.now())) {
            store.decidePublishApproval(tenantId, approvalId,
                    RbacModels.APPROVAL_SUPERSEDED, null,
                    "expired", Instant.now());
            store.decidePendingSubjectGrantsForApproval(tenantId,
                    approvalId, RbacStore.PENDING_GRANT_EXPIRED,
                    null, "approval expired", Instant.now());
            throw RbacException.conflict(
                    "Yêu cầu duyệt đã quá hạn, hãy yêu cầu lại");
        }
        return approval;
    }

    private RoleView publishDraft(String tenantId, String actor,
                                  String roleKey, RoleRow draft) {
        return withTenantLock(tenantId,
                () -> publishDraftLocked(tenantId, actor, roleKey,
                        draft));
    }

    private RoleView publishDraftLocked(String tenantId, String actor,
                                        String roleKey,
                                        RoleRow draft) {
        guardLastAdmin(tenantId, roleKey, draft.definition(), null);
        guardSodOnPublish(tenantId, roleKey);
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
        audit(tenantId, actor, "rbac-role.role-change", roleKey,
                AuditDefaults.SUCCESS,
                "published v" + draft.version() + " hash=" + hash);
        return view(store.findRole(tenantId, roleKey, draft.version())
                .orElseThrow());
    }

    @Transactional
    public RoleView retire(String tenantId, String actor,
                           String roleKey) {
        return withTenantLock(tenantId, () -> {
            RoleRow published = store.findByStatus(tenantId, roleKey,
                    RbacModels.STATUS_PUBLISHED)
                    .orElseThrow(() -> RbacException.conflict(
                            "Vai trò không có bản đang hiệu lực để "
                                    + "thu hồi"));
            guardLastAdmin(tenantId, roleKey, null, null);
            Instant now = Instant.now();
            store.updateStatus(tenantId, roleKey, published.version(),
                    RbacModels.STATUS_RETIRED, published.contentHash(),
                    published.publishedBy(), published.publishedAt(),
                    actor, now);
            audit(tenantId, actor, "rbac-role.role-change", roleKey,
                    AuditDefaults.SUCCESS,
                    "retired v" + published.version());
            return view(store.findRole(tenantId, roleKey,
                    published.version()).orElseThrow());
        });
    }

    @Transactional
    public void deleteDraft(String tenantId, String roleKey) {
        deleteDraft(tenantId, null, roleKey);
    }

    @Transactional
    public void deleteDraft(String tenantId, String actor,
                            String roleKey) {
        RoleRow draft = store.findByStatus(tenantId, roleKey,
                RbacModels.STATUS_DRAFT)
                .orElseThrow(() -> RbacException.conflict(
                        "Vai trò không có bản nháp để xoá"));
        store.deleteDraft(tenantId, roleKey, draft.version());
        store.supersedePublishApprovals(tenantId, roleKey,
                Instant.now());
        store.supersedePendingSubjectGrants(tenantId, roleKey,
                Instant.now());
        audit(tenantId, actor, "rbac-role.delete", roleKey,
                AuditDefaults.SUCCESS,
                "draft v" + draft.version() + " deleted");
    }

    // ---- gán --------------------------------------------------------

    @Transactional(readOnly = true)
    public List<AssignmentView> listAssignments(String tenantId,
                                                String roleKey) {
        requireRoleExists(tenantId, roleKey);
        return store.listAssignments(tenantId, roleKey);
    }

    /**
     * Gán role. Gán trực tiếp user bắt buộc lý do + hạn dùng tối đa
     * {@link #MAX_DIRECT_ASSIGNMENT}; gán group lý do/hạn tuỳ chọn.
     * SoD động: không tự gán role nhạy cảm cho chính mình (trực
     * tiếp hoặc qua group mình thuộc). SoD tĩnh: chủ thể không
     * được giữ cả hai role của một cặp xung đột đang bật. Gán lại
     * đúng bộ đã hết hạn là gia hạn (thay hàng cũ); trùng bộ còn
     * hiệu lực là 409.
     */
    @Transactional
    public AssignmentView assign(String tenantId, String actor,
                                 Set<String> actorGroups,
                                 String roleKey, String subjectType,
                                 String subjectId, Scope scope,
                                 Instant expiresAt, String reason) {
        return withTenantLock(tenantId, () -> assignLocked(tenantId,
                actor, actorGroups, roleKey, subjectType, subjectId,
                scope, expiresAt, reason, false));
    }

    /**
     * Gán đã qua duyệt hai người (pending grant đóng băng) hoặc
     * đường nội bộ không nhạy cảm của feature service. Không
     * phải API một người: controller không gọi đường này.
     */
    @Transactional
    AssignmentView assignApproved(String tenantId, String actor,
                                  Set<String> actorGroups,
                                  String roleKey,
                                  String subjectType,
                                  String subjectId, Scope scope,
                                  Instant expiresAt, String reason) {
        return withTenantLock(tenantId, () -> assignLocked(tenantId,
                actor, actorGroups, roleKey, subjectType, subjectId,
                scope, expiresAt, reason, true));
    }

    private AssignmentView assignLocked(String tenantId, String actor,
                                        Set<String> actorGroups,
                                        String roleKey,
                                        String subjectType,
                                        String subjectId, Scope scope,
                                        Instant expiresAt,
                                        String reason,
                                        boolean approved) {
        requireRoleExists(tenantId, roleKey);
        if (!RbacModels.SUBJECT_USER.equals(subjectType)
                && !RbacModels.SUBJECT_GROUP.equals(subjectType)) {
            throw RbacException.invalid(
                    "subjectType phải là user hoặc group");
        }
        String subject = requireText(subjectId, "subjectId");
        requireKnownSubject(tenantId, subjectType, subject);
        Scope normalizedScope = normalizeScope(scope);
        Instant now = Instant.now();
        boolean sensitiveRole = isSensitiveRole(tenantId, roleKey);
        if (sensitiveRole && !approved) {
            // Cổng approval-binding: một người không cấp trực
            // tiếp quyền nhạy cảm, kể cả vào feat-* đã publish.
            // Đường hợp lệ là ma trận/tính năng -> pending grant
            // đóng băng -> người thứ hai duyệt (step-up).
            audit(tenantId, actor, "rbac-role.role-change",
                    roleKey, AuditDefaults.DENIED,
                    "direct sensitive assign blocked subject="
                            + subjectType + ":" + subject);
            throw RbacException.sodDynamic(
                    "Cấp quyền nhạy cảm phải qua duyệt hai người "
                            + "theo tính năng/ma trận, không gán "
                            + "trực tiếp một người");
        }
        String normalizedReason = normalizeAssignmentTerms(
                subjectType, expiresAt, reason, now,
                sensitiveRole);
        if (isSensitiveRole(tenantId, roleKey)
                && ((RbacModels.SUBJECT_USER.equals(subjectType)
                        && subject.equals(actor))
                        || (RbacModels.SUBJECT_GROUP.equals(subjectType)
                                && actorGroups != null
                                && actorGroups.contains(subject)))) {
            throw RbacException.sodDynamic(
                    "Không tự gán vai trò nhạy cảm cho chính mình");
        }
        guardSodOnAssign(tenantId, roleKey, subjectType, subject);
        for (AssignmentView existing : store
                .listAssignments(tenantId, roleKey)) {
            if (existing.subjectType().equals(subjectType)
                    && existing.subjectId().equals(subject)
                    && existing.scope().equals(normalizedScope)) {
                if (existing.activeAt(now)) {
                    throw RbacException.conflict("Gán này đã tồn tại");
                }
                // Gia hạn gán đã hết hạn: thay hàng cũ, giữ unique.
                store.deleteAssignment(tenantId, roleKey,
                        existing.id());
            }
        }
        long id = store.insertAssignment(tenantId, roleKey, subjectType,
                subject, normalizedScope, actor, now, expiresAt,
                normalizedReason);
        audit(tenantId, actor, "rbac-role.role-change", roleKey,
                AuditDefaults.SUCCESS,
                "assign " + subjectType + ":" + subject + " scope="
                        + normalizedScope.type() + "/"
                        + normalizedScope.key()
                        + (expiresAt == null ? ""
                                : " expiresAt=" + expiresAt)
                        + (normalizedReason == null ? ""
                                : " reason=" + normalizedReason));
        return store.listAssignments(tenantId, roleKey).stream()
                .filter(a -> a.id() == id).findFirst().orElseThrow();
    }

    private String normalizeAssignmentTerms(String subjectType,
                                            Instant expiresAt,
                                            String reason,
                                            Instant now,
                                            boolean sensitiveRole) {
        String normalized = reason == null ? null : reason.trim();
        if (normalized != null && normalized.isEmpty()) {
            normalized = null;
        }
        if (normalized != null && normalized.length() > MAX_TEXT) {
            throw RbacException.invalid("reason quá dài");
        }
        if (expiresAt != null && !expiresAt.isAfter(now)) {
            throw RbacException.invalid(
                    "expiresAt phải ở tương lai");
        }
        // User luôn bắt buộc lý do + hạn; group vào role nhạy
        // cảm cũng vậy (payload duyệt không được thiếu hạn/lý do).
        if (RbacModels.SUBJECT_USER.equals(subjectType)
                || sensitiveRole) {
            if (normalized == null) {
                throw RbacException.invalid(
                        "Gán trực tiếp bắt buộc có lý do");
            }
            if (expiresAt == null) {
                throw RbacException.invalid(
                        "Gán trực tiếp bắt buộc có hạn dùng");
            }
            if (expiresAt.isAfter(now.plus(MAX_DIRECT_ASSIGNMENT))) {
                throw RbacException.invalid(
                        "Hạn gán trực tiếp tối đa 366 ngày");
            }
        }
        return normalized;
    }

    // ---- SoD tĩnh ----------------------------------------------------

    @Transactional(readOnly = true)
    public List<SodRuleView> listSodRules(String tenantId) {
        return store.listSodRules(tenantId);
    }

    /**
     * Tạo/cập nhật quy tắc SoD tĩnh. Hai role phải tồn tại trong
     * tenant; cặp được chuẩn hoá thứ tự; bật quy tắc khi đã có chủ
     * thể giữ cả hai role bị chặn 409 (thu hồi gán trước, không
     * tạo quy tắc đã bị vi phạm sẵn).
     */
    @Transactional
    public SodRuleView upsertSodRule(String tenantId, String actor,
                                     String ruleKey, String leftRoleKey,
                                     String rightRoleKey,
                                     String reason, boolean enabled) {
        return withTenantLock(tenantId, () -> upsertSodRuleLocked(
                tenantId, actor, ruleKey, leftRoleKey, rightRoleKey,
                reason, enabled));
    }

    private SodRuleView upsertSodRuleLocked(String tenantId,
                                            String actor,
                                            String ruleKey,
                                            String leftRoleKey,
                                            String rightRoleKey,
                                            String reason,
                                            boolean enabled) {
        requireRoleKey(ruleKey);
        requireRoleExists(tenantId, leftRoleKey);
        requireRoleExists(tenantId, rightRoleKey);
        if (leftRoleKey.equals(rightRoleKey)) {
            throw RbacException.invalid(
                    "Hai vai trò xung đột phải khác nhau");
        }
        String normalizedReason = requireText(reason, "reason");
        String left = leftRoleKey.compareTo(rightRoleKey) < 0
                ? leftRoleKey : rightRoleKey;
        String right = left.equals(leftRoleKey) ? rightRoleKey
                : leftRoleKey;
        for (SodRuleView existing : store.listSodRules(tenantId)) {
            if (!existing.ruleKey().equals(ruleKey)
                    && existing.leftRoleKey().equals(left)
                    && existing.rightRoleKey().equals(right)) {
                throw RbacException.conflict(
                        "Cặp vai trò xung đột này đã có quy tắc");
            }
        }
        if (enabled && sodViolationExists(tenantId, left, right)) {
            throw RbacException.sodConflict(
                    "Đã có chủ thể giữ cả hai vai trò xung đột; "
                            + "thu hồi gán trước khi bật quy tắc");
        }
        Instant now = Instant.now();
        var current = store.findSodRule(tenantId, ruleKey);
        SodRuleView rule = new SodRuleView(tenantId, ruleKey, left,
                right, normalizedReason, enabled,
                current.map(SodRuleView::createdBy).orElse(actor),
                actor, current.map(SodRuleView::createdAt).orElse(now),
                now);
        store.upsertSodRule(rule);
        audit(tenantId, actor, "rbac-role.policy-change", ruleKey,
                AuditDefaults.SUCCESS,
                "sod " + left + " x " + right + " enabled=" + enabled
                        + " reason=" + normalizedReason);
        return store.findSodRule(tenantId, ruleKey).orElseThrow();
    }

    @Transactional
    public void deleteSodRule(String tenantId, String ruleKey) {
        deleteSodRule(tenantId, null, ruleKey);
    }

    @Transactional
    public void deleteSodRule(String tenantId, String actor,
                              String ruleKey) {
        if (!store.deleteSodRule(tenantId, ruleKey)) {
            throw RbacException.notFound();
        }
        audit(tenantId, actor, "rbac-role.policy-change", ruleKey,
                AuditDefaults.SUCCESS, "sod rule deleted");
    }

    /** Luật chủ thể thật dùng chung: KnownSubjectGuard. */
    private void requireKnownSubject(String tenantId,
                                     String subjectType,
                                     String subject) {
        subjectGuard.requireKnownSubject(tenantId, subjectType,
                subject);
    }

    /** Role (draft hoặc published) có grant allow nhạy cảm không. */
    @Transactional(readOnly = true)
    public boolean isSensitiveRole(String tenantId, String roleKey) {
        return store.findByStatus(tenantId, roleKey,
                        RbacModels.STATUS_DRAFT)
                .or(() -> store.findByStatus(tenantId, roleKey,
                        RbacModels.STATUS_PUBLISHED))
                .map(row -> sensitiveDefinition(row.definition()))
                .orElse(false);
    }

    private boolean sensitiveDefinition(RoleDefinition definition) {
        return definition != null && definition.grants() != null
                && definition.grants().stream().anyMatch(grant ->
                        !grant.denyEffect() && registry
                                .isSensitiveGrant(grant.permission()));
    }

    private void guardSodOnAssign(String tenantId, String roleKey,
                                  String subjectType, String subject) {
        for (SodRuleView rule : store.listSodRules(tenantId)) {
            if (!rule.enabled()) {
                continue;
            }
            String other = rule.leftRoleKey().equals(roleKey)
                    ? rule.rightRoleKey()
                    : rule.rightRoleKey().equals(roleKey)
                            ? rule.leftRoleKey() : null;
            if (other == null) {
                continue;
            }
            if (RbacModels.SUBJECT_USER.equals(subjectType)) {
                if (heldRoleKeys(tenantId, subject, Set.of())
                        .contains(other)) {
                    throw sodConflict(roleKey, other);
                }
            } else {
                // Gán cho group: xét từng thành viên; không có
                // membership thì xét chính group đó đang giữ gì.
                List<String> members = groupMembers(tenantId, subject);
                if (members.isEmpty()) {
                    boolean groupHolds = store
                            .listAssignments(tenantId, other).stream()
                            .anyMatch(a -> a.activeAt(Instant.now())
                                    && RbacModels.SUBJECT_GROUP
                                            .equals(a.subjectType())
                                    && a.subjectId().equals(subject));
                    if (groupHolds) {
                        throw sodConflict(roleKey, other);
                    }
                }
                for (String member : members) {
                    Set<String> held = heldRoleKeys(tenantId, member,
                            Set.of(subject));
                    if (held.contains(other)) {
                        throw sodConflict(roleKey, other);
                    }
                }
            }
        }
    }

    private void guardSodOnPublish(String tenantId, String roleKey) {
        for (SodRuleView rule : store.listSodRules(tenantId)) {
            if (rule.enabled() && (rule.leftRoleKey().equals(roleKey)
                    || rule.rightRoleKey().equals(roleKey))
                    && sodViolationExists(tenantId,
                            rule.leftRoleKey(), rule.rightRoleKey())) {
                throw sodConflict(rule.leftRoleKey(),
                        rule.rightRoleKey());
            }
        }
    }

    private boolean sodViolationExists(String tenantId, String left,
                                       String right) {
        Set<String> users = new LinkedHashSet<>();
        for (AssignmentView assignment : store
                .listAllAssignments(tenantId)) {
            if (!assignment.activeAt(Instant.now())) {
                continue;
            }
            if (RbacModels.SUBJECT_USER.equals(
                    assignment.subjectType())) {
                users.add(assignment.subjectId());
            } else {
                users.addAll(groupMembers(tenantId,
                        assignment.subjectId()));
            }
        }
        for (String user : users) {
            Set<String> held = heldRoleKeys(tenantId, user, Set.of());
            if (held.contains(left) && held.contains(right)) {
                return true;
            }
        }
        // Không có membership: cùng một group giữ cả hai role cũng
        // là vi phạm tĩnh.
        Set<String> leftGroups = groupSubjectsOf(tenantId, left);
        leftGroups.retainAll(groupSubjectsOf(tenantId, right));
        return !leftGroups.isEmpty();
    }

    private Set<String> groupSubjectsOf(String tenantId,
                                        String roleKey) {
        Set<String> groups = new LinkedHashSet<>();
        for (AssignmentView assignment : store
                .listAssignments(tenantId, roleKey)) {
            if (assignment.activeAt(Instant.now())
                    && RbacModels.SUBJECT_GROUP.equals(
                            assignment.subjectType())) {
                groups.add(assignment.subjectId());
            }
        }
        return groups;
    }

    /** Role user đang giữ còn hiệu lực: trực tiếp + qua group. */
    private Set<String> heldRoleKeys(String tenantId, String userId,
                                     Set<String> extraGroups) {
        Set<String> groups = new LinkedHashSet<>(extraGroups);
        if (membership != null) {
            try {
                Set<String> canonical = membership
                        .groupsForUser(tenantId, userId);
                if (canonical != null) {
                    groups.addAll(canonical);
                }
            } catch (RuntimeException e) {
                LOG.warn("RBAC membership lookup failed tenant={}",
                        tenantId, e);
            }
        }
        Set<String> held = new LinkedHashSet<>();
        Instant now = Instant.now();
        for (AssignmentView assignment : store
                .listAssignmentsForSubjects(tenantId, userId,
                        List.copyOf(groups))) {
            if (assignment.activeAt(now)) {
                held.add(assignment.roleKey());
            }
        }
        return held;
    }

    private List<String> groupMembers(String tenantId, String group) {
        if (membership == null) {
            return List.of();
        }
        try {
            List<String> members = membership.membersOf(tenantId,
                    CanonicalMembership.KIND_GROUP, group);
            return members == null ? List.of() : members;
        } catch (RuntimeException e) {
            LOG.warn("RBAC group members lookup failed tenant={}",
                    tenantId, e);
            return List.of();
        }
    }

    private boolean canonicalGroupExists(String tenantId,
                                         String group) {
        try {
            return membership.groupExists(tenantId, group);
        } catch (RuntimeException e) {
            LOG.warn("RBAC group exists lookup failed tenant={}",
                    tenantId, e);
            return false;
        }
    }

    private static RbacException sodConflict(String left,
                                             String right) {
        return RbacException.sodConflict(
                "Phân tách nhiệm vụ: không giữ đồng thời vai trò "
                        + left + " và " + right);
    }

    @Transactional
    public void unassign(String tenantId, String roleKey,
                         long assignmentId) {
        unassign(tenantId, null, roleKey, assignmentId);
    }

    @Transactional
    public void unassign(String tenantId, String actor,
                         String roleKey, long assignmentId) {
        withTenantLock(tenantId, () -> {
            requireRoleExists(tenantId, roleKey);
            AssignmentView target = store
                    .listAssignments(tenantId, roleKey).stream()
                    .filter(a -> a.id() == assignmentId).findFirst()
                    .orElseThrow(RbacException::notFound);
            guardLastAdmin(tenantId, null, null, target.id());
            store.deleteAssignment(tenantId, roleKey, assignmentId);
            audit(tenantId, actor, "rbac-role.role-change", roleKey,
                    AuditDefaults.SUCCESS,
                    "unassign " + target.subjectType() + ":"
                            + target.subjectId());
            return null;
        });
    }

    // ---- đồng bộ managed (cấu hình ngoài, ví dụ Workspace App) ----

    private static final String MANAGED_DESCRIPTION_PREFIX = "managed:";

    /**
     * Materialize role managed + gán user/group theo cấu hình nguồn.
     * Role mang dấu {@code managed:<source>} trong mô tả; role cùng
     * khoá nhưng không mang dấu này là của admin — từ chối thay vì
     * ghi đè. Chỉ gán có {@code reason} đúng nguồn mới bị gỡ khi
     * không còn khai báo; gán admin tự tạo giữ nguyên. Gán managed
     * không hạn dùng vì vòng đời gắn với cấu hình nguồn (gỡ khi cấu
     * hình đổi), khác gán trực tiếp của admin bắt buộc hạn. Chủ thể
     * chưa có trong danh mục vẫn được materialize: gán trơ cho tới
     * khi chủ thể tồn tại, khớp ngữ nghĩa danh sách cấu hình nguồn
     * khai trước; SoD tĩnh vẫn chặn.
     */
    @Override
    @Transactional
    public ManagedSyncResult syncManagedAccess(String tenantId,
                                               String actor,
                                               ManagedAccessSync sync) {
        if (sync == null || sync.source() == null
                || sync.source().isBlank()
                || sync.source().length() > MAX_TEXT) {
            throw RbacException.invalid("source managed không hợp lệ");
        }
        requireRoleKey(sync.roleKey());
        List<Grant> grants = sync.grants() == null ? List.of()
                : sync.grants();
        if (grants.isEmpty() || grants.stream().anyMatch(grant ->
                grant == null || grant.denyEffect()
                        || !registry.isRegistered(grant.permission())
                        || registry.isSensitiveGrant(
                                grant.permission()))) {
            // Managed sync không vòng qua duyệt hai người: chỉ allow
            // không nhạy cảm, permission đã đăng ký cụ thể.
            throw RbacException.invalid(
                    "Grant managed phải là allow không nhạy cảm đã đăng ký");
        }
        return withTenantLock(tenantId, () -> syncManagedLocked(
                tenantId, actor, sync, grants));
    }

    private ManagedSyncResult syncManagedLocked(String tenantId,
                                                String actor,
                                                ManagedAccessSync sync,
                                                List<Grant> grants) {
        String description = MANAGED_DESCRIPTION_PREFIX + sync.source();
        RoleDefinition desired = normalize(new RoleDefinition(
                sync.displayName(), description, grants));
        var published = store.findByStatus(tenantId, sync.roleKey(),
                RbacModels.STATUS_PUBLISHED);
        var draft = store.findByStatus(tenantId, sync.roleKey(),
                RbacModels.STATUS_DRAFT);
        for (var row : List.of(published, draft)) {
            if (row.isPresent() && !description.equals(
                    row.get().definition().description())) {
                throw RbacException.conflict("Vai trò " + sync.roleKey()
                        + " đã tồn tại và không thuộc nguồn "
                        + sync.source());
            }
        }
        if (draft.isPresent()
                && !desired.equals(draft.get().definition())) {
            // Draft managed lệch không để lại: admin publish nhầm
            // draft cũ sẽ đổi grant ngoài cấu hình nguồn.
            saveDraft(tenantId, actor, sync.roleKey(), desired);
            draft = store.findByStatus(tenantId, sync.roleKey(),
                    RbacModels.STATUS_DRAFT);
        }
        if (published.isEmpty()
                || !desired.equals(published.get().definition())) {
            if (draft.isEmpty()) {
                saveDraft(tenantId, actor, sync.roleKey(), desired);
            }
            RoleRow toPublish = store.findByStatus(tenantId,
                    sync.roleKey(), RbacModels.STATUS_DRAFT)
                    .orElseThrow();
            publishDraftLocked(tenantId, actor, sync.roleKey(),
                    toPublish);
        }
        List<Scope> scopes = sync.assignmentScopes() == null
                || sync.assignmentScopes().isEmpty()
                ? List.of(Scope.tenant())
                : sync.assignmentScopes().stream()
                        .map(RbacRoleService::normalizeScope)
                        .distinct().toList();
        Set<String> desiredTuples = new LinkedHashSet<>();
        List<ManagedSubject> subjects = sync.subjects() == null
                ? List.of() : sync.subjects();
        for (ManagedSubject subject : subjects) {
            if (subject == null
                    || (!RbacModels.SUBJECT_USER.equals(subject.type())
                            && !RbacModels.SUBJECT_GROUP.equals(
                                    subject.type()))
                    || subject.id() == null
                    || subject.id().isBlank()
                    || subject.id().trim().length() > MAX_TEXT) {
                throw RbacException.invalid(
                        "Chủ thể managed phải là user/group có id");
            }
            for (Scope scope : scopes) {
                desiredTuples.add(tuple(subject.type(),
                        subject.id().trim(), scope));
            }
        }
        Instant now = Instant.now();
        int removed = 0;
        Set<String> existingTuples = new LinkedHashSet<>();
        for (AssignmentView existing : store.listAssignments(tenantId,
                sync.roleKey())) {
            String tuple = tuple(existing.subjectType(),
                    existing.subjectId(), existing.scope());
            if (sync.source().equals(existing.reason())) {
                if (!desiredTuples.contains(tuple)
                        || !existing.activeAt(now)) {
                    store.deleteAssignment(tenantId, sync.roleKey(),
                            existing.id());
                    removed++;
                    continue;
                }
            }
            existingTuples.add(tuple);
        }
        int added = 0;
        for (ManagedSubject subject : subjects) {
            for (Scope scope : scopes) {
                String tuple = tuple(subject.type(),
                        subject.id().trim(), scope);
                if (existingTuples.contains(tuple)) {
                    continue;
                }
                guardSodOnAssign(tenantId, sync.roleKey(),
                        subject.type(), subject.id().trim());
                store.insertAssignment(tenantId, sync.roleKey(),
                        subject.type(), subject.id().trim(), scope,
                        actor, now, null, sync.source());
                existingTuples.add(tuple);
                added++;
            }
        }
        audit(tenantId, actor, "rbac-role.managed-sync",
                sync.roleKey(), AuditDefaults.SUCCESS,
                "source=" + sync.source() + " added=" + added
                        + " removed=" + removed);
        return new ManagedSyncResult(sync.roleKey(), added, removed);
    }

    private static String tuple(String type, String id, Scope scope) {
        return type + "\0" + id + "\0" + scope.type() + "\0"
                + scope.key();
    }

    @Override
    @Transactional(readOnly = true)
    public boolean hasActiveRoleAssignment(String tenantId,
                                           String userId,
                                           Set<String> groups,
                                           String roleKey,
                                           List<Scope> scopePath) {
        if (tenantId == null || tenantId.isBlank() || userId == null
                || userId.isBlank() || roleKey == null) {
            return false;
        }
        if (store.findByStatus(tenantId, roleKey,
                RbacModels.STATUS_PUBLISHED).isEmpty()) {
            return false;
        }
        List<String> groupList = groups == null ? List.of()
                : groups.stream()
                        .filter(g -> g != null && !g.isBlank())
                        .map(String::trim).distinct().toList();
        groupList = intersectCanonical(tenantId, userId, groupList);
        Instant now = Instant.now();
        for (AssignmentView assignment : store
                .listAssignmentsForSubjects(tenantId, userId,
                        groupList)) {
            if (roleKey.equals(assignment.roleKey())
                    && assignment.activeAt(now)
                    && RbacDecisionEngine.specificity(
                            assignment.scope(), scopePath) >= 0) {
                return true;
            }
        }
        return false;
    }

    @Override
    public void recordAccessDeny(String tenantId, String userId,
                                 String permission, String reason) {
        String key = tenantId + "\0" + userId + "\0" + permission;
        long now = System.currentTimeMillis();
        Long last = ignoredClaimAuditAt.get(key);
        if (last != null && now - last < 60_000) {
            return;
        }
        ignoredClaimAuditAt.put(key, now);
        audit(tenantId, userId, "rbac-role.access-deny", permission,
                AuditDefaults.DENIED,
                "permission=" + permission + " reason=" + reason);
    }

    // ---- nội bộ ------------------------------------------------------

    /**
     * Giao group claim với danh mục canonical của tenant
     * (cổng approval-binding): claim chỉ có hiệu lực khi là
     * group/role canonical active, hoặc membership canonical
     * của chính user, hoặc group legacy hệ thống
     * (admin/access-* — lộ trình tắt legacy riêng, preview
     * vẫn hiện rõ bypass). Claim lạ (kể cả group đã gỡ khỏi
     * canonical mà assignment cũ còn, role mặc định IdP) bị
     * bỏ và audit (chống spam 60 giây mỗi bộ claim lạ).
     * Membership vắng mặt là fail-closed với group claim:
     * chỉ legacy hệ thống còn qua, gán trực tiếp user giữ.
     */
    private List<String> intersectCanonical(String tenantId,
                                            String userId,
                                            List<String> groups) {
        if (groups.isEmpty()) {
            return groups;
        }
        java.util.Set<String> canonical =
                new java.util.LinkedHashSet<>();
        if (membership != null) {
            try {
                var defs = membership.listGroups(tenantId);
                if (defs != null) {
                    defs.forEach(def -> canonical.add(
                            def.groupKey()));
                }
                if (userId != null) {
                    var authorities = membership
                            .authoritiesForUser(tenantId, userId);
                    if (authorities != null) {
                        canonical.addAll(authorities);
                    }
                }
            } catch (RuntimeException e) {
                LOG.warn("RBAC canonical intersect failed "
                        + "tenant={}", tenantId, e);
            }
        }
        List<String> kept = new ArrayList<>();
        List<String> ignored = new ArrayList<>();
        for (String group : groups) {
            if (canonical.contains(group)
                    || "admin".equals(group)
                    || "approvers".equals(group)
                    || group.startsWith("access-")) {
                kept.add(group);
            } else {
                ignored.add(group);
            }
        }
        if (!ignored.isEmpty()) {
            auditIgnoredClaims(tenantId, userId, ignored);
        }
        return kept;
    }

    private void auditIgnoredClaims(String tenantId, String userId,
                                    List<String> ignored) {
        String key = tenantId + "\0" + userId + "\0"
                + String.join(",", ignored);
        long now = System.currentTimeMillis();
        Long last = ignoredClaimAuditAt.get(key);
        if (last != null && now - last < 60_000) {
            return;
        }
        ignoredClaimAuditAt.put(key, now);
        audit(tenantId, userId, "rbac-role.decide", null,
                AuditDefaults.DENIED,
                "non-canonical claim groups ignored user="
                        + userId + " groups=" + ignored);
    }

    private List<EffectiveGrant> effectiveGrants(
            String tenantId, String userId, Set<String> groups,
            Map<String, RoleDefinition> definitionOverrides,
            Long excludedAssignmentId) {
        return effectiveGrants(tenantId, userId, groups,
                definitionOverrides, excludedAssignmentId, true);
    }

    private List<EffectiveGrant> effectiveGrants(
            String tenantId, String userId, Set<String> groups,
            Map<String, RoleDefinition> definitionOverrides,
            Long excludedAssignmentId,
            boolean canonicalFilter) {
        List<String> groupList = groups == null ? List.of()
                : groups.stream()
                        .filter(g -> g != null && !g.isBlank())
                        .map(String::trim).distinct().toList();
        if (canonicalFilter) {
            groupList = intersectCanonical(tenantId, userId,
                    groupList);
        }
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
        Instant now = Instant.now();
        for (AssignmentView assignment : assignments) {
            if (excludedAssignmentId != null
                    && assignment.id() == excludedAssignmentId) {
                continue;
            }
            if (!assignment.activeAt(now)) {
                // Gán đã hết hạn dùng: không cấp quyền nữa.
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
        List<Scope> path = List.of(new Scope("surface", "hub"));
        Set<String> denyGroups = new LinkedHashSet<>();
        for (EffectiveGrant grant : effectiveGrants(tenantId, null,
                null, definitionOverrides, excludedAssignmentId)) {
            if (grant.grant().denyEffect()
                    && RbacModels.SUBJECT_GROUP.equals(
                            grant.subjectType())
                    && RbacDecisionEngine.permissionMatches(
                            grant.grant().permission(),
                            RbacModels.ADMIN_PERMISSION)) {
                denyGroups.add(grant.subjectId());
            }
        }
        // D-04: xét hiệu lực thật của từng user với toàn bộ group
        // của họ (allow trực tiếp + deny qua group phải triệt tiêu
        // nhau như engine quyết định), không xét từng subject tách
        // lẻ. Group chỉ tính qua thành viên thật; không có
        // membership thì group subject xét tách lẻ như cũ.
        Set<String> users = new LinkedHashSet<>();
        Set<String> groups = new LinkedHashSet<>();
        for (AssignmentView assignment : store
                .listAllAssignments(tenantId)) {
            if (RbacModels.SUBJECT_USER.equals(
                    assignment.subjectType())) {
                users.add(assignment.subjectId());
            } else {
                groups.add(assignment.subjectId());
                users.addAll(groupMembers(tenantId,
                        assignment.subjectId()));
            }
        }
        for (String user : users) {
            Set<String> userGroups = new LinkedHashSet<>();
            if (membership != null) {
                try {
                    Set<String> canonical = membership
                            .groupsForUser(tenantId, user);
                    if (canonical != null) {
                        userGroups.addAll(canonical);
                    }
                } catch (RuntimeException e) {
                    LOG.warn("RBAC membership lookup failed "
                            + "tenant={}", tenantId, e);
                }
            }
            if (membership == null) {
                userGroups.addAll(denyGroups);
            }
            List<EffectiveGrant> grants = effectiveGrants(tenantId,
                    user, userGroups, definitionOverrides,
                    excludedAssignmentId);
            if (engine.decide(grants, RbacModels.ADMIN_PERMISSION,
                    path).allowed()) {
                return true;
            }
        }
        // Group subject: group legacy/IdP khong nam trong
        // canonical directory (vd group admin seed he thong) van
        // la admin hieu luc qua header group; group canonical
        // rong (khong thanh vien) thi khong tinh. Khong co
        // membership thi moi group subject xet tach le nhu cu.
        // Deny admin qua group khac duoc cong vao de group bi
        // deny khong tinh la admin.
        for (String group : groups) {
            if (membership != null && canonicalGroupExists(
                    tenantId, group)
                    && groupMembers(tenantId, group).isEmpty()) {
                continue;
            }
            Set<String> subjectGroups = new LinkedHashSet<>();
            subjectGroups.add(group);
            subjectGroups.addAll(denyGroups);
            List<EffectiveGrant> grants = effectiveGrants(
                    tenantId, "system:no-user", subjectGroups,
                    definitionOverrides, excludedAssignmentId)
                    .stream()
                    .filter(g -> RbacModels.SUBJECT_GROUP
                            .equals(g.subjectType())
                            && subjectGroups.contains(g.subjectId()))
                    .toList();
            if (engine.decide(grants,
                    RbacModels.ADMIN_PERMISSION, path).allowed()) {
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
        // D-06: scope malformed không được nới thành tenant.
        if (scope.type() == null || scope.type().isBlank()) {
            if (scope.key() != null && !scope.key().isBlank()) {
                throw RbacException.invalid(
                        "scope.type bắt buộc khi có scope.key");
            }
            return Scope.tenant();
        }
        if (scope.tenantScope()) {
            if (scope.key() != null && !scope.key().isBlank()) {
                throw RbacException.invalid(
                        "scope tenant không mang scope.key");
            }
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
    /**
     * Chặn gán quyền cho chủ thể ma, dùng chung đường role và
     * feature/ma trận (một luật). User hợp lệ khi hồ sơ org
     * active, hoặc user IdP thật đã xác thực/membership chuẩn
     * biết tới; hồ sơ inactive chặn kể cả IdP còn đăng nhập.
     * Group phải có trong membership chuẩn. Thiếu
     * directory/membership là fail-closed; trong app hai bean
     * bắt buộc lúc khởi động. Nằm trong lớp này để không tăng
     * coupling module (arch ratchet).
     */
    static final class KnownSubjectGuard {


        private CanonicalMembership membership;
        private OrgDirectory orgDirectory;

        void setMembership(CanonicalMembership membership) {
            this.membership = membership;
        }

        void setOrgDirectory(OrgDirectory orgDirectory) {
            this.orgDirectory = orgDirectory;
        }

        void requireKnownSubject(String tenantId, String subjectType,
                                 String subject) {
            if (RbacModels.SUBJECT_USER.equals(subjectType)) {
                requireKnownUser(tenantId, subject);
            }
            if (RbacModels.SUBJECT_GROUP.equals(subjectType)
                    && (membership == null
                            || !membership.groupExists(tenantId,
                                    subject))) {
                throw RbacException.invalid(
                        "Nhóm không tồn tại trong danh mục");
            }
        }

        private void requireKnownUser(String tenantId, String subject) {
            if (orgDirectory != null) {
                var profile = orgDirectory.profileByUserId(tenantId,
                        subject);
                if (profile != null) {
                    if (!profile.active()) {
                        throw RbacException.invalid(
                                "Người dùng không còn hoạt động "
                                        + "trong tổ chức");
                    }
                    return;
                }
            }
            if (membership != null
                    && membership.userKnown(tenantId, subject)) {
                return;
            }
            // Fail-closed: thiếu directory/membership cũng chặn,
            // không mở đường gán cho chủ thể chưa chứng minh thật.
            throw RbacException.invalid(
                    "Người dùng không tồn tại trong tổ chức và chưa "
                            + "từng đăng nhập qua nhà cung cấp danh tính");
        }
    }

}
