package com.example.spike.security.infrastructure;

import java.sql.PreparedStatement;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Component;

import com.example.spike.security.api.RbacModels.AssignmentView;
import com.example.spike.security.application.RbacStore.PendingSubjectGrantView;
import com.example.spike.security.api.RbacModels.PublishApprovalView;
import com.example.spike.security.api.RbacModels.RoleDefinition;
import com.example.spike.security.api.RbacModels.Scope;
import com.example.spike.security.api.RbacModels.ShadowDecisionView;
import com.example.spike.security.api.RbacModels.SodRuleView;
import com.example.spike.security.application.RbacStore;
import tools.jackson.databind.ObjectMapper;

/**
 * JDBC store cho RBAC nền (không JPA entity, như tenant secret
 * store): Flyway V58 + V59 (SoD/duyệt hai người/hạn gán) sở hữu
 * schema ở profile postgres,
 * {@link RbacSchemaInitializer} tạo bảng khi Flyway tắt (dev H2).
 * Mọi câu lệnh đều kèm tenant_id.
 */
@Component
public class JdbcRbacStore implements RbacStore {

    private static final String ROLE_COLUMNS = "tenant_id, role_key, "
            + "version, status, content_hash, definition_json, "
            + "created_by, updated_by, published_by, created_at, "
            + "updated_at, published_at";
    private static final String ASSIGNMENT_COLUMNS = "id, tenant_id, "
            + "role_key, subject_type, subject_id, scope_type, "
            + "scope_key, created_by, created_at, expires_at, reason";
    private static final String SOD_COLUMNS = "tenant_id, rule_key, "
            + "left_role_key, right_role_key, reason, enabled, "
            + "created_by, updated_by, created_at, updated_at";
    private static final String APPROVAL_COLUMNS = "id, tenant_id, "
            + "role_key, draft_version, content_hash, requested_by, "
            + "status, decided_by, decision_reason, created_at, "
            + "expires_at, decided_at";
    private static final String PENDING_GRANT_COLUMNS = "id, "
            + "tenant_id, approval_id, permission, role_key, "
            + "subject_type, subject_id, effect, reason, expires_at, "
            + "requested_by, payload_hash, set_hash, scope_type, "
            + "scope_key, status, assignment_id, decided_by, "
            + "decision_detail, created_at, decided_at";

    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper = new ObjectMapper();

    public JdbcRbacStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void lockTenant(String tenantId) {
        jdbc.query("select role_key from rbac_role "
                + "where tenant_id = ? order by role_key, version "
                + "for update", (rs, i) -> rs.getString(1),
                tenantId);
    }

    @Override
    public List<RoleRow> listRoles(String tenantId) {
        return jdbc.query("select " + ROLE_COLUMNS + " from rbac_role "
                + "where tenant_id = ? order by role_key, version",
                (rs, i) -> roleRow(rs), tenantId);
    }

    @Override
    public Optional<RoleRow> findRole(String tenantId, String roleKey,
                                      int version) {
        return jdbc.query("select " + ROLE_COLUMNS + " from rbac_role "
                + "where tenant_id = ? and role_key = ? and version = ?",
                (rs, i) -> roleRow(rs), tenantId, roleKey, version)
                .stream().findFirst();
    }

    @Override
    public Optional<RoleRow> findByStatus(String tenantId,
                                          String roleKey,
                                          String status) {
        return jdbc.query("select " + ROLE_COLUMNS + " from rbac_role "
                + "where tenant_id = ? and role_key = ? and status = ? "
                + "order by version desc",
                (rs, i) -> roleRow(rs), tenantId, roleKey, status)
                .stream().findFirst();
    }

    @Override
    public int maxVersion(String tenantId, String roleKey) {
        Integer max = jdbc.queryForObject(
                "select max(version) from rbac_role "
                        + "where tenant_id = ? and role_key = ?",
                Integer.class, tenantId, roleKey);
        return max == null ? 0 : max;
    }

