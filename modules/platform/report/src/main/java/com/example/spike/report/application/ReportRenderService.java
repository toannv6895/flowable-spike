package com.example.spike.report.application;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.Semaphore;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import com.example.spike.audit.api.AuditTrail;
import com.example.spike.recordstore.api.ActorContext;
import com.example.spike.recordstore.api.DataAccessGate;
import com.example.spike.recordstore.api.Operation;
import com.example.spike.recordstore.api.RecordStore;
import com.example.spike.report.api.ReportValidationError;
import com.example.spike.report.domain.ReportDefinitionValidator;

/**
 * Duong render phia server: validate -> gan tham so allowlist ->
 * resolve dataset theo tenant/RBAC/ABAC (hoac rows mau cho preview
 * nhap) -> render Jasper co governor -> audit AuditTrail truc
 * tiep. Rows client chi duoc o preview/sample; print/export tu
 * choi sample mode. Bulkhead dong bo: qua so luong render dong
 * thoi tra 429 thay vi xep hang vo han.
 */
@Service
public class ReportRenderService {

    /** Tu choi render; status HTTP cho controller. */
    public static final class RenderRefused extends RuntimeException {
        private final int status;

        public RenderRefused(String message) {
            this(message, 400);
        }

        public RenderRefused(String message, int status) {
            super(message);
            this.status = status;
        }

        public int status() {
            return status;
        }
    }

    public record RenderResult(byte[] bytes, int rowCount,
                               long totalCount, boolean truncated,
                               boolean sample,
                               List<String> maskedFields,
                               JasperReportRenderer.Format format) {
    }

    static final int TENANT_MAX_ROWS = 10_000;
    static final int PREVIEW_MAX_ROWS = 500;
    static final int SAMPLE_MAX_ROWS = 500;
    static final int MAX_CONCURRENT_RENDERS = 4;

    private final ReportDatasetResolver resolver;
    private final AuditTrail auditTrail;
    private final JasperReportRenderer renderer;
    private final ReportDefinitionValidator validator =
            new ReportDefinitionValidator();
    private final Semaphore bulkhead;

    @Autowired
    public ReportRenderService(RecordStore recordStore,
                               AuditTrail auditTrail,
                               ObjectProvider<DataAccessGate> gate) {
        this(recordStore, auditTrail,
                gate == null ? null : gate.getIfAvailable(),
                new JasperReportRenderer(),
                MAX_CONCURRENT_RENDERS);
    }

    public ReportRenderService(RecordStore recordStore,
                               AuditTrail auditTrail,
                               DataAccessGate gate) {
        this(recordStore, auditTrail, gate,
                new JasperReportRenderer(),
                MAX_CONCURRENT_RENDERS);
    }

    /** Tuong thich cu: khong gate thi export bi tu choi 503. */
    public ReportRenderService(RecordStore recordStore,
                               AuditTrail auditTrail) {
        this(recordStore, auditTrail, null,
                new JasperReportRenderer(),
                MAX_CONCURRENT_RENDERS);
    }

    public ReportRenderService(RecordStore recordStore,
                        AuditTrail auditTrail, DataAccessGate gate,
                        JasperReportRenderer renderer,
                        int maxConcurrent) {
        this.resolver = new ReportDatasetResolver(recordStore, gate);
        this.auditTrail = auditTrail;
        this.renderer = renderer;
        this.bulkhead = new Semaphore(maxConcurrent);
    }

    /** Render du lieu that (preview/print/export). */
    public RenderResult render(String tenant, String user,
                               Set<String> groups,
                               Map<String, Object> definition,
                               Map<String, Object> parameters,
                               JasperReportRenderer.Format format,
                               String action) {
        return render(tenant, user, groups, definition, parameters,
                format, action, false, null);
    }

