package com.example.spike.recordmodel.infrastructure;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.example.spike.recordmodel.api.ErrorCodes;
import com.example.spike.recordmodel.api.RecordModelException;
import com.example.spike.recordmodel.api.RecordTypeDefinition;
import com.example.spike.recordmodel.application.RecordDefinitionRepository;
import tools.jackson.databind.ObjectMapper;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

/**
 * Lưu định nghĩa bằng JDBC thuần trên bảng {@code record_definition}
 * (Flyway V32, chỉ profile postgres). Không dùng JPA entity để tránh
 * Hibernate tạo bảng JSONB giả trên H2 và hai hành vi truy vấn
 * (gd1-design.md §3).
 */
@Repository
@Profile("postgres")
public class JdbcRecordDefinitionRepository implements RecordDefinitionRepository {

    private static final String COLUMNS =
            "tenant_id, type_key, version, status, definition_json::text as definition_json, "
                    + "content_hash";

    private final JdbcTemplate jdbc;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public JdbcRecordDefinitionRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Optional<RecordTypeDefinition> findDraft(String tenantId, String typeKey) {
        return queryOne("select " + COLUMNS + " from record_definition "
                + "where tenant_id = ? and type_key = ? and status = 'draft'",
                tenantId, typeKey);
    }

    @Override
    public Optional<RecordTypeDefinition> findPublished(String tenantId, String typeKey) {
        return queryOne("select " + COLUMNS + " from record_definition "
                + "where tenant_id = ? and type_key = ? and status = 'published'",
                tenantId, typeKey);
    }

    @Override
    public Optional<RecordTypeDefinition> findVersion(String tenantId, String typeKey,
                                                      int version) {
        return queryOne("select " + COLUMNS + " from record_definition "
                + "where tenant_id = ? and type_key = ? and version = ? "
                + "and status in ('published', 'retired')",
                tenantId, typeKey, version);
    }

    @Override
    public List<RecordTypeDefinition> findVersions(String tenantId, String typeKey) {
        return jdbc.query("select " + COLUMNS + " from record_definition "
                        + "where tenant_id = ? and type_key = ? "
                        + "and status in ('published', 'retired') order by version",
                rowMapper(), tenantId, typeKey);
    }

    @Override
    public List<String> findTypeKeys(String tenantId) {
        return jdbc.queryForList(
                "select distinct type_key from record_definition "
                        + "where tenant_id = ? order by type_key",
                String.class, tenantId);
    }

    @Override
    public int maxVersion(String tenantId, String typeKey) {
        Integer max = jdbc.queryForObject(
                "select coalesce(max(version), 0) from record_definition "
                        + "where tenant_id = ? and type_key = ?",
                Integer.class, tenantId, typeKey);
        return max == null ? 0 : max;
    }

    @Override
    public RecordTypeDefinition upsertDraft(RecordTypeDefinition draft,
                                            String userId, Instant now) {
        jdbc.update("""
                insert into record_definition
                    (id, tenant_id, type_key, version, status, definition_json,
                     content_hash, allowed_groups, created_at, created_by)
                values (?, ?, ?, ?, 'draft', ?::jsonb, null, ?::jsonb, ?, ?)
                on conflict (tenant_id, type_key) where status = 'draft'
                do update set definition_json = excluded.definition_json,
                              allowed_groups = excluded.allowed_groups
                """,
                UUID.randomUUID(), draft.tenantId(), draft.typeKey(),
                draft.version(), toJson(draft), toJson(draft.safeAllowedGroups()),
                Timestamp.from(now), userId);
        return findDraft(draft.tenantId(), draft.typeKey())
                .orElseThrow(() -> new RecordModelException(
                        ErrorCodes.DEFINITION_CONFLICT, 409,
                        "Draft của loại " + draft.typeKey()
                                + " vừa bị thao tác khác thay đổi"));
    }