    @Override
    public void insertRole(RoleRow row) {
        jdbc.update("insert into rbac_role (" + ROLE_COLUMNS + ") "
                + "values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                row.tenantId(), row.roleKey(), row.version(),
                row.status(), row.contentHash(),
                writeDefinition(row.definition()), row.createdBy(),
                row.updatedBy(), row.publishedBy(),
                timestamp(row.createdAt()), timestamp(row.updatedAt()),
                timestamp(row.publishedAt()));
    }

    @Override
    public void updateDraft(String tenantId, String roleKey,
                            int version, RoleDefinition definition,
                            String updatedBy, Instant now) {
        jdbc.update("update rbac_role set definition_json = ?, "
                + "updated_by = ?, updated_at = ? where tenant_id = ? "
                + "and role_key = ? and version = ? and status = 'draft'",
                writeDefinition(definition), updatedBy, timestamp(now),
                tenantId, roleKey, version);
    }

    @Override
    public void updateStatus(String tenantId, String roleKey,
                             int version, String status,
                             String contentHash, String publishedBy,
                             Instant publishedAt, String updatedBy,
                             Instant now) {
        jdbc.update("update rbac_role set status = ?, "
                + "content_hash = ?, published_by = ?, "
                + "published_at = ?, updated_by = ?, updated_at = ? "
                + "where tenant_id = ? and role_key = ? and version = ?",
                status, contentHash, publishedBy,
                timestamp(publishedAt), updatedBy, timestamp(now),
                tenantId, roleKey, version);
    }

    @Override
    public void deleteDraft(String tenantId, String roleKey,
                            int version) {
        jdbc.update("delete from rbac_role where tenant_id = ? "
                + "and role_key = ? and version = ? "
                + "and status = 'draft'", tenantId, roleKey, version);
    }

    @Override
    public List<AssignmentView> listAssignments(String tenantId,
                                                String roleKey) {
        return jdbc.query("select " + ASSIGNMENT_COLUMNS
                + " from rbac_role_assignment where tenant_id = ? "
                + "and role_key = ? order by id",
                (rs, i) -> assignment(rs), tenantId, roleKey);
    }

    @Override
    public List<AssignmentView> listAssignmentsForSubjects(
            String tenantId, String userId, List<String> groups) {
        List<Object> args = new ArrayList<>();
        args.add(tenantId);
        args.add(userId);
        StringBuilder sql = new StringBuilder("select "
                + ASSIGNMENT_COLUMNS + " from rbac_role_assignment "
                + "where tenant_id = ? and ((subject_type = 'user' "
                + "and subject_id = ?)");
        if (groups != null && !groups.isEmpty()) {
            sql.append(" or (subject_type = 'group' and subject_id in (");
            for (int i = 0; i < groups.size(); i++) {
                sql.append(i == 0 ? "?" : ", ?");
                args.add(groups.get(i));
            }
            sql.append("))");
        }
        sql.append(") order by id");
        return jdbc.query(sql.toString(), (rs, i) -> assignment(rs),
                args.toArray());
    }

    @Override
    public List<AssignmentView> listAllAssignments(String tenantId) {
        return jdbc.query("select " + ASSIGNMENT_COLUMNS
                + " from rbac_role_assignment where tenant_id = ? "
                + "order by id", (rs, i) -> assignment(rs), tenantId);
    }

