package com.example.spike.security.application;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import com.example.spike.security.api.RbacModels.AssignmentView;
import com.example.spike.security.api.RbacModels.RoleDefinition;
import com.example.spike.security.api.RbacModels.Scope;
import com.example.spike.security.api.RbacModels.ShadowDecisionView;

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
                          Scope scope, String createdBy, Instant now);

    boolean deleteAssignment(String tenantId, String roleKey, long id);

    void insertShadowDecision(String tenantId, String userId,
                              String permission, boolean legacyAllowed,
                              boolean rbacAllowed, String reason,
                              Instant now);

    List<ShadowDecisionView> listShadowDecisions(String tenantId,
                                                 boolean mismatchesOnly,
                                                 int limit);
}
