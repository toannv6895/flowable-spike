package com.example.spike.recordstore.http;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import javax.sql.DataSource;

import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/**
 * JDBC store chính sách GĐ5 trên bảng {@code data_access_policy}.
 * DDL tạo lười {@code IF NOT EXISTS} để bề mặt quản trị chạy
 * được trước khi migration của lát A hạ; khi migration có mặt
 * nó là nguồn sự thật và câu DDL này thành no-op (cột phải khớp
 * — xem giả định tích hợp ở {@link DataAccessPolicyStore}).
 * Mọi câu lệnh gắn tenant của actor; policyKey của tenant khác
 * vắng mặt như không tồn tại.
 */
@Component
@Profile("postgres")
class JdbcDataAccessPolicyStore implements DataAccessPolicyStore {

    private static final String DDL = """
            CREATE TABLE IF NOT EXISTS data_access_policy (
                id           uuid PRIMARY KEY,
                tenant_id    text NOT NULL,
                policy_key   text NOT NULL,
                version      int  NOT NULL,
                status       text NOT NULL CHECK (status IN
                                 ('draft', 'published', 'retired')),
                grants_json  jsonb NOT NULL DEFAULT '[]'::jsonb,
                content_hash text,
                created_at   timestamptz NOT NULL,
                created_by   text NOT NULL,
                updated_at   timestamptz NOT NULL,
                updated_by   text NOT NULL,
                UNIQUE (tenant_id, policy_key, version)
            )""";
    private static final String DDL_DRAFT_INDEX = """
            CREATE UNIQUE INDEX IF NOT EXISTS
                uq_data_access_policy_one_draft
                ON data_access_policy (tenant_id, policy_key)
                WHERE status = 'draft'""";
    private static final String COLUMNS = "policy_key, version, status,"
            + " grants_json::text, content_hash, updated_by, updated_at";

    private final DataSource dataSource;
    private volatile boolean schemaReady;

    JdbcDataAccessPolicyStore(DataSource dataSource) {
        this.dataSource = dataSource;
    }

