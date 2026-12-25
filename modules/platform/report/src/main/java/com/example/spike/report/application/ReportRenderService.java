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
            ResolvedRows resolved = resolveRows(
                    tenant, user, groups, definition, action);
            byte[] bytes = renderer.render(
                    definition, resolved.rows(), parameters, format);
            if (bytes.length > MAX_OUTPUT_BYTES) {
                throw new RenderRefused(
                        "Báo cáo vượt giới hạn dung lượng xuất");
            }
            audit(tenant, user, reportKey, action, format,
                    resolved.realRowCount(), started, "SUCCESS");
            return new RenderResult(bytes, resolved.realRowCount(),
                    format);
        } catch (Exception e) {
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
        if (maxRows < 1) {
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
        if (page.totalCount() > maxRows) {
            throw new RenderRefused("Dữ liệu vượt giới hạn "
                    + maxRows + " dòng của báo cáo");
        }
        List<Map<String, Object>> rows = new ArrayList<>();
        for (RecordView view : page.items()) {
            Map<String, Object> row = new LinkedHashMap<>();
            for (Map<String, Object> field : fields) {
                String key = String.valueOf(field.get("key"));
                // Sensitive fields never reach the renderer, even if
                // the definition declares them.
                if (Boolean.TRUE.equals(field.get("sensitive"))) {
                    row.put(key, null);
                } else {
                    row.put(key, coerce(view.data().get(key),
                            String.valueOf(field.get("type"))));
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
     * Record store keeps decimals as strings for exactness; Jasper
     * fields are typed, so coerce by the declared dataset type.
     * Unparseable values become null rather than failing the render.
     */
    static Object coerce(Object value, String type) {
        if (value == null) {
            return null;
        }
        try {
            return switch (type) {
                case "NUMBER", "MONEY" -> value instanceof Number number
                        ? new BigDecimal(number.toString())
                        : new BigDecimal(value.toString().trim());
                case "BOOLEAN" -> value instanceof Boolean bool
                        ? bool : Boolean.valueOf(value.toString());
                case "DATE" -> value instanceof java.sql.Date date
                        ? date
                        : java.sql.Date.valueOf(
                                value.toString().substring(0, 10));
                case "DATETIME" -> value instanceof java.util.Date date
                        ? date
                        : java.sql.Timestamp.valueOf(value.toString()
                                .replace('T', ' ').substring(0, 19));
                default -> value.toString();
            };
        } catch (RuntimeException e) {
            return null;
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
