package com.example.spike.report.application;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.springframework.stereotype.Service;

import com.example.spike.audit.api.AuditTrail;
import com.example.spike.recordstore.api.ActorContext;
import com.example.spike.recordstore.api.RecordPage;
import com.example.spike.recordstore.api.RecordQuery;
import com.example.spike.recordstore.api.RecordStore;
import com.example.spike.recordstore.api.RecordView;

/**
 * Server-side render path for the report designer: resolves the
 * dataset under the caller's tenant/RBAC/ABAC (record store gate),
 * drops sensitive fields, renders with JasperReports and audits
 * every preview/export. Client-supplied rows are never accepted:
 * a definition names a registered source, the server reads it.
 */
@Service
public class ReportRenderService {

    private static final org.slf4j.Logger LOG =
            org.slf4j.LoggerFactory.getLogger(
                    ReportRenderService.class);

    /** Render refused with a user-facing reason (HTTP 400). */
    public static final class RenderRefused extends RuntimeException {
        public RenderRefused(String message) {
            super(message);
        }
    }

    public record RenderResult(byte[] bytes, int rowCount,
                               JasperReportRenderer.Format format) {
    }

    private static final int TENANT_MAX_ROWS = 10_000;
    static final int MAX_OUTPUT_BYTES = 20 * 1024 * 1024;

    private final RecordStore recordStore;
    private final AuditTrail auditTrail;
    private final JasperReportRenderer renderer = new JasperReportRenderer();

    public ReportRenderService(RecordStore recordStore,
                               AuditTrail auditTrail) {
        this.recordStore = recordStore;
        this.auditTrail = auditTrail;
    }

    public RenderResult render(String tenant, String user,
                               Set<String> groups,
                               Map<String, Object> definition,
                               Map<String, Object> parameters,
                               JasperReportRenderer.Format format,
                               String action) {
        long started = System.nanoTime();
        String reportKey = String.valueOf(
                definition.getOrDefault("key", "report"));
        try {
            var errors = new com.example.spike.report.domain
                    .ReportDefinitionValidator().validate(definition);
            if (!errors.isEmpty()) {
                throw new RenderRefused(
                        "Định nghĩa báo cáo không hợp lệ: " + errors);
            }
            ResolvedRows resolved = resolveRows(
                    tenant, user, groups, definition, action);
            byte[] bytes = renderer.render(
                    definition, resolved.rows(),
                    allowedParameters(definition, parameters), format);
            if (bytes.length > MAX_OUTPUT_BYTES) {
                throw new RenderRefused(
                        "Báo cáo vượt giới hạn dung lượng xuất");
            }
            audit(tenant, user, reportKey, action, format,
                    resolved.realRowCount(), started, "SUCCESS");
            return new RenderResult(bytes, resolved.realRowCount(),
                    format);
        } catch (Exception e) {
            LOG.warn("Report render failed action={} tenant={} "
                    + "report={}: {}", action, tenant, reportKey,
                    e.getMessage());
            audit(tenant, user, reportKey, action, format,
                    0, started, "FAILURE");
            if (e instanceof RenderRefused refused) {
                throw refused;
            }
            if (e instanceof JasperReportRenderer.InvalidDefinition invalid) {
                throw new RenderRefused(invalid.getMessage());
            }
            throw new RenderRefused(
                    "Không tạo được báo cáo: " + e.getMessage());
        }
    }

    /**
     * Sample preview/export (design-time only). Rows come from the
     * designer's sample JSON, so this path is deliberately separate
     * from {@link #render}: definition must declare sourceType
     * SAMPLE, watermark is forced by the renderer, audit carries
     * {@code sample=true}, and there is no action value that turns
     * sample rows into a real print/export/schedule.
     */
    public RenderResult renderSample(String tenant, String user,
                                     Map<String, Object> definition,
                                     List<Map<String, Object>> sampleRows,
                                     Map<String, Object> parameters,
                                     JasperReportRenderer.Format format) {
        long started = System.nanoTime();
        String reportKey = String.valueOf(
                definition.getOrDefault("key", "report"));
        try {
            var errors = new com.example.spike.report.domain
                    .ReportDefinitionValidator().validate(definition);
            if (!errors.isEmpty()) {
                throw new RenderRefused(
                        "Định nghĩa báo cáo không hợp lệ: " + errors);
            }
            if (sampleRows == null || sampleRows.size() > 1_000) {
                throw new RenderRefused(
                        "Dữ liệu mẫu vượt quá 1.000 dòng");
            }
            byte[] bytes = renderer.renderSample(definition, sampleRows,
                    allowedParameters(definition, parameters), format);
            if (bytes.length > MAX_OUTPUT_BYTES) {
                throw new RenderRefused(
                        "Báo cáo vượt giới hạn dung lượng xuất");
            }
            auditSample(tenant, user, reportKey, format,
                    sampleRows.size(), started, "SUCCESS");
            return new RenderResult(bytes, sampleRows.size(), format);
        } catch (Exception e) {
            auditSample(tenant, user, reportKey, format, 0, started,
                    "FAILURE");
            if (e instanceof RenderRefused refused) {
                throw refused;
            }
            throw new RenderRefused(
                    "Không tạo được bản mẫu: " + e.getMessage());
        }
    }

