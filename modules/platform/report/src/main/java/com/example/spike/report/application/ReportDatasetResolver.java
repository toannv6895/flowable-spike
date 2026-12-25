package com.example.spike.report.application;

import java.math.BigDecimal;
import java.math.MathContext;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import com.example.spike.report.domain.ReportParameterPolicy;

import com.example.spike.recordmodel.api.FieldDef;
import com.example.spike.recordmodel.api.FieldKind;
import com.example.spike.recordmodel.api.FieldSensitivity;
import com.example.spike.recordmodel.api.RecordTypeDefinition;
import com.example.spike.recordstore.api.ActorContext;
import com.example.spike.recordstore.api.CompiledAccess;
import com.example.spike.recordstore.api.DataAccessGate;
import com.example.spike.recordstore.api.Operation;
import com.example.spike.recordstore.api.RecordPage;
import com.example.spike.recordstore.api.RecordQuery;
import com.example.spike.recordstore.api.RecordStore;
import com.example.spike.recordstore.api.RecordStoreException;
import com.example.spike.recordstore.api.RecordView;

/**
 * Dataset resolver phia server cho Bao cao. Thu tu fail-closed:
 * validate (o service) -> catalog theo tenant -> cat field ngoai
 * dataset.fields -> masking theo catalog/RBAC/ABAC -> ep kieu ->
 * cap dong -> render -> audit (o service). Template chi neu khoa
 * nguon da dang ky; khong SQL/URL/credential. Nguon that hien tai:
 * RECORD_TYPE (core generic/recordstore). GRID_VIEW/SAVED_QUERY/
 * DATA_OBJECT bi tu choi tuong minh cho toi khi co resolver rieng.
 *
 * <p>Masking: field sensitive/taint trong catalog, field khai
 * sensitive trong definition, field ngoai catalog actor thay duoc
 * va field ABAC khong doc duoc deu thanh null truoc renderer (ke
 * ca admin o duong bao cao). Sort/filter tren field bi mask bi tu
 * choi (oracle qua thu tu/loc). Du lieu that (preview/print/
 * export) can thao tac EXPORT cua DataAccessGate; preview khong
 * EXPORT thi render dong mau tong hop, khong truy van dataset.
 * RecordStore.query van
 * ap predicate hang + masking tung hang cua READ o DB.
 */
public final class ReportDatasetResolver {

    /** Tu choi resolve; status HTTP goi y cho controller. */
    public static final class Refused extends RuntimeException {
        private final int status;

        public Refused(String message) {
            this(message, 400);
        }

        public Refused(String message, int status) {
            super(message);
            this.status = status;
        }

        public int status() {
            return status;
        }
    }

    public record CatalogField(String key, String label, String type,
                               boolean sensitive, boolean masked) {
    }

    public record Catalog(String sourceType, String sourceKey,
                          List<CatalogField> fields) {
    }

    /** mode: real (du lieu that) hoac sample (mau tong hop/client). */
    public record Resolved(List<Map<String, Object>> rows,
                           long totalCount, boolean truncated,
                           List<String> maskedFields,
                           List<String> fieldKeys, String mode) {
    }

    private record DatasetField(String key, String type,
                                boolean declaredSensitive) {
    }

    /** Loc runtime tu Pageless (client chi neu field/op/value). */
    public record RuntimeFilter(String field, String op,
                                Object value) {
    }

    /**
     * Yeu cau mot trang Pageless: cursor keyset mo (null = trang
     * dau), pageSize bi kep 1..200 (tran query cua recordstore),
     * search/filter/sort runtime deu qua cung cong masking nhu
     * export. includeTotals chi can o trang dau / khi doi loc.
     */
    public record PageRequest(String cursor, int pageSize,
                              String search,
                              List<RuntimeFilter> filters,
                              String sortField, String sortDirection,
                              boolean includeTotals) {
    }

    /**
     * Mot trang du lieu that. totals theo khoa cot bang (footer
     * expression trong definition), tinh tren toan tap da loc chu
     * khong chi trang hien tai; totalsTruncated=true khi tap vuot
     * tran quet (gia tri tong luc do la null, khong tra tong sai
     * mot phan). Cot tong tren truong bi che: null.
     */
    public record PageResult(List<Map<String, Object>> rows,
                             String nextCursor, long totalCount,
                             List<String> maskedFields,
                             List<String> fieldKeys,
                             Map<String, Object> totals,
                             boolean totalsTruncated, String mode) {
    }

    private static final Pattern SOURCE_KEY =
            Pattern.compile("^[A-Za-z][A-Za-z0-9_-]{0,127}$");
    private static final Pattern FIELD_KEY =
            Pattern.compile("^[A-Za-z][A-Za-z0-9_]{0,63}$");
    private static final int MAX_FIELDS = 200;
    private static final int MAX_FILTERS = 20;
    private static final int MAX_RUNTIME_FILTERS = 10;
    private static final int MAX_PAGE_SIZE = 200;
    /**
     * Tran quet tinh tong footer: bang tran tenant cua export
     * (10.000) de tong Pageless doi chieu duoc voi PDF/XLSX.
     * Tap lon hon: totalsTruncated, cho aggregate pushdown sau.
     */
    static final int TOTALS_SCAN_CAP = 10_000;
    /**
     * Tran tong tap Pageless: khop tran contract dataset
     * (maxRows <= 100_000). Cuon het tap tuong duong xuat, nen
     * tap lon hon phai thu hep bo loc thay vi doc vo han theo
     * trang; export van giu tran tenant rieng 10_000.
     */
    static final int PAGELESS_MAX_ROWS = 100_000;
    private static final Set<String> SYSTEM_SORT_FIELDS = Set.of(
            "createdAt", "updatedAt", "status", "businessKey",
            "externalId", "lineNo");
    private static final Set<String> RUNTIME_OPS = Set.of(
            "EQ", "NE", "LT", "LTE", "GT", "GTE", "CONTAINS",
            "STARTS_WITH");
    private static final int MAX_STRING = 10_000;
    private static final Map<String, String> SYSTEM_FIELDS = Map.of(
            "id", "STRING", "status", "STRING",
            "businessKey", "STRING", "externalId", "STRING",
            "createdBy", "STRING", "updatedBy", "STRING",
            "createdAt", "DATETIME", "updatedAt", "DATETIME",
            "rowVersion", "NUMBER", "lineNo", "NUMBER");

