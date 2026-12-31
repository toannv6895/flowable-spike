package com.example.spike.report.application;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Semaphore;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import com.example.spike.audit.api.AuditTrail;
import com.example.spike.recordstore.api.ActorContext;
import com.example.spike.recordstore.api.DataAccessGate;
import com.example.spike.recordstore.api.Operation;
import com.example.spike.report.api.ReportValidationError;
import com.example.spike.report.domain.ReportAclPolicy;
import com.example.spike.report.domain.ReportContentHash;
import com.example.spike.report.domain.ReportDefinitionValidator;
import com.example.spike.report.domain.ReportParameterPolicy;
import com.example.spike.report.domain.ReportTableSemantics;

/**
 * Duong render phia server, hop nhat canonical report-designer
 * (prefix /api/report-templates, governor/bulkhead, sample nhap,
 * catalog/validate) voi lat policy 2026-12-25:
 *
 * <ul>
 *   <li>Du lieu that chi qua dataset resolver server voi grant
 *       EXPORT tren nguon, ke ca preview: co EXPORT thi preview
 *       that tran 500 dong (cat co bao truncated nhu contract
 *       canonical), khong EXPORT thi preview dong mau tong hop
 *       20 dong, khong truy van dataset, mode=sample, rowCount
 *       that = 0. Print/export luon bat EXPORT.</li>
 *   <li>Parameter allowlist/typed (ReportParameterPolicy): ten he
 *       thong/danh tinh khong khai/gui duoc, filter binding thanh
 *       comparison co kieu trong query server, loc/sap xep tren
 *       truong bi che bi tu choi (oracle).</li>
 *   <li>Per-report ACL tu server store (deny thang admin), ban
 *       published nap theo reportKey + kiem content hash.</li>
 *   <li>Audit hash-chain category REPORT, outcome
 *       SUCCESS/DENIED/INVALID/ERROR, detail gan version/status/
 *       mode/hash/parameter mask; render du lieu that ma ghi audit
 *       that bai thi tu choi ERROR, khong tra byte chua kiem toan.
 *       Bulkhead dong bo: qua so render dong thoi tra 429.
 *   <li>Governor nhat quan: tran 10.000 dong moi dinh dang;
 *       PDF/DOCX them tran 500 trang (uoc tinh som truoc fill,
 *       governor backstop), XLSX khong tran trang. Tu choi
 *       governor tra 413/503 than thien kem goi y loc/chia
 *       ky/xuat Excel va audit reason=page-limit/render-
 *       timeout/output-limit kem so dong/trang.</li></li>
 * </ul>
 */
@Service
public class ReportRenderService {

    private static final Logger LOG =
            LoggerFactory.getLogger(ReportRenderService.class);

    /** Why a render was refused; also the audit outcome. */
    public enum Kind {
        DENIED, INVALID, ERROR
    }

    /** Tu choi render; status HTTP + kind cho audit/controller. */
    public static final class RenderRefused extends RuntimeException {
        private final int status;
        private final Kind kind;

        public RenderRefused(String message) {
            this(message, Kind.INVALID);
        }

        public RenderRefused(String message, Kind kind) {
            super(message);
            this.kind = kind;
            this.status = switch (kind) {
                case DENIED -> 403;
                case INVALID -> 400;
                case ERROR -> 500;
            };
        }

        public RenderRefused(String message, int status) {
            super(message);
            this.status = status;
            this.kind = switch (status) {
                case 400, 413 -> Kind.INVALID;
                case 403, 404 -> Kind.DENIED;
                default -> Kind.ERROR;
            };
        }

        public RenderRefused(String message, int status, Kind kind) {
            super(message);
            this.status = status;
            this.kind = kind;
        }

        public int status() {
            return status;
        }

        public Kind kind() {
            return kind;
        }
    }

    /**
     * @param mode real/sample (preview khong EXPORT hoac nhap mau);
     *             rowCount dem dong that (mau tong hop = 0)
     */
    public record RenderResult(byte[] bytes, int rowCount,
                               long totalCount, boolean truncated,
                               boolean sample,
                               List<String> maskedFields,
                               JasperReportRenderer.Format format,
                               String mode, int version,
                               String contentHash) {
    }

    static final int TENANT_MAX_ROWS = 10_000;
    static final int PREVIEW_MAX_ROWS = 500;
    static final int SAMPLE_MAX_ROWS = 500;
    static final int MAX_CONCURRENT_RENDERS = 4;

    private final ReportDatasetResolver resolver;
    private final ReportJrxmlService jrxmlService =
            new ReportJrxmlService();
    private final AuditTrail auditTrail;
    private final JasperReportRenderer renderer;
    private final ReportDefinitionValidator validator =
            new ReportDefinitionValidator();
    private final Semaphore bulkhead;
    private final ObjectProvider<ReportPolicyStore> stores;
    private final ReportPolicyStore directStore;

    @Autowired
    public ReportRenderService(
            com.example.spike.recordstore.api.RecordStore recordStore,
            AuditTrail auditTrail,
            ObjectProvider<DataAccessGate> gate,
            ObjectProvider<ReportPolicyStore> stores) {
        this(recordStore, auditTrail,
                gate == null ? null : gate.getIfAvailable(),
                new JasperReportRenderer(), MAX_CONCURRENT_RENDERS,
                stores, null);
    }

    public ReportRenderService(
            com.example.spike.recordstore.api.RecordStore recordStore,
            AuditTrail auditTrail, DataAccessGate gate) {
        this(recordStore, auditTrail, gate,
                new JasperReportRenderer(), MAX_CONCURRENT_RENDERS,
                null, null);
    }

    /** Khong gate: EXPORT fail-closed theo myOperations. */
    public ReportRenderService(
            com.example.spike.recordstore.api.RecordStore recordStore,
            AuditTrail auditTrail) {
        this(recordStore, auditTrail, null,
                new JasperReportRenderer(), MAX_CONCURRENT_RENDERS,
                null, null);
    }

    /** Test constructor with a direct policy store (ACL/stored). */
    public ReportRenderService(
            com.example.spike.recordstore.api.RecordStore recordStore,
            AuditTrail auditTrail, DataAccessGate gate,
            ReportPolicyStore store) {
        this(recordStore, auditTrail, gate,
                new JasperReportRenderer(), MAX_CONCURRENT_RENDERS,
                null, store);
    }

    public ReportRenderService(
            com.example.spike.recordstore.api.RecordStore recordStore,
            AuditTrail auditTrail, ReportPolicyStore store) {
        this(recordStore, auditTrail, null,
                new JasperReportRenderer(), MAX_CONCURRENT_RENDERS,
                null, store);
    }

    public ReportRenderService(
            com.example.spike.recordstore.api.RecordStore recordStore,
            AuditTrail auditTrail, DataAccessGate gate,
            JasperReportRenderer renderer, int maxConcurrent) {
        this(recordStore, auditTrail, gate, renderer,
                maxConcurrent, null, null);
    }

    /** Test constructor: renderer/concurrency + policy store. */
    public ReportRenderService(
            com.example.spike.recordstore.api.RecordStore recordStore,
            AuditTrail auditTrail, DataAccessGate gate,
            ReportPolicyStore store, JasperReportRenderer renderer,
            int maxConcurrent) {
        this(recordStore, auditTrail, gate, renderer,
                maxConcurrent, null, store);
    }

    private ReportRenderService(
            com.example.spike.recordstore.api.RecordStore recordStore,
            AuditTrail auditTrail, DataAccessGate gate,
            JasperReportRenderer renderer, int maxConcurrent,
            ObjectProvider<ReportPolicyStore> stores,
            ReportPolicyStore directStore) {
        this.resolver = new ReportDatasetResolver(recordStore, gate);
        this.auditTrail = auditTrail;
        this.renderer = renderer;
        this.bulkhead = new Semaphore(maxConcurrent);
        this.stores = stores;
        this.directStore = directStore;
    }

    /** Render du lieu that (preview/print/export), definition inline. */
    public RenderResult render(String tenant, String user,
                               Set<String> groups,
                               Map<String, Object> definition,
                               Map<String, Object> parameters,
                               JasperReportRenderer.Format format,
                               String action) {
        return renderInternal(tenant, user, groups, definition,
                parameters, format, action, false, null, false, null);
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
        return renderInternal(tenant, user, groups, definition,
                parameters, format, action, sample, sampleRows,
                false, null);
    }