    private void auditSample(String tenant, String user,
                             String reportKey,
                             JasperReportRenderer.Format format,
                             int rowCount, long startedNanos,
                             String outcome) {
        long durationMs = (System.nanoTime() - startedNanos) / 1_000_000;
        try {
            auditTrail.record(AuditTrail.AuditEvent
                    .user(tenant, "report", "report.sample-export", user,
                            "report", reportKey, outcome,
                            "sample=true format=" + format + " rows="
                                    + rowCount + " durationMs="
                                    + durationMs)
                    .withContext(AuditTrail.Context
                            .of("design", "report-designer")
                            .withSensitive(true)));
        } catch (RuntimeException ignored) {
            // Audit failure never breaks the render (AuditTrail contract).
        }
    }

    @SuppressWarnings("unchecked")
    private record ResolvedRows(List<Map<String, Object>> rows,
                                int realRowCount) {
    }

    private ResolvedRows resolveRows(
            String tenant, String user, Set<String> groups,
            Map<String, Object> definition, String action) {
        Map<String, Object> dataset = definition.get("dataset")
                instanceof Map<?, ?> map
                ? (Map<String, Object>) map : Map.of();
        String sourceType = String.valueOf(dataset.get("sourceType"));
        String sourceKey = String.valueOf(dataset.get("sourceKey"));
        List<Map<String, Object>> fields = new ArrayList<>();
        if (dataset.get("fields") instanceof List<?> list) {
            for (Object item : list) {
                if (item instanceof Map<?, ?> field) {
                    fields.add((Map<String, Object>) field);
                }
            }
        }
        int maxRows = dataset.get("maxRows") instanceof Number number
                ? number.intValue() : TENANT_MAX_ROWS;
        if (maxRows < 1 || maxRows > TENANT_MAX_ROWS) {
            throw new RenderRefused("Giới hạn dòng không hợp lệ");
        }

        if (!"RECORD_TYPE".equals(sourceType)) {
            throw new RenderRefused("Nguồn dữ liệu " + sourceType
                    + " chưa được nối; hiện hỗ trợ Loại bản ghi");
        }
        ActorContext actor = new ActorContext(
                tenant, user, groups, ActorContext.Source.UI);
        // Export/print takes data out of the system: READ alone is
        // not enough, the data policy must grant EXPORT explicitly
        // (Operation.EXPORT is a separate exfiltration surface).
        if (!"preview".equals(action)
                && !recordStore.myOperations(actor, sourceKey)
                        .contains("EXPORT")) {
            throw new RenderRefused(
                    "Không có quyền xuất dữ liệu nguồn báo cáo");
        }
        List<RecordQuery.SortKey> sort = new ArrayList<>();
        if (dataset.get("sort") instanceof List<?> list) {
            for (Object item : list) {
                if (item instanceof Map<?, ?> entry) {
                    sort.add(new RecordQuery.SortKey(
                            String.valueOf(entry.get("field")),
                            !"DESC".equals(entry.get("direction"))));
                }
            }
        }
        RecordPage page = recordStore.query(actor, sourceKey,
                new RecordQuery(null, sort, null,
                        Math.min(maxRows, TENANT_MAX_ROWS), 0));
        int effectiveCap = Math.min(maxRows, TENANT_MAX_ROWS);
        if (page.totalCount() > effectiveCap) {
            throw new RenderRefused("Dữ liệu vượt giới hạn "
                    + effectiveCap + " dòng của báo cáo");
        }
        // Sensitive is derived from the record type on the server,
        // never trusted from the client-supplied definition flag.
        java.util.Set<String> sensitiveKeys = recordStore
                .definition(actor, sourceKey)
                .map(def -> def.fields().stream()
                        .filter(f -> f.sensitive())
                        .map(f -> f.name())
                        .collect(java.util.stream.Collectors.toSet()))
                .orElse(java.util.Set.of());
        List<Map<String, Object>> rows = new ArrayList<>();
        for (RecordView view : page.items()) {
            Map<String, Object> row = new LinkedHashMap<>();
            for (Map<String, Object> field : fields) {
                String key = String.valueOf(field.get("key"));
                // Sensitive fields never reach the renderer, even if
                // the definition declares them.
                if (sensitiveKeys.contains(key)
                        || Boolean.TRUE.equals(field.get("sensitive"))) {
                    row.put(key, null);
                } else {
                    row.put(key, coerceValue(field,
                            view.data().get(key)));
                }
            }
            rows.add(row);
        }
        if (rows.isEmpty()) {
            // Layout preview with no data yet: one blank row so bands
            // render; rowCount in audit stays the real count via
            // page size check above (0 here is reported as 1 row
            // rendered, detail says layout-only in audit action).
            Map<String, Object> blank = new LinkedHashMap<>();
            for (Map<String, Object> field : fields) {
                blank.put(String.valueOf(field.get("key")), null);
            }
            rows.add(blank);
        }
        return new ResolvedRows(rows, (int) page.totalCount());
    }