    /**
     * @param sample true chi hop le voi action preview.sample;
     *               print/export/preview that tu choi rows client.
     */
    public RenderResult render(String tenant, String user,
                               Set<String> groups,
                               Map<String, Object> definition,
                               Map<String, Object> parameters,
                               JasperReportRenderer.Format format,
                               String action, boolean sample,
                               List<Map<String, Object>> sampleRows) {
        long started = System.nanoTime();
        String reportKey = reportKey(definition);
        String hash = definitionHash(definition);
        if (!bulkhead.tryAcquire()) {
            audit(tenant, user, reportKey, action, format, 0, 0,
                    false, sample, hash, List.of(), parameters,
                    started, "FAILURE");
            throw new RenderRefused(
                    "Hệ thống đang tạo nhiều báo cáo, hãy thử lại", 429);
        }
        try {
            boolean sampleAction = "preview.sample".equals(action);
            if (sample && !sampleAction) {
                throw new RenderRefused("Dữ liệu mẫu chỉ dùng cho"
                        + " xem trước nháp, không dùng cho in/xuất");
            }
            if (!sample && sampleRows != null) {
                throw new RenderRefused("Không nhận dòng dữ liệu từ"
                        + " client ngoài xem trước nháp");
            }
            if (sampleAction && !sample) {
                throw new RenderRefused(
                        "Xem trước nháp cần dữ liệu mẫu");
            }
            if (sample && format != JasperReportRenderer.Format.PDF) {
                throw new RenderRefused(
                        "Xem trước nháp chỉ xuất PDF");
            }
            List<ReportValidationError> errors =
                    validator.validate(definition, sample);
            if (!errors.isEmpty()) {
                throw new RenderRefused(
                        "Định nghĩa báo cáo không hợp lệ: "
                                + errors.get(0).message());
            }
            Map<String, Object> bound = ReportParameters.bind(
                    definition, parameters);
            ReportDatasetResolver.Resolved resolved;
            if (sample) {
                resolved = resolver.sample(definition, sampleRows,
                        SAMPLE_MAX_ROWS);
            } else {
                ActorContext actor = new ActorContext(tenant, user,
                        groups, ActorContext.Source.UI);
                boolean preview = "preview".equals(action);
                // Print cung la du lieu roi he thong (PDF in ra):
                // bat EXPORT nhu export, READ khong du (cong
                // bbe4328e cua report-designer giu nguyen khi hop nhat).
                Operation operation = "export".equals(action)
                        || "print".equals(action)
                        ? Operation.EXPORT : Operation.READ;
                resolved = resolver.resolve(actor, definition, bound,
                        operation,
                        preview ? PREVIEW_MAX_ROWS : TENANT_MAX_ROWS,
                        preview);
            }
            byte[] bytes = renderer.render(definition,
                    resolved.rows(), bound, format, sample);
            if (bytes.length > renderer.limits().maxOutputBytes()) {
                throw new RenderRefused(
                        "Báo cáo vượt giới hạn kích thước", 413);
            }
            int renderedRows = (int) Math.min(resolved.totalCount(),
                    resolved.rows().size());
            if (resolved.totalCount() == 0) {
                renderedRows = 0;
            }
            audit(tenant, user, reportKey, action, format,
                    renderedRows, resolved.totalCount(),
                    resolved.truncated(), sample, hash,
                    resolved.maskedFields(), bound, started,
                    "SUCCESS");
            return new RenderResult(bytes, renderedRows,
                    resolved.totalCount(), resolved.truncated(),
                    sample, resolved.maskedFields(), format);
        } catch (RenderRefused refused) {
            audit(tenant, user, reportKey, action, format, 0, 0,
                    false, sample, hash, List.of(), parameters,
                    started, "FAILURE");
            throw refused;
        } catch (ReportDatasetResolver.Refused refused) {
            audit(tenant, user, reportKey, action, format, 0, 0,
                    false, sample, hash, List.of(), parameters,
                    started, "FAILURE");
            throw new RenderRefused(refused.getMessage(),
                    refused.status());
        } catch (ReportParameters.Refused refused) {
            audit(tenant, user, reportKey, action, format, 0, 0,
                    false, sample, hash, List.of(), parameters,
                    started, "FAILURE");
            throw new RenderRefused(refused.getMessage());
        } catch (JasperReportRenderer.InvalidDefinition invalid) {
            audit(tenant, user, reportKey, action, format, 0, 0,
                    false, sample, hash, List.of(), parameters,
                    started, "FAILURE");
            throw new RenderRefused(invalid.getMessage());
        } catch (JasperReportRenderer.OutputTooLarge tooLarge) {
            audit(tenant, user, reportKey, action, format, 0, 0,
                    false, sample, hash, List.of(), parameters,
                    started, "FAILURE");
            throw new RenderRefused(tooLarge.getMessage(), 413);
        } catch (Exception e) {
            audit(tenant, user, reportKey, action, format, 0, 0,
                    false, sample, hash, List.of(), parameters,
                    started, "FAILURE");
            String message = e.getMessage() != null
                    && e.getMessage().contains("vượt giới hạn")
                    ? e.getMessage() : "Không tạo được báo cáo";
            throw new RenderRefused(message);
        } finally {
            bulkhead.release();
        }
    }