    /**
     * Khoá tư vấn theo (tenant, loại) dùng chung với đường tạo instance
     * của recordstore: publish breaking và tạo instance đầu tiên không
     * được chen nhau giữa lúc đếm instance và lúc đóng băng.
     */
    static String publishLockKey(String tenantId, String typeKey) {
        return "record-definition:" + tenantId + ":" + typeKey;
    }

    @Override
    public boolean markPublished(RecordTypeDefinition published, String userId,
                                 Instant now) {
        // Giao dịch JDBC tường minh: retire bản cũ + đóng băng draft là
        // một đơn vị nguyên tử, không dựa vào transaction manager JPA
        // có enlist JdbcTemplate hay không. Nếu kết nối đã nằm trong
        // giao dịch của caller thì không tự commit/rollback.
        return jdbc.execute((java.sql.Connection conn) -> {
            boolean ownTransaction = conn.getAutoCommit();
            if (ownTransaction) {
                conn.setAutoCommit(false);
            }
            try {
                try (var lock = conn.prepareStatement(
                        "select pg_advisory_xact_lock(hashtext(?))")) {
                    lock.setString(1, publishLockKey(
                            published.tenantId(), published.typeKey()));
                    lock.execute();
                }
                try (var retire = conn.prepareStatement(
                        "update record_definition set status = 'retired' "
                                + "where tenant_id = ? and type_key = ? "
                                + "and status = 'published'")) {
                    retire.setString(1, published.tenantId());
                    retire.setString(2, published.typeKey());
                    retire.executeUpdate();
                }
                int updated;
                try (var freeze = conn.prepareStatement("""
                        update record_definition
                           set status = 'published',
                               definition_json = ?::jsonb,
                               content_hash = ?,
                               allowed_groups = ?::jsonb,
                               published_at = ?,
                               published_by = ?
                         where tenant_id = ? and type_key = ? and version = ?
                           and status = 'draft'
                        """)) {
                    freeze.setString(1, toJson(published));
                    freeze.setString(2, published.contentHash());
                    freeze.setString(3, toJson(published.safeAllowedGroups()));
                    freeze.setTimestamp(4, Timestamp.from(now));
                    freeze.setString(5, userId);
                    freeze.setString(6, published.tenantId());
                    freeze.setString(7, published.typeKey());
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

    private Optional<RecordTypeDefinition> queryOne(String sql, Object... args) {
        List<RecordTypeDefinition> rows = jdbc.query(sql, rowMapper(), args);
        return rows.stream().findFirst();
    }

    private RowMapper<RecordTypeDefinition> rowMapper() {
        return (rs, rowNum) -> fromRow(rs);
    }

    private RecordTypeDefinition fromRow(ResultSet rs) throws SQLException {
        RecordTypeDefinition stored = fromJson(rs.getString("definition_json"));
        // Cột là nguồn sự thật cho trạng thái/version/hash; JSON là nội dung.
        return new RecordTypeDefinition(
                rs.getString("tenant_id"),
                rs.getString("type_key"),
                rs.getInt("version"),
                RecordTypeDefinition.DefinitionStatus.valueOf(
                        rs.getString("status").toUpperCase()),
                stored.dictionaryKey(),
                stored.safeFields(),
                stored.safeAllowedGroups(),
                stored.initialStatus(),
                rs.getString("content_hash"),
                stored.safeLabels(),
                stored.safeTransitions(),
                stored.safeConstraints(), stored.safeLockedStatuses());
    }

    private String toJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (Exception e) {
            throw new RecordModelException(ErrorCodes.DEFINITION_INVALID, 500,
                    "Không tuần tự hoá được định nghĩa loại bản ghi");
        }
    }

    private RecordTypeDefinition fromJson(String json) {
        try {
            return objectMapper.readValue(json, RecordTypeDefinition.class);
        } catch (Exception e) {
            throw new RecordModelException(ErrorCodes.DEFINITION_INVALID, 500,
                    "Định nghĩa loại bản ghi đã lưu bị hỏng, không đọc lại được");
        }
    }
}