    private final RecordStore recordStore;
    private final DataAccessGate gate;

    public ReportDatasetResolver(RecordStore recordStore,
                                 DataAccessGate gate) {
        this.recordStore = recordStore;
        this.gate = gate;
    }

    /** Catalog field actor thay duoc cho designer chon nguon. */
    public Catalog catalog(ActorContext actor, String sourceType,
                           String sourceKey) {
        RecordTypeDefinition definition = catalogDefinition(
                actor, sourceType, sourceKey);
        CompiledAccess compiled = authorize(actor, definition,
                sourceKey, Operation.READ);
        Set<String> tainted = FieldSensitivity.taintedFieldNames(
                definition.safeFields());
        List<CatalogField> fields = new ArrayList<>();
        for (FieldDef field : definition.safeFields()) {
            if (field.effectiveKind() == FieldKind.CHILD_COLLECTION
                    || field.effectiveKind() == FieldKind.RELATION) {
                continue;
            }
            boolean sensitive = field.sensitive()
                    || tainted.contains(field.name());
            boolean readable = compiled == null
                    || compiled.readableFieldsUniform()
                            .contains(field.name())
                    || compiled.partialFields().contains(field.name());
            if (!readable) {
                continue;
            }
            fields.add(new CatalogField(field.name(),
                    label(field), reportType(field.typeRef()),
                    sensitive, sensitive));
        }
        SYSTEM_FIELDS.forEach((key, type) -> fields.add(
                new CatalogField(key, key, type, false, false)));
        return new Catalog("RECORD_TYPE", sourceKey,
                List.copyOf(fields));
    }

    /**
     * Resolve du lieu that. {@code cap} la tran dong cua hanh dong
     * (preview 500, print/export tran tenant); vuot tran la loi,
     * tru preview duoc cat co bao truncated.
     */
    public Resolved resolve(ActorContext actor,
                            Map<String, Object> definition,
                            Map<String, Object> boundParameters,
                            Operation operation, int cap,
                            boolean allowTruncate) {
        return resolve(actor, definition, boundParameters,
                operation, cap, allowTruncate, List.of(), false);
    }

    /**
     * Preview du lieu that: chi khi actor co EXPORT tren nguon;
     * khong EXPORT thi dong mau tong hop (khong truy van dataset,
     * rowCount that = 0). Nguon khong ton tai/khong thay duoc van
     * 404 thong nhat nhu catalog, khong lo ton tai qua mau.
     */
    public Resolved resolvePreview(
            ActorContext actor, Map<String, Object> definition,
            Map<String, Object> boundParameters, int cap,
            List<ReportParameterPolicy.FilterBinding> paramFilters) {
        return resolve(actor, definition, boundParameters,
                Operation.EXPORT, cap, true, paramFilters, true);
    }

    public Resolved resolve(ActorContext actor,
                            Map<String, Object> definition,
                            Map<String, Object> boundParameters,
                            Operation operation, int cap,
                            boolean allowTruncate,
                            List<ReportParameterPolicy.FilterBinding>
                                    paramFilters,
                            boolean sampleWhenNoExport) {
        Map<String, Object> dataset = dataset(definition);
        String sourceType = String.valueOf(dataset.get("sourceType"));
        String sourceKey = String.valueOf(dataset.get("sourceKey"));
        List<DatasetField> fields = datasetFields(dataset);
        RecordTypeDefinition catalog = catalogDefinition(
                actor, sourceType, sourceKey);
        CompiledAccess compiled;
        try {
            compiled = authorize(actor, catalog, sourceKey,
                    operation);
        } catch (Refused refused) {
            if (sampleWhenNoExport && refused.status() == 403) {
                return syntheticSample(fields);
            }
            throw refused;
        }
        Set<String> tainted = FieldSensitivity.taintedFieldNames(
                catalog.safeFields());
        Map<String, FieldDef> catalogFields = new LinkedHashMap<>();
        for (FieldDef field : catalog.safeFields()) {
            catalogFields.put(field.name(), field);
        }
        Set<String> masked = maskedFields(fields, catalogFields,
                tainted, compiled, operation);
        assertFieldsUsable(fields, catalogFields, masked);
        List<RecordQuery.SortKey> sort = sort(dataset, fields,
                catalogFields, masked, compiled);
        RecordQuery.FilterNode filter = filter(dataset, catalogFields,
                masked, compiled, boundParameters, paramFilters,
                fields, tainted);
        int definitionMaxRows = dataset.get("maxRows") instanceof Number n
                ? n.intValue() : cap;
        if (definitionMaxRows < 1) {
            throw new Refused("Giới hạn dòng không hợp lệ");
        }
        int effectiveCap = Math.min(cap, definitionMaxRows);
        // Recordstore kep moi query toi da 200 dong: lap cursor
        // toi effectiveCap thay vi xin mot lan roi bi cat lang
        // (export >200 dong truoc day thieu dong ma truncated
        // van false khi tong duoi cap).
        List<RecordView> views = new ArrayList<>();
        long totalCount = 0;
        String cursor = null;
        try {
            while (views.size() < effectiveCap) {
                int limit = Math.min(MAX_PAGE_SIZE,
                        effectiveCap - views.size());
                RecordPage page = recordStore.query(actor,
                        sourceKey, new RecordQuery(filter, sort,
                                cursor, limit, null));
                totalCount = page.totalCount();
                views.addAll(page.items());
                cursor = page.nextCursor();
                if (cursor == null || page.items().isEmpty()) {
                    break;
                }
            }
        } catch (RecordStoreException e) {
            throw new Refused("Không đọc được nguồn dữ liệu báo cáo",
                    403);
        }
        // Cap is enforced here, not trusted to the store: a page
        // larger than the requested limit must not push a preview
        // past its 500-row cap (QA pagination API check).
        boolean oversized = views.size() > effectiveCap;
        if (oversized) {
            views.subList(effectiveCap, views.size()).clear();
        }
        // Not cursor != null: the store returns a cursor whenever
        // a page is full, including an exact-cap final page.
        boolean truncated = totalCount > effectiveCap || oversized;
        if (truncated && !allowTruncate) {
            throw new Refused("Dữ liệu vượt giới hạn " + effectiveCap
                    + " dòng của báo cáo; hãy thu hẹp bộ lọc");
        }
        List<Map<String, Object>> rows = new ArrayList<>();
        for (RecordView view : views) {
            Map<String, Object> row = new LinkedHashMap<>();
            for (DatasetField field : fields) {
                if (masked.contains(field.key())) {
                    row.put(field.key(), null);
                } else {
                    row.put(field.key(), coerce(field,
                            rawValue(view, field.key())));
                }
            }
            rows.add(row);
        }
        if (rows.isEmpty()) {
            rows.add(blankRow(fields));
        }
        return new Resolved(rows, totalCount, truncated,
                List.copyOf(masked),
                fields.stream().map(DatasetField::key).toList(),
                "real");
    }


