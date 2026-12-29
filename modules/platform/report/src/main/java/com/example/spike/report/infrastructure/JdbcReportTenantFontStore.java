package com.example.spike.report.infrastructure;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import com.example.spike.report.application.ReportTenantFontRegistry;

/** JDBC tenant-font store (Flyway V83, postgres profile).
 *  Versions are insert-only; listMeta never loads font bytes. */
@Repository
@Profile("postgres")
public class JdbcReportTenantFontStore
        implements ReportTenantFontRegistry.Store {

    private static final String META_COLUMNS = "font_key, version, "
            + "tenant_scope, family_name, format, sha256, "
            + "glyph_count, created_by";

    private final JdbcTemplate jdbc;

    public JdbcReportTenantFontStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public List<ReportTenantFontRegistry.TenantFont> listMeta() {
        return jdbc.query("select " + META_COLUMNS
                + " from report_tenant_font"
                + " order by font_key, version",
                (rs, row) -> new ReportTenantFontRegistry
                        .TenantFont(
                        rs.getString("font_key"),
                        rs.getInt("version"),
                        rs.getString("tenant_scope"),
                        rs.getString("family_name"),
                        rs.getString("format"), new byte[0],
                        rs.getString("sha256"),
                        rs.getInt("glyph_count"),
                        rs.getString("created_by")));
    }

    @Override
    public Optional<ReportTenantFontRegistry.TenantFont> find(
            String key, int version, String tenantScope) {
        List<ReportTenantFontRegistry.TenantFont> rows =
                jdbc.query("select " + META_COLUMNS
                                + ", font_bytes"
                                + " from report_tenant_font"
                                + " where font_key = ?"
                                + " and version = ?"
                                + " and tenant_scope = ?",
                        rowMapper(), key, version, tenantScope);
        return rows.stream().findFirst();
    }

    @Override
    public void insert(ReportTenantFontRegistry.TenantFont font,
                       Instant now) {
        jdbc.update("insert into report_tenant_font ("
                        + META_COLUMNS + ", font_bytes, created_at)"
                        + " values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                font.key(), font.version(), font.tenantScope(),
                font.familyName(), font.format(), font.sha256(),
                font.glyphCount(), font.createdBy(), font.bytes(),
                Timestamp.from(now));
    }

    private RowMapper<ReportTenantFontRegistry.TenantFont>
            rowMapper() {
        return (rs, row) -> new ReportTenantFontRegistry.TenantFont(
                rs.getString("font_key"), rs.getInt("version"),
                rs.getString("tenant_scope"),
                rs.getString("family_name"), rs.getString("format"),
                rs.getBytes("font_bytes"), rs.getString("sha256"),
                rs.getInt("glyph_count"),
                rs.getString("created_by"));
    }
}