    /** Catalog dataset cho designer (field actor thay duoc). */
    public ReportDatasetResolver.Catalog catalog(
            String tenant, String user, Set<String> groups,
            String sourceType, String sourceKey) {
        long started = System.nanoTime();
        try {
            ActorContext actor = new ActorContext(tenant, user,
                    groups, ActorContext.Source.UI);
            ReportDatasetResolver.Catalog catalog =
                    resolver.catalog(actor, sourceType, sourceKey);
            audit(tenant, user, sourceKey, "datasets", null,
                    catalog.fields().size(), catalog.fields().size(),
                    false, false, "", List.of(), Map.of(), started,
                    "SUCCESS");
            return catalog;
        } catch (ReportDatasetResolver.Refused refused) {
            audit(tenant, user, sourceKey, "datasets", null, 0, 0,
                    false, false, "", List.of(), Map.of(), started,
                    "FAILURE");
            throw new RenderRefused(refused.getMessage(),
                    refused.status());
        }
    }

    /** Validate definition, tra loi (rong = hop le). */
    public List<ReportValidationError> validate(
            String tenant, String user,
            Map<String, Object> definition) {
        long started = System.nanoTime();
        List<ReportValidationError> errors =
                validator.validate(definition);
        audit(tenant, user, reportKey(definition), "validate", null,
                errors.size(), errors.size(), false, false,
                definitionHash(definition), List.of(), Map.of(),
                started, errors.isEmpty() ? "SUCCESS" : "FAILURE");
        return errors;
    }

    private String reportKey(Map<String, Object> definition) {
        Object key = definition == null ? null
                : definition.get("key");
        String text = key == null ? "report" : String.valueOf(key);
        return text.length() > 128 ? text.substring(0, 128) : text;
    }

    /** SHA-256 tren dang chuan hoa (khoa sap xep de quy). */
    static String definitionHash(Map<String, Object> definition) {
        try {
            MessageDigest digest =
                    MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(canonical(definition)
                    .getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException e) {
            return "";
        }
    }

    private static String canonical(Object value) {
        if (value == null) {
            return "null";
        }
        if (value instanceof Map<?, ?> map) {
            Map<String, Object> sorted = new TreeMap<>();
            map.forEach((k, v) -> sorted.put(String.valueOf(k), v));
            StringBuilder out = new StringBuilder("{");
            sorted.forEach((k, v) -> out.append(k).append("=")
                    .append(canonical(v)).append(";"));
            return out.append("}").toString();
        }
        if (value instanceof List<?> list) {
            StringBuilder out = new StringBuilder("[");
            list.forEach(item -> out.append(canonical(item))
                    .append(";"));
            return out.append("]").toString();
        }
        return String.valueOf(value);
    }

    private void audit(String tenant, String user, String reportKey,
                       String action,
                       JasperReportRenderer.Format format,
                       int rowCount, long totalCount,
                       boolean truncated, boolean sample,
                       String definitionHash,
                       List<String> maskedFields,
                       Map<String, Object> parameters,
                       long startedNanos, String outcome) {
        long durationMs =
                (System.nanoTime() - startedNanos) / 1_000_000;
        List<String> parameterKeys = parameters == null
                ? List.of()
                : new ArrayList<>(parameters.keySet());
        parameterKeys.sort(String::compareTo);
        String detail = "format=" + format
                + " rows=" + rowCount
                + " total=" + totalCount
                + " truncated=" + truncated
                + " sample=" + sample
                + " definitionHash=" + definitionHash
                + " maskedFields=" + maskedFields
                + " parameters=" + parameterKeys + ":***"
                + " durationMs=" + durationMs;
        try {
            auditTrail.record(AuditTrail.AuditEvent
                    .user(tenant, "report", "report." + action, user,
                            "report", reportKey, outcome, detail)
                    .withContext(AuditTrail.Context
                            .of("report", "report-designer")
                            .withSensitive(true)));
        } catch (RuntimeException ignored) {
            // Audit failure never breaks the render.
        }
    }
}