    /**
     * Mot trang Pageless du lieu that, cung resolver/quyen/masking
     * nhu print/export: bat EXPORT tren nguon (khong co thi 403,
     * khong tra mau tong hop o duong nay — frontend tu fallback
     * mau co nhan), tenant/ABAC predicate o recordstore, truong
     * bi che thanh null va bi cam lam khoa loc/sap xep/tong
     * (oracle). Khong tai toan tap: cursor keyset cua recordstore,
     * moi trang toi da 200 dong; tong footer quet cursor rieng
     * tren toan tap da loc toi tran TOTALS_SCAN_CAP.
     */
    public PageResult resolvePage(
            ActorContext actor, Map<String, Object> definition,
            Map<String, Object> boundParameters,
            List<ReportParameterPolicy.FilterBinding> paramFilters,
            PageRequest request) {
        Map<String, Object> dataset = dataset(definition);
        String sourceType = String.valueOf(dataset.get("sourceType"));
        String sourceKey = String.valueOf(dataset.get("sourceKey"));
        List<DatasetField> fields = datasetFields(dataset);
        RecordTypeDefinition catalog = catalogDefinition(
                actor, sourceType, sourceKey);
        CompiledAccess compiled = authorize(actor, catalog,
                sourceKey, Operation.EXPORT);
        Set<String> tainted = FieldSensitivity.taintedFieldNames(
                catalog.safeFields());
        Map<String, FieldDef> catalogFields = new LinkedHashMap<>();
        for (FieldDef field : catalog.safeFields()) {
            catalogFields.put(field.name(), field);
        }
        Set<String> masked = maskedFields(fields, catalogFields,
                tainted, compiled, Operation.EXPORT);
        assertFieldsUsable(fields, catalogFields, masked);
        List<RecordQuery.SortKey> sort = request.sortField() != null
                && !request.sortField().isBlank()
                ? runtimeSort(request, fields, catalogFields,
                        masked, compiled)
                : sort(dataset, fields, catalogFields, masked,
                        compiled);
        sort.forEach(key -> assertSortable(key.field(),
                catalogFields));
        List<RecordQuery.FilterNode> nodes = new ArrayList<>();
        RecordQuery.FilterNode base = filter(dataset, catalogFields,
                masked, compiled, boundParameters, paramFilters,
                fields, tainted);
        if (base != null) {
            nodes.add(base);
        }
        nodes.addAll(runtimeFilters(request, fields, catalogFields,
                masked, compiled));
        RecordQuery.FilterNode search = searchNode(request, fields,
                catalogFields, masked, compiled);
        if (search != null) {
            nodes.add(search);
        }
        RecordQuery.FilterNode filter = combine(nodes);
        int pageSize = request.pageSize() <= 0 ? 100
                : Math.min(request.pageSize(), MAX_PAGE_SIZE);
        String cursor = request.cursor() == null
                || request.cursor().isBlank()
                ? null : request.cursor();
        RecordPage page = queryPage(actor, sourceKey, filter, sort,
                cursor, pageSize);
        if (page.totalCount() > PAGELESS_MAX_ROWS) {
            throw new Refused("Dữ liệu vượt giới hạn "
                    + PAGELESS_MAX_ROWS
                    + " dòng của chế độ cuộn dài; hãy thu hẹp"
                    + " bộ lọc", 400);
        }
        List<Map<String, Object>> rows = new ArrayList<>();
        for (RecordView view : page.items()) {
            rows.add(pageRow(view, fields, masked));
        }
        Map<String, Object> totals = Map.of();
        boolean totalsTruncated = false;
        if (request.includeTotals()) {
            TotalsOutcome outcome = footerTotals(actor, sourceKey,
                    definition, fields, masked, filter, sort,
                    page.totalCount());
            totals = outcome.values();
            totalsTruncated = outcome.truncated();
        }
        return new PageResult(rows, page.nextCursor(),
                page.totalCount(), List.copyOf(masked),
                fields.stream().map(DatasetField::key).toList(),
                totals, totalsTruncated, "real");
    }

    private void assertFieldsUsable(List<DatasetField> fields,
                                    Map<String, FieldDef> catalog,
                                    Set<String> masked) {
        for (DatasetField field : fields) {
            FieldDef catalogField = catalog.get(field.key());
            if (catalogField != null
                    && (catalogField.effectiveKind()
                            == FieldKind.CHILD_COLLECTION
                    || catalogField.effectiveKind()
                            == FieldKind.RELATION)) {
                throw new Refused("Trường " + field.key()
                        + " là tập dòng con/quan hệ, chưa dùng được"
                        + " trong báo cáo");
            }
            if (catalogField != null && !masked.contains(field.key())) {
                assertTypeCompatible(field, catalogField);
            }
        }
    }

    private Map<String, Object> pageRow(RecordView view,
                                        List<DatasetField> fields,
                                        Set<String> masked) {
        Map<String, Object> row = new LinkedHashMap<>();
        // Khoa doi chieu dong voi ban in/xuat; dataset field khong
        // the trung (FIELD_KEY bat dau bang chu cai).
        row.put("__rowId", view.id() == null ? null
                : view.id().toString());
        for (DatasetField field : fields) {
            row.put(field.key(), masked.contains(field.key())
                    ? null
                    : coerce(field, rawValue(view, field.key())));
        }
        return row;
    }

