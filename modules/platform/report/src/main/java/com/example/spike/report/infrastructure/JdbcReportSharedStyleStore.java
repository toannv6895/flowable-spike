package com.example.spike.report.infrastructure;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.SqlParameterValue;
import org.springframework.stereotype.Repository;

import com.example.spike.report.application.ReportSharedStyleRegistry;

import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

/** JDBC shared-style store (Flyway V83, postgres profile).
 *  Versions are insert-only: no update path exists. */
@Repository
@Profile("postgres")
public class JdbcReportSharedStyleStore
        implements ReportSharedStyleRegistry.Store {

    private static final String COLUMNS = "style_key, version, "
            + "tenant_scope, label, props, created_by";

    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper = new ObjectMapper();

    public JdbcReportSharedStyleStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public List<ReportSharedStyleRegistry.SharedStyle> listAll() {
        return jdbc.query("select " + COLUMNS
                + " from report_shared_style"
                + " order by style_key, version", rowMapper());
    }

    @Override
    public Optional<ReportSharedStyleRegistry.SharedStyle> find(
            String key, int version, String tenantScope) {
        List<ReportSharedStyleRegistry.SharedStyle> rows =
                jdbc.query("select " + COLUMNS
                                + " from report_shared_style"
                                + " where style_key = ?"
                                + " and version = ?"
                                + " and tenant_scope = ?",
                        rowMapper(), key, version, tenantScope);
        return rows.stream().findFirst();
    }

    @Override
    public void insert(
            ReportSharedStyleRegistry.SharedStyle style,
            Instant now) {
        jdbc.update("insert into report_shared_style ("
                        + COLUMNS + ", created_at)"
                        + " values (?, ?, ?, ?, ?, ?, ?)",
                style.key(), style.version(), style.tenantScope(),
                style.label(), jsonParam(style.props()),
                style.createdBy(), Timestamp.from(now));
    }

    private RowMapper<ReportSharedStyleRegistry.SharedStyle>
            rowMapper() {
        return (rs, row) -> new ReportSharedStyleRegistry
                .SharedStyle(
                rs.getString("style_key"), rs.getInt("version"),
                rs.getString("tenant_scope"), rs.getString("label"),
                readProps(rs.getString("props")),
                rs.getString("created_by"));
    }

    private Map<String, Object> readProps(String json) {
        if (json == null || json.isBlank()) {
            return Map.of();
        }
        try {
            return mapper.readValue(json,
                    new TypeReference<Map<String, Object>>() {
                    });
        } catch (Exception e) {
            throw new IllegalStateException(
                    "Kiểu dùng chung đã lưu không đọc được", e);
        }
    }

    private SqlParameterValue jsonParam(Map<String, Object> value) {
        try {
            return new SqlParameterValue(java.sql.Types.OTHER,
                    mapper.writeValueAsString(value));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
