package com.example.spike.report.infrastructure;

import java.sql.Timestamp;
import java.sql.Types;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.SqlParameterValue;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import com.example.spike.report.application.ReportPolicyStore;
import com.example.spike.report.domain.ReportAclPolicy;

import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

/**
 * JDBC store for designer report definitions + per-report ACL
 * (Flyway V66, postgres profile only, same pattern as
 * {@code record_report_definition}): columns are the truth for
 * tenant/version/status/hash, {@code definition_json} is content.
 * Every statement is tenant-scoped.
 */
@Repository
@Profile("postgres")
public class JdbcReportPolicyStore implements ReportPolicyStore {

    private static final String COLUMNS =
            "tenant_id, report_key, version, status, "
                    + "definition_json, "
                    + "content_hash";

    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper = new ObjectMapper();

    public JdbcReportPolicyStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Optional<StoredDefinition> findDraft(String tenantId,
                                                String reportKey) {
        return queryOne("select " + COLUMNS
                + " from report_designer_definition "
                + "where tenant_id = ? and report_key = ? "
                + "and status = 'draft'", tenantId, reportKey);
    }

    @Override
    public Optional<StoredDefinition> findPublished(
            String tenantId, String reportKey) {
        return queryOne("select " + COLUMNS
                + " from report_designer_definition "
                + "where tenant_id = ? and report_key = ? "
                + "and status = 'published'", tenantId, reportKey);
    }

    @Override
    public List<StoredDefinition> findVersions(String tenantId,
                                               String reportKey) {
        return jdbc.query("select " + COLUMNS
                + " from report_designer_definition "
                + "where tenant_id = ? and report_key = ? "
                + "order by version desc",
                rowMapper(), tenantId, reportKey);
    }

    @Override
    public int maxVersion(String tenantId, String reportKey) {
        Integer max = jdbc.queryForObject(
                "select coalesce(max(version), 0) "
                        + "from report_designer_definition "
                        + "where tenant_id = ? and report_key = ?",
                Integer.class, tenantId, reportKey);
        return max == null ? 0 : max;
    }

    @Override
    @Transactional
    public StoredDefinition upsertDraft(StoredDefinition draft,
                                        String actorId,
                                        Instant now) {
        int updated = jdbc.update(
                "update report_designer_definition set "
                        + "definition_json = ?, "
                        + "content_hash = ?, updated_at = ?, "
                        + "updated_by = ? "
                        + "where tenant_id = ? and report_key = ? "
                        + "and status = 'draft' and version = ?",
                jsonParam(draft.definition()), draft.contentHash(),
                Timestamp.from(now), actorId, draft.tenantId(),
                draft.reportKey(), draft.version());
        if (updated == 0) {
            jdbc.update(
                    "insert into report_designer_definition "
                            + "(id, tenant_id, report_key, version, "
                            + "status, definition_json, "
                            + "content_hash, created_at, created_by, "
                            + "updated_at, updated_by) "
                            + "values (?, ?, ?, ?, 'draft', "
                            + "?, ?, ?, ?, ?, ?)",
                    UUID.randomUUID(), draft.tenantId(),
                    draft.reportKey(), draft.version(),
                    jsonParam(draft.definition()),
                    draft.contentHash(), Timestamp.from(now),
                    actorId, Timestamp.from(now), actorId);
        }
        return draft;
    }

    @Override
    @Transactional
    public boolean upsertDraftIfHash(StoredDefinition draft,
                                     String actorId, Instant now,
                                     String expectedHash) {
        if (expectedHash == null || expectedHash.isBlank()) {
            upsertDraft(draft, actorId, now);
            return true;
        }
        // L59: hash predicate inside the UPDATE = atomic CAS; two
        // writers basing on the same hash cannot both match.
        int updated = jdbc.update(
                "update report_designer_definition set "
                        + "definition_json = ?, "
                        + "content_hash = ?, updated_at = ?, "
                        + "updated_by = ? "
                        + "where tenant_id = ? and report_key = ? "
                        + "and status = 'draft' and version = ? "
                        + "and content_hash = ?",
                jsonParam(draft.definition()), draft.contentHash(),
                Timestamp.from(now), actorId, draft.tenantId(),
                draft.reportKey(), draft.version(), expectedHash);
        return updated == 1;
    }

    @Override
    @Transactional
    public boolean insertDraftIfAbsent(StoredDefinition draft,
                                       String actorId,
                                       Instant now) {
        // One statement, conflict-tolerant on every unique
        // index (one-draft partial index and
        // (tenant, report_key, version)): a concurrent first
        // save makes this insert a no-op (0 rows) instead of an
        // overwrite or a unique-violation 500. Naming only the
        // partial index as arbiter still raised on the version
        // index (FIX-QA PostgreSQL probe, race round 500).
        int inserted = jdbc.update(
                "insert into report_designer_definition "
                        + "(id, tenant_id, report_key, version, "
                        + "status, definition_json, "
                        + "content_hash, created_at, created_by, "
                        + "updated_at, updated_by) "
                        + "values (?, ?, ?, ?, 'draft', "
                        + "?, ?, ?, ?, ?, ?) "
                        + "on conflict do nothing",
                UUID.randomUUID(), draft.tenantId(),
                draft.reportKey(), draft.version(),
                jsonParam(draft.definition()),
                draft.contentHash(), Timestamp.from(now),
                actorId, Timestamp.from(now), actorId);
        return inserted == 1;
    }