    private RecordPage queryPage(ActorContext actor,
                                 String sourceKey,
                                 RecordQuery.FilterNode filter,
                                 List<RecordQuery.SortKey> sort,
                                 String cursor, int limit) {
        try {
            return recordStore.query(actor, sourceKey,
                    new RecordQuery(filter, sort, cursor, limit,
                            null));
        } catch (RecordStoreException e) {
            // Cursor hong / khoa loc-sap xep khong hop le la loi
            // yeu cau (400), khong phai thieu quyen: frontend chi
            // fallback mau khi 403.
            // Ma loi recordstore (ErrorCodes) so bang chuoi de
            // khong tang coupling report->recordstore.
            if ("RECORD_VALIDATION_FAILED".equals(e.errorCode())
                    || "RECORD_QUERY_FIELD_NOT_ALLOWED"
                            .equals(e.errorCode())) {
                throw new Refused(e.getMessage(), 400);
            }
            throw new Refused(
                    "Không đọc được nguồn dữ liệu báo cáo", 403);
        }
    }

    private List<RecordQuery.SortKey> runtimeSort(
            PageRequest request, List<DatasetField> fields,
            Map<String, FieldDef> catalog, Set<String> masked,
            CompiledAccess compiled) {
        String field = request.sortField();
        boolean declared = fields.stream()
                .anyMatch(f -> f.key().equals(field));
        if (!declared || masked.contains(field)
                || !catalog.containsKey(field)
                        && !SYSTEM_FIELDS.containsKey(field)) {
            throw new Refused("Trường sắp xếp không dùng được: "
                    + field, 400);
        }
        String direction = request.sortDirection() == null
                ? "ASC" : request.sortDirection().toUpperCase();
        if (!"ASC".equals(direction) && !"DESC".equals(direction)) {
            throw new Refused("Hướng sắp xếp không hợp lệ: "
                    + direction, 400);
        }
        assertQueryable(compiled, field);
        return List.of(new RecordQuery.SortKey(field,
                "ASC".equals(direction)));
    }

    /**
     * Recordstore chi sap xep duoc truong indexed/searchable/
     * promotion hoac cot he thong; kiem truoc de tra 400 ro rang
     * thay vi loi truy van sau khi da qua cong quyen.
     */
    private void assertSortable(String field,
                                Map<String, FieldDef> catalog) {
        if (SYSTEM_SORT_FIELDS.contains(field)) {
            return;
        }
        FieldDef def = catalog.get(field);
        boolean promoted = def != null && (def.aggregatable()
                || def.unique() || def.hasMovement()
                || def.hasRollup());
        if (def == null || !(def.indexed() || def.searchable()
                || promoted)) {
            throw new Refused("Trường " + field
                    + " chưa khai chỉ mục, không sắp xếp được", 400);
        }
    }

    private List<RecordQuery.FilterNode> runtimeFilters(
            PageRequest request, List<DatasetField> fields,
            Map<String, FieldDef> catalog, Set<String> masked,
            CompiledAccess compiled) {
        List<RuntimeFilter> filters = request.filters() == null
                ? List.of() : request.filters();
        if (filters.size() > MAX_RUNTIME_FILTERS) {
            throw new Refused("Bộ lọc vượt quá "
                    + MAX_RUNTIME_FILTERS + " điều kiện", 400);
        }
        Map<String, DatasetField> declared = new LinkedHashMap<>();
        fields.forEach(f -> declared.put(f.key(), f));
        List<RecordQuery.FilterNode> nodes = new ArrayList<>();
        for (RuntimeFilter runtime : filters) {
            DatasetField field = declared.get(runtime.field());
            String op = runtime.op() == null ? ""
                    : runtime.op().toUpperCase();
            if (field == null || masked.contains(runtime.field())
                    || !catalog.containsKey(runtime.field())
                            && !SYSTEM_FIELDS.containsKey(
                                    runtime.field())) {
                // Loc tren truong bi che/ngoai dataset la oracle.
                throw new Refused(
                        "Trường lọc không khả dụng cho báo cáo",
                        403);
            }
            if (!RUNTIME_OPS.contains(op)) {
                throw new Refused("Toán tử lọc không hỗ trợ: "
                        + op, 400);
            }
            FieldDef def = catalog.get(runtime.field());
            if (("CONTAINS".equals(op)
                    || "STARTS_WITH".equals(op))
                    && !"STRING".equals(field.type())) {
                throw new Refused("Trường " + runtime.field()
                        + " không phải chuỗi, không lọc chuỗi con",
                        400);
            }
            if ("CONTAINS".equals(op) && def != null
                    && !def.searchable()) {
                throw new Refused("Trường " + runtime.field()
                        + " chưa khai searchable, không tìm chuỗi con",
                        400);
            }
            assertQueryable(compiled, runtime.field());
            Object value = coerce(field, runtime.value());
            if (value instanceof BigDecimal decimal) {
                value = decimal.toPlainString();
            } else if (value instanceof LocalDate
                    || value instanceof LocalDateTime) {
                value = value.toString();
            }
            nodes.add(new RecordQuery.FilterNode.Comparison(
                    runtime.field(),
                    RecordQuery.FilterOp.valueOf(op), value));
        }
        return nodes;
    }

    /**
     * Tim nhanh Pageless: OR tren cac truong chu khong bi che va
     * queryable duoc cua dataset (searchable thi CONTAINS, con lai
     * STARTS_WITH vi recordstore bat searchable cho chuoi con).
     * Truong bi che khong bao gio vao nut tim kiem.
     */
    private RecordQuery.FilterNode searchNode(
            PageRequest request, List<DatasetField> fields,
            Map<String, FieldDef> catalog, Set<String> masked,
            CompiledAccess compiled) {
        String search = request.search() == null ? ""
                : request.search().trim();
        if (search.isEmpty()) {
            return null;
        }
        if (search.length() > 200) {
            throw new Refused("Từ khoá lọc quá dài", 400);
        }
        List<RecordQuery.FilterNode> nodes = new ArrayList<>();
        for (DatasetField field : fields) {
            FieldDef def = catalog.get(field.key());
            if (def == null || masked.contains(field.key())
                    || !"STRING".equals(field.type())) {
                continue;
            }
            try {
                assertQueryable(compiled, field.key());
            } catch (Refused notQueryable) {
                continue;
            }
            nodes.add(new RecordQuery.FilterNode.Comparison(
                    field.key(),
                    def.searchable()
                            ? RecordQuery.FilterOp.CONTAINS
                            : RecordQuery.FilterOp.STARTS_WITH,
                    search));
        }
        if (nodes.isEmpty()) {
            throw new Refused("Báo cáo không có trường chữ khả dụng"
                    + " để lọc nhanh", 400);
        }
        return nodes.size() == 1 ? nodes.get(0)
                : new RecordQuery.FilterNode.Or(nodes);
    }