    /**
     * Inline render whose ACL key is the canonical reportKey the caller
     * asked for, not the key written inside the definition JSON.
     */
    public RenderResult render(String tenant, String user,
                               Set<String> groups,
                               Map<String, Object> definition,
                               Map<String, Object> parameters,
                               JasperReportRenderer.Format format,
                               String action, boolean sample,
                               List<Map<String, Object>> sampleRows,
                               String aclReportKey) {
        return renderInternal(tenant, user, groups, definition,
                parameters, format, action, sample, sampleRows,
                false, aclReportKey);
    }

    /**
     * Stored lookup shared by every stored path (render/export in
     * every format, JRXML, Pageless, subreport): a key owned by
     * another tenant is indistinguishable from a missing key, the
     * unified 404 like the inline catalog (F-H1-01), never 403.
     * Audit kind stays DENIED.
     */
    private static ReportPolicyStore.StoredDefinition requireStored(
            ReportPolicyStore store, String tenant,
            String reportKey) {
        return store.findPublished(tenant, reportKey)
                .orElseThrow(() -> new RenderRefused(
                        "Không tìm thấy báo cáo đã phát hành",
                        404, Kind.DENIED));
    }

    private static ReportPolicyStore.StoredDefinition
            requireStoredChild(ReportPolicyStore store,
                    String tenant, String childKey) {
        return store.findPublished(tenant, childKey)
                .orElseThrow(() -> new RenderRefused(
                        "Không tìm thấy báo cáo con đã phát hành: "
                                + childKey, 404, Kind.DENIED));
    }

    /**
     * Published definition render by key: definition nap tu server
     * store theo tenant + kiem content hash truoc khi dung. Key
     * khong ton tai va key tenant khac tu choi nhu nhau.
     */
    public RenderResult renderStored(String tenant, String user,
                                     Set<String> groups,
                                     String reportKey,
                                     Map<String, Object> parameters,
                                     JasperReportRenderer.Format format,
                                     String action) {
        long started = System.nanoTime();
        ReportPolicyStore.StoredDefinition stored;
        try {
            ReportPolicyStore store = policyStore();
            if (store == null) {
                throw new RenderRefused(
                        "Lưu trữ định nghĩa báo cáo chưa sẵn sàng",
                        Kind.ERROR);
            }
            stored = requireStored(store, tenant, reportKey);
            if (!ReportContentHash.matches(stored.definition(),
                    stored.contentHash())) {
                throw new RenderRefused(
                        "Định nghĩa báo cáo đã phát hành không "
                                + "khớp dấu vân tay nội dung",
                        Kind.ERROR);
            }
        } catch (RenderRefused refused) {
            audit(tenant, user, reportKey, action, format, 0, 0,
                    false, false, "", List.of(), null, started,
                    refused.kind().name(), null, null, "stored",
                    null);
            throw refused;
        }
        return renderInternal(tenant, user, groups,
                stored.definition(), parameters, format, action,
                false, null, true, reportKey);
    }

    /** JRXML design file leaving the system (QASEC-01). */
    public record JrxmlExport(String jrxml, String contentHash,
                              String engine, String reportKey,
                              java.util.List<String> losses) {
    }

    /**
     * JRXML export of a supplied (designer) definition. The
     * file embeds the canonical definition + dataset schema, so
     * it is an export like every other format: explicit dataset
     * EXPORT, per-report ACL export action and tenant-scoped
     * catalog all apply, with no modeling-write exemption. The
     * unchecked supplied-definition path is removed; supplied
     * content additionally binds to the stored report for
     * non-designer groups (enforceInlineBinding).
     */
    public JrxmlExport exportJrxml(String tenant, String user,
                                   Set<String> groups,
                                   Map<String, Object> definition,
                                   String aclReportKey) {
        String reportKey = aclReportKey != null
                && !aclReportKey.isBlank() ? aclReportKey
                : reportKey(definition);
        return exportJrxmlInternal(tenant, user, groups, definition,
                reportKey, false);
    }

    /** JRXML export of the published stored definition by key. */
    public JrxmlExport exportJrxmlStored(String tenant, String user,
                                         Set<String> groups,
                                         String reportKey) {
        ReportPolicyStore store = policyStore();
        if (store == null) {
            throw new RenderRefused(
                    "Lưu trữ định nghĩa báo cáo chưa sẵn sàng",
                    Kind.ERROR);
        }
        ReportPolicyStore.StoredDefinition stored =
                requireStored(store, tenant, reportKey);
        if (!ReportContentHash.matches(stored.definition(),
                stored.contentHash())) {
            throw new RenderRefused(
                    "Định nghĩa báo cáo đã phát hành không khớp"
                            + " dấu vân tay nội dung", Kind.ERROR);
        }
        return exportJrxmlInternal(tenant, user, groups,
                stored.definition(), reportKey, true);
    }

    private JrxmlExport exportJrxmlInternal(String tenant, String user,
            Set<String> groups, Map<String, Object> definition,
            String reportKey, boolean stored) {
        try {
            Map<String, Object> expanded;
            try {
                expanded = ReportSpiRegistry.current()
                        .expand(definition, tenant);
                expanded = ReportSharedStyleRegistry.current()
                        .expand(expanded, tenant);
                // Tenant font refs must resolve for this tenant
                // before a design file leaves the system.
                ReportTenantFontRegistry.current()
                        .prepare(expanded, tenant);
            } catch (IllegalArgumentException spiRefused) {
                throw new RenderRefused(spiRefused.getMessage(),
                        Kind.INVALID);
            }
            List<ReportValidationError> errors =
                    validator.validate(expanded);
            if (!errors.isEmpty()) {
                throw new RenderRefused(
                        "Định nghĩa báo cáo không hợp lệ: "
                                + errors.get(0).message(), 422,
                        Kind.INVALID);
            }
            enforceInlineBinding(tenant, groups, definition,
                    reportKey, stored);
            enforceAcl(tenant, user, groups, reportKey, "export");
            ActorContext actor = new ActorContext(tenant, user,
                    groups, ActorContext.Source.UI);
            try {
                resolver.authorizeExport(actor, expanded);
            } catch (ReportDatasetResolver.Refused refused) {
                throw new RenderRefused(refused.getMessage(),
                        refused.status());
            }
            authorizeSubreportExports(tenant, user, groups, expanded,
                    0, java.util.Set.of(reportKey));
            ReportJrxmlService.ExportResult result;
            try {
                result = jrxmlService.exportJrxml(definition,
                        tenant);
            } catch (ReportJrxmlService.JrxmlRefused refused) {
                throw new RenderRefused(refused.getMessage(), 422,
                        Kind.INVALID);
            }
            // Audit before bytes leave, fail closed (QA5-02).
            if (!auditJrxml(tenant, user, reportKey, "jrxml.export",
                    result.contentHash(), result.engine(), 0,
                    "SUCCESS")) {
                throw new RenderRefused(
                        "Không ghi được nhật ký kiểm toán", 503,
                        Kind.ERROR);
            }
            return new JrxmlExport(result.jrxml(),
                    result.contentHash(), result.engine(), reportKey,
                    result.losses());
        } catch (RenderRefused refused) {
            auditJrxml(tenant, user, reportKey, "jrxml.export", null,
                    null, 0, refused.kind().name());
            throw refused;
        }
    }

