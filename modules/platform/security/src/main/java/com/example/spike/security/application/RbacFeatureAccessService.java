package com.example.spike.security.application;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.example.spike.audit.api.AuditDefaults;
import com.example.spike.audit.api.AuditTrail;
import com.example.spike.identity.api.CanonicalMembership;
import com.example.spike.org.api.OrgDirectory;
import com.example.spike.security.api.RbacException;
import com.example.spike.security.api.RbacModels;
import com.example.spike.security.api.RbacModels.AssignmentView;
import com.example.spike.security.api.RbacModels.Decision;
import com.example.spike.security.api.RbacModels.Grant;
import com.example.spike.security.api.RbacModels.PermissionDef;
import com.example.spike.security.api.RbacModels.PublishApprovalView;
import com.example.spike.security.api.RbacModels.PublishOutcome;
import com.example.spike.security.api.RbacModels.RoleDefinition;
import com.example.spike.security.api.RbacModels.Scope;
import com.example.spike.security.application.RbacStore.RoleRow;
import com.example.spike.security.domain.RbacDecisionEngine;

/**
 * Đường feature-centric của RBAC (own-decision): xem/chỉnh quyền
 * theo một permission thay vì theo role. Projection đọc cả bản
 * published (hiệu lực thật) lẫn draft (sắp hiệu lực) từ store;
 * thay đổi role chỉ thêm/bỏ grant chính xác scope tenant rồi đi
 * qua đúng vòng đời draft/publish/duyệt hai người của
 * {@link RbacRoleService}; gán trực tiếp theo tính năng đi qua
 * role quản lý {@code feat-<slug>} chứa đúng một grant allow.
 *
 * <p>Effect hiển thị ở scope tenant: {@code allow}/{@code deny}
 * là grant chính xác, {@code wildcard-allow}/{@code wildcard-deny}
 * là mẫu wildcard khớp, {@code none} là không grant tenant nào
 * khớp. Deny tenant thắng allow tenant kể cả khi allow là grant
 * chính xác còn deny là wildcard (đúng engine quyết định), nên
 * effect báo ra luôn là hiệu lực thật, không phải ý định sửa.
 * Grant scope hẹp không vào effect tenant nhưng vẫn liệt kê trong
 * patterns/grants và đường đi (via) của chủ thể.
 */
@Service
public class RbacFeatureAccessService {

    private static final Logger LOG = LoggerFactory.getLogger(
            RbacFeatureAccessService.class);
    private static final String FEAT_PREFIX = "feat-";
    private static final int MAX_TEXT = 512;
    private static final Set<String> SYSTEM_ROLE_KEYS =
            RbacSystemRoles.roles().stream()
                    .map(RbacSystemRoles.SystemRole::roleKey)
                    .collect(java.util.stream.Collectors.toSet());
    /** Permission legacy group access-slas vẫn mở (khớp me/permissions). */
    private static final Set<String> LEGACY_SLA_PERMISSIONS = Set.of(
            "sla:sla:view", "sla:sla:update", "sla:sla:delete");

    private final RbacStore store;
    private final PermissionRegistry registry;
    private final RbacRoleService roleService;
    private CanonicalMembership membership;
    private OrgDirectory orgDirectory;
    private final RbacRoleService.KnownSubjectGuard subjectGuard =
            new RbacRoleService.KnownSubjectGuard();
    private AuditTrail auditTrail;

    public RbacFeatureAccessService(RbacStore store,
                                    PermissionRegistry registry,
                                    RbacRoleService roleService) {
        this.store = store;
        this.registry = registry;
        this.roleService = roleService;
    }

    /** Membership chuẩn (tuỳ chọn): preview resolve group từ đây. */
    @Autowired
    public void setMembership(CanonicalMembership membership) {
        this.membership = membership;
        subjectGuard.setMembership(membership);
    }

    /** Directory org (tuỳ chọn): chặn gán cho user ma từ sớm. */
    @Autowired
    public void setOrgDirectory(OrgDirectory orgDirectory) {
        this.orgDirectory = orgDirectory;
        subjectGuard.setOrgDirectory(orgDirectory);
    }

    /** Audit thống nhất (tuỳ chọn ở unit test, luôn có trong app). */
    @Autowired(required = false)
    void setAuditTrail(AuditTrail auditTrail) {
        this.auditTrail = auditTrail;
    }

    // ---- hợp đồng feature-centric -----------------------------------

    /** Một grant khớp permission, kèm scope để UI hiện điều kiện. */
    public record GrantPattern(String permission, String effect,
                               Scope scope) {
    }

    /**
     * Một role trong projection: effect published + draft,
     * patterns khớp, số gán còn hiệu lực, cờ hệ thống (role seed
     * hệ thống hoặc role quản lý {@code feat-*}), role quản lý của
     * chính permission này ({@code managed}) và yêu cầu duyệt
     * publish đang chờ nếu có.
     */
    public record RoleAccess(String roleKey, String displayName,
                             boolean system, boolean managed,
                             String effect, String source,
                             boolean wildcard, boolean locked,
                             Integer version,
                             String publishedEffect,
                             String draftEffect,
                             List<String> patterns,
                             List<String> publishedPatterns,
                             List<String> draftPatterns,
                             List<GrantPattern> publishedGrants,
                             List<GrantPattern> draftGrants,
                             int assignmentCount,
                             int totalAssignmentCount,
                             Integer publishedVersion,
                             Integer draftVersion,
                             PublishApprovalView pendingApproval) {
    }

    /** Một đường chủ thể tới permission qua một gán role. */
    public record Via(String roleKey, long assignmentId,
                      String effect, String pattern, Scope scope,
                      Scope assignmentScope, Instant expiresAt,
                      String reason) {
    }

    /**
     * Chủ thể có đường tới permission (chỉ gán còn hiệu lực, chỉ
     * bản published). {@code directAssignmentId} là gán qua role
     * quản lý {@code feat-<slug>} của permission này nếu có —
     * đó là trạng thái chọn trực tiếp ở màn hình tính năng.
     */
    public record SubjectAccess(String subjectType, String subjectId,
                                String effect, String detailedEffect,
                                List<Via> via,
                                Long directAssignmentId,
                                boolean directSelected, boolean direct,
                                Instant expiresAt, String reason,
                                String directEffect,
                                Long directDenyAssignmentId) {
    }

    /** Projection đầy đủ của một permission trong tenant. */
    public record PermissionAccess(PermissionDef permission,
                                   String featRoleKey,
                                   List<RoleAccess> roles,
                                   List<SubjectAccess> subjects) {
    }

    /** Đổi effect chính xác scope tenant của một role. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record RoleChange(String roleKey, String effect) {
    }

    /**
     * Chọn/bỏ chọn chủ thể nhận quyền trực tiếp theo tính năng.
     * {@code selected} là dạng chuẩn; {@code action}
     * (assign/remove) và {@code assign} là alias client cũ gửi.
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record SubjectChange(String subjectType, String subjectId,
                                Boolean selected, String action,
                                Boolean assign, String effect) {

        public SubjectChange(String subjectType, String subjectId,
                             Boolean selected) {
            this(subjectType, subjectId, selected, null, null, null);
        }

        public SubjectChange(String subjectType, String subjectId,
                             Boolean selected, String action,
                             Boolean assign) {
            this(subjectType, subjectId, selected, action, assign,
                    null);
        }

        /** Trạng thái chọn suy từ selected/action/assign/effect. */
        public Boolean isSelected() {
            if (selected != null) {
                return selected;
            }
            if ("assign".equals(action)) {
                return Boolean.TRUE;
            }
            if ("remove".equals(action)
                    || "unassign".equals(action)) {
                return Boolean.FALSE;
            }
            if (assign != null) {
                return assign;
            }
            return effect == null ? null
                    : !"none".equals(effect);
        }