    private record TotalsOutcome(Map<String, Object> values,
                                 boolean truncated) {
    }

    private record FooterTotal(String columnKey, String function,
                               String fieldKey) {
    }

    /**
     * Tong footer toan tap da loc, suy tu footerExpression cua cot
     * bang trong definition (cung nguon voi ban in/xuat, client
     * khong tu khai aggregate). Quet cursor 200 dong/trang toi
     * tran; vuot tran thi tra null + truncated thay vi tong mot
     * phan. Tong tren truong bi che/ngoai dataset: null.
     */
    private TotalsOutcome footerTotals(
            ActorContext actor, String sourceKey,
            Map<String, Object> definition,
            List<DatasetField> fields, Set<String> masked,
            RecordQuery.FilterNode filter,
            List<RecordQuery.SortKey> sort, long totalCount) {
        List<FooterTotal> wanted = footerTotalsOf(definition);
        if (wanted.isEmpty()) {
            return new TotalsOutcome(Map.of(), false);
        }
        Set<String> declared = new LinkedHashSet<>();
        fields.forEach(f -> declared.add(f.key()));
        Map<String, Object> values = new LinkedHashMap<>();
        List<FooterTotal> scannable = new ArrayList<>();
        for (FooterTotal total : wanted) {
            if ("COUNT".equals(total.function())) {
                values.put(total.columnKey(), totalCount);
            } else if (total.fieldKey() == null
                    || masked.contains(total.fieldKey())
                    || !declared.contains(total.fieldKey())) {
                values.put(total.columnKey(), null);
            } else {
                scannable.add(total);
            }
        }
        if (scannable.isEmpty()) {
            return new TotalsOutcome(values, false);
        }
        if (totalCount > TOTALS_SCAN_CAP) {
            scannable.forEach(t -> values.put(t.columnKey(), null));
            return new TotalsOutcome(values, true);
        }
        Map<String, DatasetField> byKey = new LinkedHashMap<>();
        fields.forEach(f -> byKey.put(f.key(), f));
        Map<String, BigDecimal> sums = new LinkedHashMap<>();
        Map<String, BigDecimal> mins = new LinkedHashMap<>();
        Map<String, BigDecimal> maxs = new LinkedHashMap<>();
        Map<String, Long> counts = new LinkedHashMap<>();
        long scanned = 0;
        String cursor = null;
        int maxPages = TOTALS_SCAN_CAP / MAX_PAGE_SIZE + 2;
        for (int pageNo = 0; pageNo < maxPages; pageNo++) {
            RecordPage page = queryPage(actor, sourceKey, filter,
                    sort, cursor, MAX_PAGE_SIZE);
            for (RecordView view : page.items()) {
                scanned++;
                for (FooterTotal total : scannable) {
                    Object raw = coerce(byKey.get(total.fieldKey()),
                            rawValue(view, total.fieldKey()));
                    if (!(raw instanceof BigDecimal decimal)) {
                        continue;
                    }
                    String key = total.columnKey();
                    sums.merge(key, decimal, BigDecimal::add);
                    counts.merge(key, 1L, Long::sum);
                    mins.merge(key, decimal,
                            (a, b) -> a.compareTo(b) <= 0 ? a : b);
                    maxs.merge(key, decimal,
                            (a, b) -> a.compareTo(b) >= 0 ? a : b);
                }
            }
            cursor = page.nextCursor();
            if (cursor == null || page.items().isEmpty()) {
                break;
            }
        }
        boolean truncated = scanned < totalCount;
        for (FooterTotal total : scannable) {
            String key = total.columnKey();
            long count = counts.getOrDefault(key, 0L);
            Object value = truncated ? null : switch (
                    total.function()) {
                case "SUM" -> sums.getOrDefault(key,
                        BigDecimal.ZERO);
                case "AVERAGE" -> count == 0 ? null
                        : sums.getOrDefault(key, BigDecimal.ZERO)
                                .divide(BigDecimal.valueOf(count),
                                        MathContext.DECIMAL64);
                case "MIN" -> mins.get(key);
                case "MAX" -> maxs.get(key);
                default -> null;
            };
            values.put(key, value);
        }
        return new TotalsOutcome(values, truncated);
    }

    @SuppressWarnings("unchecked")
    private List<FooterTotal> footerTotalsOf(
            Map<String, Object> definition) {
        List<FooterTotal> out = new ArrayList<>();
        if (!(definition.get("bands") instanceof List<?> bands)) {
            return out;
        }
        for (Object bandItem : bands) {
            if (!(bandItem instanceof Map<?, ?> bandRaw)) {
                continue;
            }
            Map<String, Object> band = (Map<String, Object>) bandRaw;
            if (!(band.get("elements") instanceof List<?> elements)) {
                continue;
            }
            for (Object elementItem : elements) {
                if (!(elementItem instanceof Map<?, ?> elementRaw)) {
                    continue;
                }
                Map<String, Object> element =
                        (Map<String, Object>) elementRaw;
                if (!"TABLE".equals(element.get("type"))
                        || !(element.get("table")
                                instanceof Map<?, ?> tableRaw)) {
                    continue;
                }
                Map<String, Object> table =
                        (Map<String, Object>) tableRaw;
                if (!(table.get("columns") instanceof List<?> cols)) {
                    continue;
                }
                for (Object columnItem : cols) {
                    if (!(columnItem instanceof Map<?, ?> colRaw)) {
                        continue;
                    }
                    Map<String, Object> column =
                            (Map<String, Object>) colRaw;
                    if (!(column.get("footerExpression")
                            instanceof Map<?, ?> exprRaw)) {
                        continue;
                    }
                    Map<String, Object> expr =
                            (Map<String, Object>) exprRaw;
                    String function = String.valueOf(
                            expr.get("function"));
                    if (!Set.of("SUM", "COUNT", "AVERAGE", "MIN",
                            "MAX").contains(function)) {
                        continue;
                    }
                    String fieldKey = null;
                    if (expr.get("args") instanceof List<?> args
                            && !args.isEmpty()
                            && args.get(0) instanceof Map<?, ?> arg) {
                        Object ref = ((Map<String, Object>) arg)
                                .get("ref");
                        fieldKey = ref == null ? null
                                : String.valueOf(ref);
                    }
                    Object columnKey = column.get("key");
                    if (columnKey != null) {
                        out.add(new FooterTotal(
                                String.valueOf(columnKey), function,
                                fieldKey));
                    }
                }
            }
        }
        return out;
    }

