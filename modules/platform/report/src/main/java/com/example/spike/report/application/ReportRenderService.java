package com.example.spike.report.application;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import com.example.spike.audit.api.AuditTrail;
import com.example.spike.recordmodel.api.FieldDef;
import com.example.spike.recordmodel.api.FieldSensitivity;
import com.example.spike.recordstore.api.ActorContext;
import com.example.spike.recordstore.api.RecordPage;
import com.example.spike.recordstore.api.RecordQuery;
import com.example.spike.recordstore.api.RecordStore;
import com.example.spike.recordstore.api.RecordStoreException;
import com.example.spike.recordstore.api.RecordView;
import com.example.spike.report.domain.ReportAclPolicy;
import com.example.spike.report.domain.ReportContentHash;
import com.example.spike.report.domain.ReportDefinitionValidator;
import com.example.spike.report.domain.ReportParameterPolicy;

/**
 * Server-side render path for the report designer. Policy
 * (ADR docs/report-designer/ADR-preview-dataset-policy.md):
 *
 * <ul>
 *   <li>Rows are only ever resolved on the server under the
 *       caller's tenant/RBAC/ABAC; client-supplied rows are never
 *       accepted and a definition names a registered source.</li>
 *   <li>Real data leaves the system only through the dataset
 *       resolver with an explicit EXPORT grant on the source —
 *       that includes preview: without EXPORT, preview renders
 *       synthetic sample rows (no dataset query at all), with
 *       EXPORT it renders real rows capped at
 *       {@value #PREVIEW_MAX_ROWS}. Print/export always require
 *       EXPORT. Row-cap overflow is an explicit refusal, never a
 *       silent cut.</li>
 *   <li>Sensitive/tainted fields are derived from the record type
 *       on the server and masked before the renderer; a declared
 *       field absent from the caller's server schema (hidden,
 *       sensitive-removed, nonexistent) is masked too, and
 *       filter/sort on a masked field is refused (oracle).</li>
 *   <li>Parameters are allowlisted, typed, cannot override system
 *       or identity names, and filter bindings become typed
 *       comparisons in the dataset query.</li>
 *   <li>Per-report ACL comes from the server store, never from
 *       the client definition. Audit binds report key, version,
 *       status, content hash, mode, row count and masked
 *       parameters, with outcome SUCCESS/DENIED/INVALID/ERROR;
 *       a real-data render whose audit write fails is refused
 *       instead of returning unaudited bytes.</li>
 * </ul>
 */
@Service
public class ReportRenderService {

    private static final org.slf4j.Logger LOG =
            org.slf4j.LoggerFactory.getLogger(
                    ReportRenderService.class);

    /** Why a render was refused; also the audit outcome. */
    public enum Kind {
        DENIED, INVALID, ERROR
    }

    /** Render refused with a user-facing reason. */
    public static final class RenderRefused extends RuntimeException {
        private final Kind kind;

        public RenderRefused(String message) {
            this(message, Kind.INVALID);
        }

        public RenderRefused(String message, Kind kind) {
            super(message);
            this.kind = kind;
        }

        public Kind kind() {
            return kind;
        }
    }

    /**
     * @param mode {@code real} or {@code sample} (preview without
     *             EXPORT); rowCount counts real rows only
     */
    public record RenderResult(byte[] bytes, int rowCount,
                               JasperReportRenderer.Format format,
                               String mode, int version,
                               String contentHash) {
    }

    static final int TENANT_MAX_ROWS = 10_000;
    static final int PREVIEW_MAX_ROWS = 500;
    static final int SAMPLE_ROWS = 20;
    static final int MAX_OUTPUT_BYTES = 20 * 1024 * 1024;

    private final RecordStore recordStore;
    private final AuditTrail auditTrail;
    private final ObjectProvider<ReportPolicyStore> stores;
    private final ReportPolicyStore directStore;
    private final JasperReportRenderer renderer =
            new JasperReportRenderer();

    @Autowired
    public ReportRenderService(
            RecordStore recordStore, AuditTrail auditTrail,
            ObjectProvider<ReportPolicyStore> stores) {
        this.recordStore = recordStore;
        this.auditTrail = auditTrail;
        this.stores = stores;
        this.directStore = null;
    }

