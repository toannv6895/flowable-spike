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
import com.example.spike.recordstore.api.PrintTemplateDefinition;
import com.example.spike.recordstore.api.RecordStoreException;
import com.example.spike.recordstore.application.RecordPrintService;
import tools.jackson.databind.ObjectMapper;

/**
 * Lưu mẫu in JDBC thuần trên {@code record_print_template}
 * (Flyway V48, chỉ profile postgres), cùng mẫu định nghĩa
 * báo cáo/chính sách: cột trạng thái/version/hash là nguồn sự
 * thật, {@code definition_json} là nội dung đóng băng.
 */
@Repository
@Profile("postgres")
public class JdbcPrintTemplateRepository
        implements RecordPrintService.PrintTemplateRepository {

    private static final String COLUMNS =
            "tenant_id, template_key, version, status, "
                    + "definition_json::text as definition_json, "
                    + "content_hash";

    private final JdbcTemplate jdbc;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public JdbcPrintTemplateRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Optional<PrintTemplateDefinition> findDraft(String tenantId,
                                                       String key) {
        return queryOne("select " + COLUMNS
                + " from record_print_template where tenant_id = ? "
                + "and template_key = ? and status = 'draft'",
                tenantId, key);
    }

    @Override
    public Optional<PrintTemplateDefinition> findPublished(
            String tenantId, String key) {
        return queryOne("select " + COLUMNS
                + " from record_print_template where tenant_id = ? "
                + "and template_key = ? and status = 'published'",
                tenantId, key);
    }

    @Override
    public List<PrintTemplateDefinition> findCurrent(String tenantId) {
        return jdbc.query("select " + COLUMNS
                        + " from record_print_template "
                        + "where tenant_id = ? "
                        + "and status in ('draft', 'published') "
                        + "order by template_key, "
                        + "case status when 'draft' then 0 else 1 end",
                rowMapper(), tenantId).stream()
                .collect(java.util.stream.Collectors.toMap(
                        PrintTemplateDefinition::templateKey,
                        def -> def, (first, second) -> first,
                        java.util.LinkedHashMap::new))
                .values().stream().toList();
    }

    @Override
    public int maxVersion(String tenantId, String key) {
        Integer max = jdbc.queryForObject(
                "select coalesce(max(version), 0) "
                        + "from record_print_template "
                        + "where tenant_id = ? and template_key = ?",
                Integer.class, tenantId, key);
        return max == null ? 0 : max;
    }

    @Override
    public PrintTemplateDefinition upsertDraft(
            PrintTemplateDefinition draft, String actorId, Instant now) {
        jdbc.update("""
                insert into record_print_template
                    (id, tenant_id, template_key, version, status,
                     definition_json, content_hash, created_at,
                     created_by, updated_at, updated_by)
                values (?, ?, ?, ?, 'draft', ?::jsonb, null, ?, ?, ?, ?)
                on conflict (tenant_id, template_key)
                    where status = 'draft'
                do update set definition_json = excluded.definition_json,
                              updated_at = excluded.updated_at,
                              updated_by = excluded.updated_by
                """,
                UUID.randomUUID(), draft.tenantId(), draft.templateKey(),
                draft.version(), toJson(draft), Timestamp.from(now),
                actorId, Timestamp.from(now), actorId);
        return findDraft(draft.tenantId(), draft.templateKey())
                .orElseThrow(() -> new RecordStoreException(
                        ErrorCodes.VALIDATION_FAILED,
                        "Bản nháp mẫu in vừa bị thao tác khác thay đổi"));
    }

    @Override
    public boolean markPublished(PrintTemplateDefinition published,
                                 String actorId, Instant now) {
        return jdbc.execute((java.sql.Connection conn) -> {
            boolean ownTransaction = conn.getAutoCommit();
            if (ownTransaction) {
                conn.setAutoCommit(false);
            }
            try {
                try (var lock = conn.prepareStatement(
                        "select pg_advisory_xact_lock(hashtext(?))")) {
                    lock.setString(1, "record-print:"
                            + published.tenantId() + ":"
                            + published.templateKey());
                    lock.execute();
                }
                try (var retire = conn.prepareStatement(
                        "update record_print_template "
                                + "set status = 'retired' "
                                + "where tenant_id = ? "
                                + "and template_key = ? "
                                + "and status = 'published'")) {
                    retire.setString(1, published.tenantId());
                    retire.setString(2, published.templateKey());
                    retire.executeUpdate();
                }
                int updated;
                try (var freeze = conn.prepareStatement("""
                        update record_print_template
                           set status = 'published',
                               definition_json = ?::jsonb,
                               content_hash = ?,
                               published_at = ?,
                               published_by = ?,
                               updated_at = ?,
                               updated_by = ?
                         where tenant_id = ? and template_key = ?
                           and version = ? and status = 'draft'
                        """)) {
                    freeze.setString(1, toJson(published));
                    freeze.setString(2, published.contentHash());
                    freeze.setTimestamp(3, Timestamp.from(now));
                    freeze.setString(4, actorId);
                    freeze.setTimestamp(5, Timestamp.from(now));
                    freeze.setString(6, actorId);
                    freeze.setString(7, published.tenantId());
                    freeze.setString(8, published.templateKey());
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

    private Optional<PrintTemplateDefinition> queryOne(String sql,
                                                       Object... args) {
        List<PrintTemplateDefinition> rows = jdbc.query(sql,
                rowMapper(), args);
        return rows.isEmpty() ? Optional.empty()
                : Optional.of(rows.get(0));
    }

    private RowMapper<PrintTemplateDefinition> rowMapper() {
        return (rs, rowNum) -> {
            PrintTemplateDefinition stored = fromJson(
                    rs.getString("definition_json"));
            return new PrintTemplateDefinition(rs.getString("tenant_id"),
                    rs.getString("template_key"), rs.getInt("version"),
                    PrintTemplateDefinition.Status.valueOf(
                            rs.getString("status").toUpperCase()),
                    stored.labels(), stored.typeKey(), stored.title(),
                    stored.fields(), stored.childField(),
                    stored.childFields(), stored.totalFields(),
                    rs.getString("content_hash"));
        };
    }

    private String toJson(PrintTemplateDefinition def) {
        try {
            return objectMapper.writeValueAsString(def);
        } catch (RuntimeException e) {
            throw new RecordStoreException(ErrorCodes.VALIDATION_FAILED,
                    "Không ghi được mẫu in");
        }
    }

    private PrintTemplateDefinition fromJson(String json) {
        try {
            return objectMapper.readValue(json,
                    PrintTemplateDefinition.class);
        } catch (RuntimeException e) {
            throw new RecordStoreException(ErrorCodes.VALIDATION_FAILED,
                    "Mẫu in trong kho không đọc được");
        }
    }
}