    @Override
    @Transactional
    public boolean markPublished(StoredDefinition published,
                                 String actorId, Instant now) {
        // Claim the exact draft first. The partial unique index
        // allows one published row, so retiring the old version
        // must happen before this row becomes published; the
        // transient retired status also makes a stale/concurrent draft
        // return false without retiring the live version.
        int claimed = jdbc.update(
                "update report_designer_definition set "
                        + "status = 'retired', "
                        + "definition_json = ?, "
                        + "content_hash = ?, published_at = ?, "
                        + "published_by = ?, updated_at = ?, "
                        + "updated_by = ? "
                        + "where tenant_id = ? and report_key = ? "
                        + "and status = 'draft' and version = ?",
                jsonParam(published.definition()),
                published.contentHash(), Timestamp.from(now),
                actorId, Timestamp.from(now), actorId,
                published.tenantId(), published.reportKey(),
                published.version());
        if (claimed == 0) {
            return false;
        }
        jdbc.update(
                "update report_designer_definition set "
                        + "status = 'retired', updated_at = ?, "
                        + "updated_by = ? "
                        + "where tenant_id = ? and report_key = ? "
                        + "and status = 'published' "
                        + "and version <> ?",
                Timestamp.from(now), actorId,
                published.tenantId(), published.reportKey(),
                published.version());
        int frozen = jdbc.update(
                "update report_designer_definition set "
                        + "status = 'published', updated_at = ?, "
                        + "updated_by = ? "
                        + "where tenant_id = ? and report_key = ? "
                        + "and status = 'retired' and version = ?",
                Timestamp.from(now), actorId,
                published.tenantId(), published.reportKey(),
                published.version());
        return frozen == 1;
    }

    @Override
    public List<ReportAclPolicy.Entry> aclEntries(String tenantId,
                                                  String reportKey) {
        return jdbc.query(
                "select subject_type, subject_id, action, effect "
                        + "from report_designer_acl "
                        + "where tenant_id = ? and report_key = ? "
                        + "order by subject_type, subject_id, action",
                (rs, row) -> new ReportAclPolicy.Entry(
                        rs.getString("subject_type"),
                        rs.getString("subject_id"),
                        rs.getString("action"),
                        rs.getString("effect")),
                tenantId, reportKey);
    }

    @Override
    @Transactional
    public void replaceAcl(String tenantId, String reportKey,
                           List<ReportAclPolicy.Entry> entries,
                           String actorId, Instant now) {
        jdbc.update("delete from report_designer_acl "
                + "where tenant_id = ? and report_key = ?",
                tenantId, reportKey);
        for (ReportAclPolicy.Entry entry : entries) {
            jdbc.update(
                    "insert into report_designer_acl "
                            + "(tenant_id, report_key, subject_type, "
                            + "subject_id, action, effect, "
                            + "created_at, created_by) "
                            + "values (?, ?, ?, ?, ?, ?, ?, ?)",
                    tenantId, reportKey, entry.subjectType(),
                    entry.subjectId(), entry.action(),
                    entry.effect(), Timestamp.from(now), actorId);
        }
    }

    private Optional<StoredDefinition> queryOne(String sql,
                                                String tenantId,
                                                String reportKey) {
        List<StoredDefinition> rows = jdbc.query(sql, rowMapper(),
                tenantId, reportKey);
        return rows.isEmpty() ? Optional.empty()
                : Optional.of(rows.get(0));
    }

    private RowMapper<StoredDefinition> rowMapper() {
        return (rs, row) -> new StoredDefinition(
                rs.getString("tenant_id"),
                rs.getString("report_key"),
                rs.getInt("version"),
                rs.getString("status"),
                readJson(rs.getString("definition_json")),
                rs.getString("content_hash"));
    }

    /**
     * JSON bound as OTHER so PostgreSQL accepts it into a jsonb
     * column (a plain varchar parameter has no implicit cast);
     * the same binding works on the H2 test schema.
     */
    private SqlParameterValue jsonParam(
            Map<String, Object> definition) {
        return new SqlParameterValue(Types.OTHER,
                mapper.writeValueAsString(definition));
    }

    private Map<String, Object> readJson(String json) {
        if (json == null || json.isBlank()) {
            return Map.of();
        }
        return mapper.readValue(json,
                new TypeReference<Map<String, Object>>() {
                });
    }
}
