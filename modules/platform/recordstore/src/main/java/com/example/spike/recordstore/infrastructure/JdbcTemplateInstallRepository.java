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

import com.example.spike.recordstore.api.TemplateInstallResult;
import com.example.spike.recordstore.application.TemplateInstallRepository;

/**
 * Lịch sử + claim cài template trên bảng
 * {@code record_template_install} (Flyway V49, chỉ profile
 * postgres). Claim bằng một câu upsert có điều kiện: hàng mới,
 * hàng đã chốt kết quả, hoặc claim IN_PROGRESS quá hạn bỏ dở thì
 * giữ được; claim đang chạy của lần cài khác thì không.
 */
@Repository
@Profile("postgres")
public class JdbcTemplateInstallRepository
        implements TemplateInstallRepository {

    private static final String COLUMNS =
            "tenant_id, template_key, template_version, clone_suffix, "
                    + "status, claim_token, installed_by, updated_at, "
                    + "steps_json::text as steps_json";

    private static final RowMapper<InstallRecord> MAPPER = (rs, row) ->
            new InstallRecord(rs.getString("tenant_id"),
                    rs.getString("template_key"),
                    rs.getInt("template_version"),
                    rs.getString("clone_suffix"),
                    rs.getString("status"),
                    rs.getString("claim_token"),
                    rs.getString("installed_by"),
                    rs.getTimestamp("updated_at").toInstant(),
                    rs.getString("steps_json"));

    private final JdbcTemplate jdbc;

    public JdbcTemplateInstallRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Optional<InstallRecord> find(String tenantId,
                                        String templateKey, int version,
                                        String cloneSuffix) {
        return jdbc.query("select " + COLUMNS
                        + " from record_template_install"
                        + " where tenant_id = ? and template_key = ?"
                        + " and template_version = ?"
                        + " and clone_suffix = ?",
                MAPPER, tenantId, templateKey, version, cloneSuffix)
                .stream().findFirst();
    }

    @Override
    public List<InstallRecord> list(String tenantId) {
        return jdbc.query("select " + COLUMNS
                        + " from record_template_install"
                        + " where tenant_id = ?"
                        + " order by updated_at desc",
                MAPPER, tenantId);
    }

    @Override
    public boolean claim(String tenantId, String templateKey,
                         int version, String cloneSuffix,
                         String claimToken, String actorId, Instant now,
                         Instant staleBefore) {
        int updated = jdbc.update("""
                insert into record_template_install
                    (id, tenant_id, template_key, template_version,
                     clone_suffix, status, claim_token, installed_by,
                     steps_json, created_at, updated_at)
                values (?, ?, ?, ?, ?, 'IN_PROGRESS', ?, ?, '[]'::jsonb,
                        ?, ?)
                on conflict (tenant_id, template_key, template_version,
                             clone_suffix)
                do update set status = 'IN_PROGRESS',
                              claim_token = excluded.claim_token,
                              installed_by = excluded.installed_by,
                              updated_at = excluded.updated_at
                where record_template_install.status <> 'IN_PROGRESS'
                   or record_template_install.updated_at < ?
                """, UUID.randomUUID(), tenantId, templateKey, version,
                cloneSuffix, claimToken, actorId,
                Timestamp.from(now), Timestamp.from(now),
                Timestamp.from(staleBefore));
        return updated == 1;
    }

    @Override
    public boolean finish(String tenantId, String templateKey,
                          int version, String cloneSuffix,
                          String claimToken,
                          TemplateInstallResult result, String stepsJson,
                          Instant now) {
        int updated = jdbc.update("""
                update record_template_install
                   set status = ?, steps_json = ?::jsonb,
                       installed_by = ?, updated_at = ?
                 where tenant_id = ? and template_key = ?
                   and template_version = ? and clone_suffix = ?
                   and claim_token = ?
                """, result.status().name(), stepsJson,
                result.installedBy(), Timestamp.from(now), tenantId,
                templateKey, version, cloneSuffix, claimToken);
        return updated == 1;
    }
}