    /**
     * Rows mau client gui cho preview nhap: cat ngoai
     * dataset.fields, ep kieu, cap dong. Khong doc du lieu that,
     * khong dung cho print/export (service chan).
     */
    public Resolved sample(Map<String, Object> definition,
                           List<Map<String, Object>> clientRows,
                           int cap) {
        List<DatasetField> fields = datasetFields(dataset(definition));
        List<Map<String, Object>> input = clientRows == null
                ? List.of() : clientRows;
        if (input.size() > cap) {
            throw new Refused("Dữ liệu mẫu vượt giới hạn " + cap
                    + " dòng");
        }
        List<Map<String, Object>> rows = new ArrayList<>();
        for (Map<String, Object> clientRow : input) {
            Map<String, Object> row = new LinkedHashMap<>();
            for (DatasetField field : fields) {
                row.put(field.key(), coerce(field,
                        clientRow == null ? null
                                : clientRow.get(field.key())));
            }
            rows.add(row);
        }
        if (rows.isEmpty()) {
            rows.add(blankRow(fields));
        }
        return new Resolved(rows, input.size(), false, List.of(),
                fields.stream().map(DatasetField::key).toList(),
                "sample");
    }

    private RecordTypeDefinition catalogDefinition(
            ActorContext actor, String sourceType, String sourceKey) {
        if (!"RECORD_TYPE".equals(sourceType)) {
            // Tu choi tuong minh DENIED: nguon khac chua co
            // resolver server voi tenant/RBAC/ABAC + EXPORT.
            throw new Refused("Nguồn dữ liệu " + sourceType
                    + " chưa được nối an toàn; hiện hỗ trợ"
                    + " Loại bản ghi", 403);
        }
        if (sourceKey == null
                || !SOURCE_KEY.matcher(sourceKey).matches()) {
            throw new Refused(
                    "Nguồn dữ liệu phải là khoá đã đăng ký");
        }
        return recordStore.definition(actor, sourceKey)
                .orElseThrow(() -> new Refused(
                        "Nguồn dữ liệu không tồn tại hoặc không có"
                                + " quyền: " + sourceKey, 404));
    }

    private CompiledAccess authorize(ActorContext actor,
                                     RecordTypeDefinition catalog,
                                     String sourceKey,
                                     Operation operation) {
        if (gate == null) {
            // Khong co DataAccessGate bean (profile khong postgres
            // hoac test): EXPORT van fail-closed theo thao tac hieu
            // luc cua RecordStore, khong mac dinh cho qua.
            if (operation == Operation.EXPORT
                    && !exportByOperations(actor, sourceKey)) {
                throw new Refused(
                        "Không có quyền xuất dữ liệu của nguồn báo cáo",
                        403);
            }
            return null;
        }
        try {
            return gate.authorize(actor, catalog, operation);
        } catch (RecordStoreException e) {
            throw new Refused(operation == Operation.EXPORT
                    ? "Không có quyền xuất dữ liệu của nguồn báo cáo"
                    : "Không có quyền đọc nguồn dữ liệu báo cáo",
                    403);
        }
    }

    private boolean exportByOperations(ActorContext actor,
                                       String sourceKey) {
        try {
            return recordStore.myOperations(actor, sourceKey)
                    .contains("EXPORT");
        } catch (RuntimeException e) {
            return false;
        }
    }

    private Set<String> maskedFields(List<DatasetField> fields,
                                     Map<String, FieldDef> catalog,
                                     Set<String> tainted,
                                     CompiledAccess compiled,
                                     Operation operation) {
        Set<String> readable = new LinkedHashSet<>();
        if (compiled != null) {
            readable.addAll(compiled.readableFieldsUniform());
            if (operation != Operation.EXPORT) {
                // Partial: query READ da mask tung hang o DB.
                // Export chi uniform (partial co the lo qua
                // predicate khac nhau giua READ va EXPORT).
                readable.addAll(compiled.partialFields());
            }
        }
        Set<String> masked = new LinkedHashSet<>();
        for (DatasetField field : fields) {
            FieldDef catalogField = catalog.get(field.key());
            boolean system = SYSTEM_FIELDS.containsKey(field.key());
            if (field.declaredSensitive()
                    || catalogField != null
                            && (catalogField.sensitive()
                                    || tainted.contains(field.key())
                                    || computedReadsAbsent(
                                            catalogField, catalog))
                    || catalogField == null && !system
                    || compiled != null && !system
                            && !readable.contains(field.key())) {
                masked.add(field.key());
            }
        }
        return masked;
    }

    @SuppressWarnings("unchecked")
    private List<RecordQuery.SortKey> sort(
            Map<String, Object> dataset, List<DatasetField> fields,
            Map<String, FieldDef> catalog, Set<String> masked,
            CompiledAccess compiled) {
        Set<String> datasetKeys = new LinkedHashSet<>();
        fields.forEach(field -> datasetKeys.add(field.key()));
        List<RecordQuery.SortKey> sort = new ArrayList<>();
        if (dataset.get("sort") instanceof List<?> list) {
            for (Object item : list) {
                if (!(item instanceof Map<?, ?> raw)) {
                    throw new Refused("Khai báo sắp xếp không hợp lệ");
                }
                Map<String, Object> entry =
                        (Map<String, Object>) raw;
                String field = String.valueOf(entry.get("field"));
                String direction =
                        String.valueOf(entry.get("direction"));
                if (!datasetKeys.contains(field)
                        || masked.contains(field)
                        || !catalog.containsKey(field)
                                && !SYSTEM_FIELDS.containsKey(field)) {
                    throw new Refused("Trường sắp xếp không dùng"
                            + " được: " + field);
                }
                if (!"ASC".equals(direction)
                        && !"DESC".equals(direction)) {
                    throw new Refused(
                            "Hướng sắp xếp không hợp lệ: " + direction);
                }
                assertQueryable(compiled, field);
                sort.add(new RecordQuery.SortKey(field,
                        "ASC".equals(direction)));
            }
        }
        return sort;
    }