    /** Test constructor without a policy store (no ACL). */
    public ReportRenderService(RecordStore recordStore,
                               AuditTrail auditTrail) {
        this(recordStore, auditTrail, (ReportPolicyStore) null);
    }

    /** Test constructor with a direct policy store. */
    public ReportRenderService(RecordStore recordStore,
                               AuditTrail auditTrail,
                               ReportPolicyStore store) {
        this.recordStore = recordStore;
        this.auditTrail = auditTrail;
        this.stores = null;
        this.directStore = store;
    }

    /** Inline definition render (designer draft path). */
    public RenderResult render(String tenant, String user,
                               Set<String> groups,
                               Map<String, Object> definition,
                               Map<String, Object> parameters,
                               JasperReportRenderer.Format format,
                               String action) {
        return renderInternal(tenant, user, groups, definition,
                parameters, format, action, false);
    }

    /**
     * Published definition render by key: the definition is loaded
     * from the server store under the caller's tenant and its
     * content hash verified before use. A missing key and another
     * tenant's key refuse identically.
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
            stored = store.findPublished(tenant, reportKey)
                    .orElseThrow(() -> new RenderRefused(
                            "Không tìm thấy báo cáo đã phát hành",
                            Kind.DENIED));
            if (!ReportContentHash.matches(stored.definition(),
                    stored.contentHash())) {
                throw new RenderRefused(
                        "Định nghĩa báo cáo đã phát hành không "
                                + "khớp dấu vân tay nội dung",
                        Kind.ERROR);
            }
        } catch (RenderRefused refused) {
            audit(tenant, user, reportKey, action, format, 0,
                    started, refused.kind().name(), null, null,
                    "stored", null, null);
            throw refused;
        }
        return renderInternal(tenant, user, groups,
                stored.definition(), parameters, format, action,
                true);
    }

    private RenderResult renderInternal(
            String tenant, String user, Set<String> groups,
            Map<String, Object> definition,
            Map<String, Object> parameters,
            JasperReportRenderer.Format format, String action,
            boolean stored) {
        long started = System.nanoTime();
        String reportKey = definition == null ? "report"
                : String.valueOf(
                        definition.getOrDefault("key", "report"));
        String contentHash = ReportContentHash.of(definition);
        int version = ReportContentHash.versionOf(definition);
        // An inline definition claiming "published" is untrusted:
        // only a store-loaded definition carries that status.
        String status = stored
                ? ReportContentHash.statusOf(definition) : "draft";
        String maskedParams = null;
        String mode = null;
        try {
            var errors = new ReportDefinitionValidator()
                    .validate(definition);
            if (!errors.isEmpty()) {
                throw new RenderRefused(
                        "Định nghĩa báo cáo không hợp lệ: "
                                + errors, Kind.INVALID);
            }
            Object declaredHash = definition.get("contentHash");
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
            String acl = enforceAcl(tenant, user, groups,
                    reportKey, action);
            ResolvedRows resolved = resolveRows(tenant, user,
                    groups, definition, bound, action);
            mode = resolved.mode();
            byte[] bytes = renderer.render(definition,
                    resolved.rows(), bound.values(), format);
            if (bytes.length > MAX_OUTPUT_BYTES) {
                throw new RenderRefused(
                        "Báo cáo vượt giới hạn dung lượng xuất",
                        Kind.INVALID);
            }
            Long auditId = audit(tenant, user, reportKey, action,
                    format, resolved.realRowCount(), started,
                    "SUCCESS", version, status, mode, contentHash,
                    maskedParams + " acl=" + acl);
            if ("real".equals(mode) && auditId == null) {
                throw new RenderRefused(
                        "Không ghi được nhật ký kiểm toán, "
                                + "báo cáo chưa được xuất",
                        Kind.ERROR);
            }
            return new RenderResult(bytes, resolved.realRowCount(),
                    format, mode, version, contentHash);
        } catch (RenderRefused refused) {
            LOG.warn("Report render refused action={} tenant={} "
                    + "report={} kind={}: {}", action, tenant,
                    reportKey, refused.kind(),
                    refused.getMessage());
            if (refused.kind() != Kind.ERROR
                    || maskedParams != null) {
                audit(tenant, user, reportKey, action, format, 0,
                        started, refused.kind().name(), version,
                        status, mode, contentHash, maskedParams);
            }
            throw refused;
        } catch (JasperReportRenderer.InvalidDefinition invalid) {
            audit(tenant, user, reportKey, action, format, 0,
                    started, Kind.INVALID.name(), version, status,
                    mode, contentHash, maskedParams);
            throw new RenderRefused(invalid.getMessage(),
                    Kind.INVALID);
        } catch (RecordStoreException denied) {
            // Uniform refusal: missing, cross-tenant and
            // no-permission sources are indistinguishable.
            audit(tenant, user, reportKey, action, format, 0,
                    started, Kind.DENIED.name(), version, status,
                    mode, contentHash, maskedParams);
            throw new RenderRefused(
                    "Nguồn dữ liệu báo cáo không khả dụng",
                    Kind.DENIED);
        } catch (Exception e) {
            LOG.warn("Report render failed action={} tenant={} "
                    + "report={}: {}", action, tenant, reportKey,
                    e.getMessage());
            audit(tenant, user, reportKey, action, format, 0,
                    started, Kind.ERROR.name(), version, status,
                    mode, contentHash, maskedParams);
            throw new RenderRefused("Không tạo được báo cáo",
                    Kind.ERROR);
        }
    }

    private String enforceAcl(String tenant, String user,
                              Set<String> groups, String reportKey,
                              String action) {
        ReportPolicyStore store = policyStore();
        if (store == null) {
            return "unavailable";
        }
        List<ReportAclPolicy.Entry> entries =
                store.aclEntries(tenant, reportKey);
        // ACL action vocabulary: preview is the view action.
        String aclAction = "preview".equals(action) ? "view"
                : action;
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

    private record ResolvedRows(List<Map<String, Object>> rows,
                                int realRowCount, String mode) {
    }

    @SuppressWarnings("unchecked")
    private ResolvedRows resolveRows(
            String tenant, String user, Set<String> groups,
            Map<String, Object> definition,
            ReportParameterPolicy.Bound bound, String action) {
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
            throw new RenderRefused("Giới hạn dòng không hợp lệ",
                    Kind.INVALID);
        }
        if (!"RECORD_TYPE".equals(sourceType)) {
            // Explicit refusal, never a silent fallback: no other
            // source has a server resolver with tenant/RBAC/ABAC,
            // field masking and an EXPORT operation yet
            // (GRID_VIEW has no server registry, SAVED_QUERY
            // execution is allowlisted to the page module and
            // returns unmasked page data, DATA_OBJECT carries no
            // sensitive-field metadata or EXPORT grant).
            throw new RenderRefused("Nguồn dữ liệu " + sourceType
                    + " chưa được nối an toàn; hiện hỗ trợ "
                    + "Loại bản ghi", Kind.DENIED);
        }
        ActorContext actor = new ActorContext(
                tenant, user, groups, ActorContext.Source.UI);
        boolean exportGranted = recordStore
                .myOperations(actor, sourceKey).contains("EXPORT");
        if (!exportGranted) {
            if ("preview".equals(action)) {
                return new ResolvedRows(sampleRows(fields), 0,
                        "sample");
            }
            throw new RenderRefused(
                    "Không có quyền xuất dữ liệu nguồn báo cáo",
                    Kind.DENIED);
        }
        int cap = "preview".equals(action)
                ? Math.min(maxRows, PREVIEW_MAX_ROWS)
                : Math.min(maxRows, TENANT_MAX_ROWS);

        // Sensitive is derived from the record type on the server,
        // never trusted from the client-supplied definition flag.
        // The server schema already omits fields the caller may
        // not uniformly read, so absence also means masked.
        var serverDefinition = recordStore.definition(actor,
                sourceKey);
        if (serverDefinition.isEmpty()) {
            throw new RenderRefused(
                    "Nguồn dữ liệu báo cáo không khả dụng",
                    Kind.DENIED);
        }
        List<FieldDef> serverFields = serverDefinition.get()
                .fields();
        Map<String, FieldDef> byName = new LinkedHashMap<>();
        for (FieldDef field : serverFields) {
            byName.put(field.name(), field);
        }
        Set<String> tainted = FieldSensitivity
                .taintedFieldNames(serverFields);
        Set<String> maskedKeys = new LinkedHashSet<>();
        for (Map<String, Object> field : fields) {
            String key = String.valueOf(field.get("key"));
            FieldDef server = byName.get(key);
            if (server == null || server.sensitive()
                    || tainted.contains(key)
                    || Boolean.TRUE.equals(field.get("sensitive"))
                    || computedReadsAbsent(server, byName)) {
                maskedKeys.add(key);
            }
        }

        RecordQuery.FilterNode filter = filterNode(bound, fields,
                maskedKeys);
        List<RecordQuery.SortKey> sort = sortKeys(dataset, fields,
                maskedKeys);
        RecordPage page = recordStore.query(actor, sourceKey,
                new RecordQuery(filter, sort, null, cap, 0));
        if (page.totalCount() > cap) {
            throw new RenderRefused("Dữ liệu vượt giới hạn "
                    + cap + " dòng của báo cáo; hãy thu hẹp "
                    + "bộ lọc", Kind.INVALID);
        }
        List<Map<String, Object>> rows = new ArrayList<>();
        for (RecordView view : page.items()) {
            Map<String, Object> row = new LinkedHashMap<>();
            for (Map<String, Object> field : fields) {
                String key = String.valueOf(field.get("key"));
                row.put(key, maskedKeys.contains(key) ? null
                        : coerceValue(field, view.data().get(key)));
            }
            rows.add(row);
        }
        if (rows.isEmpty()) {
            // Layout rendering with no data yet: one blank row so
            // bands render; the reported row count stays real.
            Map<String, Object> blank = new LinkedHashMap<>();
            for (Map<String, Object> field : fields) {
                blank.put(String.valueOf(field.get("key")), null);
            }
            rows.add(blank);
        }
        return new ResolvedRows(rows, (int) page.totalCount(),
                "real");
    }

    /**
     * A computed field reading a field absent from the caller's
     * schema cannot be proven clean (its source may be sensitive
     * and filtered out), so it is masked fail-closed.
     */
    private static boolean computedReadsAbsent(
            FieldDef server, Map<String, FieldDef> byName) {
        if (server == null || !server.computed()) {
            return false;
        }
        String source = server.computedExpression().source()
                .replaceAll("'[^']*'|\"[^\"]*\"", "''");
        // $-context reads ($target.*, $input.*) leave this schema:
        // unprovable here, mask. $now is the only benign one.
        if (source.replace("$now", "").contains("$")) {
            return true;
        }
        java.util.regex.Matcher matcher = java.util.regex.Pattern
                .compile("[A-Za-z_][A-Za-z0-9_]*").matcher(source);
        while (matcher.find()) {
            String token = matcher.group();
            int after = matcher.end();
            while (after < source.length()
                    && Character.isWhitespace(source.charAt(after))) {
                after++;
            }
            boolean functionCall = after < source.length()
                    && source.charAt(after) == '(';
            if (!functionCall && !byName.containsKey(token)
                    && !Set.of("true", "false", "null")
                            .contains(token)) {
                return true;
            }
        }
        return false;
    }

