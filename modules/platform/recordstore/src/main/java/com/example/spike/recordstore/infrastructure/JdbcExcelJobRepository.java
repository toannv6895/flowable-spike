package com.example.spike.recordstore.infrastructure;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;

import javax.sql.DataSource;

import com.example.spike.recordmodel.api.RecordTypeDefinition;
import com.example.spike.recordstore.domain.DefinitionSnapshot;
import tools.jackson.databind.ObjectMapper;

/**
 * Lưu job Excel + đọc định nghĩa published + quét hàng xuất
 * (GĐ6 đội C). Bảng {@code record_excel_job} do migration V47 tạo;
 * DDL lười {@code IF NOT EXISTS} cùng hình dạng để test/tenant
 * chưa chạy migration vẫn chạy (mẫu JdbcDataAccessPolicyStore).
 * File xuất/preview giữ dạng bytea trong chính hàng job theo thời
 * hạn {@code expires_at}; hết hạn thì xoá bytes, giữ audit/báo cáo.
 *
 * <p>Quét xuất nhận predicate SQL đã biên dịch của cổng GĐ5
 * (alias {@code r}) + bộ lọc đã biên dịch ở tầng application —
 * repository không tự dựng predicate quyền.
 */
public class JdbcExcelJobRepository {

    private static final String DDL = """
            CREATE TABLE IF NOT EXISTS record_excel_job (
                id uuid PRIMARY KEY,
                tenant_id text NOT NULL,
                type_key text NOT NULL,
                kind text NOT NULL,
                status text NOT NULL,
                actor_id text NOT NULL,
                actor_groups jsonb NOT NULL DEFAULT '[]'::jsonb,
                locale text NOT NULL DEFAULT 'vi',
                mode text,
                columns_json jsonb NOT NULL DEFAULT '[]'::jsonb,
                filter_json jsonb,
                filter_description text,
                file_name text,
                file_hash text,
                file_bytes bytea,
                export_limit int NOT NULL DEFAULT 0,
                row_count int NOT NULL DEFAULT 0,
                error_count int NOT NULL DEFAULT 0,
                truncated boolean NOT NULL DEFAULT false,
                policy_version bigint NOT NULL DEFAULT 0,
                error_message text,
                result_json jsonb,
                created_at timestamptz NOT NULL,
                updated_at timestamptz NOT NULL,
                finished_at timestamptz,
                expires_at timestamptz
            )""";

    private final DataSource dataSource;
    private final ObjectMapper mapper = new ObjectMapper();
    private final DefinitionRepository definitions =
            new DefinitionRepository(mapper);
    private volatile boolean tableReady;

    public JdbcExcelJobRepository(DataSource dataSource) {
        this.dataSource = dataSource;
    }

    /** Một hàng job đầy đủ; {@code fileBytes} có thể null. */
    public record ExcelJobRow(UUID id, String tenantId, String typeKey,
                              String kind, String status,
                              String actorId, List<String> actorGroups,
                              String locale, String mode,
                              List<String> columns, String filterJson,
                              String filterDescription,
                              String fileName, String fileHash,
                              byte[] fileBytes, int exportLimit,
                              int rowCount,
                              int errorCount, boolean truncated,
                              long policyVersion, String errorMessage,
                              String resultJson, Instant createdAt,
                              Instant finishedAt, Instant expiresAt) {
    }

    /** Hàng bản ghi quét cho xuất: id/status/businessKey/data thô. */
    public record ExportRow(UUID id, String status, String businessKey,
                            Map<String, Object> data) {
    }

    public void insert(ExcelJobRow job) {
        ensureTable();
        String sql = "INSERT INTO record_excel_job (id, tenant_id,"
                + " type_key, kind, status, actor_id, actor_groups,"
                + " locale, mode, columns_json, filter_json,"
                + " filter_description, file_name, file_hash,"
                + " file_bytes, export_limit, row_count,"
                + " error_count, truncated,"
                + " policy_version, error_message, result_json,"
                + " created_at, updated_at, finished_at, expires_at)"
                + " VALUES (?, ?, ?, ?, ?, ?, ?::jsonb, ?, ?,"
                + " ?::jsonb, ?::jsonb, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?,"
                + " ?::jsonb, ?, ?, ?, ?)";
        try (Connection conn = dataSource.getConnection();
                PreparedStatement ps = conn.prepareStatement(sql)) {
            bindJob(ps, job);
            ps.executeUpdate();
        } catch (SQLException e) {
            throw new IllegalStateException("Không lưu được job Excel",
                    e);
        }
    }