    /**
     * Subreport definitions embedded by reference: same tenant
     * published store, ACL export action and dataset EXPORT as
     * the parent, recursively (mirrors resolveSubreports).
     */
    private void authorizeSubreportExports(String tenant, String user,
            Set<String> groups, Map<String, Object> definition,
            int depth, java.util.Set<String> chain) {
        Map<String, List<Map<String, Object>>> mappingsByKey =
                new java.util.LinkedHashMap<>();
        collectSubreportMappings(definition, mappingsByKey);
        if (mappingsByKey.isEmpty()) {
            return;
        }
        if (depth > 2) {
            throw new RenderRefused("Báo cáo con lồng quá sâu",
                    Kind.INVALID);
        }
        ReportPolicyStore store = policyStore();
        if (store == null) {
            throw new RenderRefused(
                    "Lưu trữ định nghĩa báo cáo chưa sẵn sàng",
                    Kind.ERROR);
        }
        for (String childKey : mappingsByKey.keySet()) {
            if (chain.contains(childKey)) {
                throw new RenderRefused(
                        "Báo cáo con vòng lặp: " + childKey,
                        Kind.INVALID);
            }
            ReportPolicyStore.StoredDefinition stored =
                    requireStoredChild(store, tenant, childKey);
            if (!ReportContentHash.matches(stored.definition(),
                    stored.contentHash())) {
                throw new RenderRefused(
                        "Báo cáo con không khớp dấu vân tay nội dung",
                        Kind.ERROR);
            }
            Map<String, Object> child = stored.definition();
            enforceAcl(tenant, user, groups, childKey, "export");
            ActorContext actor = new ActorContext(tenant, user,
                    groups, ActorContext.Source.UI);
            try {
                resolver.authorizeExport(actor, child);
            } catch (ReportDatasetResolver.Refused refused) {
                throw new RenderRefused(refused.getMessage(),
                        refused.status());
            }
            java.util.Set<String> nextChain =
                    new java.util.HashSet<>(chain);
            nextChain.add(childKey);
            authorizeSubreportExports(tenant, user, groups, child,
                    depth + 1, nextChain);
        }
    }

    /**
     * Sample preview/export (design-time only). Rows come from the
     * designer's sample JSON, so this path is deliberately separate
     * from {@link #render}: definition must declare sourceType
     * SAMPLE, watermark is forced by the renderer, audit carries
     * {@code sample=true} category REPORT, cap 1.000 rows, and there
     * is no action value that turns sample rows into a real
     * print/export.
     */
    public RenderResult renderSample(String tenant, String user,
                                     Map<String, Object> definition,
                                     List<Map<String, Object>> sampleRows,
                                     Map<String, Object> parameters,
                                     JasperReportRenderer.Format format) {
        long started = System.nanoTime();
        String reportKey = reportKey(definition);
        String contentHash = ReportContentHash.of(definition);
        int version = ReportContentHash.versionOf(definition);
        // Sample rendering is still Jasper fill work: it shares
        // the render bulkhead instead of bypassing it (QA
        // security 2026-12-25: semaphore exhausted, sample still
        // rendered, unbounded concurrency).
        if (!bulkhead.tryAcquire()) {
            audit(tenant, user, reportKey, "sample-export", format,
                    0, 0, false, true, contentHash, List.of(), null,
                    started, Kind.ERROR.name(), version, "draft",
                    "sample", null);
            throw new RenderRefused(
                    "Hệ thống đang tạo nhiều báo cáo, hãy thử lại",
                    429, Kind.ERROR);
        }
        try {
          try {
            try {
                definition = ReportSharedStyleRegistry.current()
                        .expand(definition, tenant);
            } catch (IllegalArgumentException refused) {
                throw new RenderRefused(refused.getMessage(),
                        Kind.INVALID);
            }
            List<ReportValidationError> errors =
                    validator.validate(definition);
            if (!errors.isEmpty()) {
                throw new RenderRefused(
                        "Định nghĩa báo cáo không hợp lệ: "
                                + errors.get(0).message(),
                        Kind.INVALID);
            }
            if (sampleRows == null || sampleRows.size() > 1_000) {
                throw new RenderRefused(
                        "Dữ liệu mẫu vượt quá 1.000 dòng",
                        Kind.INVALID);
            }
            ReportParameterPolicy.Bound bound;
            try {
                bound = ReportParameterPolicy.bind(definition,
                        parameters);
            } catch (ReportParameterPolicy.InvalidParameter e) {
                throw new RenderRefused(e.getMessage(),
                        Kind.INVALID);
            }
            Map<String, List<Map<String, Object>>> sampleSubs =
                    new java.util.LinkedHashMap<>();
            collectSubreportMappings(definition, sampleSubs);
            if (!sampleSubs.isEmpty()) {
                throw new RenderRefused(
                        "Báo cáo con không xuất bằng dữ liệu mẫu; "
                                + "hãy xem trước hoặc xuất thật",
                        Kind.INVALID);
            }
            List<Map<String, Object>> coercedRows;
            try {
                coercedRows = resolver.sample(definition,
                        sampleRows, 1_000).rows();
            } catch (ReportDatasetResolver.Refused refused) {
                throw new RenderRefused(refused.getMessage(),
                        Kind.INVALID);
            }
            ReportTenantFontRegistry.Prepared preparedFonts;
            try {
                preparedFonts = ReportTenantFontRegistry.current()
                        .prepare(definition, tenant);
            } catch (IllegalArgumentException fontRefused) {
                throw new RenderRefused(fontRefused.getMessage(),
                        Kind.INVALID);
            }
            var sampleBoundValues = bound.values();
            byte[] bytes;
            try {
                bytes = ReportJasperContext.withFontFamilies(
                        preparedFonts.fontFamilies(),
                        preparedFonts.repository(), () -> renderer.renderSample(
                                preparedFonts.definition(),
                                coercedRows, sampleBoundValues,
                                format));
            } catch (Exception renderFailed) {
                if (renderFailed instanceof RuntimeException re) {
                    throw re;
                }
                throw new IllegalStateException(renderFailed);
            }
            if (bytes.length > renderer.limits().maxOutputBytes()) {
                throw new RenderRefused(
                        "Báo cáo vượt giới hạn kích thước", 413,
                        Kind.INVALID);
            }
            audit(tenant, user, reportKey, "sample-export", format,
                    sampleRows.size(), sampleRows.size(), false, true,
                    contentHash, List.of(), bound.maskedForAudit(),
                    started, "SUCCESS", version, "draft", "sample",
                    null);
            return new RenderResult(bytes, sampleRows.size(),
                    sampleRows.size(), false, true, List.of(), format,
                    "sample", version, contentHash);
        } catch (RenderRefused refused) {
            audit(tenant, user, reportKey, "sample-export", format, 0,
                    0, false, true, contentHash, List.of(), null,
                    started, refused.kind().name(), version, "draft",
                    "sample", null);
            throw refused;
        } catch (JasperReportRenderer.InvalidDefinition invalid) {
            audit(tenant, user, reportKey, "sample-export", format, 0,
                    0, false, true, contentHash, List.of(), null,
                    started, Kind.INVALID.name(), version, "draft",
                    "sample", null);
            throw new RenderRefused(invalid.getMessage(),
                    Kind.INVALID);
        } catch (JasperReportRenderer.PageLimitExceeded limit) {
            audit(tenant, user, reportKey, "sample-export", format,
                    sampleRows == null ? 0 : sampleRows.size(),
                    sampleRows == null ? 0 : sampleRows.size(),
                    false, true, contentHash, List.of(), null,
                    started, Kind.INVALID.name(), version, "draft",
                    "sample", pageLimitAudit(limit));
            throw new RenderRefused(limit.getMessage(), 413,
                    Kind.INVALID);
        } catch (JasperReportRenderer.RenderTimeout timeout) {
            audit(tenant, user, reportKey, "sample-export", format,
                    sampleRows == null ? 0 : sampleRows.size(),
                    sampleRows == null ? 0 : sampleRows.size(),
                    false, true, contentHash, List.of(), null,
                    started, Kind.ERROR.name(), version, "draft",
                    "sample", "reason=render-timeout");
            throw new RenderRefused(timeout.getMessage(), 503,
                    Kind.ERROR);
        } catch (JasperReportRenderer.OutputTooLarge tooLarge) {
            audit(tenant, user, reportKey, "sample-export", format,
                    sampleRows == null ? 0 : sampleRows.size(),
                    sampleRows == null ? 0 : sampleRows.size(),
                    false, true, contentHash, List.of(), null,
                    started, Kind.INVALID.name(), version, "draft",
                    "sample", "reason=output-limit");
            throw new RenderRefused(tooLarge.getMessage(), 413,
                    Kind.INVALID);
        } catch (IllegalArgumentException e) {
            // QA28-C-4: a definition the compiler refuses is a
            // clear 400 with the authored reason, never a
            // generic 500 the designer shows as silence.
            audit(tenant, user, reportKey, "sample-export", format, 0,
                    0, false, true, contentHash, List.of(), null,
                    started, Kind.INVALID.name(), version, "draft",
                    "sample", null);
            throw new RenderRefused(e.getMessage(),
                    Kind.INVALID);
        } catch (Exception e) {
            audit(tenant, user, reportKey, "sample-export", format, 0,
                    0, false, true, contentHash, List.of(), null,
                    started, Kind.ERROR.name(), version, "draft",
                    "sample", null);
            throw new RenderRefused("Không tạo được bản mẫu",
                    Kind.ERROR);
          }
        } finally {
            bulkhead.release();
        }
    }

