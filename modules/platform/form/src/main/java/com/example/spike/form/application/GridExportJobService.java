package com.example.spike.form.application;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import com.example.spike.audit.api.AuditTrail;
import com.example.spike.form.api.FormException;
import com.example.spike.form.domain.ErrorCodes;
import com.example.spike.form.domain.GridTypes;
import com.example.spike.form.domain.ProblemIds;
import tools.jackson.databind.JsonNode;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/**
 * Q2 S7 async grid export: sets at/above
 * {@link GridTypes#EXPORT_ASYNC_THRESHOLD} rows return 202 with a
 * job instead of a file or an error. Job state, result bytes and
 * expiry live in the database (shared across nodes); the download
 * URL is HMAC-signed and expires — after expiry the client creates
 * a new job, never a silent extension. A job belongs to its
 * tenant+user; anyone else gets 404 (no existence oracle).
 *
 * <p><b>Production requirement:</b> {@code spike.grid.export
 * .signing-secret} MUST be set (from the secret store, identical
 * on every node) before production/multi-node use. When unset, a
 * per-boot random secret is used: download URLs issued before a
 * restart or by another node fail signature check (404) and the
 * client must re-read the job status for a fresh URL. Rotating
 * the secret invalidates outstanding download URLs the same way.
 */
@Service
public class GridExportJobService {

    public record Download(byte[] bytes, String contentType, String filename) {
    }

    private final GridExportService exportService;
    private final JdbcTemplate jdbc;
    private final AuditTrail auditTrail;
    private final ExecutorService executor = Executors.newFixedThreadPool(2,
            runnable -> {
                Thread thread = new Thread(runnable, "grid-export-job");
                thread.setDaemon(true);
                return thread;
            });
    private static final org.slf4j.Logger LOG =
            org.slf4j.LoggerFactory.getLogger(GridExportJobService.class);

    private volatile boolean tableReady;
    private volatile Boolean postgres;

    @Value("${spike.grid.export.signing-secret:}")
    private String signingSecret = "";

    @Value("${spike.grid.export.ttl-hours:24}")
    private long ttlHours = 24;

    private final String bootSecret = UUID.randomUUID().toString();

    public GridExportJobService(GridExportService exportService,
                                JdbcTemplate jdbc, AuditTrail auditTrail) {
        this.exportService = exportService;
        this.jdbc = jdbc;
        this.auditTrail = auditTrail;
    }

    @jakarta.annotation.PostConstruct
    void warnIfSigningSecretUnset() {
        if (signingSecret == null || signingSecret.isBlank()) {
            LOG.warn("spike.grid.export.signing-secret is not set: "
                    + "export download URLs use a per-boot secret and "
                    + "will not survive restart or work across nodes; "
                    + "set it from the secret store before production");
        }
    }

    private boolean postgres() {
        if (postgres == null) {
            try {
                String product = jdbc.execute((java.sql.Connection c) ->
                        c.getMetaData().getDatabaseProductName());
                postgres = product != null && product.toLowerCase(
                        java.util.Locale.ROOT).contains("postgres");
            } catch (Exception e) {
                postgres = false;
            }
        }
        return postgres;
    }

    private void ensureTable() {
        if (tableReady) {
            return;
        }
        jdbc.execute("CREATE TABLE IF NOT EXISTS grid_export_job ("
                + "job_id VARCHAR(64) PRIMARY KEY, "
                + "tenant_id VARCHAR(255) NOT NULL, "
                + "user_id VARCHAR(255) NOT NULL, "
                + "definition_key VARCHAR(255), "
                + "status VARCHAR(32) NOT NULL, "
                + "row_count BIGINT, "
                + "error_code VARCHAR(128), "
                + "error_message VARCHAR(1024), "
                + "filename VARCHAR(255), "
                + "content_type VARCHAR(255), "
                + "content " + (postgres() ? "BYTEA" : "BLOB") + ", "
                + "created_at TIMESTAMP NOT NULL, "
                + "expires_at TIMESTAMP NOT NULL)");
        tableReady = true;
    }

    public Map<String, Object> create(String userId, String tenantId,
                                      Set<String> groups, JsonNode body) {
        ensureTable();
        String jobId = UUID.randomUUID().toString();
        Instant now = Instant.now();
        Instant expiresAt = now.plusSeconds(ttlHours * 3600);
        String definitionKey = GridRowValues.text(body, "definitionKey");
        jdbc.update("INSERT INTO grid_export_job (job_id, tenant_id, user_id, "
                        + "definition_key, status, created_at, expires_at) "
                        + "VALUES (?, ?, ?, ?, 'queued', ?, ?)",
                jobId, tenantId, userId, definitionKey,
                Timestamp.from(now), Timestamp.from(expiresAt));
        audit(tenantId, userId, definitionKey, "grid.export-job.create",
                "job=" + jobId);
        JsonNode bodyCopy = body == null ? null : body.deepCopy();
        executor.submit(() -> run(jobId, userId, tenantId, groups, bodyCopy,
                definitionKey));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("jobId", jobId);
        out.put("status", "queued");
        return out;
    }

