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

import com.example.spike.recordstore.api.ErrorCodes;
import com.example.spike.recordstore.api.RecordStoreException;
import com.example.spike.recordstore.api.ReportDefinition;
import com.example.spike.recordstore.application.RecordReportService;
import tools.jackson.databind.ObjectMapper;

/**
 * Lưu định nghĩa báo cáo JDBC thuần trên {@code
 * record_report_definition} (Flyway V48, chỉ profile postgres),
 * cùng mẫu {@code data_access_policy}: cột là nguồn sự thật cho
 * trạng thái/version/hash, {@code definition_json} là nội dung.
 */
@Repository
@Profile("postgres")
public class JdbcReportDefinitionRepository
        implements RecordReportService.ReportDefinitionRepository {

    private static final String COLUMNS =
            "tenant_id, report_key, version, status, "
                    + "definition_json::text as definition_json, "
                    + "content_hash";

    private final JdbcTemplate jdbc;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public JdbcReportDefinitionRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Optional<ReportDefinition> findDraft(String tenantId,
                                                String key) {
        return queryOne("select " + COLUMNS
                + " from record_report_definition where tenant_id = ? "
                + "and report_key = ? and status = 'draft'",
                tenantId, key);
    }

    @Override
    public Optional<ReportDefinition> findPublished(String tenantId,
                                                    String key) {
        return queryOne("select " + COLUMNS
                + " from record_report_definition where tenant_id = ? "
                + "and report_key = ? and status = 'published'",
                tenantId, key);
    }

    @Override
    public List<ReportDefinition> findCurrent(String tenantId) {
        return jdbc.query("select " + COLUMNS
                        + " from record_report_definition "
                        + "where tenant_id = ? "
                        + "and status in ('draft', 'published') "
                        + "order by report_key, "
                        + "case status when 'draft' then 0 else 1 end",
                rowMapper(), tenantId).stream()
                .collect(java.util.stream.Collectors.toMap(
                        ReportDefinition::reportKey, def -> def,
                        (first, second) -> first,
                        java.util.LinkedHashMap::new))
                .values().stream().toList();
    }

    @Override
    public List<ReportDefinition> findVersions(String tenantId,
                                               String key) {
        return jdbc.query("select " + COLUMNS
                        + " from record_report_definition "
                        + "where tenant_id = ? and report_key = ? "
                        + "and status in ('published', 'retired') "
                        + "order by version",
                rowMapper(), tenantId, key);
    }

    @Override
    public int maxVersion(String tenantId, String key) {
        Integer max = jdbc.queryForObject(
                "select coalesce(max(version), 0) "
                        + "from record_report_definition "
                        + "where tenant_id = ? and report_key = ?",
                Integer.class, tenantId, key);
        return max == null ? 0 : max;
    }

    @Override
    public ReportDefinition upsertDraft(ReportDefinition draft,
                                        String actorId, Instant now) {
        jdbc.update("""
                insert into record_report_definition
                    (id, tenant_id, report_key, version, status,
                     definition_json, content_hash, created_at,
                     created_by, updated_at, updated_by)
                values (?, ?, ?, ?, 'draft', ?::jsonb, null, ?, ?, ?, ?)
                on conflict (tenant_id, report_key) where status = 'draft'
                do update set definition_json = excluded.definition_json,
                              updated_at = excluded.updated_at,
                              updated_by = excluded.updated_by
                """,
                UUID.randomUUID(), draft.tenantId(), draft.reportKey(),
                draft.version(), toJson(draft), Timestamp.from(now),
                actorId, Timestamp.from(now), actorId);
        return findDraft(draft.tenantId(), draft.reportKey())
                .orElseThrow(() -> new RecordStoreException(
                        ErrorCodes.VALIDATION_FAILED,
                        "Bản nháp báo cáo vừa bị thao tác khác thay đổi"));
    }

    @Override
    public boolean markPublished(ReportDefinition published,
                                 String actorId, Instant now) {
        return jdbc.execute((java.sql.Connection conn) -> {
            boolean ownTransaction = conn.getAutoCommit();
            if (ownTransaction) {
                conn.setAutoCommit(false);
            }
            try {
                try (var lock = conn.prepareStatement(
                        "select pg_advisory_xact_lock(hashtext(?))")) {
                    lock.setString(1, "record-report:"
                            + published.tenantId() + ":"
                            + published.reportKey());
                    lock.execute();
                }
                try (var retire = conn.prepareStatement(
                        "update record_report_definition "
                                + "set status = 'retired' "
                                + "where tenant_id = ? "
                                + "and report_key = ? "
                                + "and status = 'published'")) {
                    retire.setString(1, published.tenantId());
                    retire.setString(2, published.reportKey());
                    retire.executeUpdate();
                }
                int updated;
                try (var freeze = conn.prepareStatement("""
                        update record_report_definition
                           set status = 'published',
                               definition_json = ?::jsonb,
                               content_hash = ?,
                               published_at = ?,
                               published_by = ?,
                               updated_at = ?,
                               updated_by = ?
                         where tenant_id = ? and report_key = ?
                           and version = ? and status = 'draft'
                        """)) {
                    freeze.setString(1, toJson(published));
                    freeze.setString(2, published.contentHash());
                    freeze.setTimestamp(3, Timestamp.from(now));
                    freeze.setString(4, actorId);
                    freeze.setTimestamp(5, Timestamp.from(now));
                    freeze.setString(6, actorId);
                    freeze.setString(7, published.tenantId());
                    freeze.setString(8, published.reportKey());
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

    private Optional<ReportDefinition> queryOne(String sql,
                                                Object... args) {
        List<ReportDefinition> rows = jdbc.query(sql, rowMapper(), args);
        return rows.isEmpty() ? Optional.empty()
                : Optional.of(rows.get(0));
    }

    private RowMapper<ReportDefinition> rowMapper() {
        return (rs, rowNum) -> {
            ReportDefinition stored = fromJson(
                    rs.getString("definition_json"));
            return new ReportDefinition(rs.getString("tenant_id"),
                    rs.getString("report_key"), rs.getInt("version"),
                    ReportDefinition.Status.valueOf(
                            rs.getString("status").toUpperCase()),
                    stored.labels(), stored.sourceTypeKey(),
                    stored.groupByField(), stored.measures(),
                    stored.filter(), stored.timeField(),
                    stored.timeBucket(), stored.chartType(),
                    rs.getString("content_hash"));
        };
    }

    private String toJson(ReportDefinition def) {
        try {
            return objectMapper.writeValueAsString(def);
        } catch (RuntimeException e) {
            throw new RecordStoreException(ErrorCodes.VALIDATION_FAILED,
                    "Không ghi được định nghĩa báo cáo");
        }
    }

    private ReportDefinition fromJson(String json) {
        try {
            return objectMapper.readValue(json, ReportDefinition.class);
        } catch (RuntimeException e) {
            throw new RecordStoreException(ErrorCodes.VALIDATION_FAILED,
                    "Định nghĩa báo cáo trong kho không đọc được");
        }
    }
}