    public Optional<ExcelJobRow> find(String tenantId, UUID id) {
        ensureTable();
        String sql = "SELECT * FROM record_excel_job"
                + " WHERE tenant_id = ? AND id = ?";
        try (Connection conn = dataSource.getConnection();
                PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, tenantId);
            ps.setObject(2, id);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? Optional.of(readJob(rs))
                        : Optional.empty();
            }
        } catch (SQLException e) {
            throw new IllegalStateException("Không đọc được job Excel",
                    e);
        }
    }

    public void update(ExcelJobRow job) {
        ensureTable();
        String sql = "UPDATE record_excel_job SET status = ?,"
                + " columns_json = ?::jsonb, filter_json = ?::jsonb,"
                + " filter_description = ?, file_name = ?,"
                + " file_hash = ?, file_bytes = ?, export_limit = ?,"
                + " row_count = ?,"
                + " error_count = ?, truncated = ?,"
                + " policy_version = ?, error_message = ?,"
                + " result_json = ?::jsonb, updated_at = ?,"
                + " finished_at = ?, expires_at = ?"
                + " WHERE tenant_id = ? AND id = ?";
        try (Connection conn = dataSource.getConnection();
                PreparedStatement ps = conn.prepareStatement(sql)) {
            int i = 1;
            ps.setString(i++, job.status());
            ps.setString(i++, writeJson(job.columns()));
            ps.setString(i++, job.filterJson());
            ps.setString(i++, job.filterDescription());
            ps.setString(i++, job.fileName());
            ps.setString(i++, job.fileHash());
            ps.setBytes(i++, job.fileBytes());
            ps.setInt(i++, job.exportLimit());
            ps.setInt(i++, job.rowCount());
            ps.setInt(i++, job.errorCount());
            ps.setBoolean(i++, job.truncated());
            ps.setLong(i++, job.policyVersion());
            ps.setString(i++, job.errorMessage());
            ps.setString(i++, job.resultJson());
            ps.setTimestamp(i++, Timestamp.from(Instant.now()));
            ps.setTimestamp(i++, job.finishedAt() == null ? null
                    : Timestamp.from(job.finishedAt()));
            ps.setTimestamp(i++, job.expiresAt() == null ? null
                    : Timestamp.from(job.expiresAt()));
            ps.setString(i++, job.tenantId());
            ps.setObject(i, job.id());
            ps.executeUpdate();
        } catch (SQLException e) {
            throw new IllegalStateException(
                    "Không cập nhật được job Excel", e);
        }
    }

    /** Xoá bytes file hết hạn, giữ hàng job làm audit/báo cáo. */
    public void clearExpiredFile(String tenantId, UUID id) {
        ensureTable();
        try (Connection conn = dataSource.getConnection();
                PreparedStatement ps = conn.prepareStatement(
                        "UPDATE record_excel_job SET file_bytes = NULL,"
                                + " updated_at = ?"
                                + " WHERE tenant_id = ? AND id = ?")) {
            ps.setTimestamp(1, Timestamp.from(Instant.now()));
            ps.setString(2, tenantId);
            ps.setObject(3, id);
            ps.executeUpdate();
        } catch (SQLException e) {
            throw new IllegalStateException(
                    "Không xoá được file Excel hết hạn", e);
        }
    }

    /** Định nghĩa published hiện tại của một loại (đầy đủ nhãn). */
    public Optional<RecordTypeDefinition> definition(String tenantId,
                                                     String typeKey) {
        try (Connection conn = dataSource.getConnection()) {
            return definitions.latestPublished(conn, tenantId, typeKey)
                    .map(DefinitionSnapshot::definition);
        } catch (SQLException e) {
            throw new IllegalStateException(
                    "Không đọc được định nghĩa loại bản ghi", e);
        }
    }

    /** Mọi định nghĩa published của tenant (taint rollup xuyên loại). */
    public Map<String, RecordTypeDefinition> definitions(
            String tenantId) {
        try (Connection conn = dataSource.getConnection()) {
            Map<String, RecordTypeDefinition> out =
                    new LinkedHashMap<>();
            for (DefinitionSnapshot snapshot : definitions
                    .allLatestPublished(conn, tenantId)) {
                out.put(snapshot.typeKey(), snapshot.definition());
            }
            return out;
        } catch (SQLException e) {
            throw new IllegalStateException(
                    "Không đọc được định nghĩa loại bản ghi", e);
        }
    }

    /**
     * Quét hàng xuất theo predicate cổng + bộ lọc, đưa iterator
     * hàng cho {@code consumer} trong cùng kết nối để writer
     * streaming không giữ toàn bộ kết quả. Lấy {@code cap + 1}
     * hàng để biết bị cắt trần mà không đếm toàn tenant.
     */
    public <T> T withExportRows(String tenantId, String typeKey,
                                String predicateSql,
                                List<Object> predicateParams,
                                String filterSql,
                                List<Object> filterParams, int cap,
                                Function<ExportScan, T> consumer) {
        String sql = "SELECT r.id, r.status, r.business_key,"
                + " r.data::text FROM record_instance r"
                + " WHERE r.tenant_id = ? AND r.type_key = ?"
                + " AND r.deleted_at IS NULL AND (" + predicateSql + ")"
                + " AND (" + filterSql + ")"
                + " ORDER BY r.created_at, r.id LIMIT ?";
        try (Connection conn = dataSource.getConnection();
                PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setFetchSize(500);
            int i = 1;
            ps.setString(i++, tenantId);
            ps.setString(i++, typeKey);
            for (Object param : predicateParams) {
                bindParam(ps, i++, param);
            }
            for (Object param : filterParams) {
                bindParam(ps, i++, param);
            }
            ps.setInt(i, cap + 1);
            try (ResultSet rs = ps.executeQuery()) {
                ExportScan scan = new ExportScan(rs, cap, mapper);
                return consumer.apply(scan);
            }
        } catch (SQLException e) {
            throw new IllegalStateException(
                    "Không quét được dữ liệu xuất Excel", e);
        }
    }

    /** Iterator hàng xuất + cờ cắt trần sau khi đọc hết. */
    public static final class ExportScan
            implements java.util.Iterator<ExportRow> {

        private final ResultSet rs;
        private final java.util.Iterator<ExportRow> listRows;
        private final int cap;
        private final ObjectMapper mapper;
        private ExportRow next;
        private boolean loaded;
        private boolean truncated;
        private int emitted;

        ExportScan(ResultSet rs, int cap, ObjectMapper mapper) {
            this.rs = rs;
            this.listRows = null;
            this.cap = cap;
            this.mapper = mapper;
        }

        /** Seam test: quét từ danh sách hàng có sẵn, cùng trần/cờ cắt. */
        public ExportScan(List<ExportRow> rows, int cap) {
            this.rs = null;
            this.listRows = rows == null ? List.<ExportRow>of()
                    .iterator() : rows.iterator();
            this.cap = cap;
            this.mapper = new ObjectMapper();
        }

        public boolean truncated() {
            return truncated;
        }

        public int emitted() {
            return emitted;
        }

        @Override
        public boolean hasNext() {
            if (!loaded) {
                loaded = true;
                next = readNext();
            }
            return next != null;
        }

        @Override
        public ExportRow next() {
            if (!hasNext()) {
                throw new java.util.NoSuchElementException();
            }
            ExportRow current = next;
            next = null;
            loaded = false;
            emitted++;
            return current;
        }

        private ExportRow readNext() {
            if (listRows != null) {
                if (!listRows.hasNext()) {
                    return null;
                }
                if (emitted >= cap) {
                    truncated = true;
                    return null;
                }
                return listRows.next();
            }
            try {
                if (!rs.next()) {
                    return null;
                }
                if (emitted >= cap) {
                    truncated = true;
                    return null;
                }
                String dataJson = rs.getString(4);
                @SuppressWarnings("unchecked")
                Map<String, Object> data = dataJson == null ? Map.of()
                        : mapper.readValue(dataJson, Map.class);
                return new ExportRow(rs.getObject(1, UUID.class),
                        rs.getString(2), rs.getString(3),
                        data == null ? Map.of() : data);
            } catch (SQLException e) {
                throw new IllegalStateException(
                        "Không đọc được hàng xuất Excel", e);
            }
        }
    }

    private void bindJob(PreparedStatement ps, ExcelJobRow job)
            throws SQLException {
        int i = 1;
        ps.setObject(i++, job.id());
        ps.setString(i++, job.tenantId());
        ps.setString(i++, job.typeKey());
        ps.setString(i++, job.kind());
        ps.setString(i++, job.status());
        ps.setString(i++, job.actorId());
        ps.setString(i++, writeJson(job.actorGroups()));
        ps.setString(i++, job.locale());
        ps.setString(i++, job.mode());
        ps.setString(i++, writeJson(job.columns()));
        ps.setString(i++, job.filterJson());
        ps.setString(i++, job.filterDescription());
        ps.setString(i++, job.fileName());
        ps.setString(i++, job.fileHash());
        ps.setBytes(i++, job.fileBytes());
        ps.setInt(i++, job.exportLimit());
        ps.setInt(i++, job.rowCount());
        ps.setInt(i++, job.errorCount());
        ps.setBoolean(i++, job.truncated());
        ps.setLong(i++, job.policyVersion());
        ps.setString(i++, job.errorMessage());
        ps.setString(i++, job.resultJson());
        ps.setTimestamp(i++, Timestamp.from(job.createdAt()));
        ps.setTimestamp(i++, Timestamp.from(Instant.now()));
        ps.setTimestamp(i++, job.finishedAt() == null ? null
                : Timestamp.from(job.finishedAt()));
        ps.setTimestamp(i, job.expiresAt() == null ? null
                : Timestamp.from(job.expiresAt()));
    }

    private ExcelJobRow readJob(ResultSet rs) throws SQLException {
        return new ExcelJobRow(rs.getObject("id", UUID.class),
                rs.getString("tenant_id"), rs.getString("type_key"),
                rs.getString("kind"), rs.getString("status"),
                rs.getString("actor_id"),
                readStringList(rs.getString("actor_groups")),
                rs.getString("locale"), rs.getString("mode"),
                readStringList(rs.getString("columns_json")),
                rs.getString("filter_json"),
                rs.getString("filter_description"),
                rs.getString("file_name"), rs.getString("file_hash"),
                rs.getBytes("file_bytes"),
                rs.getInt("export_limit"), rs.getInt("row_count"),
                rs.getInt("error_count"), rs.getBoolean("truncated"),
                rs.getLong("policy_version"),
                rs.getString("error_message"),
                rs.getString("result_json"),
                instant(rs, "created_at"), instant(rs, "finished_at"),
                instant(rs, "expires_at"));
    }

    private static Instant instant(ResultSet rs, String column)
            throws SQLException {
        Timestamp ts = rs.getTimestamp(column);
        return ts == null ? null : ts.toInstant();
    }

    private List<String> readStringList(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            @SuppressWarnings("unchecked")
            List<String> values = mapper.readValue(json, List.class);
            return values == null ? List.of() : values;
        } catch (RuntimeException e) {
            return List.of();
        }
    }

    private String writeJson(Object value) {
        return mapper.writeValueAsString(value == null ? List.of()
                : value);
    }

    private static void bindParam(PreparedStatement ps, int index,
                                  Object param) throws SQLException {
        if (param instanceof Instant instant) {
            ps.setTimestamp(index, Timestamp.from(instant));
        } else if (param instanceof java.time.LocalDate date) {
            ps.setObject(index, java.sql.Date.valueOf(date));
        } else {
            ps.setObject(index, param);
        }
    }

    private void ensureTable() {
        if (tableReady) {
            return;
        }
        synchronized (this) {
            if (tableReady) {
                return;
            }
            try (Connection conn = dataSource.getConnection();
                    PreparedStatement ps = conn.prepareStatement(DDL)) {
                ps.execute();
                tableReady = true;
            } catch (SQLException e) {
                throw new IllegalStateException(
                        "Không tạo được bảng job Excel", e);
            }
        }
    }
}
