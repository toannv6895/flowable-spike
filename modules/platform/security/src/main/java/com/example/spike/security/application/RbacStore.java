package com.example.spike.security.application;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import com.example.spike.security.api.RbacModels.AssignmentView;
import com.example.spike.security.api.RbacModels.PublishApprovalView;
import com.example.spike.security.api.RbacModels.RoleDefinition;
import com.example.spike.security.api.RbacModels.Scope;
import com.example.spike.security.api.RbacModels.ShadowDecisionView;
import com.example.spike.security.api.RbacModels.SodRuleView;

/**
 * Persistence port của RBAC nền. Mọi truy vấn đều kèm tenant —
 * role/assignment của tenant khác không bao giờ lộ qua port này.
 * Một draft và một published duy nhất cho mỗi (tenant, roleKey)
 * do service giữ trong transaction, DB giữ unique version.
 */
public interface RbacStore {

    String PENDING_GRANT_PENDING = "pending";
    String PENDING_GRANT_APPLIED = "applied";
    String PENDING_GRANT_REJECTED = "rejected";
    String PENDING_GRANT_SUPERSEDED = "superseded";
    String PENDING_GRANT_BLOCKED = "blocked";
    String PENDING_GRANT_EXPIRED = "expired";

    /**
     * Gán chủ thể theo tính năng đang chờ duyệt hai người (lát
     * matrix): yêu cầu cấp quyền nhạy cảm lưu bền theo
     * {@code approvalId} của publish role quản lý; người thứ
     * hai duyệt thì hệ thống tự gán, từ chối/hết hạn/draft đổi
     * thì không gán. {@code blocked} là duyệt xong nhưng gán bị
     * chặn SoD/xung đột — ghi rõ, không âm thầm bỏ. Record ở
     * application (không phải api) vì chưa module nào ngoài
     * security tiêu thụ, giữ api surface không tăng.
     */
    record PendingSubjectGrantView(long id, String tenantId,
                                   long approvalId,
                                   String permission,
                                   String roleKey,
                                   String subjectType,
                                   String subjectId,
                                   String effect, String reason,
                                   Instant expiresAt,
                                   String requestedBy,
                                   String payloadHash,
                                   String setHash,
                                   String scopeType,
                                   String scopeKey,
                                   String status,
                                   Long assignmentId,
                                   String decidedBy,
                                   String decisionDetail,
                                   Instant createdAt,
                                   Instant decidedAt) {
    }

    /** Một version role như lưu trữ. */
    record RoleRow(String tenantId, String roleKey, int version,
                   String status, String contentHash,
                   RoleDefinition definition, String createdBy,
                   String updatedBy, String publishedBy,
                   Instant createdAt, Instant updatedAt,
                   Instant publishedAt) {
    }

    /**
     * Khoá hàng role của tenant trong transaction hiện tại
     * (D-04 race đa node); ngoài transaction là no-op thực tế.
     */
    void lockTenant(String tenantId);

    List<RoleRow> listRoles(String tenantId);

    Optional<RoleRow> findRole(String tenantId, String roleKey,
                               int version);

    Optional<RoleRow> findByStatus(String tenantId, String roleKey,
                                   String status);

    int maxVersion(String tenantId, String roleKey);

    void insertRole(RoleRow row);

    void updateDraft(String tenantId, String roleKey, int version,
                     RoleDefinition definition, String updatedBy,
                     Instant now);

    void updateStatus(String tenantId, String roleKey, int version,
                      String status, String contentHash,
                      String publishedBy, Instant publishedAt,
                      String updatedBy, Instant now);

    void deleteDraft(String tenantId, String roleKey, int version);

    List<AssignmentView> listAssignments(String tenantId,
                                         String roleKey);

    List<AssignmentView> listAssignmentsForSubjects(
            String tenantId, String userId, List<String> groups);

    List<AssignmentView> listAllAssignments(String tenantId);

    long insertAssignment(String tenantId, String roleKey,
                          String subjectType, String subjectId,
                          Scope scope, String createdBy, Instant now,
                          Instant expiresAt, String reason);

    boolean deleteAssignment(String tenantId, String roleKey, long id);

    void insertShadowDecision(String tenantId, String userId,
                              String permission, boolean legacyAllowed,
                              boolean rbacAllowed, String reason,
                              Instant now);

    List<ShadowDecisionView> listShadowDecisions(String tenantId,
                                                 boolean mismatchesOnly,
                                                 int limit);

    // ---- SoD tĩnh (lát 2) ------------------------------------------

    List<SodRuleView> listSodRules(String tenantId);

    Optional<SodRuleView> findSodRule(String tenantId, String ruleKey);

    void upsertSodRule(SodRuleView rule);

    boolean deleteSodRule(String tenantId, String ruleKey);

    // ---- duyệt hai người khi publish nhạy cảm (lát 2) --------------

    long insertPublishApproval(String tenantId, String roleKey,
                               int draftVersion, String contentHash,
                               String requestedBy, Instant now,
                               Instant expiresAt);

    Optional<PublishApprovalView> findPublishApproval(String tenantId,
                                                      long id);

    List<PublishApprovalView> listPublishApprovals(String tenantId,
                                                   String status);

    /** Chuyển trạng thái pending -> decided; false nếu không còn pending. */
    boolean decidePublishApproval(String tenantId, long id,
                                  String status, String decidedBy,
                                  String decisionReason, Instant now);

    /** Draft đổi nội dung: mọi yêu cầu pending của role hết hiệu lực. */
    void supersedePublishApprovals(String tenantId, String roleKey,
                                   Instant now);

    // ---- gán chủ thể chờ duyệt hai người (lát matrix) --------------

    /**
     * Lưu gán chờ duyệt; trùng (approval, chủ thể) còn pending
     * thì trả id hàng cũ, không tạo trùng.
     */
    long insertPendingSubjectGrant(String tenantId, long approvalId,
                                   String permission, String roleKey,
                                   String subjectType,
                                   String subjectId, String effect,
                                   String reason, Instant expiresAt,
                                   String requestedBy,
                                   String payloadHash, String setHash,
                                   String scopeType, String scopeKey,
                                   Instant now);

    List<PendingSubjectGrantView> listPendingSubjectGrants(
            String tenantId, String status);

    List<PendingSubjectGrantView> listPendingSubjectGrantsForApproval(
            String tenantId, long approvalId);

    /** Chuyển pending -> trạng thái cuối; false nếu không còn pending. */
    boolean decidePendingSubjectGrant(String tenantId, long id,
                                      String status,
                                      Long assignmentId,
                                      String decidedBy,
                                      String decisionDetail,
                                      Instant now);

    /** Mọi gán pending của một yêu cầu duyệt -> trạng thái cuối. */
    void decidePendingSubjectGrantsForApproval(String tenantId,
                                               long approvalId,
                                               String status,
                                               String decidedBy,
                                               String decisionDetail,
                                               Instant now);

    /** Draft đổi/xoá: gán pending của role hết hiệu lực. */
    void supersedePendingSubjectGrants(String tenantId,
                                       String roleKey, Instant now);
}