    /**
     * Chi tham so khai trong definition moi toi renderer, gia tri
     * scalar ep theo kieu khai; khoa he thong Jasper (REPORT_*)
     * va khoa la bi tu choi fail-closed (QA S2, integrator
     * 2026-12-25 tu nhanh BE).
     */
    @SuppressWarnings("unchecked")
    static Map<String, Object> allowedParameters(
            Map<String, Object> definition,
            Map<String, Object> parameters) {
        if (parameters == null || parameters.isEmpty()) {
            return Map.of();
        }
        Map<String, Map<String, Object>> declared =
                new LinkedHashMap<>();
        if (definition.get("parameters") instanceof List<?> list) {
            for (Object item : list) {
                if (item instanceof Map<?, ?> param) {
                    declared.put(String.valueOf(param.get("key")),
                            (Map<String, Object>) param);
                }
            }
        }
        Map<String, Object> allowed = new LinkedHashMap<>();
        for (Map.Entry<String, Object> entry : parameters.entrySet()) {
            Object value = entry.getValue();
            if (!declared.containsKey(entry.getKey())
                    || !(value == null || value instanceof String
                            || value instanceof Number
                            || value instanceof Boolean)) {
                throw new RenderRefused(
                        "Tham số báo cáo không hợp lệ: "
                                + entry.getKey());
            }
            allowed.put(entry.getKey(), coerceValue(
                    declared.get(entry.getKey()), value));
        }
        return allowed;
    }

    /**
     * Record store keeps decimals as strings for exactness; Jasper
     * fields are typed (BigDecimal/LocalDate/LocalDateTime), so
     * coerce by the declared dataset type. Unparseable values are
     * refused, not silently nulled (integrator 2026-12-25).
     */
    static Object coerceValue(Map<String, Object> field, Object raw) {
        if (raw == null) {
            return null;
        }
        String type = String.valueOf(field.get("type"));
        try {
            return switch (type) {
                case "NUMBER", "MONEY" -> raw instanceof BigDecimal bd
                        ? bd : new BigDecimal(
                                String.valueOf(raw).trim());
                case "DATE" -> raw instanceof java.time.LocalDate date
                        ? date : java.time.LocalDate.parse(
                                String.valueOf(raw).trim()
                                        .substring(0, 10));
                case "DATETIME" -> raw instanceof java.time.LocalDateTime time
                        ? time : java.time.LocalDateTime.parse(
                                String.valueOf(raw).trim()
                                        .replace(" ", "T"));
                case "BOOLEAN" -> raw instanceof Boolean bool ? bool
                        : Boolean.valueOf(String.valueOf(raw).trim());
                default -> String.valueOf(raw);
            };
        } catch (RuntimeException e) {
            throw new RenderRefused("Giá trị trường "
                    + field.get("key") + " không đúng định dạng "
                    + type);
        }
    }

    private void audit(String tenant, String user, String reportKey,
                       String action, JasperReportRenderer.Format format,
                       int rowCount, long startedNanos, String outcome) {
        long durationMs = (System.nanoTime() - startedNanos) / 1_000_000;
        try {
            auditTrail.record(AuditTrail.AuditEvent
                    .user(tenant, "report", "report." + action, user,
                            "report", reportKey, outcome,
                            "format=" + format + " rows=" + rowCount
                                    + " durationMs=" + durationMs)
                    .withContext(AuditTrail.Context
                            .of("design", "report-designer")
                            .withSensitive(true)));
        } catch (RuntimeException ignored) {
            // Audit failure never breaks the render (AuditTrail contract).
        }
    }
}
