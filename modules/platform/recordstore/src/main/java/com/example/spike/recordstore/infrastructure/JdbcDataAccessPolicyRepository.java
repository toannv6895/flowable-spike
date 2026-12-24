package com.example.spike.recordstore.infrastructure;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import com.example.spike.recordstore.api.DataAccessErrorCodes;
import com.example.spike.recordstore.api.DataAccessPolicy;
import com.example.spike.recordstore.api.DataGrant;
import com.example.spike.recordstore.api.RecordStoreException;
import com.example.spike.recordstore.application.DataAccessPolicyRepository;
import com.example.spike.recordstore.application.DataGrantJson;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

/**
 * Lưu chính sách phân quyền bằng JDBC thuần trên bảng
 * {@code data_access_policy} (Flyway V43, chỉ profile postgres),
 * cùng mẫu {@code data_action_definition} GĐ2: cột là nguồn sự
 * thật cho trạng thái/version/hash, {@code grants} JSONB là nội
 * dung đóng băng.
 */
@Repository
@Profile("postgres")
public class JdbcDataAccessPolicyRepository
        implements DataAccessPolicyRepository {

    private static final String COLUMNS =
            "tenant_id, policy_key, version, status, "
                    + "grants_json::text as grants_json, content_hash";

    private final JdbcTemplate jdbc;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public JdbcDataAccessPolicyRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Optional<DataAccessPolicy> findDraft(String tenantId,
                                                String policyKey) {
        return queryOne("select " + COLUMNS
                + " from data_access_policy where tenant_id = ? "
                + "and policy_key = ? and status = 'draft'",
                tenantId, policyKey);
    }

    @Override
    public Optional<DataAccessPolicy> findPublished(String tenantId,
                                                    String policyKey) {
        return queryOne("select " + COLUMNS
                + " from data_access_policy where tenant_id = ? "
                + "and policy_key = ? and status = 'published'",
                tenantId, policyKey);
    }

    @Override
    public List<DataAccessPolicy> findVersions(String tenantId,
                                               String policyKey) {
        return jdbc.query("select " + COLUMNS
                        + " from data_access_policy where tenant_id = ? "
                        + "and policy_key = ? "
                        + "and status in ('published', 'retired') "
                        + "order by version",
                rowMapper(), tenantId, policyKey);
    }

    @Override
    public int maxVersion(String tenantId, String policyKey) {
        Integer max = jdbc.queryForObject(
                "select coalesce(max(version), 0) "
                        + "from data_access_policy "
                        + "where tenant_id = ? and policy_key = ?",
                Integer.class, tenantId, policyKey);
        return max == null ? 0 : max;
    }

    @Override
    public DataAccessPolicy upsertDraft(DataAccessPolicy draft,
                                        String actorId, Instant now) {
        jdbc.update("""
                insert into data_access_policy
                    (id, tenant_id, policy_key, version, status,
                     grants_json, content_hash, created_at, created_by,
                     updated_at, updated_by)
                values (?, ?, ?, ?, 'draft', ?::jsonb, null, ?, ?, ?, ?)
                on conflict (tenant_id, policy_key) where status = 'draft'
                do update set grants_json = excluded.grants_json,
                              updated_at = excluded.updated_at,
                              updated_by = excluded.updated_by
                """,
                UUID.randomUUID(), draft.tenantId(), draft.policyKey(),
                draft.version(), toJson(draft.safeGrants()),
                Timestamp.from(now), actorId, Timestamp.from(now),
                actorId);
        return findDraft(draft.tenantId(), draft.policyKey())
                .orElseThrow(() -> new RecordStoreException(
                        DataAccessErrorCodes.DATA_POLICY_INVALID,
                        "Draft chính sách " + draft.policyKey()
                                + " vừa bị thao tác khác thay đổi"));
    }

    @Override
    public boolean markPublished(DataAccessPolicy published,
                                 String actorId, Instant now) {
        // Nguyên tử như data_action_definition: retire bản cũ +
        // đóng băng draft một đơn vị, khoá tư vấn theo
        // (tenant, policyKey) để hai publish đua nhau không cùng
        // thắng; partial unique index là lưới cuối.
        return jdbc.execute((java.sql.Connection conn) -> {
            boolean ownTransaction = conn.getAutoCommit();
            if (ownTransaction) {
                conn.setAutoCommit(false);
            }
            try {
                try (var lock = conn.prepareStatement(
                        "select pg_advisory_xact_lock(hashtext(?))")) {
                    lock.setString(1, "record-data-policy:"
                            + published.tenantId() + ":"
                            + published.policyKey());
                    lock.execute();
                }
                try (var retire = conn.prepareStatement(
                        "update data_access_policy "
                                + "set status = 'retired' "
                                + "where tenant_id = ? and policy_key = ? "
                                + "and status = 'published'")) {
                    retire.setString(1, published.tenantId());
                    retire.setString(2, published.policyKey());
                    retire.executeUpdate();
                }
                int updated;
                try (var freeze = conn.prepareStatement("""
                        update data_access_policy
                           set status = 'published',
                               grants_json = ?::jsonb,
                               content_hash = ?,
                               published_at = ?,
                               published_by = ?,
                               updated_at = ?,
                               updated_by = ?
                         where tenant_id = ? and policy_key = ?
                           and version = ? and status = 'draft'
                        """)) {
                    freeze.setString(1, toJson(published.safeGrants()));
                    freeze.setString(2, published.contentHash());
                    freeze.setTimestamp(3, Timestamp.from(now));
                    freeze.setString(4, actorId);
                    freeze.setTimestamp(5, Timestamp.from(now));
                    freeze.setString(6, actorId);
                    freeze.setString(7, published.tenantId());
                    freeze.setString(8, published.policyKey());
                    freeze.setInt(9, published.version());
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
    public boolean markRetired(String tenantId, String policyKey,
                               String actorId, Instant now) {
        return jdbc.update("""
                update data_access_policy
                   set status = 'retired', updated_at = ?, updated_by = ?
                 where tenant_id = ? and policy_key = ?
                   and status = 'published'
                """, Timestamp.from(now), actorId, tenantId,
                policyKey) == 1;
    }

    private Optional<DataAccessPolicy> queryOne(String sql,
                                                Object... args) {
        List<DataAccessPolicy> rows = jdbc.query(sql, rowMapper(), args);
        return rows.isEmpty() ? Optional.empty()
                : Optional.of(rows.get(0));
    }

    private RowMapper<DataAccessPolicy> rowMapper() {
        return (rs, rowNum) -> new DataAccessPolicy(
                rs.getString("tenant_id"), rs.getString("policy_key"),
                rs.getInt("version"),
                DataAccessPolicy.Status.valueOf(
                        rs.getString("status").toUpperCase()),
                grantsFromJson(rs.getString("grants_json")),
                rs.getString("content_hash"));
    }

    private String toJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (RuntimeException e) {
            throw new RecordStoreException(
                    DataAccessErrorCodes.DATA_POLICY_INVALID,
                    "Không ghi được grants chính sách dạng JSON");
        }
    }

    private List<DataGrant> grantsFromJson(String json) {
        try {
            // Đọc cả canonical lẫn hình dạng HTTP cũ đã lưu trước
            // GĐ6 (hàng cũ tự lành, không cần migration dữ liệu).
            return DataGrantJson.parseStored(json, objectMapper);
        } catch (RuntimeException e) {
            throw new RecordStoreException(
                    DataAccessErrorCodes.DATA_POLICY_INVALID,
                    "Grants chính sách trong DB không đọc được");
        }
    }
}