    @Override
    public List<PolicyVersion> list(String tenantId) {
        return inTx(conn -> {
            List<PolicyVersion> out = new ArrayList<>();
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT " + COLUMNS + " FROM data_access_policy"
                            + " WHERE tenant_id = ?"
                            + " ORDER BY policy_key, version DESC")) {
                ps.setString(1, tenantId);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        out.add(row(rs));
                    }
                }
            }
            return out;
        });
    }

    @Override
    public Optional<PolicyVersion> find(String tenantId,
                                        String policyKey, int version) {
        return queryOne(tenantId,
                " AND policy_key = ? AND version = ?",
                policyKey, version);
    }

    @Override
    public Optional<PolicyVersion> findDraft(String tenantId,
                                             String policyKey) {
        return queryOne(tenantId,
                " AND policy_key = ? AND status = 'draft'", policyKey);
    }

    @Override
    public Optional<PolicyVersion> findPublished(String tenantId,
                                                 String policyKey) {
        return queryOne(tenantId,
                " AND policy_key = ? AND status = 'published'",
                policyKey);
    }

    private Optional<PolicyVersion> queryOne(String tenantId,
                                             String suffix,
                                             Object... args) {
        return inTx(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT " + COLUMNS + " FROM data_access_policy"
                            + " WHERE tenant_id = ?" + suffix)) {
                ps.setString(1, tenantId);
                for (int i = 0; i < args.length; i++) {
                    ps.setObject(i + 2, args[i]);
                }
                try (ResultSet rs = ps.executeQuery()) {
                    return rs.next() ? Optional.of(row(rs))
                            : Optional.empty();
                }
            }
        });
    }

    @Override
    public PolicyVersion upsertDraft(String tenantId, String policyKey,
                                     String grantsJson, String actorId) {
        return inTx(conn -> {
            Instant now = Instant.now();
            Optional<PolicyVersion> draft = findDraftIn(conn, tenantId,
                    policyKey);
            if (draft.isPresent()) {
                try (PreparedStatement ps = conn.prepareStatement(
                        "UPDATE data_access_policy"
                                + " SET grants_json = ?::jsonb,"
                                + " content_hash = NULL,"
                                + " updated_at = ?, updated_by = ?"
                                + " WHERE tenant_id = ?"
                                + " AND policy_key = ?"
                                + " AND status = 'draft'")) {
                    ps.setString(1, grantsJson);
                    ps.setObject(2, odt(now));
                    ps.setString(3, actorId);
                    ps.setString(4, tenantId);
                    ps.setString(5, policyKey);
                    ps.executeUpdate();
                }
                return findDraftIn(conn, tenantId, policyKey)
                        .orElseThrow();
            }
            int version = nextVersion(conn, tenantId, policyKey);
            try (PreparedStatement ps = conn.prepareStatement(
                    "INSERT INTO data_access_policy (id, tenant_id,"
                            + " policy_key, version, status,"
                            + " grants_json, created_at, created_by,"
                            + " updated_at, updated_by) VALUES"
                            + " (?, ?, ?, ?, 'draft', ?::jsonb,"
                            + " ?, ?, ?, ?)")) {
                ps.setObject(1, UUID.randomUUID());
                ps.setString(2, tenantId);
                ps.setString(3, policyKey);
                ps.setInt(4, version);
                ps.setString(5, grantsJson);
                ps.setObject(6, odt(now));
                ps.setString(7, actorId);
                ps.setObject(8, odt(now));
                ps.setString(9, actorId);
                ps.executeUpdate();
            }
            return findDraftIn(conn, tenantId, policyKey).orElseThrow();
        });
    }

    @Override
    public Optional<PolicyVersion> publish(String tenantId,
                                           String policyKey,
                                           String contentHash,
                                           String actorId) {
        return inTx(conn -> {
            // Khoá tư vấn theo (tenant, policyKey): hai publish
            // đua nhau không cùng thắng, như định nghĩa hành động.
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT pg_advisory_xact_lock(hashtext(?))")) {
                ps.setString(1, "data-access-policy:" + tenantId + ":"
                        + policyKey);
                ps.execute();
            }
            Optional<PolicyVersion> draft = findDraftIn(conn, tenantId,
                    policyKey);
            if (draft.isEmpty()) {
                return Optional.empty();
            }
            Instant now = Instant.now();
            try (PreparedStatement ps = conn.prepareStatement(
                    "UPDATE data_access_policy SET status = 'retired',"
                            + " updated_at = ?, updated_by = ?"
                            + " WHERE tenant_id = ? AND policy_key = ?"
                            + " AND status = 'published'")) {
                ps.setObject(1, odt(now));
                ps.setString(2, actorId);
                ps.setString(3, tenantId);
                ps.setString(4, policyKey);
                ps.executeUpdate();
            }
            try (PreparedStatement ps = conn.prepareStatement(
                    "UPDATE data_access_policy"
                            + " SET status = 'published',"
                            + " content_hash = ?, updated_at = ?,"
                            + " updated_by = ?"
                            + " WHERE tenant_id = ? AND policy_key = ?"
                            + " AND version = ? AND status = 'draft'")) {
                ps.setString(1, contentHash);
                ps.setObject(2, odt(now));
                ps.setString(3, actorId);
                ps.setString(4, tenantId);
                ps.setString(5, policyKey);
                ps.setInt(6, draft.get().version());
                if (ps.executeUpdate() != 1) {
                    throw new IllegalStateException(
                            "Draft chính sách vừa bị thao tác khác"
                                    + " thay đổi");
                }
            }
            return findPublishedIn(conn, tenantId, policyKey);
        });
    }

    @Override
    public boolean retire(String tenantId, String policyKey,
                          String actorId) {
        return inTx(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(
                    "UPDATE data_access_policy SET status = 'retired',"
                            + " updated_at = ?, updated_by = ?"
                            + " WHERE tenant_id = ? AND policy_key = ?"
                            + " AND status = 'published'")) {
                ps.setObject(1, odt(Instant.now()));
                ps.setString(2, actorId);
                ps.setString(3, tenantId);
                ps.setString(4, policyKey);
                return ps.executeUpdate() == 1;
            }
        });
    }

    private Optional<PolicyVersion> findDraftIn(Connection conn,
                                                String tenantId,
                                                String policyKey)
            throws SQLException {
        return findIn(conn, tenantId, policyKey, "draft");
    }

    private Optional<PolicyVersion> findPublishedIn(Connection conn,
                                                    String tenantId,
                                                    String policyKey)
            throws SQLException {
        return findIn(conn, tenantId, policyKey, "published");
    }

    private Optional<PolicyVersion> findIn(Connection conn,
                                           String tenantId,
                                           String policyKey,
                                           String status)
            throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT " + COLUMNS + " FROM data_access_policy"
                        + " WHERE tenant_id = ? AND policy_key = ?"
                        + " AND status = ?")) {
            ps.setString(1, tenantId);
            ps.setString(2, policyKey);
            ps.setString(3, status);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? Optional.of(row(rs))
                        : Optional.empty();
            }
        }
    }

    private int nextVersion(Connection conn, String tenantId,
                            String policyKey) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT COALESCE(MAX(version), 0) + 1"
                        + " FROM data_access_policy"
                        + " WHERE tenant_id = ? AND policy_key = ?")) {
            ps.setString(1, tenantId);
            ps.setString(2, policyKey);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getInt(1);
            }
        }
    }

    private PolicyVersion row(ResultSet rs) throws SQLException {
        return new PolicyVersion(rs.getString(1), rs.getInt(2),
                rs.getString(3), rs.getString(4), rs.getString(5),
                rs.getString(6),
                rs.getTimestamp(7) == null ? null
                        : rs.getTimestamp(7).toInstant());
    }

    private static OffsetDateTime odt(Instant instant) {
        return OffsetDateTime.ofInstant(instant, ZoneOffset.UTC);
    }

    @FunctionalInterface
    private interface TxWork<T> {
        T run(Connection conn) throws Exception;
    }

    private <T> T inTx(TxWork<T> work) {
        ensureSchema();
        try (Connection conn = dataSource.getConnection()) {
            boolean previous = conn.getAutoCommit();
            conn.setAutoCommit(false);
            try {
                T result = work.run(conn);
                conn.commit();
                return result;
            } catch (Exception e) {
                conn.rollback();
                if (e instanceof RuntimeException runtime) {
                    throw runtime;
                }
                throw new IllegalStateException(e);
            } finally {
                conn.setAutoCommit(previous);
            }
        } catch (SQLException e) {
            throw new IllegalStateException(
                    "Kho chính sách gặp lỗi, thử lại sau", e);
        }
    }

    private void ensureSchema() {
        if (schemaReady) {
            return;
        }
        synchronized (this) {
            if (schemaReady) {
                return;
            }
            try (Connection conn = dataSource.getConnection();
                 PreparedStatement ddl = conn.prepareStatement(DDL);
                 PreparedStatement index = conn.prepareStatement(
                         DDL_DRAFT_INDEX)) {
                ddl.execute();
                index.execute();
                schemaReady = true;
            } catch (SQLException e) {
                throw new IllegalStateException(
                        "Không khởi tạo được kho chính sách", e);
            }
        }
    }
}