    @SuppressWarnings("unchecked")
    private RecordQuery.FilterNode filter(
            Map<String, Object> dataset,
            Map<String, FieldDef> catalog, Set<String> masked,
            CompiledAccess compiled,
            Map<String, Object> boundParameters,
            List<ReportParameterPolicy.FilterBinding> paramFilters,
            List<DatasetField> fields, Set<String> tainted) {
        List<RecordQuery.FilterNode> paramNodes = new ArrayList<>();
        if (paramFilters != null) {
            Set<String> declared = new LinkedHashSet<>();
            fields.forEach(f -> declared.add(f.key()));
            for (ReportParameterPolicy.FilterBinding binding
                    : paramFilters) {
                if (!declared.contains(binding.field())
                        || masked.contains(binding.field())
                        || !catalog.containsKey(binding.field())
                                && !SYSTEM_FIELDS.containsKey(
                                        binding.field())) {
                    // Loc tren truong bi che la oracle do gia tri.
                    throw new Refused(
                            "Trường lọc không khả dụng cho báo cáo",
                            403);
                }
                assertQueryable(compiled, binding.field());
                paramNodes.add(new RecordQuery.FilterNode.Comparison(
                        binding.field(),
                        RecordQuery.FilterOp.valueOf(binding.op()),
                        binding.value()));
            }
        }
        if (!(dataset.get("filters") instanceof List<?> list)
                || list.isEmpty()) {
            return combine(paramNodes);
        }
        if (list.size() > MAX_FILTERS) {
            throw new Refused("Báo cáo khai quá nhiều bộ lọc");
        }
        List<RecordQuery.FilterNode> nodes = new ArrayList<>();
        for (Object item : list) {
            if (!(item instanceof Map<?, ?> raw)) {
                throw new Refused("Khai báo bộ lọc không hợp lệ");
            }
            Map<String, Object> entry = (Map<String, Object>) raw;
            String field = String.valueOf(entry.get("field"));
            String parameter = String.valueOf(entry.get("parameter"));
            String operator = String.valueOf(
                    entry.getOrDefault("operator", "EQ"));
            // A dataset filter may name a field outside
            // dataset.fields (filter without display), which the
            // masked set does not cover: sensitive/tainted fields
            // must still be refused here, or totalCount becomes
            // an oracle for their values — in particular when no
            // DataAccessGate bean is present and assertQueryable
            // is a no-op (QA security 2026-12-25).
            FieldDef filterField = catalog.get(field);
            if (masked.contains(field)
                    || filterField != null
                            && (filterField.sensitive()
                                    || tainted.contains(field)
                                    || computedReadsAbsent(
                                            filterField, catalog))
                    || !catalog.containsKey(field)
                            && !SYSTEM_FIELDS.containsKey(field)) {
                throw new Refused(
                        "Trường lọc không dùng được: " + field);
            }
            if (boundParameters == null
                    || !boundParameters.containsKey(parameter)) {
                throw new Refused(
                        "Bộ lọc thiếu tham số: " + parameter);
            }
            RecordQuery.FilterOp op;
            try {
                op = RecordQuery.FilterOp.valueOf(operator);
            } catch (IllegalArgumentException e) {
                throw new Refused(
                        "Toán tử lọc không hỗ trợ: " + operator);
            }
            if (op == RecordQuery.FilterOp.IN
                    || op == RecordQuery.FilterOp.RANGE) {
                throw new Refused(
                        "Toán tử lọc không hỗ trợ: " + operator);
            }
            assertQueryable(compiled, field);
            Object value = boundParameters.get(parameter);
            if (value instanceof BigDecimal decimal) {
                value = decimal.toPlainString();
            } else if (value instanceof LocalDate
                    || value instanceof LocalDateTime) {
                value = value.toString();
            }
            nodes.add(new RecordQuery.FilterNode.Comparison(
                    field, op, value));
        }
        nodes.addAll(paramNodes);
        return combine(nodes);
    }

    private static RecordQuery.FilterNode combine(
            List<RecordQuery.FilterNode> nodes) {
        if (nodes.isEmpty()) {
            return null;
        }
        return nodes.size() == 1 ? nodes.get(0)
                : new RecordQuery.FilterNode.And(nodes);
    }