        /**
         * Effect đích của ô chủ thể: allow/deny/none. Dạng chuẩn
         * là {@code effect}; client cũ dùng selected=true (allow)
         * /false (none).
         */
        public String effectiveEffect() {
            if (effect != null) {
                return effect;
            }
            Boolean chosen = isSelected();
            return chosen == null ? null
                    : chosen ? "allow" : "none";
        }
    }

    /**
     * Yêu cầu thay đổi theo tính năng. Lý do + hạn gán chỉ bắt
     * buộc khi cấp trực tiếp người dùng hoặc quyền nhạy cảm;
     * vai/nhóm thường không hạn, lý do tuỳ chọn cho audit.
     * Chọn hạn tạm thời thì lý do thành bắt buộc.
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record ChangesRequest(String reason, Instant expiresAt,
                                 List<RoleChange> roleChanges,
                                 List<SubjectChange> subjectChanges) {
    }

    /** Một thay đổi đã áp dụng (hoặc đã đúng sẵn: unchanged). */
    public record AppliedChange(String type, String roleKey,
                                String effect,
                                String resultingEffect,
                                String subjectType, String subjectId,
                                Boolean selected, Long assignmentId,
                                Instant expiresAt,
                                boolean unchanged) {
    }

    /**
     * Một thay đổi đang chờ duyệt hai người: draft đã lưu nhưng
     * chưa publish, chủ thể chưa được gán.
     */
    public record PendingChange(String type, String roleKey,
                                String effect, String subjectType,
                                String subjectId, Boolean selected,
                                long approvalId, long id,
                                int draftVersion, String requestedBy,
                                String status, Instant expiresAt,
                                Instant createdAt,
                                PublishApprovalView approval) {

        static PendingChange of(String type, String roleKey,
                                String effect, String subjectType,
                                String subjectId, Boolean selected,
                                PublishApprovalView approval) {
            return new PendingChange(type, roleKey, effect,
                    subjectType, subjectId, selected, approval.id(),
                    approval.id(), approval.draftVersion(),
                    approval.requestedBy(), approval.status(),
                    approval.expiresAt(), approval.createdAt(),
                    approval);
        }
    }

    /** Kết quả thay đổi: phần đã áp dụng + phần chờ duyệt. */
    public record ChangesResult(String permission, String featRoleKey,
                                List<AppliedChange> applied,
                                List<PendingChange> pendingApprovals) {
    }

    /**
     * Mô phỏng một user trên một permission với group chuẩn do
     * server resolve (không nhận group từ client).
     * {@code groupsResolvedFlag=false} nghĩa là không resolve
     * được group chuẩn: quyết định chỉ xét gán trực tiếp user và
     * {@code note} nói rõ phần chưa xét. {@code effective} gồm cả
     * bypass legacy (group {@code admin} mọi permission, group
     * {@code access-slas} với permission SLA legacy).
     */
    public record PreviewResult(String userId, String permission,
                                List<String> groups,
                                List<String> groupsResolved,
                                boolean groupsResolvedFlag,
                                Decision decision,
                                boolean legacyBypass,
                                List<String> legacyBypassGroups,
                                String legacyDetail,
                                boolean effective,
                                boolean effectiveAllowed,
                                String note) {
    }

    /**
     * Mô phỏng ánh xạ JWT claims -> authority RBAC (lát matrix):
     * claim groups + roles gộp thành một tập authority so khớp
     * chuỗi chính xác với subject group của assignment (đúng
     * cách IdentityClaimMapper gộp ở đăng nhập). Khi resolve
     * được membership chuẩn, {@code effectiveAuthorities} là
     * giao của claim với canonical — authority chỉ có trong
     * claim ({@code unknownAuthorities}) bị loại khỏi quyết
     * định hiệu lực và cảnh báo rõ; {@code rawClaimsDecision}
     * cho thấy quyết định nếu tin nguyên chuỗi claim như đường
     * enforce hiện tại. Tenant không lấy từ claims mô phỏng:
     * luôn là tenant của caller đã xác thực.
     */
    public record ClaimsPreviewResult(String userId,
                                      String permission,
                                      List<String> claimGroups,
                                      List<String> claimRoles,
                                      List<String> mappedAuthorities,
                                      List<String> canonicalAuthorities,
                                      boolean canonicalResolved,
                                      List<String> unknownAuthorities,
                                      List<String> effectiveAuthorities,
                                      Decision decision,
                                      Decision rawClaimsDecision,
                                      boolean legacyBypass,
                                      boolean effective,
                                      List<String> warnings) {
    }

    // ---- projection --------------------------------------------------

    @Transactional(readOnly = true)
    public PermissionAccess access(String tenantId, String key) {
        PermissionDef def = requirePermission(key);
        String featRoleKey = featRoleKey(key);
        Map<String, RoleRow> published = new TreeMap<>();
        Map<String, RoleRow> draft = new TreeMap<>();
        Map<String, RoleRow> latest = new TreeMap<>();
        for (RoleRow row : store.listRoles(tenantId)) {
            if (RbacModels.STATUS_PUBLISHED.equals(row.status())) {
                published.put(row.roleKey(), row);
            } else if (RbacModels.STATUS_DRAFT.equals(row.status())) {
                draft.put(row.roleKey(), row);
            }
            RoleRow current = latest.get(row.roleKey());
            if (current == null
                    || row.version() > current.version()) {
                latest.put(row.roleKey(), row);
            }
        }
        Instant now = Instant.now();
        List<AssignmentView> assignments =
                store.listAllAssignments(tenantId);
        Map<String, int[]> counts = new LinkedHashMap<>();
        for (AssignmentView assignment : assignments) {
            int[] count = counts.computeIfAbsent(assignment.roleKey(),
                    k -> new int[2]);
            count[1]++;
            if (assignment.activeAt(now)) {
                count[0]++;
            }
        }
        Map<String, PublishApprovalView> pending = new LinkedHashMap<>();
        for (PublishApprovalView approval : store.listPublishApprovals(
                tenantId, RbacModels.APPROVAL_PENDING)) {
            pending.putIfAbsent(approval.roleKey(), approval);
        }
        List<RoleAccess> roles = new ArrayList<>();
        for (String roleKey : latest.keySet()) {
            RoleRow publishedRow = published.get(roleKey);
            RoleRow draftRow = draft.get(roleKey);
            RoleRow nameRow = publishedRow != null ? publishedRow
                    : draftRow != null ? draftRow : latest.get(roleKey);
            int[] count = counts.getOrDefault(roleKey, new int[2]);
            List<String> publishedPatterns = patternsOf(
                    publishedRow, key);
            String publishedEffect = effectOf(publishedRow, key);
            boolean wildcard = hasTenantWildcard(publishedRow, key);
            boolean system = isSystemRole(roleKey);
            boolean managed = featRoleKey.equals(roleKey);
            roles.add(new RoleAccess(roleKey,
                    nameRow.definition().displayName(),
                    system, managed,
                    plainEffect(publishedEffect),
                    sourceOf(publishedRow, key), wildcard,
                    managed || system && wildcard,
                    publishedRow == null ? null
                            : publishedRow.version(),
                    publishedEffect,
                    effectOf(draftRow, key),
                    publishedPatterns, publishedPatterns,
                    patternsOf(draftRow, key),
                    grantsOf(publishedRow, key),
                    grantsOf(draftRow, key),
                    count[0], count[1],
                    publishedRow == null ? null
                            : publishedRow.version(),
                    draftRow == null ? null : draftRow.version(),
                    pending.get(roleKey)));
        }
        return new PermissionAccess(def, featRoleKey,
                List.copyOf(roles),
                subjects(assignments, published, key, featRoleKey,
                        now));
    }

    private List<SubjectAccess> subjects(
            List<AssignmentView> assignments,
            Map<String, RoleRow> published, String key,
            String featRoleKey, Instant now) {
        Map<String, List<Via>> viasBySubject = new TreeMap<>();
        Map<String, Long> directBySubject = new LinkedHashMap<>();
        Map<String, Long> directDenyBySubject = new LinkedHashMap<>();
        String featDenyRoleKey = featDenyRoleKey(key);
        for (AssignmentView assignment : assignments) {
            if (!assignment.activeAt(now)) {
                continue;
            }
            RoleRow row = published.get(assignment.roleKey());
            if (row == null || row.definition().grants() == null) {
                continue;
            }
            List<Via> vias = new ArrayList<>();
            for (Grant grant : row.definition().grants()) {
                if (RbacDecisionEngine.permissionMatches(
                        grant.permission(), key)) {
                    vias.add(new Via(assignment.roleKey(),
                            assignment.id(), grant.effect(),
                            grant.permission(), grant.scope(),
                            assignment.scope(), assignment.expiresAt(),
                            assignment.reason()));
                }
            }
            if (vias.isEmpty()) {
                continue;
            }
            String subjectKey = assignment.subjectType() + "\0"
                    + assignment.subjectId();
            viasBySubject.computeIfAbsent(subjectKey,
                    k -> new ArrayList<>()).addAll(vias);
            if (featRoleKey.equals(assignment.roleKey())
                    && assignment.scope().tenantScope()) {
                directBySubject.put(subjectKey, assignment.id());
            }
            if (featDenyRoleKey.equals(assignment.roleKey())
                    && assignment.scope().tenantScope()) {
                directDenyBySubject.put(subjectKey,
                        assignment.id());
            }
        }
        List<SubjectAccess> subjects = new ArrayList<>();
        for (Map.Entry<String, List<Via>> entry
                : viasBySubject.entrySet()) {
            String[] parts = entry.getKey().split("\0", 2);
            List<Via> vias = entry.getValue().stream()
                    .sorted(Comparator.comparing(Via::roleKey)
                            .thenComparingLong(Via::assignmentId)
                            .thenComparing(Via::pattern))
                    .toList();
            Long direct = directBySubject.get(entry.getKey());
            String detailed = subjectEffect(vias, key);
            Via terms = vias.stream()
                    .filter(via -> direct != null
                            && via.assignmentId() == direct)
                    .findFirst()
                    .orElseGet(() -> vias.stream()
                            .filter(via -> via.expiresAt() != null)
                            .findFirst().orElse(vias.get(0)));
            Long directDeny = directDenyBySubject.get(
                    entry.getKey());
            subjects.add(new SubjectAccess(parts[0], parts[1],
                    plainEffect(detailed), detailed, vias, direct,
                    direct != null,
                    direct != null || directDeny != null,
                    terms.expiresAt(), terms.reason(),
                    directDeny != null ? "deny"
                            : direct != null ? "allow" : "none",
                    directDeny));
        }
        subjects.sort(Comparator.comparing(SubjectAccess::subjectType)
                .thenComparing(SubjectAccess::subjectId));
        return List.copyOf(subjects);
    }

    /** Effect tenant của một định nghĩa role trên permission. */
    static String effectOf(RoleRow row, String key) {
        if (row == null || row.definition().grants() == null) {
            return "none";
        }
        return effectOfGrants(row.definition().grants(), key);
    }

    private static String effectOfGrants(List<Grant> grants,
                                         String key) {
        boolean exactAllow = false;
        boolean exactDeny = false;
        boolean wildcardAllow = false;
        boolean wildcardDeny = false;
        for (Grant grant : grants) {
            if (!grant.scope().tenantScope()
                    || !RbacDecisionEngine.permissionMatches(
                            grant.permission(), key)) {
                continue;
            }
            boolean exact = grant.permission().equals(key);
            if (grant.denyEffect()) {
                if (exact) {
                    exactDeny = true;
                } else {
                    wildcardDeny = true;
                }
            } else if (exact) {
                exactAllow = true;
            } else {
                wildcardAllow = true;
            }
        }
        // Deny tenant thắng allow tenant trong engine, kể cả
        // wildcard deny thắng exact allow.
        if (exactDeny) {
            return "deny";
        }
        if (wildcardDeny) {
            return "wildcard-deny";
        }
        if (exactAllow) {
            return "allow";
        }
        if (wildcardAllow) {
            return "wildcard-allow";
        }
        return "none";
    }

    static String subjectEffect(List<Via> vias, String key) {
        List<Grant> tenantGrants = vias.stream()
                .filter(via -> via.scope().tenantScope()
                        && via.assignmentScope().tenantScope())
                .map(via -> new Grant(via.pattern(), via.effect(),
                        Scope.tenant()))
                .toList();
        String tenantEffect = effectOfGrants(tenantGrants, key);
        if (!"none".equals(tenantEffect)) {
            return tenantEffect;
        }
        // Chỉ có đường qua scope hẹp: hiệu lực có điều kiện.
        boolean scopedAllow = vias.stream().anyMatch(
                via -> !RbacModels.EFFECT_DENY.equals(via.effect()));
        return scopedAllow ? "scoped-allow" : "scoped-deny";
    }

    private static List<String> patternsOf(RoleRow row, String key) {
        return grantsOf(row, key).stream()
                .map(GrantPattern::permission).distinct().sorted()
                .toList();
    }

    private static List<GrantPattern> grantsOf(RoleRow row,
                                               String key) {
        if (row == null || row.definition().grants() == null) {
            return List.of();
        }
        return row.definition().grants().stream()
                .filter(grant -> RbacDecisionEngine
                        .permissionMatches(grant.permission(), key))
                .map(grant -> new GrantPattern(grant.permission(),
                        grant.effect(), grant.scope()))
                .sorted(Comparator.comparing(GrantPattern::permission)
                        .thenComparing(GrantPattern::effect))
                .toList();
    }

    /** Effect rút gọn allow/deny/none cho client hiển thị. */
    static String plainEffect(String detailedEffect) {
        return switch (detailedEffect) {
            case "allow", "wildcard-allow", "scoped-allow" -> "allow";
            case "deny", "wildcard-deny", "scoped-deny" -> "deny";
            default -> "none";
        };
    }

    static boolean hasTenantWildcard(RoleRow row, String key) {
        return row != null && row.definition().grants() != null
                && row.definition().grants().stream().anyMatch(
                        grant -> grant.scope().tenantScope()
                                && !grant.permission().equals(key)
                                && RbacDecisionEngine
                                        .permissionMatches(
                                                grant.permission(),
                                                key));
    }

    /** Mẫu grant quyết định effect published, null khi none. */
    static String sourceOf(RoleRow row, String key) {
        if (row == null || row.definition().grants() == null) {
            return null;
        }
        String effect = effectOf(row, key);
        boolean deny = effect.endsWith("deny");
        boolean wildcard = effect.startsWith("wildcard");
        if ("none".equals(effect)) {
            return null;
        }
        return row.definition().grants().stream()
                .filter(grant -> grant.scope().tenantScope()
                        && grant.denyEffect() == deny
                        && grant.permission().equals(key) != wildcard
                        && RbacDecisionEngine.permissionMatches(
                                grant.permission(), key))
                .map(Grant::permission).sorted().findFirst()
                .orElse(null);
    }

    private static final String FEAT_DENY_PREFIX = "featdeny-";

    static boolean isSystemRole(String roleKey) {
        return SYSTEM_ROLE_KEYS.contains(roleKey)
                || roleKey.startsWith(FEAT_PREFIX)
                || roleKey.startsWith(FEAT_DENY_PREFIX);
    }

    static boolean isManagedRole(String roleKey) {
        return roleKey.startsWith(FEAT_PREFIX)
                || roleKey.startsWith(FEAT_DENY_PREFIX);
    }

    /** Khoá role quản lý allow của một permission: feat-<slug>. */
    static String featRoleKey(String key) {
        return managedRoleKey(FEAT_PREFIX, key);
    }

    /**
     * Khoá role quản lý deny trực tiếp theo tính năng:
     * featdeny-<slug>, đúng một grant deny chính xác scope
     * tenant. Deny tenant thắng allow tenant trong engine nên
     * chủ thể bị chặn kể cả khi role khác cho allow.
     */
    static String featDenyRoleKey(String key) {
        return managedRoleKey(FEAT_DENY_PREFIX, key);
    }

    private static String managedRoleKey(String prefix, String key) {
        String slug = prefix + key.replace(':', '-');
        if (slug.length() <= 64) {
            return slug;
        }
        // Khoá permission rất dài: cắt + hậu tố hash giữ duy nhất
        // trong giới hạn khoá role 64 ký tự.
        try {
            String hash = HexFormat.of().formatHex(MessageDigest
                    .getInstance("SHA-256").digest(
                            key.getBytes(StandardCharsets.UTF_8)));
            return slug.substring(0, 55) + "-" + hash.substring(0, 8);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    // ---- thay đổi ------------------------------------------------------

    /** Thay đổi có chạm permission/role nhạy cảm (cần step-up). */
    @Transactional(readOnly = true)
    public boolean requiresStepUp(String tenantId, String key,
                                  ChangesRequest request) {
        if (registry.isSensitive(key)) {
            return true;
        }
        if (request == null || request.roleChanges() == null) {
            return false;
        }
        return request.roleChanges().stream().anyMatch(change ->
                change != null && change.roleKey() != null
                        && roleService.isSensitiveRole(tenantId,
                                change.roleKey()));
    }

    /**
     * Áp dụng thay đổi theo tính năng trong một transaction: lỗi
     * giữa chừng rollback toàn bộ, không áp dụng dở dang. Phần
     * publish nhạy cảm trả về ở {@code pendingApprovals} và chưa
     * có hiệu lực (chủ thể chưa được gán) cho tới khi người thứ
     * hai duyệt qua đường publish-approvals hiện có.
     */
    @Transactional
    public ChangesResult changes(String tenantId, String actor,
                                 Set<String> actorGroups, String key,
                                 ChangesRequest request) {
        requirePermission(key);
        if (request == null) {
            throw RbacException.invalid("Thiếu nội dung thay đổi");
        }
        List<RoleChange> roleChanges = request.roleChanges() == null
                ? List.of() : request.roleChanges();
        List<SubjectChange> subjectChanges =
                request.subjectChanges() == null ? List.of()
                        : request.subjectChanges();
        if (roleChanges.isEmpty() && subjectChanges.isEmpty()) {
            throw RbacException.invalid("Không có thay đổi nào");
        }
        String reason = validateTerms(key, request,
                subjectChanges);
        List<RolePlan> plans = planRoleChanges(tenantId, key,
                roleChanges);
        validateSubjectChanges(tenantId, actor, actorGroups, key,
                subjectChanges);

        List<AppliedChange> applied = new ArrayList<>();
        List<PendingChange> pending = new ArrayList<>();
        for (RolePlan plan : plans) {
            applyRoleChange(tenantId, actor, key, reason, plan,
                    applied, pending);
        }
        applySubjectChanges(tenantId, actor, actorGroups, key,
                reason, request.expiresAt(), subjectChanges,
                applied, pending);
        return new ChangesResult(key, featRoleKey(key),
                List.copyOf(applied), List.copyOf(pending));
    }

    /**
     * Kiểm tra toàn bộ yêu cầu mà không ghi gì (matrix batch gọi
     * cho mọi hàng trước khi áp hàng đầu tiên, tránh áp dở dang
     * khi một ô sai; transaction vẫn là lưới cuối).
     */
    void validateChanges(String tenantId, String actor,
                         Set<String> actorGroups, String key,
                         ChangesRequest request) {
        requirePermission(key);
        if (request == null) {
            throw RbacException.invalid("Thiếu nội dung thay đổi");
        }
        List<RoleChange> roleChanges = request.roleChanges() == null
                ? List.of() : request.roleChanges();
        List<SubjectChange> subjectChanges =
                request.subjectChanges() == null ? List.of()
                        : request.subjectChanges();
        if (roleChanges.isEmpty() && subjectChanges.isEmpty()) {
            throw RbacException.invalid("Không có thay đổi nào");
        }
        validateTerms(key, request, subjectChanges);
        planRoleChanges(tenantId, key, roleChanges);
        validateSubjectChanges(tenantId, actor, actorGroups, key,
                subjectChanges);
    }

    private record RolePlan(String roleKey, String effect,
                            RoleDefinition newDefinition,
                            boolean unchanged,
                            String currentEffect) {
    }

    private String validateTerms(String key,
                                 ChangesRequest request,
                                 List<SubjectChange> subjectChanges) {
        String reason = request.reason() == null ? null
                : request.reason().trim();
        if (reason != null && reason.isEmpty()) {
            reason = null;
        }
        if (reason != null && reason.length() > MAX_TEXT) {
            throw RbacException.invalid("reason quá dài");
        }
        Instant now = Instant.now();
        if (request.expiresAt() != null
                && !request.expiresAt().isAfter(now)) {
            throw RbacException.invalid(
                    "expiresAt phải ở tương lai");
        }
        if (request.expiresAt() != null && request.expiresAt()
                .isAfter(now.plus(RbacRoleService
                        .MAX_DIRECT_ASSIGNMENT))) {
            throw RbacException.invalid(
                    "Hạn gán theo tính năng tối đa 366 ngày");
        }
        if (!subjectChanges.isEmpty()) {
            // Doanh nghiệp thường: vai/nhóm là cấu trúc bền, gán
            // không hạn, lý do chỉ để audit. Chỉ cấp trực tiếp
            // người dùng và quyền nhạy cảm mới bắt buộc lý do +
            // hạn; hạn tạm thời tự chọn cũng cần lý do.
            boolean sensitive = registry.isSensitive(key);
            boolean needsReason = sensitive
                    || request.expiresAt() != null
                    || subjectChanges.stream().anyMatch(
                            change -> change != null
                                    && "user".equals(
                                            change.subjectType()));
            if (needsReason && reason == null) {
                throw RbacException.invalid(
                        "Cấp trực tiếp người dùng, quyền nhạy cảm "
                                + "hoặc gán tạm thời bắt buộc có "
                                + "lý do");
            }
            boolean needsExpiry = subjectChanges.stream()
                    .anyMatch(change -> change != null
                            && !"none".equals(
                                    change.effectiveEffect())
                            && change.effectiveEffect() != null
                            && (sensitive || "user".equals(
                                    change.subjectType())));
            if (needsExpiry && request.expiresAt() == null) {
                throw RbacException.invalid(
                        "Cấp trực tiếp người dùng hoặc quyền nhạy "
                                + "cảm bắt buộc có hạn dùng");
            }
        }
        return reason;
    }

    private List<RolePlan> planRoleChanges(String tenantId, String key,
                                           List<RoleChange> changes) {
        List<RolePlan> plans = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        for (RoleChange change : changes) {
            if (change == null || change.roleKey() == null
                    || change.roleKey().isBlank()) {
                throw RbacException.invalid("roleKey bắt buộc");
            }
            String roleKey = change.roleKey().trim();
            if (!seen.add(roleKey)) {
                throw RbacException.invalid(
                        "roleChanges trùng vai trò " + roleKey);
            }
            String effect = change.effect();
            if (!"allow".equals(effect) && !"deny".equals(effect)
                    && !"none".equals(effect)) {
                throw RbacException.invalid(
                        "effect phải là allow, deny hoặc none");
            }
            if (isManagedRole(roleKey)) {
                throw RbacException.conflict(
                        "Vai trò quản lý theo tính năng bị khoá ở "
                                + "đây; chọn/bỏ chọn chủ thể thay vì "
                                + "sửa vai trò " + roleKey);
            }
            var draft = store.findByStatus(tenantId, roleKey,
                    RbacModels.STATUS_DRAFT);
            var published = store.findByStatus(tenantId, roleKey,
                    RbacModels.STATUS_PUBLISHED);
            if (draft.isEmpty() && published.isEmpty()) {
                if (store.maxVersion(tenantId, roleKey) == 0) {
                    throw RbacException.notFound();
                }
                throw RbacException.conflict(
                        "Vai trò " + roleKey + " không có bản nháp "
                                + "hay bản đang hiệu lực; mở màn hình "
                                + "vai trò để xử lý");
            }
            RoleRow base = draft.orElseGet(published::get);
            List<Grant> baseGrants = base.definition().grants() == null
                    ? List.of() : base.definition().grants();
            boolean wildcardAllow = false;
            boolean wildcardDeny = false;
            for (Grant grant : baseGrants) {
                if (grant.scope().tenantScope()
                        && !grant.permission().equals(key)
                        && RbacDecisionEngine.permissionMatches(
                                grant.permission(), key)) {
                    if (grant.denyEffect()) {
                        wildcardDeny = true;
                    } else {
                        wildcardAllow = true;
                    }
                }
            }
            if (SYSTEM_ROLE_KEYS.contains(roleKey)
                    && (wildcardAllow || wildcardDeny)) {
                throw RbacException.conflict(
                        "Vai trò hệ thống " + roleKey + " cấp quyền "
                                + "này bằng mẫu wildcard nên bị khoá "
                                + "ở màn hình tính năng; sửa tại màn "
                                + "hình vai trò");
            }
            if ("allow".equals(effect) && wildcardDeny) {
                throw RbacException.conflict(
                        "Vai trò " + roleKey + " đang deny quyền này "
                                + "bằng mẫu wildcard; grant chính xác "
                                + "không thắng được, sửa tại màn hình "
                                + "vai trò");
            }
            if ("none".equals(effect)
                    && (wildcardAllow || wildcardDeny)) {
                throw RbacException.conflict(
                        "Vai trò " + roleKey + " cấp quyền này bằng "
                                + "mẫu wildcard nên không đưa về none "
                                + "được ở đây; sửa tại màn hình vai "
                                + "trò");
            }
            List<Grant> newGrants = new ArrayList<>();
            for (Grant grant : baseGrants) {
                boolean exactTenant = grant.permission().equals(key)
                        && grant.scope().tenantScope();
                if (!exactTenant) {
                    newGrants.add(grant);
                }
            }
            if (!"none".equals(effect)) {
                newGrants.add(new Grant(key, effect, Scope.tenant()));
            }
            boolean unchanged = draft.isEmpty()
                    && Set.copyOf(newGrants).equals(
                            Set.copyOf(baseGrants));
            plans.add(new RolePlan(roleKey, effect,
                    new RoleDefinition(base.definition().displayName(),
                            base.definition().description(),
                            newGrants),
                    unchanged, effectOf(published.orElse(null), key)));
        }
        return plans;
    }

    private void validateSubjectChanges(String tenantId, String actor,
                                        Set<String> actorGroups,
                                        String key,
                                        List<SubjectChange> changes) {
        Set<String> seen = new LinkedHashSet<>();
        for (SubjectChange change : changes) {
            if (change == null
                    || (!RbacModels.SUBJECT_USER.equals(
                            change.subjectType())
                            && !RbacModels.SUBJECT_GROUP.equals(
                                    change.subjectType()))) {
                throw RbacException.invalid(
                        "subjectType phải là user hoặc group");
            }
            if (change.subjectId() == null
                    || change.subjectId().isBlank()
                    || change.subjectId().trim().length() > MAX_TEXT) {
                throw RbacException.invalid("subjectId bắt buộc");
            }
            String effect = change.effectiveEffect();
            if (effect == null || (!"allow".equals(effect)
                    && !"deny".equals(effect)
                    && !"none".equals(effect))) {
                throw RbacException.invalid(
                        "effect chủ thể phải là allow, deny hoặc "
                                + "none (hoặc selected true/false)");
            }
            if (change.effect() != null
                    && change.selected() != null
                    && change.selected() != !"none".equals(effect)) {
                throw RbacException.invalid(
                        "selected và effect mâu thuẫn nhau");
            }
            String subject = change.subjectId().trim();
            if (!seen.add(change.subjectType() + "\0" + subject)) {
                throw RbacException.invalid(
                        "subjectChanges trùng chủ thể " + subject);
            }
            requireKnownSubject(tenantId, change.subjectType(),
                    subject);
            if (registry.isSensitive(key)
                    && "allow".equals(effect)
                    && ((RbacModels.SUBJECT_USER.equals(
                            change.subjectType())
                            && subject.equals(actor))
                            || (RbacModels.SUBJECT_GROUP.equals(
                                    change.subjectType())
                                    && actorGroups != null
                                    && actorGroups.contains(
                                            subject)))) {
                throw RbacException.sodDynamic(
                        "Không tự cấp quyền nhạy cảm cho chính mình");
            }
        }
    }

    /** Luật chủ thể thật dùng chung: KnownSubjectGuard dùng chung. */
    private void requireKnownSubject(String tenantId,
                                     String subjectType,
                                     String subject) {
        subjectGuard.requireKnownSubject(tenantId, subjectType,
                subject);
    }

    private void applyRoleChange(String tenantId, String actor,
                                 String key, String reason,
                                 RolePlan plan,
                                 List<AppliedChange> applied,
                                 List<PendingChange> pending) {
        if (plan.unchanged()) {
            applied.add(new AppliedChange("role", plan.roleKey(),
                    plan.effect(), plan.currentEffect(), null, null,
                    null, null, null, true));
            return;
        }
        roleService.saveDraft(tenantId, actor, plan.roleKey(),
                plan.newDefinition());
        PublishOutcome outcome = roleService.publish(tenantId, actor,
                plan.roleKey());
        if (outcome.published()) {
            String resulting = effectOfGrants(
                    outcome.role().definition().grants(), key);
            applied.add(new AppliedChange("role", plan.roleKey(),
                    plan.effect(), resulting, null, null, null, null,
                    null, false));
            audit(tenantId, actor, key,
                    "role " + plan.roleKey() + " effect="
                            + plan.effect() + " resulting="
                            + resulting + reasonSuffix(reason));
        } else {
            pending.add(PendingChange.of("role", plan.roleKey(),
                    plan.effect(), null, null, null,
                    outcome.approval()));
            audit(tenantId, actor, key,
                    "role " + plan.roleKey() + " effect="
                            + plan.effect()
                            + " pendingApproval="
                            + outcome.approval().id()
                            + reasonSuffix(reason));
        }
    }

    private void applySubjectChanges(String tenantId, String actor,
                                     Set<String> actorGroups,
                                     String key, String reason,
                                     Instant expiresAt,
                                     List<SubjectChange> changes,
                                     List<AppliedChange> applied,
                                     List<PendingChange> pending) {
        if (changes.isEmpty()) {
            return;
        }
        String featRoleKey = featRoleKey(key);
        String featDenyRoleKey = featDenyRoleKey(key);
        boolean anyAllow = changes.stream().anyMatch(change ->
                "allow".equals(change.effectiveEffect()));
        boolean anyDeny = changes.stream().anyMatch(change ->
                "deny".equals(change.effectiveEffect()));
        // Cấp allow nhạy cảm luôn qua duyệt hai người, kể cả khi
        // role quản lý đã publish từ lần cấp trước: draft giống
        // hệt được publish lại qua yêu cầu duyệt, gán chờ lưu bền
        // và tự áp khi người thứ hai duyệt. Deny/none là thu hẹp
        // quyền nên áp ngay.
        PublishOutcome allowOutcome = anyAllow
                ? ensureManagedRole(tenantId, actor, key,
                        featRoleKey, RbacModels.EFFECT_ALLOW,
                        registry.isSensitive(key))
                : null;
        boolean allowPending = allowOutcome != null
                && !allowOutcome.published();
        PublishOutcome denyOutcome = anyDeny
                ? ensureManagedRole(tenantId, actor, key,
                        featDenyRoleKey, RbacModels.EFFECT_DENY,
                        false)
                : null;
        boolean denyPending = denyOutcome != null
                && !denyOutcome.published();
        Instant now = Instant.now();
        // Hash đóng băng từng payload + toàn tập của approval.
        java.util.Map<String, String> payloadHashes =
                new java.util.HashMap<>();
        String allowSetHash = null;
        String denySetHash = null;
        if (allowPending) {
            List<String> hashes = new ArrayList<>();
            for (SubjectChange change : changes) {
                if (!"allow".equals(change.effectiveEffect())) {
                    continue;
                }
                String hash = PendingGrantHash.payloadHash(
                        tenantId, allowOutcome.approval().id(), key,
                        featRoleKey, change.subjectType(),
                        change.subjectId().trim(), "allow",
                        "tenant", null, reason, expiresAt, actor);
                payloadHashes.put("allow\0" + change.subjectType()
                        + "\0" + change.subjectId().trim(), hash);
                hashes.add(hash);
            }
            allowSetHash = PendingGrantHash.setHash(hashes);
        }
        if (denyPending) {
            List<String> hashes = new ArrayList<>();
            for (SubjectChange change : changes) {
                if (!"deny".equals(change.effectiveEffect())) {
                    continue;
                }
                String hash = PendingGrantHash.payloadHash(
                        tenantId, denyOutcome.approval().id(), key,
                        featDenyRoleKey, change.subjectType(),
                        change.subjectId().trim(), "deny",
                        "tenant", null, reason, expiresAt, actor);
                payloadHashes.put("deny\0" + change.subjectType()
                        + "\0" + change.subjectId().trim(), hash);
                hashes.add(hash);
            }
            denySetHash = PendingGrantHash.setHash(hashes);
        }
        for (SubjectChange change : changes) {
            String subject = change.subjectId().trim();
            String effect = change.effectiveEffect();
            if ("allow".equals(effect) && allowPending) {
                String payloadHash = payloadHashes.get(
                        "allow\0" + change.subjectType() + "\0"
                                + subject);
                long pendingId = store.insertPendingSubjectGrant(
                        tenantId, allowOutcome.approval().id(), key,
                        featRoleKey, change.subjectType(), subject,
                        "allow", reason, expiresAt, actor,
                        payloadHash, allowSetHash, "tenant", null,
                        now);
                pending.add(PendingChange.of("subject", featRoleKey,
                        "allow", change.subjectType(), subject, true,
                        allowOutcome.approval()));
                audit(tenantId, actor, key,
                        "subject " + change.subjectType() + ":"
                                + subject + " effect=allow"
                                + " pendingApproval="
                                + allowOutcome.approval().id()
                                + " pendingGrant=" + pendingId
                                + " payloadHash=" + payloadHash
                                + " setHash=" + allowSetHash
                                + " expiresAt=" + expiresAt
                                + reasonSuffix(reason));
                continue;
            }
            if ("deny".equals(effect) && denyPending) {
                // Deny không nhạy cảm nên thực tế không chờ; giữ
                // đường pending bền nếu luật nhạy cảm đổi sau này.
                String payloadHash = payloadHashes.get(
                        "deny\0" + change.subjectType() + "\0"
                                + subject);
                long pendingId = store.insertPendingSubjectGrant(
                        tenantId, denyOutcome.approval().id(), key,
                        featDenyRoleKey, change.subjectType(),
                        subject, "deny", reason, expiresAt, actor,
                        payloadHash, denySetHash, "tenant", null,
                        now);
                pending.add(PendingChange.of("subject",
                        featDenyRoleKey, "deny",
                        change.subjectType(), subject, true,
                        denyOutcome.approval()));
                audit(tenantId, actor, key,
                        "subject " + change.subjectType() + ":"
                                + subject + " effect=deny"
                                + " pendingApproval="
                                + denyOutcome.approval().id()
                                + " pendingGrant=" + pendingId
                                + reasonSuffix(reason));
                continue;
            }
            AssignmentView allowExisting = managedAssignment(
                    tenantId, featRoleKey, change.subjectType(),
                    subject);
            AssignmentView denyExisting = managedAssignment(
                    tenantId, featDenyRoleKey, change.subjectType(),
                    subject);
            if ("none".equals(effect)) {
                boolean changed = false;
                if (allowExisting != null) {
                    roleService.unassign(tenantId, actor,
                            featRoleKey, allowExisting.id());
                    changed = true;
                }
                if (denyExisting != null) {
                    roleService.unassign(tenantId, actor,
                            featDenyRoleKey, denyExisting.id());
                    changed = true;
                }
                applied.add(new AppliedChange("subject", featRoleKey,
                        "none", "none", change.subjectType(),
                        subject, false,
                        allowExisting == null ? null
                                : allowExisting.id(),
                        null, !changed));
                if (changed) {
                    audit(tenantId, actor, key,
                            "subject " + change.subjectType() + ":"
                                    + subject + " effect=none"
                                    + reasonSuffix(reason));
                }
                continue;
            }
            boolean deny = "deny".equals(effect);
            String managedKey = deny ? featDenyRoleKey : featRoleKey;
            AssignmentView existing = deny ? denyExisting
                    : allowExisting;
            AssignmentView opposite = deny ? allowExisting
                    : denyExisting;
            if (opposite != null) {
                roleService.unassign(tenantId, actor,
                        deny ? featRoleKey : featDenyRoleKey,
                        opposite.id());
            }
            if (existing != null && existing.activeAt(now)
                    && opposite == null) {
                applied.add(new AppliedChange("subject", managedKey,
                        effect, effect, change.subjectType(),
                        subject, true, existing.id(),
                        existing.expiresAt(), true));
                continue;
            }
            if (existing != null && !existing.activeAt(now)) {
                // Gán cũ hết hạn: assign() gia hạn bằng hàng mới.
            } else if (existing != null) {
                applied.add(new AppliedChange("subject", managedKey,
                        effect, effect, change.subjectType(),
                        subject, true, existing.id(),
                        existing.expiresAt(), false));
                audit(tenantId, actor, key,
                        "subject " + change.subjectType() + ":"
                                + subject + " effect=" + effect
                                + " assignment=" + existing.id()
                                + reasonSuffix(reason));
                continue;
            }
            AssignmentView assigned = roleService.assignApproved(
                    tenantId, actor, actorGroups, managedKey,
                    change.subjectType(), subject, Scope.tenant(),
                    expiresAt, reason);
            applied.add(new AppliedChange("subject", managedKey,
                    effect, effect, change.subjectType(), subject,
                    true, assigned.id(), assigned.expiresAt(),
                    false));
            audit(tenantId, actor, key,
                    "subject " + change.subjectType() + ":"
                            + subject + " effect=" + effect
                            + " assignment=" + assigned.id()
                            + " expiresAt=" + expiresAt
                            + reasonSuffix(reason));
        }
    }

    /**
     * Bảo đảm role quản lý (allow feat-* hoặc deny featdeny-*)
     * tồn tại với đúng một grant chính xác scope tenant và đã
     * publish; tạo lười khi chưa có. {@code forceApproval} (cấp
     * allow nhạy cảm): luôn đi qua publish/duyệt hai người kể cả
     * khi bản published đã đúng nội dung — draft giống hệt được
     * tạo và publish qua yêu cầu duyệt, không publish ngay.
     */
    private PublishOutcome ensureManagedRole(String tenantId,
                                             String actor,
                                             String key,
                                             String managedRoleKey,
                                             String effect,
                                             boolean forceApproval) {
        List<Grant> desired = List.of(new Grant(key, effect,
                Scope.tenant()));
        var published = store.findByStatus(tenantId, managedRoleKey,
                RbacModels.STATUS_PUBLISHED);
        var draft = store.findByStatus(tenantId, managedRoleKey,
                RbacModels.STATUS_DRAFT);
        if (!forceApproval && published.isPresent()
                && draft.isEmpty()
                && grantsEqual(published.get().definition(),
                        desired)) {
            return new PublishOutcome(true,
                    roleService.getRole(tenantId, managedRoleKey,
                            published.get().version()),
                    null);
        }
        if (draft.isEmpty()
                || !grantsEqual(draft.get().definition(), desired)) {
            PermissionDef def = registry.find(key).orElseThrow();
            boolean deny = RbacModels.EFFECT_DENY.equals(effect);
            roleService.saveDraft(tenantId, actor, managedRoleKey,
                    new RoleDefinition(
                            (deny ? "Chặn tính năng: "
                                    : "Tính năng: ")
                                    + def.description(),
                            "Vai trò quản lý tự động cho quyền trực "
                                    + "tiếp " + effect + " " + key
                                    + " theo tính năng",
                            desired));
        }
        // Cấp nhạy cảm: approval MỚI đóng băng đúng tập grant
        // của yêu cầu này, không piggyback approval đang chờ.
        return forceApproval
                ? roleService.publishFreshApproval(tenantId, actor,
                        managedRoleKey)
                : roleService.publish(tenantId, actor,
                        managedRoleKey);
    }

    private static boolean grantsEqual(RoleDefinition definition,
                                       List<Grant> desired) {
        return definition != null && definition.grants() != null
                && Set.copyOf(definition.grants())
                        .equals(Set.copyOf(desired));
    }

    private AssignmentView managedAssignment(String tenantId,
                                             String managedRoleKey,
                                             String subjectType,
                                             String subject) {
        if (store.maxVersion(tenantId, managedRoleKey) == 0) {
            return null;
        }
        return store.listAssignments(tenantId, managedRoleKey)
                .stream()
                .filter(assignment -> assignment.subjectType()
                        .equals(subjectType)
                        && assignment.subjectId().equals(subject)
                        && assignment.scope().tenantScope())
                .findFirst().orElse(null);
    }

    // ---- preview -------------------------------------------------------

    @Transactional(readOnly = true)
    public PreviewResult preview(String tenantId, String userId,
                                 String key) {
        if (userId == null || userId.isBlank()) {
            throw RbacException.invalid("userId bắt buộc");
        }
        if (!registry.isRegistered(key)) {
            throw RbacException.invalid(
                    "permission chưa đăng ký trong registry");
        }
        String user = userId.trim();
        List<String> groups = List.of();
        boolean resolved = false;
        String note = null;
        if (membership == null) {
            note = "Không resolve được group chuẩn: bean "
                    + "CanonicalMembership không có mặt; quyết định "
                    + "chỉ xét gán trực tiếp user, group và bypass "
                    + "legacy chưa được xét";
        } else {
            try {
                // authorities = group + role chuẩn hợp nhất
                // authority claims IdP lần xác thực gần nhất:
                // đúng tập group phiên thật mang theo khi
                // enforce (admin/access-hub của user IdP thật
                // không nằm trong catalog seed vẫn phải thấy).
                Set<String> authorities = membership
                        .authoritiesForUser(tenantId, user);
                if (authorities == null) {
                    authorities = membership.groupsForUser(tenantId,
                            user);
                }
                Set<String> seen = membership.seenAuthorities(
                        tenantId, user);
                if (authorities == null && seen == null) {
                    note = "Không resolve được group chuẩn: "
                            + "membership trả null và user chưa "
                            + "từng đăng nhập qua IdP; quyết định "
                            + "chỉ xét gán trực tiếp user, group "
                            + "và bypass legacy chưa được xét";
                } else {
                    java.util.TreeSet<String> union =
                            new java.util.TreeSet<>();
                    if (authorities != null) {
                        union.addAll(authorities);
                    }
                    if (seen != null) {
                        union.addAll(seen);
                    }
                    groups = union.stream()
                            .filter(group -> group != null
                                    && !group.isBlank())
                            .map(String::trim).distinct().sorted()
                            .toList();
                    resolved = true;
                    if (groups.isEmpty() && seen == null) {
                        note = "User chưa từng đăng nhập qua "
                                + "nhà cung cấp danh tính và "
                                + "không có membership chuẩn: "
                                + "preview chỉ xét gán trực tiếp; "
                                + "group phía IdP (nếu có) sẽ "
                                + "thấy sau lần đăng nhập đầu";
                    }
                }
            } catch (RuntimeException e) {
                LOG.warn("RBAC preview membership lookup failed "
                        + "tenant={}", tenantId, e);
                note = "Không resolve được group chuẩn ("
                        + e.getClass().getSimpleName()
                        + "); quyết định chỉ xét gán trực tiếp user, "
                        + "group và bypass legacy chưa được xét";
            }
        }
        Decision decision = roleService.decide(tenantId, user,
                Set.copyOf(groups), key, List.of());
        List<String> legacyGroups = groups.stream()
                .filter(group -> "admin".equals(group)
                        || "access-slas".equals(group))
                .toList();
        boolean legacyBypass = groups.contains("admin")
                || groups.contains("access-slas")
                        && LEGACY_SLA_PERMISSIONS.contains(key);
        boolean effective = decision.allowed() || legacyBypass;
        String legacyDetail = null;
        if (legacyBypass) {
            List<String> applicable = new ArrayList<>();
            if (groups.contains("admin")) {
                applicable.add("admin");
            }
            if (groups.contains("access-slas")
                    && LEGACY_SLA_PERMISSIONS.contains(key)) {
                applicable.add("access-slas");
            }
            legacyDetail = "Quyền còn qua group legacy: "
                    + String.join(", ", applicable);
        } else if (!legacyGroups.isEmpty()) {
            legacyDetail = "Group legacy "
                    + String.join(", ", legacyGroups)
                    + " không mở quyền này";
        }
        return new PreviewResult(user, key, groups, groups, resolved,
                decision, legacyBypass, legacyGroups, legacyDetail,
                effective, effective, note);
    }

    /**
     * Mô phỏng JWT claims (groups + roles) của một user trên một
     * permission, đối chiếu membership chuẩn của tenant caller.
     * Không nhận tenant từ claims; claim rỗng/trùng được chuẩn
     * hoá, quá 200 authority mỗi claim là 400.
     */
    @Transactional(readOnly = true)
    public ClaimsPreviewResult previewClaims(String tenantId,
                                             String userId,
                                             String key,
                                             List<String> groupsClaim,
                                             List<String> rolesClaim,
                                             List<Scope> scopePath) {
        if (userId == null || userId.isBlank()) {
            throw RbacException.invalid("userId bắt buộc");
        }
        if (!registry.isRegistered(key)) {
            throw RbacException.invalid(
                    "permission chưa đăng ký trong registry");
        }
        String user = userId.trim();
        List<String> claimGroups = normalizeClaim(groupsClaim,
                "groups");
        List<String> claimRoles = normalizeClaim(rolesClaim,
                "roles");
        java.util.TreeSet<String> mapped = new java.util.TreeSet<>(
                claimGroups);
        mapped.addAll(claimRoles);
        List<String> warnings = new ArrayList<>();
        List<String> canonical = List.of();
        boolean canonicalResolved = false;
        if (membership == null) {
            warnings.add("Không resolve được membership chuẩn: "
                    + "quyết định hiệu lực tạm tin nguyên authority "
                    + "từ claims, chưa đối chiếu canonical");
        } else {
            try {
                Set<String> authorities = membership
                        .authoritiesForUser(tenantId, user);
                Set<String> seen = membership.seenAuthorities(
                        tenantId, user);
                if (authorities == null && seen == null) {
                    warnings.add("Membership chuẩn trả null và "
                            + "user chưa từng đăng nhập qua IdP: "
                            + "quyết định hiệu lực tạm tin nguyên "
                            + "authority từ claims");
                } else {
                    java.util.TreeSet<String> union =
                            new java.util.TreeSet<>();
                    if (authorities != null) {
                        union.addAll(authorities);
                    }
                    if (seen != null) {
                        union.addAll(seen);
                    }
                    // Canonical giao như decide: chỉ authority
                    // còn trong danh mục chuẩn (listGroups) hoặc
                    // group hệ thống legacy mới tính; seen claim
                    // của group đã gỡ canonical không tự thành
                    // canonical.
                    Set<String> catalog = new java.util.HashSet<>();
                    for (var group : membership
                            .listGroups(tenantId)) {
                        if (group != null && group.active()) {
                            catalog.add(group.groupKey());
                        }
                    }
                    canonical = union.stream()
                            .filter(a -> a != null && !a.isBlank())
                            .map(String::trim).distinct()
                            .filter(a -> catalog.contains(a)
                                    || a.equals("admin")
                                    || a.startsWith("access-"))
                            .sorted().toList();
                    canonicalResolved = true;
                }
            } catch (RuntimeException e) {
                LOG.warn("RBAC claims preview membership failed "
                        + "tenant={}", tenantId, e);
                warnings.add("Không resolve được membership chuẩn ("
                        + e.getClass().getSimpleName()
                        + "): quyết định hiệu lực tạm tin nguyên "
                        + "authority từ claims");
            }
        }
        List<String> unknown = List.of();
        List<String> effectiveAuthorities;
        if (canonicalResolved) {
            Set<String> canonicalSet = Set.copyOf(canonical);
            unknown = mapped.stream()
                    .filter(a -> !canonicalSet.contains(a)).toList();
            effectiveAuthorities = mapped.stream()
                    .filter(canonicalSet::contains).toList();
            if (!unknown.isEmpty()) {
                warnings.add("Authority chỉ có trong claims, "
                        + "không có trong membership chuẩn của "
                        + "tenant nên bị loại khỏi quyết định hiệu "
                        + "lực: " + String.join(", ", unknown));
            }
            List<String> missing = canonical.stream()
                    .filter(a -> !mapped.contains(a)).toList();
            if (!missing.isEmpty()) {
                warnings.add("Membership chuẩn có authority "
                        + "claims không mang theo (đồng bộ sau đăng "
                        + "nhập có thể bổ sung ở phiên thật): "
                        + String.join(", ", missing));
            }
        } else {
            effectiveAuthorities = List.copyOf(mapped);
        }
        Decision decision = roleService.decide(tenantId, user,
                Set.copyOf(effectiveAuthorities), key, scopePath);
        Decision rawDecision = roleService.decideRawClaims(
                tenantId, user, Set.copyOf(mapped), key, scopePath);
        boolean legacyBypass = effectiveAuthorities.contains("admin")
                || effectiveAuthorities.contains("access-slas")
                        && LEGACY_SLA_PERMISSIONS.contains(key);
        return new ClaimsPreviewResult(user, key, claimGroups,
                claimRoles, List.copyOf(mapped), canonical,
                canonicalResolved, unknown, effectiveAuthorities,
                decision, rawDecision, legacyBypass,
                decision.allowed() || legacyBypass,
                List.copyOf(warnings));
    }

    private static List<String> normalizeClaim(List<String> values,
                                               String claimName) {
        if (values == null) {
            return List.of();
        }
        if (values.size() > 200) {
            throw RbacException.invalid(
                    "claim " + claimName + " quá 200 giá trị");
        }
        java.util.TreeSet<String> normalized =
                new java.util.TreeSet<>();
        for (String value : values) {
            if (value == null || value.isBlank()) {
                continue;
            }
            String trimmed = value.trim();
            if (trimmed.length() > MAX_TEXT
                    || trimmed.contains(",")) {
                throw RbacException.invalid("claim " + claimName
                        + " chứa giá trị không hợp lệ");
            }
            normalized.add(trimmed);
        }
        return List.copyOf(normalized);
    }

    // ---- nội bộ --------------------------------------------------------

    private PermissionDef requirePermission(String key) {
        return registry.find(key).orElseThrow(() ->
                new RbacException(RbacException.ERR_NOT_FOUND, 404,
                        "Không tìm thấy quyền"));
    }

    private static String reasonSuffix(String reason) {
        return reason == null ? "" : " reason=" + reason;
    }

    /** Audit lô ô ma trận (matrix service uỷ quyền qua đây). */
    void auditMatrixChange(String tenantId, String actor,
                           String detail) {
        if (auditTrail == null) {
            return;
        }
        try {
            auditTrail.recordInCallerTransaction(
                    AuditTrail.AuditEvent.user(tenantId,
                            AuditDefaults.AUTHORITY,
                            "rbac-permission.matrix-change", actor,
                            "rbacPermission", null,
                            AuditDefaults.SUCCESS, detail)
                            .withContext(AuditTrail.Context.of(
                                    "security", "hub/roles")
                                    .withSensitive(true)));
        } catch (RuntimeException e) {
            LOG.warn("RBAC matrix audit failed tenant={}",
                    tenantId, e);
        }
    }

    private void audit(String tenantId, String actor, String key,
                       String detail) {
        if (auditTrail == null) {
            return;
        }
        try {
            auditTrail.recordInCallerTransaction(
                    AuditTrail.AuditEvent.user(tenantId,
                            AuditDefaults.AUTHORITY,
                            "rbac-permission.role-change", actor,
                            "rbacPermission", key,
                            AuditDefaults.SUCCESS,
                            "permission=" + key + " " + detail)
                            .withContext(AuditTrail.Context.of(
                                    "security", "hub/roles")
                                    .withSensitive(true)));
        } catch (RuntimeException e) {
            LOG.warn("RBAC feature audit failed tenant={} "
                    + "permission={}", tenantId, key, e);
        }
    }
}
