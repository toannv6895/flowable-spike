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
}