    private void run(String jobId, String userId, String tenantId,
                     Set<String> groups, JsonNode body, String definitionKey) {
        try {
            jdbc.update("UPDATE grid_export_job SET status = 'running' "
                    + "WHERE job_id = ?", jobId);
            GridExportService.ExportResult result = exportService.export(
                    userId, tenantId, groups, body,
                    GridTypes.MAX_EXPORT_ASYNC_ROWS);
            jdbc.update("UPDATE grid_export_job SET status = 'done', "
                            + "row_count = ?, filename = ?, content_type = ?, "
                            + "content = ? WHERE job_id = ?",
                    result.rowCount(), result.filename(),
                    result.contentType(), result.bytes(), jobId);
            audit(tenantId, userId, definitionKey, "grid.export-job.done",
                    "job=" + jobId + " rows=" + result.rowCount());
        } catch (RuntimeException e) {
            String code = e instanceof FormException form
                    ? form.getErrorCode() : "GRID_EXPORT_FAILED";
            jdbc.update("UPDATE grid_export_job SET status = 'failed', "
                            + "error_code = ?, error_message = ? "
                            + "WHERE job_id = ?",
                    code, truncate(e.getMessage()), jobId);
            audit(tenantId, userId, definitionKey, "grid.export-job.failed",
                    "job=" + jobId + " code=" + code);
        }
    }

    public Map<String, Object> status(String userId, String tenantId,
                                      String jobId) {
        ensureTable();
        Map<String, Object> job = requireJob(userId, tenantId, jobId);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("jobId", jobId);
        out.put("status", job.get("status"));
        if (job.get("row_count") != null) {
            out.put("rowCount", ((Number) job.get("row_count")).longValue());
        }
        Instant expiresAt = ((Timestamp) job.get("expires_at")).toInstant();
        out.put("expiresAt", expiresAt.toString());
        if ("failed".equals(job.get("status"))) {
            out.put("error", Map.of(
                    "code", String.valueOf(job.get("error_code")),
                    "message", String.valueOf(job.get("error_message"))));
        }
        if ("done".equals(job.get("status"))) {
            if (Instant.now().isAfter(expiresAt)) {
                out.put("status", "failed");
                out.put("error", Map.of("code", "GRID_EXPORT_EXPIRED",
                        "message",
                        "Liên kết tải đã hết hạn, hãy tạo lại bản xuất"));
            } else {
                out.put("downloadUrl", "/api/forms/grid/export-jobs/"
                        + jobId + "/download?token="
                        + sign(jobId, expiresAt));
            }
        }
        return out;
    }

    public Download download(String userId, String tenantId, String jobId,
                             String token) {
        ensureTable();
        Map<String, Object> job = requireJob(userId, tenantId, jobId);
        Instant expiresAt = ((Timestamp) job.get("expires_at")).toInstant();
        if (!"done".equals(job.get("status"))
                || Instant.now().isAfter(expiresAt)
                || token == null
                || !MessageDigest.isEqual(
                        sign(jobId, expiresAt).getBytes(StandardCharsets.UTF_8),
                        token.getBytes(StandardCharsets.UTF_8))) {
            throw new FormException(ErrorCodes.DATASOURCE_NOT_FOUND, 404,
                    ProblemIds.INVALID_QUERY, "export job not found");
        }
        List<byte[]> contents = jdbc.query(
                "SELECT content FROM grid_export_job WHERE job_id = ?",
                (rs, i) -> rs.getBytes(1), jobId);
        if (contents.isEmpty() || contents.get(0) == null) {
            throw new FormException(ErrorCodes.DATASOURCE_NOT_FOUND, 404,
                    ProblemIds.INVALID_QUERY, "export job not found");
        }
        audit(tenantId, userId, String.valueOf(job.get("definition_key")),
                "grid.export-job.download", "job=" + jobId);
        return new Download(contents.get(0),
                String.valueOf(job.get("content_type")),
                String.valueOf(job.get("filename")));
    }

    private Map<String, Object> requireJob(String userId, String tenantId,
                                           String jobId) {
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT * FROM grid_export_job WHERE job_id = ? "
                        + "AND tenant_id = ? AND user_id = ?",
                jobId, tenantId, userId);
        if (rows.isEmpty()) {
            throw new FormException(ErrorCodes.DATASOURCE_NOT_FOUND, 404,
                    ProblemIds.INVALID_QUERY, "export job not found");
        }
        Map<String, Object> job = new LinkedHashMap<>();
        rows.get(0).forEach((key, value) ->
                job.put(key.toLowerCase(java.util.Locale.ROOT), value));
        return job;
    }

    private String sign(String jobId, Instant expiresAt) {
        try {
            String secret = signingSecret == null || signingSecret.isBlank()
                    ? bootSecret : signingSecret;
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8),
                    "HmacSHA256"));
            byte[] signature = mac.doFinal((jobId + "|" + expiresAt)
                    .getBytes(StandardCharsets.UTF_8));
            return Base64.getUrlEncoder().withoutPadding()
                    .encodeToString(signature);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private String truncate(String message) {
        if (message == null) {
            return "Xuất dữ liệu thất bại";
        }
        return message.length() > 1000 ? message.substring(0, 1000) : message;
    }

    private void audit(String tenantId, String userId, String definitionKey,
                       String action, String detail) {
        try {
            auditTrail.record(AuditTrail.AuditEvent.user(tenantId, "grid",
                    action, userId, "dataObject",
                    definitionKey == null ? "grid" : definitionKey,
                    "success", detail)
                    .withContext(AuditTrail.Context.of("form", "grid")
                            .withSensitive(true)));
        } catch (RuntimeException ignored) {
            // audit must not break export
        }
    }
}