    private RenderResult renderInternal(
            String tenant, String user, Set<String> groups,
            Map<String, Object> definition,
            Map<String, Object> parameters,
            JasperReportRenderer.Format format, String action,
            boolean sample, List<Map<String, Object>> sampleRows,
            boolean stored, String aclReportKey) {
        long started = System.nanoTime();
        String reportKey = aclReportKey != null && !aclReportKey.isBlank()
                ? aclReportKey : reportKey(definition);
        String contentHash = ReportContentHash.of(definition);
        int version = ReportContentHash.versionOf(definition);
        // Inline definition claiming "published" is untrusted:
        // only a store-loaded definition carries that status.
        String status = stored
                ? ReportContentHash.statusOf(definition) : "draft";
        if (!bulkhead.tryAcquire()) {
            audit(tenant, user, reportKey, action, format, 0, 0,
                    false, sample, contentHash, List.of(), null,
                    started, Kind.ERROR.name(), version, status,
                    null, null);
            throw new RenderRefused(
                    "Hệ thống đang tạo nhiều báo cáo, hãy thử lại",
                    429, Kind.ERROR);
        }
        String maskedParams = null;
        String mode = null;
        int knownRows = 0;
        long knownTotal = 0;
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
            // SPI expansion with tenant scope before validation;
            // unapproved/revoked/out-of-scope refuses clearly.
            try {
                definition = ReportSpiRegistry.current()
                        .expand(definition, tenant);
                // Shared styles materialise tenant-scoped and
                // fail-closed beside SPI expansion (lane D).
                definition = ReportSharedStyleRegistry.current()
                        .expand(definition, tenant);
            } catch (IllegalArgumentException spiRefused) {
                throw new RenderRefused(spiRefused.getMessage(),
                        Kind.INVALID);
            }
            List<ReportValidationError> errors =
                    validator.validate(definition, sample);
            if (!errors.isEmpty()) {
                throw new RenderRefused(
                        "Định nghĩa báo cáo không hợp lệ: "
                                + errors.get(0).message(),
                        Kind.INVALID);
            }
            Object declaredHash = definition == null ? null
                    : definition.get("contentHash");
            if (declaredHash != null && !contentHash.equals(
                    String.valueOf(declaredHash))) {
                throw new RenderRefused(
                        "Định nghĩa báo cáo không khớp dấu vân tay "
                                + "nội dung", Kind.INVALID);
            }
            ReportParameterPolicy.Bound bound;
            try {
                bound = ReportParameterPolicy.bind(definition,
                        parameters);
            } catch (ReportParameterPolicy.InvalidParameter e) {
                throw new RenderRefused(e.getMessage(),
                        Kind.INVALID);
            }
            maskedParams = bound.maskedForAudit();
            enforceInlineBinding(tenant, groups, definition, reportKey,
                    stored);
            String acl = enforceAcl(tenant, user, groups,
                    reportKey, action);
            ReportDatasetResolver.Resolved resolved;
            if (sample) {
                resolved = resolver.sample(definition, sampleRows,
                        SAMPLE_MAX_ROWS);
            } else {
                ActorContext actor = new ActorContext(tenant, user,
                        groups, ActorContext.Source.UI);
                if ("preview".equals(action)) {
                    resolved = resolver.resolvePreview(actor,
                            definition, bound.values(),
                            PREVIEW_MAX_ROWS, bound.filters());
                } else {
                    // Print cung la du lieu roi he thong: bat
                    // EXPORT nhu export, READ khong du.
                    resolved = resolver.resolve(actor, definition,
                            bound.values(), Operation.EXPORT,
                            TENANT_MAX_ROWS, false, bound.filters(),
                            false);
                }
            }
            mode = resolved.mode();
            knownRows = resolved.rows().size();
            knownTotal = resolved.totalCount();
            boolean sampleMode = "sample".equals(mode);
            // PARITY28-B multi-table: every own-dataset table
            // resolves through the same actor/operation gate as
            // the report dataset (EXPORT for print/export,
            // preview sample fallback per source). A table that
            // falls back to sample marks the whole document
            // sample: real and synthetic rows never mix silently.
            Map<String, JasperReportRenderer.TableInput> tableInputs =
                    new java.util.LinkedHashMap<>();
            for (Map<String, Object> table
                    : ReportTableSemantics.tables(definition)) {
                if (!ReportTableSemantics.hasOwnDataset(table)) {
                    continue;
                }
                Map<String, Object> scoped =
                        ReportTableSemantics.scopedDefinition(
                                definition, table);
                ReportDatasetResolver.Resolved tableResolved;
                if (sample) {
                    tableResolved = resolver.sample(scoped,
                            sampleRows, SAMPLE_MAX_ROWS);
                } else {
                    ActorContext actor = new ActorContext(tenant,
                            user, groups,
                            ActorContext.Source.UI);
                    if ("preview".equals(action)) {
                        tableResolved = resolver.resolvePreview(
                                actor, scoped, bound.values(),
                                PREVIEW_MAX_ROWS, bound.filters());
                    } else {
                        tableResolved = resolver.resolve(actor,
                                scoped, bound.values(),
                                Operation.EXPORT, TENANT_MAX_ROWS,
                                false, bound.filters(), false);
                    }
                }
                if ("sample".equals(tableResolved.mode())) {
                    sampleMode = true;
                    mode = "sample";
                }
                tableInputs.put(String.valueOf(table.get("key")),
                        new JasperReportRenderer.TableInput(
                                tableResolved.rows(),
                                java.util.Set.copyOf(
                                        tableResolved
                                                .maskedFields())));
            }
            // Sample bytes must be visibly sample in the document
            // itself: draft rows and synthetic preview previously
            // rendered without the forced watermark that only the
            // SAMPLE-source path applied (QA 2026-12-25).
            Map<String, JasperReportRenderer.SubreportInput>
                    subreports = resolveSubreports(tenant, user,
                            groups, definition, bound.values(),
                            action, 0,
                            java.util.Set.of(reportKey));
            // Tenant fonts resolve fail-closed and register
            // only on this render's JasperReportsContext.
            ReportTenantFontRegistry.Prepared preparedFonts;
            try {
                preparedFonts = ReportTenantFontRegistry.current()
                        .prepare(definition, tenant);
            } catch (IllegalArgumentException fontRefused) {
                throw new RenderRefused(fontRefused.getMessage(),
                        Kind.INVALID);
            }
            Map<String, Object> renderDefinition =
                    preparedFonts.definition();
            var boundValues = bound.values();
            var resolvedRows = resolved.rows();
            var masked = java.util.Set.copyOf(
                    resolved.maskedFields());
            boolean sampleModeFinal = sampleMode;
            byte[] bytes;
            try {
                bytes = ReportJasperContext.withFontFamilies(
                        preparedFonts.fontFamilies(),
                        preparedFonts.repository(), () -> renderer.render(
                                sampleModeFinal
                                        ? markedSample(
                                                renderDefinition)
                                        : renderDefinition,
                                resolvedRows, boundValues,
                                format, sample, masked,
                                subreports, tableInputs));
            } catch (Exception renderFailed) {
                if (renderFailed instanceof RuntimeException re) {
                    throw re;
                }
                throw new IllegalStateException(renderFailed);
            }
            if (bytes.length > renderer.limits().maxOutputBytes()) {
                throw new RenderRefused(
                        "Báo cáo vượt giới hạn kích thước", 413,
                        Kind.INVALID);
            }
            int renderedRows = sampleMode && !sample ? 0
                    : (int) Math.min(resolved.totalCount(),
                            resolved.rows().size());
            if (resolved.totalCount() == 0) {
                renderedRows = 0;
            }
            Long auditId = audit(tenant, user, reportKey, action,
                    format, renderedRows, resolved.totalCount(),
                    resolved.truncated(), sampleMode, contentHash,
                    resolved.maskedFields(), maskedParams, started,
                    "SUCCESS", version, status, mode,
                    "acl=" + acl);
            if ("real".equals(mode) && auditId == null) {
                throw new RenderRefused(
                        "Không ghi được nhật ký kiểm toán, "
                                + "báo cáo chưa được xuất",
                        Kind.ERROR);
            }
            return new RenderResult(bytes, renderedRows,
                    resolved.totalCount(), resolved.truncated(),
                    sampleMode, resolved.maskedFields(), format,
                    mode, version, contentHash);
        } catch (RenderRefused refused) {
            LOG.warn("Report render refused action={} tenant={} "
                    + "report={} kind={}: {}", action, tenant,
                    reportKey, refused.kind(),
                    refused.getMessage());
            if (refused.kind() != Kind.ERROR
                    || maskedParams != null) {
                audit(tenant, user, reportKey, action, format, 0, 0,
                        false, sample, contentHash, List.of(),
                        maskedParams, started,
                        refused.kind().name(), version, status,
                        mode, null);
            }
            throw refused;
        } catch (ReportDatasetResolver.Refused refused) {
            Kind kind = refused.status() == 403
                    || refused.status() == 404 ? Kind.DENIED
                    : refused.status() >= 500 ? Kind.ERROR
                    : Kind.INVALID;
            audit(tenant, user, reportKey, action, format, 0, 0,
                    false, sample, contentHash, List.of(),
                    maskedParams, started, kind.name(), version,
                    status, mode, null);
            throw new RenderRefused(refused.getMessage(),
                    refused.status(), kind);
        } catch (ReportParameters.Refused refused) {
            audit(tenant, user, reportKey, action, format, 0, 0,
                    false, sample, contentHash, List.of(),
                    maskedParams, started, Kind.INVALID.name(),
                    version, status, mode, null);
            throw new RenderRefused(refused.getMessage(),
                    Kind.INVALID);
        } catch (JasperReportRenderer.InvalidDefinition invalid) {
            audit(tenant, user, reportKey, action, format, 0, 0,
                    false, sample, contentHash, List.of(),
                    maskedParams, started, Kind.INVALID.name(),
                    version, status, mode, null);
            throw new RenderRefused(invalid.getMessage(),
                    Kind.INVALID);
        } catch (JasperReportRenderer.PageLimitExceeded limit) {
            audit(tenant, user, reportKey, action, format,
                    knownRows, knownTotal,
                    false, sample, contentHash, List.of(),
                    maskedParams, started, Kind.INVALID.name(),
                    version, status, mode, pageLimitAudit(limit));
            throw new RenderRefused(limit.getMessage(), 413,
                    Kind.INVALID);
        } catch (JasperReportRenderer.RenderTimeout timeout) {
            audit(tenant, user, reportKey, action, format,
                    knownRows, knownTotal,
                    false, sample, contentHash, List.of(),
                    maskedParams, started, Kind.ERROR.name(),
                    version, status, mode, "reason=render-timeout");
            throw new RenderRefused(timeout.getMessage(), 503,
                    Kind.ERROR);
        } catch (JasperReportRenderer.OutputTooLarge tooLarge) {
            audit(tenant, user, reportKey, action, format,
                    knownRows, knownTotal,
                    false, sample, contentHash, List.of(),
                    maskedParams, started, Kind.INVALID.name(),
                    version, status, mode, "reason=output-limit");
            throw new RenderRefused(tooLarge.getMessage(), 413,
                    Kind.INVALID);
        } catch (IllegalArgumentException e) {
            // QA28-C-4: compiler refusals (REPORT_*) are clear
            // 400s with the authored reason; the frontend
            // sanitizer strips the code prefix for the toast.
            LOG.warn("Report render refused action={} tenant={} "
                    + "report={}: {}", action, tenant, reportKey,
                    e.getMessage());
            audit(tenant, user, reportKey, action, format, 0, 0,
                    false, sample, contentHash, List.of(),
                    maskedParams, started, Kind.INVALID.name(),
                    version, status, mode, null);
            throw new RenderRefused(e.getMessage(),
                    Kind.INVALID);
        } catch (Exception e) {
            // QA MISSING F-03 belt-and-braces: a coded REPORT_*
            // refusal wrapped by Jasper/an exporter anywhere in
            // the render path is a 400 with its code (barcode
            // data invalid for the symbology), never a generic
            // 500. Only our authored prefix qualifies.
            IllegalArgumentException coded =
                    JasperReportRenderer.codedRefusal(e);
            if (coded != null) {
                LOG.warn("Report render refused action={} "
                        + "tenant={} report={}: {}", action, tenant,
                        reportKey, coded.getMessage());
                audit(tenant, user, reportKey, action, format, 0,
                        0, false, sample, contentHash, List.of(),
                        maskedParams, started, Kind.INVALID.name(),
                        version, status, mode, null);
                throw new RenderRefused(coded.getMessage(),
                        Kind.INVALID);
            }
            LOG.warn("Report render failed action={} tenant={} "
                    + "report={}: {}", action, tenant, reportKey,
                    e.getMessage(), e);
            audit(tenant, user, reportKey, action, format, 0, 0,
                    false, sample, contentHash, List.of(),
                    maskedParams, started, Kind.ERROR.name(),
                    version, status, mode, null);
            String message = e.getMessage() != null
                    && e.getMessage().contains("vượt giới hạn")
                    ? e.getMessage()
                    : "Không tạo được báo cáo. Kiểm tra lại"
                            + " thiết kế rồi thử lại.";
            throw new RenderRefused(message, Kind.ERROR);
        } finally {
            bulkhead.release();
        }
    }


    /**
     * Resolve SUBREPORT elements server-side: published definition
     * of the same tenant only, content-hash checked, per-report ACL
     * enforced, child dataset resolved with the same EXPORT gate
     * as the parent action, cycles/depth refused. Parameter
     * mappings that feed the child dataset must be static (literal
     * or parent parameter): child rows are resolved once, so a
     * per-row field mapping cannot be honoured and is refused
     * clearly instead of silently using the first row.
     */
    private Map<String, JasperReportRenderer.SubreportInput>
            resolveSubreports(String tenant, String user,
                    Set<String> groups,
                    Map<String, Object> definition,
                    Map<String, Object> parentBound, String action,
                    int depth, Set<String> chain) {
        Map<String, List<Map<String, Object>>> mappingsByKey =
                new java.util.LinkedHashMap<>();
        collectSubreportMappings(definition, mappingsByKey);
        if (mappingsByKey.isEmpty()) {
            return Map.of();
        }
        if (depth > 2) {
            throw new RenderRefused(
                    "Báo cáo con lồng quá sâu", Kind.INVALID);
        }
        ReportPolicyStore store = policyStore();
        if (store == null) {
            throw new RenderRefused(
                    "Lưu trữ định nghĩa báo cáo chưa sẵn sàng",
                    Kind.ERROR);
        }
        Map<String, JasperReportRenderer.SubreportInput> out =
                new java.util.LinkedHashMap<>();
        for (var entry : mappingsByKey.entrySet()) {
            String childKey = entry.getKey();
            if (chain.contains(childKey)) {
                throw new RenderRefused(
                        "Báo cáo con vòng lặp: " + childKey,
                        Kind.INVALID);
            }
            ReportPolicyStore.StoredDefinition stored =
                    requireStoredChild(store, tenant, childKey);
            if (!ReportContentHash.matches(stored.definition(),
                    stored.contentHash())) {
                throw new RenderRefused(
                        "Báo cáo con không khớp dấu vân tay nội dung",
                        Kind.ERROR);
            }
            Map<String, Object> child = stored.definition();
            List<ReportValidationError> errors =
                    validator.validate(child);
            if (!errors.isEmpty()) {
                throw new RenderRefused(
                        "Báo cáo con không hợp lệ: "
                                + errors.get(0).message(),
                        Kind.INVALID);
            }
            enforceAcl(tenant, user, groups, childKey, action);
            Map<String, Object> childRaw =
                    new java.util.LinkedHashMap<>();
            for (Map<String, Object> mapping : entry.getValue()) {
                String paramKey = String.valueOf(mapping.get("key"));
                Object exprObj = mapping.get("expression");
                if (!(exprObj instanceof Map<?, ?> rawExpr)) {
                    throw new RenderRefused(
                            "Tham số báo cáo con thiếu biểu thức: "
                                    + paramKey, Kind.INVALID);
                }
                @SuppressWarnings("unchecked")
                Map<String, Object> expr =
                        (Map<String, Object>) rawExpr;
                String kind = String.valueOf(expr.get("kind"));
                if ("LITERAL".equals(kind)) {
                    childRaw.put(paramKey, expr.get("value"));
                } else if ("PARAMETER".equals(kind)) {
                    childRaw.put(paramKey,
                            parentBound.get(
                                    String.valueOf(expr.get("ref"))));
                } else {
                    throw new RenderRefused(
                            "Tham số báo cáo con chỉ nhận giá trị "
                                    + "cố định hoặc tham số báo cáo "
                                    + "chính: " + paramKey,
                            Kind.INVALID);
                }
            }
            // Unmapped child parameters inherit same-name parent
            // values when present; defaults/required stay policy.
            if (child.get("parameters") instanceof List<?> params) {
                for (Object item : params) {
                    if (item instanceof Map<?, ?> param) {
                        String paramKey =
                                String.valueOf(param.get("key"));
                        if (!childRaw.containsKey(paramKey)
                                && parentBound.containsKey(paramKey)) {
                            childRaw.put(paramKey,
                                    parentBound.get(paramKey));
                        }
                    }
                }
            }
            ReportParameterPolicy.Bound childBound;
            try {
                childBound = ReportParameterPolicy.bind(child,
                        childRaw);
            } catch (ReportParameterPolicy.InvalidParameter e) {
                throw new RenderRefused(e.getMessage(),
                        Kind.INVALID);
            }
            ActorContext actor = new ActorContext(tenant, user,
                    groups, ActorContext.Source.UI);
            ReportDatasetResolver.Resolved childResolved =
                    "preview".equals(action)
                            || "preview.sample".equals(action)
                            ? resolver.resolvePreview(actor, child,
                                    childBound.values(),
                                    PREVIEW_MAX_ROWS,
                                    childBound.filters())
                            : resolver.resolve(actor, child,
                                    childBound.values(),
                                    Operation.EXPORT, TENANT_MAX_ROWS,
                                    false, childBound.filters(),
                                    false);
            out.put(childKey,
                    new JasperReportRenderer.SubreportInput(child,
                            childResolved.rows(),
                            java.util.Set.copyOf(
                                    childResolved.maskedFields())));
            Set<String> nextChain = new java.util.HashSet<>(chain);
            nextChain.add(childKey);
            out.putAll(resolveSubreports(tenant, user, groups, child,
                    childBound.values(), action, depth + 1,
                    nextChain));
        }
        return out;
    }

    private void collectSubreportMappings(
            Map<String, Object> definition,
            Map<String, List<Map<String, Object>>> out) {
        if (!(definition.get("bands") instanceof List<?> bands)) {
            return;
        }
        for (Object bandObj : bands) {
            if (!(bandObj instanceof Map<?, ?> band)
                    || !(band.get("elements") instanceof List<?> els)) {
                continue;
            }
            for (Object elObj : els) {
                if (!(elObj instanceof Map<?, ?> element)
                        || !"SUBREPORT".equals(
                                String.valueOf(element.get("type")))
                        || !(element.get("subreport")
                                instanceof Map<?, ?> spec)) {
                    continue;
                }
                // ELE-05: placeholder subreports are not
                // resolved against the store; the renderer
                // substitutes an empty warning frame. A real
                // key that is missing/unpublished still fails
                // closed in resolveSubreports.
                if (Boolean.TRUE.equals(spec.get("placeholder"))) {
                    continue;
                }
                String childKey =
                        String.valueOf(spec.get("reportKey"));
                List<Map<String, Object>> mappings = out
                        .computeIfAbsent(childKey,
                                k -> new java.util.ArrayList<>());
                if (spec.get("parameters") instanceof List<?> params) {
                    for (Object item : params) {
                        if (item instanceof Map<?, ?> mapping) {
                            @SuppressWarnings("unchecked")
                            Map<String, Object> typed =
                                    (Map<String, Object>) mapping;
                            if (mappings.stream().noneMatch(m ->
                                    String.valueOf(m.get("key"))
                                            .equals(String.valueOf(
                                                    typed.get("key"))))) {
                                mappings.add(typed);
                            }
                        }
                    }
                }
            }
        }
    }

    /** Definition copy with the forced sample watermark. */
    private static Map<String, Object> markedSample(
            Map<String, Object> definition) {
        Map<String, Object> marked = new java.util.HashMap<>(definition);
        @SuppressWarnings("unchecked")
        Map<String, Object> page = definition.get("page")
                instanceof Map<?, ?> raw
                ? new java.util.HashMap<>((Map<String, Object>) raw)
                : new java.util.HashMap<>();
        page.put("watermark", JasperReportRenderer.SAMPLE_WATERMARK);
        marked.put("page", page);
        return marked;
    }

    /**
     * Inline JSON may only claim a stored report's key if it is that
     * report's content: otherwise a key with an empty ACL is a mask for
     * arbitrary data. A designer previewing unsaved edits is the legitimate
     * case where the two differ, so the check is skipped for designer
     * groups; the template ACL still applies to everyone.
     */
    private void enforceInlineBinding(String tenant, Set<String> groups,
            Map<String, Object> definition, String reportKey,
            boolean stored) {
        if (stored) {
            return;
        }
        ReportPolicyStore store = policyStore();
        if (store == null) {
            return;
        }
        if (groups != null && groups.stream().anyMatch(
                ReportDefinitionService.DESIGNER_GROUPS::contains)) {
            return;
        }
        boolean matchesStored = store.findPublished(tenant, reportKey)
                .or(() -> store.findDraft(tenant, reportKey))
                .map(row -> ReportContentHash.matches(definition,
                        row.contentHash()))
                .orElse(true);
        if (!matchesStored) {
            throw new RenderRefused("Nội dung định nghĩa không khớp"
                    + " bản lưu trữ của báo cáo", Kind.DENIED);
        }
    }

    private String enforceAcl(String tenant, String user,
                              Set<String> groups, String reportKey,
                              String action) {
        ReportPolicyStore store = policyStore();
        if (store == null) {
            // Robert-3 F1: ACL must never silently vanish when
            // the policy store is absent (dev/H2). Real-data
            // egress/view fails closed; only synthetic sample
            // preview (no stored/real rows) may proceed.
            if ("preview.sample".equals(action)) {
                return "unavailable";
            }
            throw new RenderRefused(
                    "Phân quyền báo cáo chưa sẵn sàng;"
                            + " không thể kiểm tra quyền truy cập",
                    Kind.DENIED);
        }
        List<ReportAclPolicy.Entry> entries =
                store.aclEntries(tenant, reportKey);
        // ACL action vocabulary: preview is the view action.
        String aclAction = "preview".equals(action)
                || "preview.sample".equals(action) ? "view" : action;
        ReportAclPolicy.Decision decision = ReportAclPolicy
                .evaluate(entries, user, groups, aclAction);
        if (decision == ReportAclPolicy.Decision.DENIED) {
            throw new RenderRefused(
                    "Không có quyền với báo cáo này", Kind.DENIED);
        }
        return decision.name().toLowerCase();
    }

    private ReportPolicyStore policyStore() {
        return directStore != null ? directStore
                : stores == null ? null : stores.getIfAvailable();
    }

    /** Ket qua mot trang Pageless (du lieu that, mode=real). */
    /** PARITY28-B one own-dataset table's Pageless feed. */
    public record TablePage(
            List<Map<String, Object>> rows, long totalCount,
            List<String> maskedFields, List<String> fieldKeys,
            Map<String, Object> totals, boolean truncated,
            String mode) {
    }

    /** T2 per-table runtime query (Pageless filter/sort for
     * one table element); grouped sort stays inside the group
     * via the resolver's mergeGroupSort. */
    public record TableQuery(String search, String sortField,
            String sortDirection) {
        boolean active() {
            return (search != null && !search.isBlank())
                    || (sortField != null && !sortField.isBlank());
        }
    }

    public record PagelessResult(
            ReportDatasetResolver.PageResult page, String contentHash,
            int version,
            Map<String, TablePage> tableRows) {
        public PagelessResult(
                ReportDatasetResolver.PageResult page,
                String contentHash, int version) {
            this(page, contentHash, version, Map.of());
        }
    }

    /**
     * Mot trang Pageless du lieu that: cung validate/parameter
     * policy/ACL/resolver nhu preview (ACL action view, dataset
     * READ theo grant trong resolver; own-decision 2026-12-28
     * QA28-F-3), audit category REPORT action pageless.rows;
     * ghi audit that bai thi khong tra dong that. Khong co duong
     * mau o day: thieu READ la 403 de frontend fallback mau co
     * nhan ro. Tai file/print/preview PDF van can EXPORT.
     */
    public PagelessResult pagelessRows(
            String tenant, String user, Set<String> groups,
            Map<String, Object> definition,
            Map<String, Object> parameters,
            ReportDatasetResolver.PageRequest request) {
        return pagelessInternal(tenant, user, groups, definition,
                parameters, request, false, null, Map.of());
    }

    /**
     * Pageless page whose ACL key is the canonical reportKey the caller
     * asked for, not the key written inside the definition JSON.
     */
    public PagelessResult pagelessRows(
            String tenant, String user, Set<String> groups,
            Map<String, Object> definition,
            Map<String, Object> parameters,
            ReportDatasetResolver.PageRequest request,
            String aclReportKey) {
        return pagelessInternal(tenant, user, groups, definition,
                parameters, request, false, aclReportKey,
                Map.of());
    }

    /** Pageless page with per-table runtime queries by element
     * key (T2): each queried table resolves its own scoped
     * feed, so filtering/sorting one table never moves the
     * others or the report-level feed. */
    public PagelessResult pagelessRows(
            String tenant, String user, Set<String> groups,
            Map<String, Object> definition,
            Map<String, Object> parameters,
            ReportDatasetResolver.PageRequest request,
            String aclReportKey,
            Map<String, TableQuery> tableQueries) {
        return pagelessInternal(tenant, user, groups, definition,
                parameters, request, false, aclReportKey,
                tableQueries == null ? Map.of() : tableQueries);
    }

    /** Trang Pageless cua ban published nap tu server theo key. */
    public PagelessResult pagelessStored(
            String tenant, String user, Set<String> groups,
            String reportKey, Map<String, Object> parameters,
            ReportDatasetResolver.PageRequest request) {
        return pagelessStored(tenant, user, groups, reportKey,
                parameters, request, Map.of());
    }

    public PagelessResult pagelessStored(
            String tenant, String user, Set<String> groups,
            String reportKey, Map<String, Object> parameters,
            ReportDatasetResolver.PageRequest request,
            Map<String, TableQuery> tableQueries) {
        long started = System.nanoTime();
        ReportPolicyStore.StoredDefinition stored;
        try {
            ReportPolicyStore store = policyStore();
            if (store == null) {
                throw new RenderRefused(
                        "Lưu trữ định nghĩa báo cáo chưa sẵn sàng",
                        Kind.ERROR);
            }
            stored = requireStored(store, tenant, reportKey);
            if (!ReportContentHash.matches(stored.definition(),
                    stored.contentHash())) {
                throw new RenderRefused(
                        "Định nghĩa báo cáo đã phát hành không "
                                + "khớp dấu vân tay nội dung",
                        Kind.ERROR);
            }
        } catch (RenderRefused refused) {
            audit(tenant, user, reportKey, "pageless.rows", null, 0,
                    0, false, false, "", List.of(), null, started,
                    refused.kind().name(), null, null, "stored",
                    null);
            throw refused;
        }
        return pagelessInternal(tenant, user, groups,
                stored.definition(), parameters, request, true,
                reportKey,
                tableQueries == null ? Map.of() : tableQueries);
    }

    private PagelessResult pagelessInternal(
            String tenant, String user, Set<String> groups,
            Map<String, Object> definition,
            Map<String, Object> parameters,
            ReportDatasetResolver.PageRequest request,
            boolean stored, String aclReportKey,
            Map<String, TableQuery> tableQueries) {
        long started = System.nanoTime();
        String reportKey = aclReportKey != null && !aclReportKey.isBlank()
                ? aclReportKey : reportKey(definition);
        String contentHash = ReportContentHash.of(definition);
        int version = ReportContentHash.versionOf(definition);
        String status = stored
                ? ReportContentHash.statusOf(definition) : "draft";
        if (!bulkhead.tryAcquire()) {
            audit(tenant, user, reportKey, "pageless.rows", null, 0,
                    0, false, false, contentHash, List.of(), null,
                    started, Kind.ERROR.name(), version, status,
                    null, null);
            throw new RenderRefused(
                    "Hệ thống đang tạo nhiều báo cáo, hãy thử lại",
                    429, Kind.ERROR);
        }
        String maskedParams = null;
        try {
            try {
                definition = ReportSharedStyleRegistry.current()
                        .expand(definition, tenant);
                ReportTenantFontRegistry.current()
                        .prepare(definition, tenant);
            } catch (IllegalArgumentException refused) {
                throw new RenderRefused(refused.getMessage(),
                        Kind.INVALID);
            }
            List<ReportValidationError> errors =
                    validator.validate(definition);
            if (!errors.isEmpty()) {
                throw new RenderRefused(
                        "Định nghĩa báo cáo không hợp lệ: "
                                + errors.get(0).message(),
                        Kind.INVALID);
            }
            Object declaredHash = definition == null ? null
                    : definition.get("contentHash");
            if (declaredHash != null && !contentHash.equals(
                    String.valueOf(declaredHash))) {
                throw new RenderRefused(
                        "Định nghĩa báo cáo không khớp dấu vân tay "
                                + "nội dung", Kind.INVALID);
            }
            ReportParameterPolicy.Bound bound;
            try {
                bound = ReportParameterPolicy.bind(definition,
                        parameters);
            } catch (ReportParameterPolicy.InvalidParameter e) {
                throw new RenderRefused(e.getMessage(),
                        Kind.INVALID);
            }
            maskedParams = bound.maskedForAudit();
            enforceInlineBinding(tenant, groups, definition, reportKey,
                    stored);
            String acl = enforceAcl(tenant, user, groups,
                    reportKey, "view");
            ActorContext actor = new ActorContext(tenant, user,
                    groups, ActorContext.Source.UI);
            ReportDatasetResolver.PageResult page =
                    resolver.resolvePage(actor, definition,
                            bound.values(), bound.filters(), request);
            // PARITY28-B: own-dataset tables feed Pageless from
            // their own source under the same READ gate.
            Map<String, TablePage> tableRows =
                    new java.util.LinkedHashMap<>();
            int queriedTables = 0;
            for (Map<String, Object> table
                    : ReportTableSemantics.tables(definition)) {
                TableQuery query = tableQueries.get(
                        String.valueOf(table.get("key")));
                boolean queried = query != null && query.active();
                if (!ReportTableSemantics.hasOwnDataset(table)
                        && !queried) {
                    continue;
                }
                if (queried && ++queriedTables > 16) {
                    throw new RenderRefused(
                            "Quá nhiều bảng lọc cùng lúc",
                            Kind.INVALID);
                }
                Map<String, Object> scoped =
                        ReportTableSemantics.scopedDefinition(
                                definition, table);
                ReportDatasetResolver.PageResult tablePage =
                        resolver.resolvePage(actor, scoped,
                                bound.values(), bound.filters(),
                                new ReportDatasetResolver
                                        .PageRequest(null, 200,
                                                queried
                                                        ? query.search()
                                                        : null,
                                                List.of(),
                                                queried
                                                        ? query.sortField()
                                                        : null,
                                                queried
                                                        ? query.sortDirection()
                                                        : null,
                                                true));
                tableRows.put(String.valueOf(table.get("key")),
                        new TablePage(tablePage.rows(),
                                tablePage.totalCount(),
                                tablePage.maskedFields(),
                                tablePage.fieldKeys(),
                                tablePage.totals(),
                                tablePage.totalCount()
                                        > tablePage.rows().size(),
                                tablePage.mode()));
            }
            Long auditId = audit(tenant, user, reportKey,
                    "pageless.rows", null, page.rows().size(),
                    page.totalCount(), page.totalsTruncated(),
                    false, contentHash, page.maskedFields(),
                    maskedParams, started, "SUCCESS", version,
                    status, page.mode(), "acl=" + acl);
            if (auditId == null) {
                throw new RenderRefused(
                        "Không ghi được nhật ký kiểm toán, "
                                + "dữ liệu chưa được trả", Kind.ERROR);
            }
            return new PagelessResult(page, contentHash, version,
                    tableRows);
        } catch (RenderRefused refused) {
            if (refused.kind() != Kind.ERROR
                    || maskedParams != null) {
                audit(tenant, user, reportKey, "pageless.rows",
                        null, 0, 0, false, false, contentHash,
                        List.of(), maskedParams, started,
                        refused.kind().name(), version, status,
                        null, null);
            }
            throw refused;
        } catch (ReportDatasetResolver.Refused refused) {
            Kind kind = refused.status() == 403
                    || refused.status() == 404 ? Kind.DENIED
                    : refused.status() >= 500 ? Kind.ERROR
                    : Kind.INVALID;
            audit(tenant, user, reportKey, "pageless.rows", null, 0,
                    0, false, false, contentHash, List.of(),
                    maskedParams, started, kind.name(), version,
                    status, null, null);
            throw new RenderRefused(refused.getMessage(),
                    refused.status(), kind);
        } catch (Exception e) {
            LOG.warn("Pageless feed failed tenant={} report={}: {}",
                    tenant, reportKey, e.getMessage());
            audit(tenant, user, reportKey, "pageless.rows", null, 0,
                    0, false, false, contentHash, List.of(),
                    maskedParams, started, Kind.ERROR.name(),
                    version, status, null, null);
            throw new RenderRefused("Không đọc được dữ liệu báo cáo",
                    Kind.ERROR);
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
                    false, false, "", List.of(), null, started,
                    "SUCCESS", null, null, null, null);
            return catalog;
        } catch (ReportDatasetResolver.Refused refused) {
            Kind kind = refused.status() == 403
                    || refused.status() == 404 ? Kind.DENIED
                    : Kind.INVALID;
            audit(tenant, user, sourceKey, "datasets", null, 0, 0,
                    false, false, "", List.of(), null, started,
                    kind.name(), null, null, null, null);
            throw new RenderRefused(refused.getMessage(),
                    refused.status(), kind);
        }
    }

    /** Validate definition, tra loi (rong = hop le). */
    public List<ReportValidationError> validate(
            String tenant, String user,
            Map<String, Object> definition) {
        long started = System.nanoTime();
        List<ReportValidationError> errors;
        try {
            Map<String, Object> expanded =
                    ReportSharedStyleRegistry.current()
                            .expand(definition, tenant);
            // Font refs resolve-check only; validation runs on
            // the authored tenant: references, not internal names.
            ReportTenantFontRegistry.current()
                    .prepare(expanded, tenant);
            errors = validator.validate(expanded);
        } catch (IllegalArgumentException refused) {
            errors = List.of(new ReportValidationError(
                    "REPORT_SHARED_ASSET_REF", "$.styles",
                    refused.getMessage()));
        }
        audit(tenant, user, reportKey(definition), "validate", null,
                errors.size(), errors.size(), false, false,
                ReportContentHash.of(definition), List.of(), null,
                started,
                errors.isEmpty() ? "SUCCESS" : Kind.INVALID.name(),
                ReportContentHash.versionOf(definition), "draft",
                null, null);
        return errors;
    }

    /** Non-blocking S12 findings for a definition as authored
     *  (mixed/deprecated table engine): the validate endpoint
     *  returns them beside errors so the designer can show the
     *  override before save. Computed pre-migration, where a
     *  MERGE_ROWS override of an authored NATIVE/DYNAMICJASPER
     *  engine is still visible. */
    public List<ReportValidationError> validateWarnings(
            Map<String, Object> definition) {
        return validator.warnings(definition);
    }

    /**
     * Audit a JRXML design-file export/import (QA5-02): category
     * REPORT, action report.jrxml.export / report.jrxml.import,
     * hash + engine + findings count in detail, never the file or
     * definition body. Returns false when the audit write failed;
     * callers fail closed (no file out, no definition in).
     */
    public boolean auditJrxml(String tenant, String user,
                              String reportKey, String action,
                              String contentHash, String engine,
                              int findingsCount, String outcome) {
        long started = System.nanoTime();
        Long id = audit(tenant, user,
                reportKey == null || reportKey.isBlank()
                        ? "report" : reportKey,
                action, null, findingsCount, findingsCount,
                false, false, contentHash, List.of(), null, started,
                outcome, null, "jrxml", engine,
                "findings=" + findingsCount
                        + " engine=" + token(engine));
        return id != null;
    }

    private String reportKey(Map<String, Object> definition) {
        Object key = definition == null ? null
                : definition.get("key");
        String text = key == null ? "report" : String.valueOf(key);
        return text.length() > 128 ? text.substring(0, 128) : text;
    }

    /** Audit token for a page-limit refusal: reason + numbers. */
    private static String pageLimitAudit(
            JasperReportRenderer.PageLimitExceeded limit) {
        return "reason=page-limit"
                + " estimatedPages=" + limit.estimatedPages()
                + " maxPages=" + limit.maxPages()
                + " limitRows=" + limit.rowCount();
    }

    /**
     * Audit category REPORT (taxonomy rieng, khong normalize thanh
     * CONFIG), outcome SUCCESS/DENIED/INVALID/ERROR. Tra id audit
     * hoac null khi ghi that bai.
     */
    private Long audit(String tenant, String user, String reportKey,
                       String action,
                       JasperReportRenderer.Format format,
                       int rowCount, long totalCount,
                       boolean truncated, boolean sample,
                       String definitionHash,
                       List<String> maskedFields,
                       String maskedParams,
                       long startedNanos, String outcome,
                       Integer version, String status, String mode,
                       String extra) {
        long durationMs =
                (System.nanoTime() - startedNanos) / 1_000_000;
        String detail = "format=" + format
                + " rows=" + rowCount
                + " total=" + totalCount
                + " truncated=" + truncated
                + " sample=" + sample
                + " definitionHash=" + definitionHash
                + " hash=" + token(definitionHash)
                + " version=" + (version == null ? "-" : version)
                + " status=" + token(status)
                + " mode=" + token(mode)
                + " maskedFields=" + maskedFields
                + " parameters=" + (maskedParams == null
                        || maskedParams.isBlank() ? "-"
                        : maskedParams)
                + (extra == null ? "" : " " + extra)
                + " durationMs=" + durationMs;
        try {
            // Report audit commits before bytes/rows are returned
            // and never joins a caller transaction: a rollback
            // after the client received the data must not erase
            // the audit row, and holding the chain-head lock in a
            // caller transaction would self-deadlock the following
            // denied/error write (QA security 2026-12-25).
            return auditTrail.recordNow(AuditTrail.AuditEvent
                    .user(tenant, "REPORT", "report." + action, user,
                            "report", token(reportKey), outcome,
                            detail)
                    .withContext(AuditTrail.Context
                            .of("report", "report-designer")
                            .withSensitive(true)));
        } catch (RuntimeException e) {
            LOG.warn("Report audit write failed action={} "
                    + "tenant={} report={}: {}", action, tenant,
                    reportKey, e.getMessage());
            return null;
        }
    }

    /** Audit detail tokens: no spaces or separators from clients. */
    private static String token(String value) {
        return value == null || value.isBlank() ? "-"
                : value.replaceAll("[^A-Za-z0-9._:\\-]", "_");
    }
}