    private static RecordQuery.FilterNode filterNode(
            ReportParameterPolicy.Bound bound,
            List<Map<String, Object>> fields,
            Set<String> maskedKeys) {
        Set<String> declared = new LinkedHashSet<>();
        for (Map<String, Object> field : fields) {
            declared.add(String.valueOf(field.get("key")));
        }
        List<RecordQuery.FilterNode> nodes = new ArrayList<>();
        for (ReportParameterPolicy.FilterBinding binding
                : bound.filters()) {
            if (!declared.contains(binding.field())
                    || maskedKeys.contains(binding.field())) {
                // Filtering on a hidden/sensitive field is a
                // probing oracle even when output is masked.
                throw new RenderRefused(
                        "Trường lọc không khả dụng cho báo cáo",
                        Kind.DENIED);
            }
            nodes.add(new RecordQuery.FilterNode.Comparison(
                    binding.field(),
                    RecordQuery.FilterOp.valueOf(binding.op()),
                    binding.value()));
        }
        if (nodes.isEmpty()) {
            return null;
        }
        return nodes.size() == 1 ? nodes.get(0)
                : new RecordQuery.FilterNode.And(nodes);
    }

    @SuppressWarnings("unchecked")
    private static List<RecordQuery.SortKey> sortKeys(
            Map<String, Object> dataset,
            List<Map<String, Object>> fields,
            Set<String> maskedKeys) {
        Set<String> declared = new LinkedHashSet<>();
        for (Map<String, Object> field : fields) {
            declared.add(String.valueOf(field.get("key")));
        }
        List<RecordQuery.SortKey> sort = new ArrayList<>();
        if (dataset.get("sort") instanceof List<?> list) {
            for (Object item : list) {
                if (item instanceof Map<?, ?> entry) {
                    String field = String.valueOf(
                            entry.get("field"));
                    if (!declared.contains(field)
                            || maskedKeys.contains(field)) {
                        // Sort order on a masked field leaks its
                        // ranking; refuse like a filter oracle.
                        throw new RenderRefused(
                                "Trường sắp xếp không khả dụng "
                                        + "cho báo cáo",
                                Kind.DENIED);
                    }
                    sort.add(new RecordQuery.SortKey(field,
                            !"DESC".equals(
                                    entry.get("direction"))));
                }
            }
        }
        return sort;
    }

