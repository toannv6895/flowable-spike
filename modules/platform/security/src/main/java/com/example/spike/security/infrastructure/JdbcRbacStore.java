package com.example.spike.security.infrastructure;

import java.sql.PreparedStatement;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Component;

import com.example.spike.security.api.RbacModels.AssignmentView;
import com.example.spike.security.api.RbacModels.RoleDefinition;
import com.example.spike.security.api.RbacModels.Scope;
import com.example.spike.security.api.RbacModels.ShadowDecisionView;
import com.example.spike.security.application.RbacStore;
import tools.jackson.databind.ObjectMapper;

/**
 * JDBC store cho RBAC nền (không JPA entity, như tenant secret
 * store): Flyway V58 sở hữu schema ở profile postgres,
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
            + "scope_key, created_by, created_at";

    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper = new ObjectMapper();

    public JdbcRbacStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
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
                                 Instant now) {
        GeneratedKeyHolder keys = new GeneratedKeyHolder();
        jdbc.update(connection -> {
            PreparedStatement statement = connection.prepareStatement(
                    "insert into rbac_role_assignment (tenant_id, "
                            + "role_key, subject_type, subject_id, "
                            + "scope_type, scope_key, created_by, "
                            + "created_at) values (?, ?, ?, ?, ?, ?, ?, ?)",
                    // Chỉ định cột id: PostgreSQL trả mọi cột khi
                    // dùng RETURN_GENERATED_KEYS, getKey() sẽ lỗi
                    // (H2 chỉ trả id nên test H2 không bắt được).
                    new String[] {"id"});
            statement.setString(1, tenantId);
            statement.setString(2, roleKey);
            statement.setString(3, subjectType);
            statement.setString(4, subjectId);
            statement.setString(5, scope.type());
            statement.setString(6, scope.key());
            statement.setString(7, createdBy);
            statement.setTimestamp(8, timestamp(now));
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
                instant(rs.getTimestamp("created_at")));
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
