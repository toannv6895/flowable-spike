package com.example.spike.recordstore.infrastructure;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import com.example.spike.recordstore.api.DataActionDefinition;
import com.example.spike.recordstore.api.ErrorCodes;
import com.example.spike.recordstore.api.RecordStoreException;
import com.example.spike.recordstore.application.DataActionDefinitionRepository;
import tools.jackson.databind.ObjectMapper;

/**
 * Lưu định nghĩa hành động bằng JDBC thuần trên bảng
 * {@code data_action_definition} (Flyway V37, chỉ profile
 * postgres), cùng mẫu {@code record_definition} GĐ1: cột là nguồn
 * sự thật cho trạng thái/version/hash, JSON là nội dung đóng băng.
 */
@Repository
@Profile("postgres")
public class JdbcDataActionDefinitionRepository
        implements DataActionDefinitionRepository {

    private static final String COLUMNS =
            "tenant_id, action_key, version, status, "
                    + "definition_json::text as definition_json, "
                    + "content_hash";

    private final JdbcTemplate jdbc;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public JdbcDataActionDefinitionRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Optional<DataActionDefinition> findDraft(String tenantId,
                                                    String actionKey) {
        return queryOne("select " + COLUMNS
                + " from data_action_definition where tenant_id = ? "
                + "and action_key = ? and status = 'draft'",
                tenantId, actionKey);
    }

    @Override
    public Optional<DataActionDefinition> findPublished(String tenantId,
                                                        String actionKey) {
        return queryOne("select " + COLUMNS
                + " from data_action_definition where tenant_id = ? "
                + "and action_key = ? and status = 'published'",
                tenantId, actionKey);
    }

    @Override
    public Optional<DataActionDefinition> findVersion(String tenantId,
                                                      String actionKey,
                                                      int version) {
        return queryOne("select " + COLUMNS
                + " from data_action_definition where tenant_id = ? "
                + "and action_key = ? and version = ? "
                + "and status in ('published', 'retired')",
                tenantId, actionKey, version);
    }

    @Override
    public List<DataActionDefinition> findVersions(String tenantId,
                                                   String actionKey) {
        return jdbc.query("select " + COLUMNS
                        + " from data_action_definition where tenant_id = ? "
                        + "and action_key = ? "
                        + "and status in ('published', 'retired') "
                        + "order by version",
                rowMapper(), tenantId, actionKey);
    }

    @Override
    public List<String> findActionKeys(String tenantId) {
        return jdbc.queryForList(
                "select distinct action_key from data_action_definition "
                        + "where tenant_id = ? order by action_key",
                String.class, tenantId);
    }

    @Override
    public int maxVersion(String tenantId, String actionKey) {
        Integer max = jdbc.queryForObject(
                "select coalesce(max(version), 0) "
                        + "from data_action_definition "
                        + "where tenant_id = ? and action_key = ?",
                Integer.class, tenantId, actionKey);
        return max == null ? 0 : max;
    }

    @Override
    public DataActionDefinition upsertDraft(DataActionDefinition draft,
                                            String userId, Instant now) {
        jdbc.update("""
                insert into data_action_definition
                    (id, tenant_id, action_key, version, status,
                     definition_json, content_hash, caller_groups,
                     created_at, created_by)
                values (?, ?, ?, ?, 'draft', ?::jsonb, null, ?::jsonb, ?, ?)
                on conflict (tenant_id, action_key) where status = 'draft'
                do update set definition_json = excluded.definition_json,
                              caller_groups = excluded.caller_groups
                """,
                UUID.randomUUID(), draft.tenantId(), draft.actionKey(),
                draft.version(), toJson(draft),
                toJson(draft.safeCallerGroups()), Timestamp.from(now),
                userId);
        return findDraft(draft.tenantId(), draft.actionKey())
                .orElseThrow(() -> new RecordStoreException(
                        ErrorCodes.ACTION_DEFINITION_INVALID,
                        "Draft của hành động " + draft.actionKey()
                                + " vừa bị thao tác khác thay đổi"));
    }

    @Override
    public boolean markPublished(DataActionDefinition published,
                                 String userId, Instant now) {
        // Nguyên tử như record_definition: retire bản cũ + đóng băng
        // draft một đơn vị, khoá tư vấn theo (tenant, actionKey) để
        // hai publish đua nhau không cùng thắng.
        return jdbc.execute((java.sql.Connection conn) -> {
            boolean ownTransaction = conn.getAutoCommit();
            if (ownTransaction) {
                conn.setAutoCommit(false);
            }
            try {
                try (var lock = conn.prepareStatement(
                        "select pg_advisory_xact_lock(hashtext(?))")) {
                    lock.setString(1, "data-action-definition:"
                            + published.tenantId() + ":"
                            + published.actionKey());
                    lock.execute();
                }
                try (var retire = conn.prepareStatement(
                        "update data_action_definition "
                                + "set status = 'retired' "
                                + "where tenant_id = ? and action_key = ? "
                                + "and status = 'published'")) {
                    retire.setString(1, published.tenantId());
                    retire.setString(2, published.actionKey());
                    retire.executeUpdate();
                }
                int updated;
                try (var freeze = conn.prepareStatement("""
                        update data_action_definition
                           set status = 'published',
                               definition_json = ?::jsonb,
                               content_hash = ?,
                               caller_groups = ?::jsonb,
                               published_at = ?,
                               published_by = ?
                         where tenant_id = ? and action_key = ?
                           and version = ? and status = 'draft'
                        """)) {
                    freeze.setString(1, toJson(published));
                    freeze.setString(2, published.contentHash());
                    freeze.setString(3,
                            toJson(published.safeCallerGroups()));
                    freeze.setTimestamp(4, Timestamp.from(now));
                    freeze.setString(5, userId);
                    freeze.setString(6, published.tenantId());
                    freeze.setString(7, published.actionKey());
                    freeze.setInt(8, published.version());
                    updated = freeze.executeUpdate();
                }
                if (updated != 1) {
                    if (ownTransaction) {
                        conn.rollback();
                    }
                    return false;
                }
                if (ownTransaction) {
                    conn.commit();
                }
                return true;
            } catch (Exception e) {
                if (ownTransaction) {
                    conn.rollback();
                }
                throw e;
            } finally {
                if (ownTransaction) {
                    conn.setAutoCommit(true);
                }
            }
        });
    }

    @Override
    public boolean markRetired(String tenantId, String actionKey,
                               String userId, Instant now) {
        return jdbc.update(
                "update data_action_definition set status = 'retired' "
                        + "where tenant_id = ? and action_key = ? "
                        + "and status = 'published'",
                tenantId, actionKey) == 1;
    }

    private Optional<DataActionDefinition> queryOne(String sql,
                                                    Object... args) {
        List<DataActionDefinition> rows = jdbc.query(sql, rowMapper(), args);
        return rows.stream().findFirst();
    }

    private RowMapper<DataActionDefinition> rowMapper() {
        return (rs, rowNum) -> fromRow(rs);
    }

    private DataActionDefinition fromRow(ResultSet rs) throws SQLException {
        DataActionDefinition stored = fromJson(
                rs.getString("definition_json"));
        return new DataActionDefinition(
                rs.getString("tenant_id"),
                rs.getString("action_key"),
                rs.getInt("version"),
                DataActionDefinition.Status.valueOf(
                        rs.getString("status").toUpperCase()),
                stored.safeLabels(),
                stored.safeCallerGroups(),
                stored.targetTypeKey(),
                stored.safeInputs(),
                stored.safeSteps(),
                rs.getString("content_hash"), stored.sod());
    }

    private String toJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (Exception e) {
            throw new RecordStoreException(
                    ErrorCodes.ACTION_DEFINITION_INVALID,
                    "Không tuần tự hoá được định nghĩa hành động");
        }
    }

    private DataActionDefinition fromJson(String json) {
        try {
            return objectMapper.readValue(json, DataActionDefinition.class);
        } catch (Exception e) {
            throw new RecordStoreException(
                    ErrorCodes.ACTION_DEFINITION_INVALID,
                    "Định nghĩa hành động đã lưu bị hỏng, không đọc lại được");
        }
    }
}