    @Override
    public long insertAssignment(String tenantId, String roleKey,
                                 String subjectType, String subjectId,
                                 Scope scope, String createdBy,
                                 Instant now, Instant expiresAt,
                                 String reason) {
        GeneratedKeyHolder keys = new GeneratedKeyHolder();
        jdbc.update(connection -> {
            PreparedStatement statement = connection.prepareStatement(
                    "insert into rbac_role_assignment (tenant_id, "
                            + "role_key, subject_type, subject_id, "
                            + "scope_type, scope_key, created_by, "
                            + "created_at, expires_at, reason) "
                            + "values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                    new String[] {"id"});
            statement.setString(1, tenantId);
            statement.setString(2, roleKey);
            statement.setString(3, subjectType);
            statement.setString(4, subjectId);
            statement.setString(5, scope.type());
            statement.setString(6, scope.key());
            statement.setString(7, createdBy);
            statement.setTimestamp(8, timestamp(now));
            statement.setTimestamp(9, timestamp(expiresAt));
            statement.setString(10, reason);
            return statement;
        }, keys);
        Number key = keys.getKey();
        if (key == null) {
            throw new IllegalStateException(
                    "Không lấy được id gán vai trò");
        }
        return key.longValue();
    }

    @Override
    public boolean deleteAssignment(String tenantId, String roleKey,
                                    long id) {
        return jdbc.update("delete from rbac_role_assignment "
                + "where tenant_id = ? and role_key = ? and id = ?",
                tenantId, roleKey, id) > 0;
    }

    @Override
    public void insertShadowDecision(String tenantId, String userId,
                                     String permission,
                                     boolean legacyAllowed,
                                     boolean rbacAllowed, String reason,
                                     Instant now) {
        jdbc.update("insert into rbac_shadow_decision (tenant_id, "
                + "user_id, permission, legacy_allowed, rbac_allowed, "
                + "matched, reason, created_at) "
                + "values (?, ?, ?, ?, ?, ?, ?, ?)",
                tenantId, userId, permission, legacyAllowed,
                rbacAllowed, legacyAllowed == rbacAllowed, reason,
                timestamp(now));
    }

    @Override
    public List<ShadowDecisionView> listShadowDecisions(
            String tenantId, boolean mismatchesOnly, int limit) {
        String sql = "select id, tenant_id, user_id, permission, "
                + "legacy_allowed, rbac_allowed, matched, reason, "
                + "created_at from rbac_shadow_decision "
                + "where tenant_id = ?"
                + (mismatchesOnly ? " and matched = false" : "")
                + " order by id desc limit ?";
        return jdbc.query(sql, (rs, i) -> new ShadowDecisionView(
                rs.getLong("id"), rs.getString("tenant_id"),
                rs.getString("user_id"), rs.getString("permission"),
                rs.getBoolean("legacy_allowed"),
                rs.getBoolean("rbac_allowed"), rs.getBoolean("matched"),
                rs.getString("reason"),
                instant(rs.getTimestamp("created_at"))),
                tenantId, limit);
    }

    @Override
    public List<SodRuleView> listSodRules(String tenantId) {
        return jdbc.query("select " + SOD_COLUMNS
                + " from rbac_sod_rule where tenant_id = ? "
                + "order by rule_key",
                (rs, i) -> sodRule(rs), tenantId);
    }

    @Override
    public Optional<SodRuleView> findSodRule(String tenantId,
                                             String ruleKey) {
        return jdbc.query("select " + SOD_COLUMNS
                + " from rbac_sod_rule where tenant_id = ? "
                + "and rule_key = ?",
                (rs, i) -> sodRule(rs), tenantId, ruleKey)
                .stream().findFirst();
    }

    @Override
    public void upsertSodRule(SodRuleView rule) {
        int updated = jdbc.update("update rbac_sod_rule set "
                + "left_role_key = ?, right_role_key = ?, "
                + "reason = ?, enabled = ?, updated_by = ?, "
                + "updated_at = ? where tenant_id = ? "
                + "and rule_key = ?",
                rule.leftRoleKey(), rule.rightRoleKey(), rule.reason(),
                rule.enabled(), rule.updatedBy(),
                timestamp(rule.updatedAt()), rule.tenantId(),
                rule.ruleKey());
        if (updated == 0) {
            jdbc.update("insert into rbac_sod_rule (" + SOD_COLUMNS
                    + ") values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                    rule.tenantId(), rule.ruleKey(),
                    rule.leftRoleKey(), rule.rightRoleKey(),
                    rule.reason(), rule.enabled(), rule.createdBy(),
                    rule.updatedBy(), timestamp(rule.createdAt()),
                    timestamp(rule.updatedAt()));
        }
    }

    @Override
    public boolean deleteSodRule(String tenantId, String ruleKey) {
        return jdbc.update("delete from rbac_sod_rule "
                + "where tenant_id = ? and rule_key = ?",
                tenantId, ruleKey) > 0;
    }

    @Override
    public long insertPublishApproval(String tenantId, String roleKey,
                                      int draftVersion,
                                      String contentHash,
                                      String requestedBy, Instant now,
                                      Instant expiresAt) {
        GeneratedKeyHolder keys = new GeneratedKeyHolder();
        jdbc.update(connection -> {
            PreparedStatement statement = connection.prepareStatement(
                    "insert into rbac_publish_approval (tenant_id, "
                            + "role_key, draft_version, content_hash, "
                            + "requested_by, status, created_at, "
                            + "expires_at) "
                            + "values (?, ?, ?, ?, ?, 'pending', ?, ?)",
                    // PG trả mọi cột với RETURN_GENERATED_KEYS
                    // (H2 không bắt được): chỉ xin cột id như
                    // insertAssignment.
                    new String[] {"id"});
            statement.setString(1, tenantId);
            statement.setString(2, roleKey);
            statement.setInt(3, draftVersion);
            statement.setString(4, contentHash);
            statement.setString(5, requestedBy);
            statement.setTimestamp(6, timestamp(now));
            statement.setTimestamp(7, timestamp(expiresAt));
            return statement;
        }, keys);
        Number key = keys.getKey();
        if (key == null) {
            throw new IllegalStateException(
                    "Không lấy được id yêu cầu duyệt");
        }
        return key.longValue();
    }

    @Override
    public Optional<PublishApprovalView> findPublishApproval(
            String tenantId, long id) {
        return jdbc.query("select " + APPROVAL_COLUMNS
                + " from rbac_publish_approval where tenant_id = ? "
                + "and id = ?",
                (rs, i) -> publishApproval(rs), tenantId, id)
                .stream().findFirst();
    }

    @Override
    public List<PublishApprovalView> listPublishApprovals(
            String tenantId, String status) {
        String sql = "select " + APPROVAL_COLUMNS
                + " from rbac_publish_approval where tenant_id = ?"
                + (status == null || status.isBlank()
                        ? "" : " and status = ?")
                + " order by id desc";
        return status == null || status.isBlank()
                ? jdbc.query(sql, (rs, i) -> publishApproval(rs),
                        tenantId)
                : jdbc.query(sql, (rs, i) -> publishApproval(rs),
                        tenantId, status);
    }

    @Override
    public boolean decidePublishApproval(String tenantId, long id,
                                         String status,
                                         String decidedBy,
                                         String decisionReason,
                                         Instant now) {
        return jdbc.update("update rbac_publish_approval set "
                + "status = ?, decided_by = ?, decision_reason = ?, "
                + "decided_at = ? where tenant_id = ? and id = ? "
                + "and status = 'pending'",
                status, decidedBy, decisionReason, timestamp(now),
                tenantId, id) > 0;
    }

    @Override
    public void supersedePublishApprovals(String tenantId,
                                          String roleKey,
                                          Instant now) {
        jdbc.update("update rbac_publish_approval set "
                + "status = 'superseded', decided_at = ? "
                + "where tenant_id = ? and role_key = ? "
                + "and status = 'pending'",
                timestamp(now), tenantId, roleKey);
    }

    @Override
    public long insertPendingSubjectGrant(String tenantId,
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
                                          Instant now) {
        for (PendingSubjectGrantView existing
                : listPendingSubjectGrantsForApproval(tenantId,
                        approvalId)) {
            if ("pending".equals(existing.status())
                    && existing.payloadHash() != null
                    && existing.payloadHash().equals(payloadHash)) {
                return existing.id();
            }
        }
        GeneratedKeyHolder keys = new GeneratedKeyHolder();
        jdbc.update(connection -> {
            PreparedStatement statement = connection.prepareStatement(
                    "insert into rbac_pending_subject_grant "
                            + "(tenant_id, approval_id, permission, "
                            + "role_key, subject_type, subject_id, "
                            + "effect, reason, expires_at, "
                            + "requested_by, payload_hash, set_hash, "
                            + "scope_type, scope_key, status, "
                            + "created_at) "
                            + "values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, "
                            + "?, ?, ?, ?, 'pending', ?)",
                    new String[] {"id"});
            statement.setString(1, tenantId);
            statement.setLong(2, approvalId);
            statement.setString(3, permission);
            statement.setString(4, roleKey);
            statement.setString(5, subjectType);
            statement.setString(6, subjectId);
            statement.setString(7, effect);
            statement.setString(8, reason);
            statement.setTimestamp(9, timestamp(expiresAt));
            statement.setString(10, requestedBy);
            statement.setString(11, payloadHash);
            statement.setString(12, setHash);
            statement.setString(13, scopeType);
            statement.setString(14, scopeKey);
            statement.setTimestamp(15, timestamp(now));
            return statement;
        }, keys);
        Number key = keys.getKey();
        if (key == null) {
            throw new IllegalStateException(
                    "Không lấy được id gán chờ duyệt");
        }
        return key.longValue();
    }

    @Override
    public List<PendingSubjectGrantView> listPendingSubjectGrants(
            String tenantId, String status) {
        String sql = "select " + PENDING_GRANT_COLUMNS
                + " from rbac_pending_subject_grant "
                + "where tenant_id = ?"
                + (status == null || status.isBlank()
                        ? "" : " and status = ?")
                + " order by id desc";
        return status == null || status.isBlank()
                ? jdbc.query(sql, (rs, i) -> pendingGrant(rs),
                        tenantId)
                : jdbc.query(sql, (rs, i) -> pendingGrant(rs),
                        tenantId, status);
    }

    @Override
    public List<PendingSubjectGrantView>
            listPendingSubjectGrantsForApproval(String tenantId,
                                                long approvalId) {
        return jdbc.query("select " + PENDING_GRANT_COLUMNS
                + " from rbac_pending_subject_grant "
                + "where tenant_id = ? and approval_id = ? "
                + "order by id",
                (rs, i) -> pendingGrant(rs), tenantId, approvalId);
    }

    @Override
    public boolean decidePendingSubjectGrant(String tenantId, long id,
                                             String status,
                                             Long assignmentId,
                                             String decidedBy,
                                             String decisionDetail,
                                             Instant now) {
        return jdbc.update("update rbac_pending_subject_grant set "
                + "status = ?, assignment_id = ?, decided_by = ?, "
                + "decision_detail = ?, decided_at = ? "
                + "where tenant_id = ? and id = ? "
                + "and status = 'pending'",
                status, assignmentId, decidedBy, decisionDetail,
                timestamp(now), tenantId, id) > 0;
    }

    @Override
    public void decidePendingSubjectGrantsForApproval(
            String tenantId, long approvalId, String status,
            String decidedBy, String decisionDetail, Instant now) {
        jdbc.update("update rbac_pending_subject_grant set "
                + "status = ?, decided_by = ?, decision_detail = ?, "
                + "decided_at = ? where tenant_id = ? "
                + "and approval_id = ? and status = 'pending'",
                status, decidedBy, decisionDetail, timestamp(now),
                tenantId, approvalId);
    }

    @Override
    public void supersedePendingSubjectGrants(String tenantId,
                                              String roleKey,
                                              Instant now) {
        jdbc.update("update rbac_pending_subject_grant set "
                + "status = 'superseded', decided_at = ?, "
                + "decision_detail = 'draft changed' "
                + "where tenant_id = ? and role_key = ? "
                + "and status = 'pending'",
                timestamp(now), tenantId, roleKey);
    }

    private PendingSubjectGrantView pendingGrant(
            java.sql.ResultSet rs) throws java.sql.SQLException {
        long assignmentId = rs.getLong("assignment_id");
        boolean assignmentNull = rs.wasNull();
        return new PendingSubjectGrantView(rs.getLong("id"),
                rs.getString("tenant_id"),
                rs.getLong("approval_id"),
                rs.getString("permission"), rs.getString("role_key"),
                rs.getString("subject_type"),
                rs.getString("subject_id"), rs.getString("effect"),
                rs.getString("reason"),
                instant(rs.getTimestamp("expires_at")),
                rs.getString("requested_by"),
                rs.getString("payload_hash"),
                rs.getString("set_hash"),
                rs.getString("scope_type"),
                rs.getString("scope_key"),
                rs.getString("status"),
                assignmentNull ? null : assignmentId,
                rs.getString("decided_by"),
                rs.getString("decision_detail"),
                instant(rs.getTimestamp("created_at")),
                instant(rs.getTimestamp("decided_at")));
    }

    private SodRuleView sodRule(java.sql.ResultSet rs)
            throws java.sql.SQLException {
        return new SodRuleView(rs.getString("tenant_id"),
                rs.getString("rule_key"),
                rs.getString("left_role_key"),
                rs.getString("right_role_key"),
                rs.getString("reason"), rs.getBoolean("enabled"),
                rs.getString("created_by"), rs.getString("updated_by"),
                instant(rs.getTimestamp("created_at")),
                instant(rs.getTimestamp("updated_at")));
    }

    private PublishApprovalView publishApproval(java.sql.ResultSet rs)
            throws java.sql.SQLException {
        return new PublishApprovalView(rs.getLong("id"),
                rs.getString("tenant_id"), rs.getString("role_key"),
                rs.getInt("draft_version"),
                rs.getString("content_hash"),
                rs.getString("requested_by"), rs.getString("status"),
                rs.getString("decided_by"),
                rs.getString("decision_reason"),
                instant(rs.getTimestamp("created_at")),
                instant(rs.getTimestamp("expires_at")),
                instant(rs.getTimestamp("decided_at")));
    }

    private RoleRow roleRow(java.sql.ResultSet rs)
            throws java.sql.SQLException {
        return new RoleRow(rs.getString("tenant_id"),
                rs.getString("role_key"), rs.getInt("version"),
                rs.getString("status"), rs.getString("content_hash"),
                readDefinition(rs.getString("definition_json")),
                rs.getString("created_by"), rs.getString("updated_by"),
                rs.getString("published_by"),
                instant(rs.getTimestamp("created_at")),
                instant(rs.getTimestamp("updated_at")),
                instant(rs.getTimestamp("published_at")));
    }

    private AssignmentView assignment(java.sql.ResultSet rs)
            throws java.sql.SQLException {
        return new AssignmentView(rs.getLong("id"),
                rs.getString("tenant_id"), rs.getString("role_key"),
                rs.getString("subject_type"), rs.getString("subject_id"),
                new Scope(rs.getString("scope_type"),
                        rs.getString("scope_key")),
                rs.getString("created_by"),
                instant(rs.getTimestamp("created_at")),
                instant(rs.getTimestamp("expires_at")),
                rs.getString("reason"));
    }

    private String writeDefinition(RoleDefinition definition) {
        return mapper.writeValueAsString(definition);
    }

    private RoleDefinition readDefinition(String json) {
        return mapper.readValue(json, RoleDefinition.class);
    }

    private static Timestamp timestamp(Instant instant) {
        return instant == null ? null : Timestamp.from(instant);
    }

    private static Instant instant(Timestamp timestamp) {
        return timestamp == null ? null : timestamp.toInstant();
    }
}
