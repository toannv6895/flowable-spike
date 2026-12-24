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
    private AuditTrail auditTrail;

    public RbacFeatureAccessService(RbacStore store,
                                    PermissionRegistry registry,
                                    RbacRoleService roleService) {
        this.store = store;
        this.registry = registry;
        this.roleService = roleService;
    }

    /** Membership chuẩn (tuỳ chọn): preview resolve group từ đây. */
    @Autowired(required = false)
    void setMembership(CanonicalMembership membership) {
        this.membership = membership;
    }

    /** Directory org (tuỳ chọn): chặn gán cho user ma từ sớm. */
    @Autowired(required = false)
    void setOrgDirectory(OrgDirectory orgDirectory) {
        this.orgDirectory = orgDirectory;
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
                                Instant expiresAt, String reason) {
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
                                Boolean assign) {

        public SubjectChange(String subjectType, String subjectId,
                             Boolean selected) {
            this(subjectType, subjectId, selected, null, null);
        }

        /** Trạng thái chọn suy từ selected/action/assign. */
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
            return assign;
        }
    }

    /**
     * Yêu cầu thay đổi theo tính năng. Có {@code subjectChanges}
     * thì {@code reason} bắt buộc cho cả user lẫn group, và
     * {@code expiresAt} bắt buộc khi có chủ thể được chọn (hạn
     * tối đa như gán trực tiếp user).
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
            subjects.add(new SubjectAccess(parts[0], parts[1],
                    plainEffect(detailed), detailed, vias, direct,
                    direct != null, direct != null,
                    terms.expiresAt(), terms.reason()));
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

    private static String subjectEffect(List<Via> vias, String key) {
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

    private static boolean hasTenantWildcard(RoleRow row, String key) {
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
    private static String sourceOf(RoleRow row, String key) {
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

    static boolean isSystemRole(String roleKey) {
        return SYSTEM_ROLE_KEYS.contains(roleKey)
                || roleKey.startsWith(FEAT_PREFIX);
    }

    /** Khoá role quản lý của một permission: feat-<slug>. */
    static String featRoleKey(String key) {
        String slug = FEAT_PREFIX + key.replace(':', '-');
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
        String reason = validateTerms(request, subjectChanges);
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

    private record RolePlan(String roleKey, String effect,
                            RoleDefinition newDefinition,
                            boolean unchanged,
                            String currentEffect) {
    }

    private String validateTerms(ChangesRequest request,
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
            // Đường tính năng bắt buộc lý do cho cả user lẫn group;
            // hạn dùng bắt buộc khi cấp quyền (chọn chủ thể).
            if (reason == null) {
                throw RbacException.invalid(
                        "Thay đổi chủ thể theo tính năng bắt buộc "
                                + "có lý do");
            }
            boolean anySelected = subjectChanges.stream()
                    .anyMatch(change -> change != null
                            && Boolean.TRUE.equals(change.isSelected()));
            if (anySelected && request.expiresAt() == null) {
                throw RbacException.invalid(
                        "Cấp quyền theo tính năng bắt buộc có hạn "
                                + "dùng cho cả user và group");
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
            if (roleKey.startsWith(FEAT_PREFIX)) {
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
            if (change.isSelected() == null) {
                throw RbacException.invalid("selected bắt buộc");
            }
            String subject = change.subjectId().trim();
            if (!seen.add(change.subjectType() + "\0" + subject)) {
                throw RbacException.invalid(
                        "subjectChanges trùng chủ thể " + subject);
            }
            requireKnownSubject(tenantId, change.subjectType(),
                    subject);
            if (registry.isSensitive(key) && change.isSelected()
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

    private void requireKnownSubject(String tenantId,
                                     String subjectType,
                                     String subject) {
        if (RbacModels.SUBJECT_USER.equals(subjectType)
                && orgDirectory != null) {
            var profile = orgDirectory.profileByUserId(tenantId,
                    subject);
            if (profile == null || !profile.active()) {
                throw RbacException.invalid(
                        "Người dùng không tồn tại hoặc không còn "
                                + "hoạt động trong tổ chức");
            }
        }
        if (RbacModels.SUBJECT_GROUP.equals(subjectType)
                && membership != null
                && !membership.groupExists(tenantId, subject)) {
            throw RbacException.invalid(
                    "Nhóm không tồn tại trong danh mục");
        }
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
        boolean anySelected = changes.stream()
                .anyMatch(change -> Boolean.TRUE.equals(
                        change.isSelected()));
        PublishOutcome featOutcome = anySelected
                ? ensureFeatRole(tenantId, actor, key, featRoleKey)
                : null;
        boolean featPending = featOutcome != null
                && !featOutcome.published();
        Instant now = Instant.now();
        for (SubjectChange change : changes) {
            String subject = change.subjectId().trim();
            if (change.isSelected() && featPending) {
                // Publish role quản lý chưa qua duyệt hai người:
                // không gán trước, báo pending rõ ràng.
                pending.add(PendingChange.of("subject", featRoleKey,
                        "allow", change.subjectType(), subject, true,
                        featOutcome.approval()));
                audit(tenantId, actor, key,
                        "subject " + change.subjectType() + ":"
                                + subject + " selected=true"
                                + " pendingApproval="
                                + featOutcome.approval().id()
                                + reasonSuffix(reason));
                continue;
            }
            AssignmentView existing = featAssignment(tenantId,
                    featRoleKey, change.subjectType(), subject);
            if (change.isSelected()) {
                if (existing != null && existing.activeAt(now)) {
                    applied.add(new AppliedChange("subject",
                            featRoleKey, "allow", "allow",
                            change.subjectType(), subject, true,
                            existing.id(), existing.expiresAt(),
                            true));
                    continue;
                }
                AssignmentView assigned = roleService.assign(tenantId,
                        actor, actorGroups, featRoleKey,
                        change.subjectType(), subject, Scope.tenant(),
                        expiresAt, reason);
                applied.add(new AppliedChange("subject", featRoleKey,
                        "allow", "allow", change.subjectType(),
                        subject, true, assigned.id(),
                        assigned.expiresAt(), false));
                audit(tenantId, actor, key,
                        "subject " + change.subjectType() + ":"
                                + subject + " selected=true"
                                + " assignment=" + assigned.id()
                                + " expiresAt=" + expiresAt
                                + reasonSuffix(reason));
            } else if (existing == null) {
                applied.add(new AppliedChange("subject", featRoleKey,
                        "allow", "none", change.subjectType(),
                        subject, false, null, null, true));
            } else {
                roleService.unassign(tenantId, actor, featRoleKey,
                        existing.id());
                applied.add(new AppliedChange("subject", featRoleKey,
                        "allow", "none", change.subjectType(),
                        subject, false, existing.id(), null, false));
                audit(tenantId, actor, key,
                        "subject " + change.subjectType() + ":"
                                + subject + " selected=false"
                                + " assignment=" + existing.id()
                                + reasonSuffix(reason));
            }
        }
    }

    /**
     * Bảo đảm role quản lý tồn tại với đúng một grant allow chính
     * xác scope tenant và đã publish; tạo lười khi chưa có. Draft
     * đúng nội dung sẵn thì publish tiếp (trả lại yêu cầu duyệt
     * đang chờ nếu nhạy cảm, không tạo yêu cầu trùng).
     */
    private PublishOutcome ensureFeatRole(String tenantId,
                                          String actor, String key,
                                          String featRoleKey) {
        List<Grant> desired = List.of(new Grant(key,
                RbacModels.EFFECT_ALLOW, Scope.tenant()));
        var published = store.findByStatus(tenantId, featRoleKey,
                RbacModels.STATUS_PUBLISHED);
        var draft = store.findByStatus(tenantId, featRoleKey,
                RbacModels.STATUS_DRAFT);
        if (published.isPresent() && draft.isEmpty()
                && grantsEqual(published.get().definition(), desired)) {
            return new PublishOutcome(true,
                    roleService.getRole(tenantId, featRoleKey,
                            published.get().version()),
                    null);
        }
        if (draft.isEmpty()
                || !grantsEqual(draft.get().definition(), desired)) {
            PermissionDef def = registry.find(key).orElseThrow();
            roleService.saveDraft(tenantId, actor, featRoleKey,
                    new RoleDefinition(
                            "Tính năng: " + def.description(),
                            "Vai trò quản lý tự động cho quyền trực "
                                    + "tiếp " + key
                                    + " theo tính năng",
                            desired));
        }
        return roleService.publish(tenantId, actor, featRoleKey);
    }

    private static boolean grantsEqual(RoleDefinition definition,
                                       List<Grant> desired) {
        return definition != null && definition.grants() != null
                && Set.copyOf(definition.grants())
                        .equals(Set.copyOf(desired));
    }

    private AssignmentView featAssignment(String tenantId,
                                          String featRoleKey,
                                          String subjectType,
                                          String subject) {
        if (store.maxVersion(tenantId, featRoleKey) == 0) {
            return null;
        }
        return store.listAssignments(tenantId, featRoleKey).stream()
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
                // authorities = group + role chuẩn, đúng tập group
                // phiên đăng nhập mang theo khi enforce thật.
                Set<String> authorities = membership
                        .authoritiesForUser(tenantId, user);
                if (authorities == null) {
                    authorities = membership.groupsForUser(tenantId,
                            user);
                }
                if (authorities == null) {
                    note = "Không resolve được group chuẩn: "
                            + "membership trả null; quyết định chỉ "
                            + "xét gán trực tiếp user, group và bypass "
                            + "legacy chưa được xét";
                } else {
                    groups = authorities.stream()
                            .filter(group -> group != null
                                    && !group.isBlank())
                            .map(String::trim).distinct().sorted()
                            .toList();
                    resolved = true;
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

    // ---- nội bộ --------------------------------------------------------

    private PermissionDef requirePermission(String key) {
        return registry.find(key).orElseThrow(() ->
                new RbacException(RbacException.ERR_NOT_FOUND, 404,
                        "Không tìm thấy quyền"));
    }

    private static String reasonSuffix(String reason) {
        return reason == null ? "" : " reason=" + reason;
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