    /** Dong mau tong hop cho preview khong EXPORT: chi bo cuc. */
    private Resolved syntheticSample(List<DatasetField> fields) {
        List<Map<String, Object>> rows = new ArrayList<>();
        List<String> masked = new ArrayList<>();
        for (DatasetField field : fields) {
            if (field.declaredSensitive()) {
                masked.add(field.key());
            }
        }
        for (int i = 0; i < 20; i++) {
            Map<String, Object> row = new LinkedHashMap<>();
            for (DatasetField field : fields) {
                if (field.declaredSensitive()) {
                    row.put(field.key(), null);
                    continue;
                }
                row.put(field.key(), switch (field.type()) {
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
        return new Resolved(rows, 0, false, List.copyOf(masked),
                fields.stream().map(DatasetField::key).toList(),
                "sample");
    }

    /**
     * Computed doc truong vang khoi schema server cua nguoi goi
     * (co the la sensitive bi loc) hoac doc $-context ngoai schema
     * thi che fail-closed; $now la truong hop lanh duy nhat.
     */
    private static boolean computedReadsAbsent(
            FieldDef server, Map<String, FieldDef> byName) {
        if (server == null || !server.computed()
                || server.computedExpression() == null) {
            return false;
        }
        String source = server.computedExpression().source()
                .replaceAll("'[^']*'|\"[^\"]*\"", "''");
        if (source.replace("$now", "").contains("$")) {
            return true;
        }
        java.util.regex.Matcher matcher = java.util.regex.Pattern
                .compile("[A-Za-z_][A-Za-z0-9_]*").matcher(source);
        while (matcher.find()) {
            String token = matcher.group();
            int after = matcher.end();
            while (after < source.length()
                    && Character.isWhitespace(
                            source.charAt(after))) {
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

    private void assertQueryable(CompiledAccess compiled,
                                 String field) {
        if (compiled == null
                || SYSTEM_FIELDS.containsKey(field)) {
            return;
        }
        try {
            gate.assertFieldQueryable(compiled, field);
        } catch (RecordStoreException e) {
            throw new Refused(
                    "Trường không được phép lọc/sắp xếp: " + field,
                    403);
        }
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> dataset(
            Map<String, Object> definition) {
        if (definition.get("dataset") instanceof Map<?, ?> map) {
            return (Map<String, Object>) map;
        }
        throw new Refused("Báo cáo chưa khai nguồn dữ liệu");
    }

    @SuppressWarnings("unchecked")
    private List<DatasetField> datasetFields(
            Map<String, Object> dataset) {
        if (!(dataset.get("fields") instanceof List<?> list)
                || list.isEmpty()) {
            throw new Refused("Nguồn dữ liệu chưa khai trường nào");
        }
        if (list.size() > MAX_FIELDS) {
            throw new Refused("Nguồn dữ liệu khai quá nhiều trường");
        }
        List<DatasetField> fields = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        for (Object item : list) {
            if (!(item instanceof Map<?, ?> raw)) {
                throw new Refused("Khai báo trường không hợp lệ");
            }
            Map<String, Object> field = (Map<String, Object>) raw;
            String key = String.valueOf(field.get("key"));
            String type = String.valueOf(
                    field.getOrDefault("type", "STRING"));
            if (!FIELD_KEY.matcher(key).matches()
                    || !seen.add(key)) {
                throw new Refused("Khoá trường không hợp lệ: " + key);
            }
            fields.add(new DatasetField(key, type,
                    Boolean.TRUE.equals(field.get("sensitive"))));
        }
        return fields;
    }

    private Map<String, Object> blankRow(List<DatasetField> fields) {
        Map<String, Object> blank = new LinkedHashMap<>();
        fields.forEach(field -> blank.put(field.key(), null));
        return blank;
    }

    private Object rawValue(RecordView view, String key) {
        return switch (key) {
            case "id" -> view.id() == null ? null
                    : view.id().toString();
            case "status" -> view.status();
            case "businessKey" -> view.businessKey();
            case "externalId" -> view.externalId();
            case "createdBy" -> view.createdBy();
            case "updatedBy" -> view.updatedBy();
            case "createdAt" -> view.createdAt();
            case "updatedAt" -> view.updatedAt();
            case "rowVersion" -> view.rowVersion();
            case "lineNo" -> view.lineNo();
            default -> view.data() == null ? null
                    : view.data().get(key);
        };
    }

    private void assertTypeCompatible(DatasetField field,
                                      FieldDef catalogField) {
        String catalogType = reportType(catalogField.typeRef());
        boolean ok = switch (field.type()) {
            case "STRING", "IMAGE_REF" -> true;
            case "NUMBER", "MONEY" -> "NUMBER".equals(catalogType)
                    || "MONEY".equals(catalogType);
            case "BOOLEAN" -> "BOOLEAN".equals(catalogType);
            case "DATE", "DATETIME" -> "DATE".equals(catalogType)
                    || "DATETIME".equals(catalogType);
            default -> false;
        };
        if (!ok) {
            throw new Refused("Kiểu trường " + field.key()
                    + " không khớp nguồn dữ liệu");
        }
    }

    static String reportType(String typeRef) {
        if (typeRef == null) {
            return "STRING";
        }
        return switch (typeRef.trim().toLowerCase()) {
            case "decimal", "money" -> "MONEY";
            case "integer", "long", "int", "number", "double",
                    "float" -> "NUMBER";
            case "boolean", "bool" -> "BOOLEAN";
            case "date" -> "DATE";
            case "datetime", "timestamp", "instant" -> "DATETIME";
            default -> "STRING";
        };
    }

    private String label(FieldDef field) {
        Map<String, String> labels = field.safeLabels();
        String label = labels.getOrDefault("vi",
                labels.getOrDefault("vi-VN", field.name()));
        return label == null || label.isBlank() ? field.name() : label;
    }

    private Object coerce(DatasetField field, Object value) {
        if (value == null) {
            return null;
        }
        try {
            return switch (field.type()) {
                case "STRING", "IMAGE_REF" -> {
                    if (value instanceof Map<?, ?>
                            || value instanceof List<?>) {
                        throw new Refused("Giá trị trường "
                                + field.key() + " không phải vô hướng");
                    }
                    String text = String.valueOf(value);
                    if (text.length() > MAX_STRING) {
                        throw new Refused("Giá trị trường "
                                + field.key() + " quá dài");
                    }
                    yield text;
                }
                case "NUMBER", "MONEY" ->
                        ReportParameters.decimalValue(field.key(), value);
                case "BOOLEAN" ->
                        ReportParameters.booleanValue(field.key(), value);
                case "DATE" -> value instanceof Instant instant
                        ? LocalDateTime.ofInstant(instant,
                                ZoneOffset.UTC).toLocalDate()
                        : ReportParameters.dateValue(field.key(), value);
                case "DATETIME" -> value instanceof Instant instant
                        ? LocalDateTime.ofInstant(instant,
                                ZoneOffset.UTC)
                        : ReportParameters.dateTimeValue(
                                field.key(), value);
                default -> throw new Refused("Kiểu trường không hỗ"
                        + " trợ: " + field.type());
            };
        } catch (ReportParameters.Refused refused) {
            throw new Refused(refused.getMessage());
        } catch (RuntimeException invalid) {
            // Gia tri loc/dong khong dung kieu (so, ngay) la loi
            // yeu cau 400, khong phai loi he thong 500.
            throw new Refused("Giá trị trường " + field.key()
                    + " không hợp lệ", 400);
        }
    }
}