    /** Synthetic preview rows: layout only, never real data. */
    private static List<Map<String, Object>> sampleRows(
            List<Map<String, Object>> fields) {
        List<Map<String, Object>> rows = new ArrayList<>();
        for (int i = 0; i < SAMPLE_ROWS; i++) {
            Map<String, Object> row = new LinkedHashMap<>();
            for (Map<String, Object> field : fields) {
                String key = String.valueOf(field.get("key"));
                if (Boolean.TRUE.equals(field.get("sensitive"))) {
                    row.put(key, null);
                    continue;
                }
                row.put(key, switch (String.valueOf(
                        field.get("type"))) {
                    case "NUMBER", "MONEY" -> BigDecimal
                            .valueOf((i + 1) * 1000L);
                    case "BOOLEAN" -> i % 2 == 0;
                    case "DATE" -> LocalDate.of(2026, 1, 1)
                            .plusDays(i);
                    case "DATETIME" -> LocalDateTime.of(
                            2026, 1, 1, 9, 0).plusDays(i);
                    case "IMAGE_REF" -> null;
                    default -> "Dữ liệu mẫu " + (i + 1);
                });
            }
            rows.add(row);
        }
        return rows;
    }

    /**
     * Record store keeps decimals as strings for exactness; Jasper
     * fields are typed (BigDecimal/LocalDate/LocalDateTime), so
     * coerce by the declared dataset type. Unparseable values are
     * refused, not silently nulled.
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
                case "DATE" -> raw instanceof LocalDate date
                        ? date : LocalDate.parse(
                                String.valueOf(raw).trim()
                                        .substring(0, 10));
                case "DATETIME" -> raw instanceof LocalDateTime time
                        ? time : LocalDateTime.parse(
                                String.valueOf(raw).trim()
                                        .replace(" ", "T"));
                case "BOOLEAN" -> raw instanceof Boolean bool ? bool
                        : Boolean.valueOf(String.valueOf(raw).trim());
                default -> String.valueOf(raw);
            };
        } catch (RuntimeException e) {
            throw new RenderRefused("Giá trị trường "
                    + field.get("key") + " không đúng định dạng "
                    + type, Kind.INVALID);
        }
    }

    private Long audit(String tenant, String user, String reportKey,
                       String action,
                       JasperReportRenderer.Format format,
                       int rowCount, long startedNanos,
                       String outcome, Integer version,
                       String status, String mode,
                       String contentHash, String maskedParams) {
        long durationMs = (System.nanoTime() - startedNanos)
                / 1_000_000;
        String detail = "format=" + format + " rows=" + rowCount
                + " durationMs=" + durationMs
                + " version=" + (version == null ? "-" : version)
                + " status=" + token(status)
                + " mode=" + token(mode)
                + " hash=" + token(contentHash)
                + " params=" + (maskedParams == null
                        || maskedParams.isBlank() ? "-"
                        : maskedParams);
        try {
            return auditTrail.record(AuditTrail.AuditEvent
                    .user(tenant, "report", "report." + action, user,
                            "report", token(reportKey), outcome,
                            detail)
                    .withContext(AuditTrail.Context
                            .of("design", "report-designer")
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
        return value == null ? "-"
                : value.replaceAll("[^A-Za-z0-9._:\\-]", "_");
    }
}
