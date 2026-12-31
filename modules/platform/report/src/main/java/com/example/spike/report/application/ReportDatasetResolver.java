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
import com.example.spike.report.domain.ReportGroupMerge;
import com.example.spike.report.domain.ReportExpressionEvaluator;
import com.example.spike.report.domain.ReportLiteralOnly;
import com.example.spike.report.domain.ReportTableSemantics;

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
 * export/preview PDF) can thao tac EXPORT cua DataAccessGate;
 * preview khong EXPORT thi render dong mau tong hop, khong truy
 * van dataset. Pageless (xem cuon dai) chi can READ theo grant
 * (own-decision 2026-12-28, QA28-F-3): READ xem du lieu that
 * masked theo grant, tai file/print van EXPORT.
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
                               boolean sensitive, boolean masked,
                               boolean sortable) {
    }

    /** Mot tap dong con (master-detail) actor thay duoc. */
    public record CatalogDetail(String childField, String label,
                                String childTypeKey,
                                List<CatalogField> fields) {
    }

    public record Catalog(String sourceType, String sourceKey,
                          List<CatalogField> fields,
                          List<CatalogDetail> details) {
    }

    /** mode: real (du lieu that) hoac sample (mau tong hop/client). */
    public record Resolved(List<Map<String, Object>> rows,
                           long totalCount, boolean truncated,
                           List<String> maskedFields,
                           List<String> fieldKeys, String mode) {
    }

    /** key: khoa ra cua dong phang; source: truong nguon that. */
    private record DatasetField(String key, String source,
                                String type,
                                boolean declaredSensitive) {
    }

    /** Khai bao master-detail: dataset.detail{childField,fields}. */
    private record DetailSpec(String childField,
                              List<DatasetField> fields) {
    }

    private record DetailContext(DetailSpec spec,
                                 RecordTypeDefinition childCatalog,
                                 Map<String, FieldDef> childFields,
                                 Set<String> masked) {
    }

    private record Flattened(List<Map<String, Object>> rows,
                             boolean truncated) {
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
                             boolean totalsTruncated, String mode,
                             List<Map<String, Object>> mergeGroups) {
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
            // REFERENCE hien ten dich (STRING), khong UUID tho.
            String type = field.effectiveKind()
                    == FieldKind.REFERENCE ? "STRING"
                    : reportType(field.typeRef());
            fields.add(new CatalogField(field.name(),
                    label(field), type, sensitive, sensitive,
                    field.effectiveKind() != FieldKind.REFERENCE
                            && sortable(field.name(),
                                    Map.of(field.name(), field))));
        }
        SYSTEM_FIELDS.forEach((key, type) -> fields.add(
                new CatalogField(key, key, type, false, false,
                        SYSTEM_SORT_FIELDS.contains(key))));
        List<CatalogDetail> details = new ArrayList<>();
        for (FieldDef field : definition.safeFields()) {
            if (field.effectiveKind() != FieldKind.CHILD_COLLECTION
                    || field.child() == null) {
                continue;
            }
            if (compiled != null
                    && !compiled.admin()
                    && compiled.hiddenFields() != null
                    && compiled.hiddenFields()
                            .contains(field.name())) {
                continue;
            }
            var childDef = recordStore.definition(actor,
                    field.child().childTypeKey());
            if (childDef.isEmpty()) {
                continue;
            }
            Set<String> childTainted =
                    FieldSensitivity.taintedFieldNames(
                            childDef.get().safeFields());
            List<CatalogField> childFields = new ArrayList<>();
            for (FieldDef child : childDef.get().safeFields()) {
                if (child.effectiveKind()
                        == FieldKind.CHILD_COLLECTION
                        || child.effectiveKind()
                                == FieldKind.RELATION) {
                    continue;
                }
                boolean sensitive = child.sensitive()
                        || childTainted.contains(child.name());
                String type = child.effectiveKind()
                        == FieldKind.REFERENCE ? "STRING"
                        : reportType(child.typeRef());
                childFields.add(new CatalogField(child.name(),
                        label(child), type, sensitive, sensitive,
                        child.effectiveKind() != FieldKind.REFERENCE
                                && sortable(child.name(),
                                        Map.of(child.name(), child))));
            }
            SYSTEM_FIELDS.forEach((key, type) -> childFields.add(
                    new CatalogField(key, key, type, false, false,
                            SYSTEM_SORT_FIELDS.contains(key))));
            details.add(new CatalogDetail(field.name(),
                    label(field), field.child().childTypeKey(),
                    List.copyOf(childFields)));
        }
        return new Catalog("RECORD_TYPE", sourceKey,
                List.copyOf(fields), List.copyOf(details));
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
     * EXPORT authorization without fetching rows (QASEC-01):
     * the same catalog/tenant + EXPORT gate print/export apply,
     * for artifacts that carry the definition/schema but no
     * rows (JRXML). Covers the main dataset, its master-detail
     * child type, and every own-dataset table. Unknown source
     * in the actor tenant is the unified 404; missing EXPORT
     * is 403. Modeling-write/designer groups get no exemption:
     * authorize() decides from the dataset grant alone.
     */
    public void authorizeExport(ActorContext actor,
                                Map<String, Object> definition) {
        authorizeExportDataset(actor, definition);
        for (Map<String, Object> table
                : ReportTableSemantics.tables(definition)) {
            if (ReportTableSemantics.hasOwnDataset(table)) {
                authorizeExportDataset(actor,
                        ReportTableSemantics.scopedDefinition(
                                definition, table));
            }
        }
    }

    private void authorizeExportDataset(ActorContext actor,
            Map<String, Object> definition) {
        // Paired C5 F-C5-2: literal-only carries no record data,
        // so there is no dataset EXPORT grant to consult. Report
        // ACL (checked by the caller) still applies.
        if (ReportLiteralOnly.isLiteralOnly(definition)) {
            return;
        }
        Map<String, Object> dataset = dataset(definition);
        String sourceType = String.valueOf(dataset.get("sourceType"));
        String sourceKey = String.valueOf(dataset.get("sourceKey"));
        List<DatasetField> fields = datasetFields(dataset);
        DetailSpec detail = detailSpec(dataset, fields);
        RecordTypeDefinition catalog = catalogDefinition(
                actor, sourceType, sourceKey);
        authorize(actor, catalog, sourceKey, Operation.EXPORT);
        if (detail != null) {
            detailContext(actor, catalog, detail, Operation.EXPORT);
        }
        for (Map<String, Object> secondary
                : listOfMaps(dataset.get("secondaryDatasets"))) {
            String secKey = String.valueOf(secondary.get("sourceKey"));
            RecordTypeDefinition secCatalog = catalogDefinition(actor,
                    String.valueOf(secondary.getOrDefault(
                            "sourceType", "RECORD_TYPE")), secKey);
            authorize(actor, secCatalog, secKey, Operation.EXPORT);
        }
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
        // Paired C5 F-C5-2: literal-only resolves to zero rows
        // without touching the catalog or any grant; the
        // compiler prints ALL_SECTIONS_NO_DETAIL. A definition
        // naming any field never reaches this branch.
        if (ReportLiteralOnly.isLiteralOnly(definition)) {
            // One synthetic empty row when literal content lives in
            // DETAIL, else that content silently vanishes.
            boolean detail = ReportLiteralOnly
                    .hasDetailContent(definition);
            return new Resolved(
                    detail ? List.of(Map.of()) : List.of(),
                    detail ? 1 : 0, false, List.of(), List.of(),
                    "real");
        }
        Map<String, Object> dataset = dataset(definition);
        String sourceType = String.valueOf(dataset.get("sourceType"));
        String sourceKey = String.valueOf(dataset.get("sourceKey"));
        List<DatasetField> fields = datasetFields(dataset);
        DetailSpec detail = detailSpec(dataset, fields);
        List<DatasetField> allFields = allFields(fields, detail);
        RecordTypeDefinition catalog = catalogDefinition(
                actor, sourceType, sourceKey);
        CompiledAccess compiled;
        DetailContext detailCtx = null;
        try {
            compiled = authorize(actor, catalog, sourceKey,
                    operation);
            if (detail != null) {
                // Dong con la du lieu xuat nhu master: cung
                // operation (EXPORT khi in/xuat) tren loai con.
                detailCtx = detailContext(actor, catalog, detail,
                        operation);
            }
        } catch (Refused refused) {
            if (sampleWhenNoExport && refused.status() == 403) {
                return syntheticSample(allFields);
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
        List<RecordQuery.SortKey> sort = deterministicSort(
                sort(dataset, fields, catalogFields, masked,
                        compiled),
                fields, catalogFields, masked, compiled);
        // QA gate 2026-12-26 F3: definition sort by a field
        // without an index is a request error (400, same as the
        // pageless path), not a permission failure discovered
        // later as a generic 403 from the query.
        sort.forEach(key -> assertSortable(key.field(),
                catalogFields));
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
            throw refusedFrom(e,
                    "Không đọc được nguồn dữ liệu báo cáo");
        }
        boolean oversized = views.size() > effectiveCap;
        if (oversized) {
            views.subList(effectiveCap, views.size()).clear();
        }
        boolean masterTruncated = totalCount > effectiveCap
                || oversized;
        if (masterTruncated && !allowTruncate) {
            throw new Refused("Dữ liệu vượt giới hạn " + effectiveCap
                    + " dòng của báo cáo; hãy thu hẹp bộ lọc");
        }
        Map<String, Object> refCache = new LinkedHashMap<>();
        List<Map<String, Object>> rows;
        boolean truncated = masterTruncated;
        long resolvedTotal = totalCount;
        Set<String> allMasked = new LinkedHashSet<>(masked);
        if (detailCtx != null) {
            allMasked.addAll(detailCtx.masked());
            Flattened flat = flatten(actor, views, fields,
                    catalogFields, masked, detailCtx,
                    effectiveCap, refCache);
            rows = flat.rows();
            truncated = truncated || flat.truncated();
            if (flat.truncated() && !allowTruncate) {
                throw new Refused("Dữ liệu vượt giới hạn "
                        + effectiveCap
                        + " dòng của báo cáo; hãy thu hẹp bộ lọc");
            }
            // Tong dong phang (master x dong con) khi biet chac;
            // bi cat thi giu tong master lam can duoi + truncated.
            resolvedTotal = truncated
                    ? Math.max(totalCount, rows.size())
                    : rows.size();
            if (views.isEmpty()) {
                resolvedTotal = 0;
            }
        } else {
            rows = new ArrayList<>();
            for (RecordView view : views) {
                Map<String, Object> row = new LinkedHashMap<>();
                for (DatasetField field : fields) {
                    row.put(field.key(), valueFor(actor, view,
                            field, catalogFields, masked,
                            refCache));
                }
                rows.add(row);
            }
        }
        rows = injectSecondary(actor, dataset, rows, operation,
                allMasked, refCache, boundParameters, paramFilters);
        // 0 rows stay 0 in totalCount: compiler prints
        // ALL_SECTIONS_NO_DETAIL. Exception (teamB close): with a
        // named secondary header, injectSecondary returns one
        // header-only row so the invoice header does not vanish
        // when LINES is empty; totalCount above stays the real 0.
        return new Resolved(
                ReportGroupMerge.sortedRows(definition, rows),
                resolvedTotal, truncated,
                List.copyOf(allMasked),
                fieldKeys(allFields, dataset),
                "real");
    }


    /** Named secondary datasets injected into every row as
     *  {@code name__field} so header master fields bind beside
     *  detail lines (same operation/tenant/masking fence as the
     *  main dataset). With {@code joinField}+{@code masterField}
     *  declared, each row joins its own document header
     *  (EQ on the master value, cached per distinct value; a
     *  missing master value or no matching header yields nulls,
     *  never another document's first row). Without a join the
     *  legacy first row binds. Zero detail rows still return one
     *  header-only row (join value from the EQ filter/parameter
     *  that scoped the report) so the header does not vanish. */
    private List<Map<String, Object>> injectSecondary(
            ActorContext actor, Map<String, Object> dataset,
            List<Map<String, Object>> rows, Operation operation,
            Set<String> allMasked, Map<String, Object> refCache,
            Map<String, Object> boundParameters,
            List<ReportParameterPolicy.FilterBinding> paramFilters) {
        List<Map<String, Object>> secondaries =
                listOfMaps(dataset.get("secondaryDatasets"));
        if (secondaries.isEmpty()) {
            return rows;
        }
        boolean headerOnly = rows.isEmpty();
        List<Map<String, Object>> work = headerOnly
                ? List.of(new LinkedHashMap<>()) : rows;
        // Per-secondary injected values, aligned with work rows.
        List<List<Map<String, Object>>> perSecondary =
                new ArrayList<>();
        for (Map<String, Object> secondary : secondaries) {
            String name = String.valueOf(secondary.get("name"));
            String sourceType = String.valueOf(
                    secondary.getOrDefault("sourceType", "RECORD_TYPE"));
            String sourceKey = String.valueOf(
                    secondary.get("sourceKey"));
            List<DatasetField> secFields = datasetFields(secondary);
            RecordTypeDefinition catalog = catalogDefinition(
                    actor, sourceType, sourceKey);
            CompiledAccess compiled = authorize(actor, catalog,
                    sourceKey, operation);
            Map<String, FieldDef> catalogFields = new LinkedHashMap<>();
            for (FieldDef field : catalog.safeFields()) {
                catalogFields.put(field.name(), field);
            }
            Set<String> tainted = FieldSensitivity
                    .taintedFieldNames(catalog.safeFields());
            Set<String> masked = maskedFields(secFields,
                    catalogFields, tainted, compiled, operation);
            assertFieldsUsable(secFields, catalogFields, masked);
            String joinField = secondary.get("joinField")
                    instanceof String jf && !jf.isBlank() ? jf : null;
            String masterField = secondary.get("masterField")
                    instanceof String mf && !mf.isBlank() ? mf : null;
            if ((joinField == null) != (masterField == null)) {
                throw new Refused("Dataset phụ " + name
                        + " phải khai cả trường nối và trường chính");
            }
            DatasetField joinDeclared = null;
            if (joinField != null) {
                for (DatasetField field : secFields) {
                    if (field.key().equals(joinField)) {
                        joinDeclared = field;
                    }
                }
                if (joinDeclared == null
                        || masked.contains(joinField)) {
                    // Joining on a masked/absent field is an oracle
                    // for its value; refuse like a masked filter.
                    throw new Refused("Trường nối dataset phụ "
                            + name + " không khả dụng", 403);
                }
                assertQueryable(compiled, joinDeclared.source());
            }
            Map<String, Map<String, Object>> byJoinValue =
                    new LinkedHashMap<>();
            List<Map<String, Object>> injectedRows = new ArrayList<>();
            for (Map<String, Object> row : work) {
                Object joinValue = joinField == null ? null
                        : headerOnly
                        ? scopedJoinValue(dataset, masterField,
                                boundParameters, paramFilters)
                        : row.get(masterField);
                String cacheKey = joinField == null ? ""
                        : String.valueOf(joinValue);
                Map<String, Object> injected =
                        byJoinValue.get(cacheKey);
                if (injected == null) {
                    injected = new LinkedHashMap<>();
                    RecordView match = null;
                    if (joinField == null || joinValue != null) {
                        RecordQuery.FilterNode filter =
                                joinField == null ? null
                                : new RecordQuery.FilterNode.Comparison(
                                        joinDeclared.source(),
                                        RecordQuery.FilterOp.EQ,
                                        filterValue(joinValue));
                        try {
                            RecordPage page = recordStore.query(
                                    actor, sourceKey,
                                    new RecordQuery(filter, List.of(),
                                            null, 1, null));
                            if (!page.items().isEmpty()) {
                                match = page.items().get(0);
                            }
                        } catch (RecordStoreException e) {
                            throw refusedFrom(e,
                                    "Không đọc được dataset phụ "
                                    + name);
                        }
                    }
                    for (DatasetField field : secFields) {
                        String prefixed = name + "__" + field.key();
                        if (masked.contains(field.key())) {
                            allMasked.add(prefixed);
                        }
                        injected.put(prefixed, match == null ? null
                                : valueFor(actor, match, field,
                                        catalogFields, masked,
                                        refCache));
                    }
                    byJoinValue.put(cacheKey, injected);
                }
                injectedRows.add(injected);
            }
            perSecondary.add(injectedRows);
        }
        List<Map<String, Object>> out = new ArrayList<>();
        for (int i = 0; i < work.size(); i++) {
            Map<String, Object> copy =
                    new LinkedHashMap<>(work.get(i));
            for (List<Map<String, Object>> injectedRows
                    : perSecondary) {
                copy.putAll(injectedRows.get(i));
            }
            if (headerOnly) {
                copy.put("__headerOnly", true);
            }
            out.add(copy);
        }
        return out;
    }

    /** Join value scoping a zero-line report: the EQ parameter
     *  filter on the master field, else a bound parameter named
     *  after it. Null = header fields stay null (no guessing
     *  another document). */
    private static Object scopedJoinValue(
            Map<String, Object> dataset, String masterField,
            Map<String, Object> boundParameters,
            List<ReportParameterPolicy.FilterBinding> paramFilters) {
        if (paramFilters != null) {
            for (ReportParameterPolicy.FilterBinding binding
                    : paramFilters) {
                if (masterField.equals(binding.field())
                        && "EQ".equals(binding.op())) {
                    return binding.value();
                }
            }
        }
        for (Map<String, Object> entry
                : listOfMaps(dataset.get("filters"))) {
            if (masterField.equals(String.valueOf(entry.get("field")))
                    && "EQ".equals(String.valueOf(
                            entry.getOrDefault("operator", "EQ")))
                    && boundParameters != null
                    && boundParameters.containsKey(
                            String.valueOf(entry.get("parameter")))) {
                return boundParameters.get(
                        String.valueOf(entry.get("parameter")));
            }
        }
        return boundParameters == null ? null
                : boundParameters.get(masterField);
    }

    private static Object filterValue(Object value) {
        if (value instanceof BigDecimal decimal) {
            return decimal.toPlainString();
        }
        if (value instanceof LocalDate
                || value instanceof LocalDateTime) {
            return value.toString();
        }
        return value;
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> listOfMaps(Object raw) {
        if (!(raw instanceof List<?> list)) {
            return List.of();
        }
        List<Map<String, Object>> out = new ArrayList<>();
        for (Object item : list) {
            if (item instanceof Map<?, ?> map) {
                out.add((Map<String, Object>) map);
            }
        }
        return out;
    }

    /** Prefixed {@code name__field} keys of every named
     *  secondary dataset, for fieldKeys/sample parity with the
     *  rows injectSecondary produces. */
    private List<DatasetField> secondaryFields(
            Map<String, Object> dataset) {
        List<DatasetField> out = new ArrayList<>();
        for (Map<String, Object> secondary
                : listOfMaps(dataset.get("secondaryDatasets"))) {
            String name = String.valueOf(secondary.get("name"));
            for (DatasetField field : datasetFields(secondary)) {
                String prefixed = name + "__" + field.key();
                out.add(new DatasetField(prefixed, prefixed,
                        field.type(), field.declaredSensitive()));
            }
        }
        return out;
    }

    private List<String> fieldKeys(List<DatasetField> allFields,
                                   Map<String, Object> dataset) {
        List<String> keys = new ArrayList<>(allFields.stream()
                .map(DatasetField::key).toList());
        secondaryFields(dataset).forEach(
                field -> keys.add(field.key()));
        return List.copyOf(keys);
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
        // Paired C5 F-C5-2: literal-only Pageless page is empty;
        // static bands render from the definition itself.
        if (ReportLiteralOnly.isLiteralOnly(definition)) {
            boolean detail = ReportLiteralOnly
                    .hasDetailContent(definition);
            return new PageResult(
                    detail ? List.of(Map.of()) : List.of(), null,
                    detail ? 1 : 0, List.of(), List.of(), Map.of(),
                    false, "real", List.of());
        }
        Map<String, Object> dataset = dataset(definition);
        String sourceType = String.valueOf(dataset.get("sourceType"));
        String sourceKey = String.valueOf(dataset.get("sourceKey"));
        List<DatasetField> fields = datasetFields(dataset);
        DetailSpec detail = detailSpec(dataset, fields);
        List<DatasetField> allFields = allFields(fields, detail);
        RecordTypeDefinition catalog = catalogDefinition(
                actor, sourceType, sourceKey);
        CompiledAccess compiled = authorize(actor, catalog,
                sourceKey, Operation.READ);
        DetailContext detailCtx = detail == null ? null
                : detailContext(actor, catalog, detail,
                        Operation.READ);
        Set<String> tainted = FieldSensitivity.taintedFieldNames(
                catalog.safeFields());
        Map<String, FieldDef> catalogFields = new LinkedHashMap<>();
        for (FieldDef field : catalog.safeFields()) {
            catalogFields.put(field.name(), field);
        }
        Set<String> masked = maskedFields(fields, catalogFields,
                tainted, compiled, Operation.READ);
        assertFieldsUsable(fields, catalogFields, masked);
        List<RecordQuery.SortKey> sort = request.sortField() != null
                && !request.sortField().isBlank()
                ? runtimeSort(request, fields, catalogFields,
                        masked, compiled)
                : sort(dataset, fields, catalogFields, masked,
                        compiled);
        sort = deterministicSort(
                mergeGroupSort(definition, fields, catalogFields,
                        masked, sort),
                fields, catalogFields, masked, compiled);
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
        Set<String> allMasked = new LinkedHashSet<>(masked);
        List<Map<String, Object>> rows = new ArrayList<>();
        if (detailCtx != null) {
            // Cursor/trang theo master; dong tra ve la dong phang
            // master x dong con cua trang master do. totalCount
            // la tong master (tong dong con toan tap khong biet
            // truoc khi quet; tong footer quet rieng ben duoi).
            allMasked.addAll(detailCtx.masked());
            Flattened flat = flatten(actor, page.items(), fields,
                    catalogFields, masked, detailCtx,
                    TOTALS_SCAN_CAP, new LinkedHashMap<>());
            if (flat.truncated()) {
                throw new Refused("Trang dữ liệu có quá nhiều"
                        + " dòng con; hãy thu hẹp bộ lọc", 400);
            }
            for (Map<String, Object> row : flat.rows()) {
                Map<String, Object> withId =
                        new LinkedHashMap<>();
                withId.put("__rowId", row.get("__masterId"));
                withId.putAll(row);
                rows.add(withId);
            }
        } else {
            Map<String, Object> refCache = new LinkedHashMap<>();
            for (RecordView view : page.items()) {
                rows.add(pageRow(actor, view, fields,
                        catalogFields, masked, refCache));
            }
        }
        // Named secondary header fields bind in Pageless too
        // (READ fence, same masking as the main dataset);
        // without this header__* renders blank only here.
        rows = injectSecondary(actor, dataset, rows,
                Operation.READ, allMasked, new LinkedHashMap<>(),
                boundParameters, paramFilters);
        Map<String, Object> totals = Map.of();
        boolean totalsTruncated = false;
        if (request.includeTotals()) {
            TotalsOutcome outcome = detailCtx != null
                    ? footerTotalsDetail(actor, sourceKey,
                            definition, fields, catalogFields,
                            masked, detailCtx, filter, sort)
                    : footerTotals(actor, sourceKey,
                            definition, fields, masked, filter,
                            sort, page.totalCount());
            totals = outcome.values();
            totalsTruncated = outcome.truncated();
        }
        // Pageless MERGE_ROWS contract: rows group-first, each row
        // carries __merge spans, mergeGroups describes the mode.
        rows = ReportGroupMerge.sortedRows(definition, rows);
        ReportGroupMerge.annotateRows(definition, rows,
                page.nextCursor() != null);
        return new PageResult(rows, page.nextCursor(),
                page.totalCount(), List.copyOf(allMasked),
                fieldKeys(allFields, dataset),
                totals, totalsTruncated, "real",
                ReportGroupMerge.groupMetadata(definition));
    }

    /**
     * MERGE_ROWS pageless contiguity: group fields that live on the
     * queried (master/flat) record lead the query sort so equal
     * Tên hàng rows arrive together across pages; a runtime sort
     * becomes the within-group order. Group fields on detail lines
     * or references cannot query-sort (name resolution / child
     * collection) and fall back to the in-page stable sort plus
     * __merge openEnded annotation.
     */
    private List<RecordQuery.SortKey> mergeGroupSort(
            Map<String, Object> definition,
            List<DatasetField> fields,
            Map<String, FieldDef> catalog,
            Set<String> masked,
            List<RecordQuery.SortKey> sort) {
        if (!ReportGroupMerge.hasMergeGroup(definition)) {
            return sort;
        }
        Map<String, DatasetField> byKey = new LinkedHashMap<>();
        fields.forEach(field -> byKey.put(field.key(), field));
        List<RecordQuery.SortKey> out = new ArrayList<>();
        java.util.Set<String> seen = new java.util.HashSet<>();
        for (Map<String, Object> group
                : ReportGroupMerge.groups(definition)) {
            String fieldKey = group.get("field") instanceof String text
                    ? text : null;
            DatasetField declared = byKey.get(fieldKey);
            if (declared == null || masked.contains(fieldKey)
                    || isReference(catalog, declared)
                    || !catalog.containsKey(declared.source())
                            && !SYSTEM_FIELDS
                                    .containsKey(declared.source())
                    || !sortable(declared.source(), catalog)) {
                // Not query-sortable (no index): the in-page
                // stable sort + openEnded annotation still apply
                // instead of refusing the whole pageless feed.
                continue;
            }
            if (seen.add(declared.source())) {
                out.add(new RecordQuery.SortKey(declared.source(),
                        true));
            }
        }
        for (RecordQuery.SortKey key : sort) {
            if (seen.add(key.field())) {
                out.add(key);
            }
        }
        return out;
    }

    private void assertFieldsUsable(List<DatasetField> fields,
                                    Map<String, FieldDef> catalog,
                                    Set<String> masked) {
        for (DatasetField field : fields) {
            FieldDef catalogField = catalog.get(field.source());
            if (catalogField != null
                    && (catalogField.effectiveKind()
                            == FieldKind.CHILD_COLLECTION
                    || catalogField.effectiveKind()
                            == FieldKind.RELATION)) {
                throw new Refused("Trường " + field.source()
                        + " là tập dòng con/quan hệ; dòng con khai"
                        + " ở dataset.detail, quan hệ chưa dùng"
                        + " được trong báo cáo");
            }
            if (catalogField != null
                    && catalogField.effectiveKind()
                            == FieldKind.REFERENCE
                    && !"STRING".equals(field.type())) {
                throw new Refused("Trường tham chiếu "
                        + field.source()
                        + " chỉ hiển thị tên đích dạng STRING");
            }
            if (catalogField != null && !masked.contains(field.key())) {
                assertTypeCompatible(field, catalogField);
            }
        }
    }

    private static List<DatasetField> allFields(
            List<DatasetField> header, DetailSpec detail) {
        if (detail == null) {
            return header;
        }
        List<DatasetField> all = new ArrayList<>(header);
        all.addAll(detail.fields());
        return List.copyOf(all);
    }

    @SuppressWarnings("unchecked")
    private DetailSpec detailSpec(Map<String, Object> dataset,
                                  List<DatasetField> header) {
        Object raw = dataset.get("detail");
        if (raw == null) {
            return null;
        }
        if (!(raw instanceof Map<?, ?> map)) {
            throw new Refused("Khai báo dòng con không hợp lệ");
        }
        Map<String, Object> detail = (Map<String, Object>) map;
        String childField = String.valueOf(
                detail.get("childField"));
        if (!FIELD_KEY.matcher(childField).matches()) {
            throw new Refused("Trường dòng con không hợp lệ: "
                    + childField);
        }
        List<DatasetField> fields = parseFields(
                detail.get("fields"), "dòng con");
        Set<String> seen = new LinkedHashSet<>();
        header.forEach(f -> seen.add(f.key()));
        for (DatasetField field : fields) {
            if (!seen.add(field.key())) {
                throw new Refused("Khoá trường trùng giữa đầu"
                        + " chứng từ và dòng con: " + field.key());
            }
        }
        return new DetailSpec(childField, fields);
    }

    private DetailContext detailContext(
            ActorContext actor, RecordTypeDefinition catalog,
            DetailSpec detail, Operation operation) {
        FieldDef childField = catalog.safeFields().stream()
                .filter(f -> f.name().equals(detail.childField()))
                .findFirst().orElse(null);
        if (childField == null
                || childField.effectiveKind()
                        != FieldKind.CHILD_COLLECTION
                || childField.child() == null) {
            throw new Refused("Trường " + detail.childField()
                    + " không phải tập dòng con của nguồn báo cáo");
        }
        String childTypeKey = childField.child().childTypeKey();
        RecordTypeDefinition childCatalog = recordStore
                .definition(actor, childTypeKey)
                .orElseThrow(() -> new Refused(
                        "Loại dòng con không tồn tại hoặc không"
                                + " có quyền",
                        404));
        CompiledAccess compiled = authorize(actor, childCatalog,
                childTypeKey, operation);
        Set<String> tainted = FieldSensitivity
                .taintedFieldNames(childCatalog.safeFields());
        Map<String, FieldDef> childFields = new LinkedHashMap<>();
        childCatalog.safeFields().forEach(
                f -> childFields.put(f.name(), f));
        Set<String> masked = maskedFields(detail.fields(),
                childFields, tainted, compiled, operation);
        assertFieldsUsable(detail.fields(), childFields, masked);
        return new DetailContext(detail, childCatalog,
                childFields, masked);
    }

    /**
     * Phang hoa master-detail: moi dong con mot dong bao cao,
     * truong dau chung tu lap lai tren tung dong (nhom theo ma
     * chung tu in dau/chan nhom + subtotal; cung mot tap dong
     * cho PDF/XLSX/DOCX/Pageless nen tong doi chieu duoc).
     * Master khong dong con: mot dong, truong con null,
     * __detailEmpty=true (tong SUM khong doi, dau/chan van in).
     */
    private Flattened flatten(
            ActorContext actor, List<RecordView> masters,
            List<DatasetField> headerFields,
            Map<String, FieldDef> headerCatalog,
            Set<String> headerMasked, DetailContext detail,
            int cap, Map<String, Object> refCache) {
        List<Map<String, Object>> rows = new ArrayList<>();
        boolean truncated = false;
        for (RecordView master : masters) {
            Map<String, Object> header = new LinkedHashMap<>();
            header.put("__masterId", master.id() == null ? null
                    : master.id().toString());
            for (DatasetField field : headerFields) {
                header.put(field.key(), valueFor(actor, master,
                        field, headerCatalog, headerMasked,
                        refCache));
            }
            List<RecordView> children = childrenOf(actor, master,
                    detail.spec().childField());
            if (children.isEmpty()) {
                Map<String, Object> row =
                        new LinkedHashMap<>(header);
                row.put("__detailEmpty", true);
                for (DatasetField field : detail.spec().fields()) {
                    row.put(field.key(), null);
                }
                rows.add(row);
            } else {
                for (RecordView child : children) {
                    Map<String, Object> row =
                            new LinkedHashMap<>(header);
                    row.put("__detailEmpty", false);
                    row.put("__detailId", child.id() == null
                            ? null : child.id().toString());
                    for (DatasetField field
                            : detail.spec().fields()) {
                        row.put(field.key(), valueFor(actor,
                                child, field,
                                detail.childFields(),
                                detail.masked(), refCache));
                    }
                    rows.add(row);
                    if (rows.size() > cap) {
                        truncated = true;
                        break;
                    }
                }
            }
            if (rows.size() > cap) {
                truncated = true;
                break;
            }
        }
        if (truncated) {
            rows = new ArrayList<>(rows.subList(0,
                    Math.min(cap, rows.size())));
        }
        return new Flattened(rows, truncated);
    }

    private List<RecordView> childrenOf(ActorContext actor,
                                        RecordView master,
                                        String childField) {
        List<RecordView> children = new ArrayList<>();
        String cursor = null;
        try {
            while (true) {
                RecordPage page = recordStore.children(actor,
                        master.id(), childField,
                        new RecordQuery(null,
                                List.of(new RecordQuery.SortKey(
                                        "lineNo", true)),
                                cursor, MAX_PAGE_SIZE, null));
                children.addAll(page.items());
                cursor = page.nextCursor();
                if (cursor == null || page.items().isEmpty()) {
                    break;
                }
                if (children.size() > TOTALS_SCAN_CAP) {
                    throw new Refused("Chứng từ có quá nhiều"
                            + " dòng con", 400);
                }
            }
        } catch (RecordStoreException e) {
            // Ngoai pham vi hang/quyen loai con: fail-closed,
            // khong in thieu dong lang le. Loi validation van
            // la 400 nhu duong pageless (F3).
            throw refusedFrom(e, "Không đọc được dòng con của"
                    + " chứng từ");
        }
        return children;
    }

    /** Gia tri mot truong: mask -> null; REFERENCE -> ten dich. */
    private Object valueFor(ActorContext actor, RecordView view,
                            DatasetField field,
                            Map<String, FieldDef> catalog,
                            Set<String> masked,
                            Map<String, Object> refCache) {
        if (masked.contains(field.key())) {
            return null;
        }
        Object raw = rawValue(view, field.source());
        FieldDef catalogField = catalog.get(field.source());
        if (catalogField != null
                && catalogField.effectiveKind()
                        == FieldKind.REFERENCE
                && catalogField.reference() != null) {
            return referenceDisplay(actor, catalogField, raw,
                    refCache);
        }
        return coerce(field, raw);
    }

    /**
     * Ten hien thi cua dich tham chieu: uu tien name/title/code
     * khong nhay cam trong du lieu da qua cong READ cua dich,
     * sau do businessKey; ngoai pham vi/khong doc duoc -> null.
     * Khong bao gio tra UUID tho. Chi ten hien thi (mot truong)
     * nen cong READ dich la du; du lieu dong con/master van
     * bat EXPORT o duong in/xuat.
     */
    private Object referenceDisplay(ActorContext actor,
                                    FieldDef field, Object raw,
                                    Map<String, Object> refCache) {
        if (raw == null) {
            return null;
        }
        String targetType = field.reference().targetTypeKey();
        String cacheKey = targetType + ":" + raw;
        if (refCache.containsKey(cacheKey)) {
            return refCache.get(cacheKey);
        }
        Object display = null;
        try {
            java.util.UUID targetId =
                    java.util.UUID.fromString(raw.toString());
            var target = recordStore.get(actor, targetType,
                    targetId);
            if (target.isPresent()) {
                RecordView view = target.get();
                var targetDef = recordStore.definition(actor,
                        targetType);
                Set<String> sensitive = new LinkedHashSet<>();
                targetDef.ifPresent(def -> def.safeFields()
                        .forEach(f -> {
                            if (f.sensitive()) {
                                sensitive.add(f.name());
                            }
                        }));
                for (String candidate : List.of("name", "title",
                        "displayName", "code")) {
                    Object value = view.data() == null ? null
                            : view.data().get(candidate);
                    if (value instanceof String text
                            && !text.isBlank()
                            && !sensitive.contains(candidate)) {
                        display = text.length() > MAX_STRING
                                ? text.substring(0, MAX_STRING)
                                : text;
                        break;
                    }
                }
                if (display == null
                        && view.businessKey() != null
                        && !view.businessKey().isBlank()) {
                    display = view.businessKey();
                }
            }
        } catch (RuntimeException e) {
            display = null;
        }
        refCache.put(cacheKey, display);
        return display;
    }

    /** Tong footer Pageless tren dong phang master-detail. */
    private TotalsOutcome footerTotalsDetail(
            ActorContext actor, String sourceKey,
            Map<String, Object> definition,
            List<DatasetField> headerFields,
            Map<String, FieldDef> headerCatalog,
            Set<String> headerMasked, DetailContext detail,
            RecordQuery.FilterNode filter,
            List<RecordQuery.SortKey> sort) {
        List<FooterTotal> wanted = footerTotalsOf(definition);
        if (wanted.isEmpty()) {
            return new TotalsOutcome(Map.of(), false);
        }
        List<DatasetField> all = allFields(headerFields,
                detail.spec());
        Set<String> declared = new LinkedHashSet<>();
        all.forEach(f -> declared.add(f.key()));
        Set<String> maskedAll = new LinkedHashSet<>(headerMasked);
        maskedAll.addAll(detail.masked());
        Map<String, Object> values = new LinkedHashMap<>();
        List<FooterTotal> scannable = new ArrayList<>();
        for (FooterTotal total : wanted) {
            if (total.fieldKey() == null
                    || maskedAll.contains(total.fieldKey())
                    || !declared.contains(total.fieldKey())) {
                if (!"COUNT".equals(total.function())) {
                    values.put(total.columnKey(), null);
                } else {
                    scannable.add(total);
                }
            } else {
                scannable.add(total);
            }
        }
        if (scannable.isEmpty()) {
            return new TotalsOutcome(values, false);
        }
        Map<String, java.util.List<Object>> collected =
                new LinkedHashMap<>();
        long flatRows = 0;
        boolean truncated = false;
        String cursor = null;
        Map<String, Object> refCache = new LinkedHashMap<>();
        int maxPages = TOTALS_SCAN_CAP / MAX_PAGE_SIZE + 2;
        for (int pageNo = 0; pageNo < maxPages && !truncated;
                pageNo++) {
            RecordPage page = queryPage(actor, sourceKey, filter,
                    sort, cursor, MAX_PAGE_SIZE);
            Flattened flat = flatten(actor, page.items(),
                    headerFields, headerCatalog, headerMasked,
                    detail, TOTALS_SCAN_CAP, refCache);
            for (Map<String, Object> row : flat.rows()) {
                flatRows++;
                if (flatRows > TOTALS_SCAN_CAP) {
                    truncated = true;
                    break;
                }
                for (FooterTotal total : scannable) {
                    if ("COUNT".equals(total.function())) {
                        continue;
                    }
                    Object raw = row.get(total.fieldKey());
                    if (raw == null) {
                        continue;
                    }
                    if ("SUM".equals(total.function())
                            && total.displayScale() != null) {
                        // Pageless grand total = sum of displayed
                        // (rounded) lines, same as PDF footer.
                        raw = com.example.spike.report.domain
                                .ReportMath.round(raw,
                                        total.displayScale());
                        if (raw == null) {
                            continue;
                        }
                    }
                    if ("SUM".equals(total.function())
                            && total.displayScale() != null) {
                        raw = com.example.spike.report.domain
                                .ReportMath.round(raw,
                                        total.displayScale());
                        if (raw == null) {
                            continue;
                        }
                    }
                    // DISTINCT_COUNT folds values of any type;
                    // numeric aggregates skip non-numbers inside
                    // ReportAggregateMath, never coerce text.
                    collected.computeIfAbsent(total.columnKey(),
                            key -> new java.util.ArrayList<>())
                            .add(raw);
                }
            }
            cursor = page.nextCursor();
            if (cursor == null || page.items().isEmpty()) {
                break;
            }
            if (pageNo == maxPages - 1) {
                truncated = true;
            }
        }
        for (FooterTotal total : scannable) {
            String key = total.columnKey();
            Object value = truncated ? null
                    : "COUNT".equals(total.function()) ? flatRows
                    : com.example.spike.report.domain
                            .ReportAggregateMath.compute(
                                    total.function(),
                                    collected.getOrDefault(key,
                                            java.util.List.of()));
            values.put(key, value);
        }
        return new TotalsOutcome(values, truncated);
    }

    private Map<String, Object> pageRow(
            ActorContext actor, RecordView view,
            List<DatasetField> fields,
            Map<String, FieldDef> catalog, Set<String> masked,
            Map<String, Object> refCache) {
        Map<String, Object> row = new LinkedHashMap<>();
        // Khoa doi chieu dong voi ban in/xuat; dataset field khong
        // the trung (FIELD_KEY bat dau bang chu cai).
        row.put("__rowId", view.id() == null ? null
                : view.id().toString());
        for (DatasetField field : fields) {
            row.put(field.key(), valueFor(actor, view, field,
                    catalog, masked, refCache));
        }
        return row;
    }

    /**
     * Map a recordstore failure to a report refusal: validation
     * / query-field errors are request errors (400, message is
     * safe and actionable); anything else stays a fail-closed
     * 403 with a generic message. Error codes compared as
     * strings to avoid coupling report to recordstore enums.
     */
    private static Refused refusedFrom(RecordStoreException e,
                                       String fallback) {
        if ("RECORD_VALIDATION_FAILED".equals(e.errorCode())
                || "RECORD_QUERY_FIELD_NOT_ALLOWED"
                        .equals(e.errorCode())) {
            return new Refused(e.getMessage(), 400);
        }
        return new Refused(fallback, 403);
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
            throw refusedFrom(e,
                    "Không đọc được nguồn dữ liệu báo cáo");
        }
    }

    /**
     * S8 deterministic order (QA4-01): an undeclared sort used to
     * reach the recordstore empty, which orders by the random
     * record id alone -- stable across runs but meaningless
     * (SKU-000002, 7, 9...), and a declared sort had no
     * tie-breaker, so equal keys shuffled by id too. Now: no
     * declared sort defaults to the first code-like sortable
     * field (the wizard column), else insertion order
     * (createdAt); a declared/runtime/group sort gains the
     * code field then createdAt as tie-breakers within the
     * recordstore 3-key cap. The store still appends id ASC as
     * the final key, so the total order is deterministic.
     * Masked/reference/non-sortable fields are never chosen:
     * ordering by a hidden value would leak it (oracle).
     */
    private List<RecordQuery.SortKey> deterministicSort(
            List<RecordQuery.SortKey> sort,
            List<DatasetField> fields,
            Map<String, FieldDef> catalog, Set<String> masked,
            CompiledAccess compiled) {
        List<RecordQuery.SortKey> out = new ArrayList<>(sort);
        java.util.Set<String> seen = new java.util.HashSet<>();
        out.forEach(key -> seen.add(key.field()));
        // R7 BLIND-07: no implicit code-column sort. Undeclared
        // sort keeps the original (insertion) order; declared
        // sort ties also keep original order via createdAt.
        if (out.isEmpty()) {
            out.add(new RecordQuery.SortKey("createdAt", true));
            seen.add("createdAt");
        }
        if (out.size() < 3 && seen.add("createdAt")) {
            out.add(new RecordQuery.SortKey("createdAt", true));
        }
        return out.size() > 3 ? out.subList(0, 3) : out;
    }

    /** First declared code-like field that may legally order
     *  rows: sortable, unmasked, not a reference display name. */
    private String codeSortField(List<DatasetField> fields,
                                 Map<String, FieldDef> catalog,
                                 Set<String> masked) {
        for (DatasetField field : fields) {
            if (masked.contains(field.key())
                    || isReference(catalog, field)
                    || !sortable(field.source(), catalog)) {
                continue;
            }
            if (isCodeLike(field.key())
                    || isCodeLike(field.source())) {
                return field.source();
            }
        }
        return null;
    }

    static boolean isCodeLike(String name) {
        return com.example.spike.report.domain
                .ReportDatasetOrder.isCodeLike(name);
    }

    private List<RecordQuery.SortKey> runtimeSort(
            PageRequest request, List<DatasetField> fields,
            Map<String, FieldDef> catalog, Set<String> masked,
            CompiledAccess compiled) {
        String field = request.sortField();
        DatasetField declared = fields.stream()
                .filter(f -> f.key().equals(field))
                .findFirst().orElse(null);
        if (declared == null || masked.contains(field)
                || !catalog.containsKey(declared.source())
                        && !SYSTEM_FIELDS
                                .containsKey(declared.source())
                || isReference(catalog, declared)) {
            throw new Refused("Trường sắp xếp không dùng được: "
                    + field, 400);
        }
        String direction = request.sortDirection() == null
                ? "ASC" : request.sortDirection().toUpperCase();
        if (!"ASC".equals(direction) && !"DESC".equals(direction)) {
            throw new Refused("Hướng sắp xếp không hợp lệ: "
                    + direction, 400);
        }
        assertQueryable(compiled, declared.source());
        return List.of(new RecordQuery.SortKey(declared.source(),
                "ASC".equals(direction)));
    }

    /**
     * Recordstore chi sap xep duoc truong indexed/searchable/
     * promotion hoac cot he thong; kiem truoc de tra 400 ro rang
     * thay vi loi truy van sau khi da qua cong quyen.
     */
    private boolean sortable(String field,
                             Map<String, FieldDef> catalog) {
        if (SYSTEM_SORT_FIELDS.contains(field)) {
            return true;
        }
        FieldDef def = catalog.get(field);
        boolean promoted = def != null && (def.aggregatable()
                || def.unique() || def.hasMovement()
                || def.hasRollup());
        return def != null && (def.indexed() || def.searchable()
                || promoted);
    }

    private void assertSortable(String field,
                                Map<String, FieldDef> catalog) {
        if (!sortable(field, catalog)) {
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
                    || !catalog.containsKey(field.source())
                            && !SYSTEM_FIELDS.containsKey(
                                    field.source())
                    || isReference(catalog, field)) {
                // Loc tren truong bi che/ngoai dataset la oracle.
                throw new Refused(
                        "Trường lọc không khả dụng cho báo cáo",
                        403);
            }
            if (!RUNTIME_OPS.contains(op)) {
                throw new Refused("Toán tử lọc không hỗ trợ: "
                        + op, 400);
            }
            FieldDef def = catalog.get(field.source());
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
            assertQueryable(compiled, field.source());
            Object value = coerce(field, runtime.value());
            if (value instanceof BigDecimal decimal) {
                value = decimal.toPlainString();
            } else if (value instanceof LocalDate
                    || value instanceof LocalDateTime) {
                value = value.toString();
            }
            nodes.add(new RecordQuery.FilterNode.Comparison(
                    field.source(),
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
            FieldDef def = catalog.get(field.source());
            if (def == null || masked.contains(field.key())
                    || !"STRING".equals(field.type())
                    || def.effectiveKind()
                            == FieldKind.REFERENCE) {
                continue;
            }
            try {
                assertQueryable(compiled, field.source());
            } catch (Refused notQueryable) {
                continue;
            }
            nodes.add(new RecordQuery.FilterNode.Comparison(
                    field.source(),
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
                               String fieldKey,
                               Map<String, Object> argument,
                               Integer displayScale) {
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
            } else if (total.argument() == null
                    || expressionFieldRefs(total.argument()).stream()
                            .anyMatch(ref -> masked.contains(ref)
                                    || !declared.contains(ref))) {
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
        Map<String, java.util.List<Object>> collected =
                new LinkedHashMap<>();
        long scanned = 0;
        String cursor = null;
        int maxPages = TOTALS_SCAN_CAP / MAX_PAGE_SIZE + 2;
        for (int pageNo = 0; pageNo < maxPages; pageNo++) {
            RecordPage page = queryPage(actor, sourceKey, filter,
                    sort, cursor, MAX_PAGE_SIZE);
            for (RecordView view : page.items()) {
                scanned++;
                Map<String, Object> row = null;
                for (FooterTotal total : scannable) {
                    // PAIRED28-C3 F2: aggregate the column detail
                    // expression value (quantity x unit price),
                    // not the raw field sharing the column key.
                    if (row == null) {
                        row = new LinkedHashMap<>();
                        for (DatasetField field : fields) {
                            row.put(field.key(), coerce(field,
                                    rawValue(view,
                                            field.source())));
                        }
                    }
                    Object raw;
                    try {
                        raw = new ReportExpressionEvaluator()
                                .evaluate(total.argument(),
                                        ReportExpressionEvaluator
                                                .Context.of(row));
                    } catch (RuntimeException e) {
                        continue;
                    }
                    if (raw == null) {
                        continue;
                    }
                    collected.computeIfAbsent(total.columnKey(),
                            key -> new java.util.ArrayList<>())
                            .add(raw);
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
            Object value = truncated ? null
                    : com.example.spike.report.domain
                            .ReportAggregateMath.compute(
                                    total.function(),
                                    collected.getOrDefault(key,
                                            java.util.List.of()));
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
                    String fieldKey = null;
                    Map<String, Object> argument = null;
                    if ("VARIABLE".equals(
                            String.valueOf(expr.get("kind")))) {
                        // Footer VARIABLE (grand total khai bien
                        // nhu mau hoa don): suy ham + truong tu
                        // bien REPORT-scope, de tong Pageless
                        // doi chieu duoc voi PDF/XLSX.
                        String[] resolved = variableTotal(
                                definition,
                                String.valueOf(expr.get("ref")));
                        if (resolved == null) {
                            continue;
                        }
                        function = resolved[0];
                        fieldKey = resolved[1];
                        argument = fieldKey == null ? null
                                : Map.of("kind", "FIELD",
                                        "ref", fieldKey);
                    } else {
                        argument = ReportTableSemantics
                                .columnTotalArgument(column, expr);
                        if (argument != null
                                && "FIELD".equals(String.valueOf(
                                        argument.get("kind")))) {
                            Object ref = argument.get("ref");
                            fieldKey = ref == null ? null
                                    : String.valueOf(ref);
                        }
                    }
                    if (!com.example.spike.report.domain
                            .ReportAggregateMath
                            .isAggregate(function)) {
                        continue;
                    }
                    Object columnKey = column.get("key");
                    if (columnKey != null) {
                        out.add(new FooterTotal(
                                String.valueOf(columnKey), function,
                                fieldKey, argument,
                                com.example.spike.report.domain
                                        .ReportMath.patternScale(
                                                column.get("format")
                                                        instanceof String f
                                                        ? f : null)));
                    }
                }
            }
        }
        return out;
    }

    /** FIELD refs read by an expression, recursively. */
    @SuppressWarnings("unchecked")
    private static Set<String> expressionFieldRefs(
            Map<String, Object> expr) {
        Set<String> refs = new LinkedHashSet<>();
        if (expr == null) {
            return refs;
        }
        if ("FIELD".equals(String.valueOf(expr.get("kind")))
                && expr.get("ref") != null) {
            refs.add(String.valueOf(expr.get("ref")));
        }
        if (expr.get("args") instanceof List<?> args) {
            for (Object arg : args) {
                if (arg instanceof Map<?, ?> argMap) {
                    refs.addAll(expressionFieldRefs(
                            (Map<String, Object>) argMap));
                }
            }
        }
        return refs;
    }

    /** [ham, truong] cua bien tong REPORT-scope, null neu khong. */
    @SuppressWarnings("unchecked")
    private String[] variableTotal(Map<String, Object> definition,
                                   String variableKey) {
        if (!(definition.get("variables") instanceof List<?> list)) {
            return null;
        }
        for (Object item : list) {
            if (!(item instanceof Map<?, ?> raw)) {
                continue;
            }
            Map<String, Object> variable =
                    (Map<String, Object>) raw;
            if (!variableKey.equals(
                    String.valueOf(variable.get("key")))) {
                continue;
            }
            String calculation = String.valueOf(
                    variable.get("calculation"));
            if (!com.example.spike.report.domain
                    .ReportAggregateMath.isAggregate(calculation)) {
                return null;
            }
            if (variable.get("expression") instanceof Map<?, ?> expr
                    && "FIELD".equals(
                            String.valueOf(expr.get("kind")))
                    && expr.get("ref") != null) {
                return new String[] {calculation,
                        String.valueOf(expr.get("ref"))};
            }
            return "COUNT".equals(calculation)
                    ? new String[] {calculation, null} : null;
        }
        return null;
    }

    /**
     * Rows mau client gui cho preview nhap: cat ngoai
     * dataset.fields, ep kieu, cap dong. Khong doc du lieu that,
     * khong dung cho print/export (service chan).
     */
    public Resolved sample(Map<String, Object> definition,
                           List<Map<String, Object>> clientRows,
                           int cap) {
        Map<String, Object> dataset = dataset(definition);
        List<DatasetField> header = datasetFields(dataset);
        List<DatasetField> fields = new ArrayList<>(
                allFields(header, detailSpec(dataset, header)));
        fields.addAll(secondaryFields(dataset));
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
        // 0 rows stay 0: compiler prints ALL_SECTIONS_NO_DETAIL
        // (or NO_DATA band); a fabricated blank row would make
        // COUNT/totals/chart see one null record.
        return new Resolved(rows, input.size(), false, List.of(),
                fields.stream().map(DatasetField::key).toList(),
                "sample");
    }

    private RecordTypeDefinition catalogDefinition(
            ActorContext actor, String sourceType, String sourceKey) {
        if (!"RECORD_TYPE".equals(sourceType)) {
            // Tu choi tuong minh DENIED: nguon khac chua co
            // resolver server voi tenant/RBAC/ABAC + EXPORT.
            throw new Refused("Nguồn dữ liệu chưa được nối"
                    + " an toàn; hiện hỗ trợ Loại bản ghi", 403);
        }
        if (sourceKey == null
                || !SOURCE_KEY.matcher(sourceKey).matches()) {
            throw new Refused(
                    "Nguồn dữ liệu phải là khoá đã đăng ký");
        }
        try {
            return recordStore.definition(actor, sourceKey)
                    .orElseThrow(() -> new Refused(
                            "Nguồn dữ liệu không tồn tại hoặc"
                                    + " không có quyền", 404));
        } catch (RecordStoreException e) {
            // QA gate 2026-12-26 F4: on a profile without the
            // record store (H2/dev) definition() throws instead
            // of returning empty, which surfaced as a raw 500.
            // Not-found stays the unified 404; store
            // unavailability is a sanitized 503.
            if ("RECORD_NOT_FOUND".equals(e.errorCode())) {
                throw new Refused(
                        "Nguồn dữ liệu không tồn tại hoặc không"
                                + " có quyền", 404);
            }
            throw new Refused(
                    "Nguồn dữ liệu tạm thời không khả dụng", 503);
        }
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
            FieldDef catalogField = catalog.get(field.source());
            boolean system = SYSTEM_FIELDS
                    .containsKey(field.source());
            if (field.declaredSensitive()
                    || catalogField != null
                            && (catalogField.sensitive()
                                    || tainted.contains(
                                            field.source())
                                    || computedReadsAbsent(
                                            catalogField, catalog))
                    || catalogField == null && !system
                    || compiled != null && !system
                            && !readable.contains(field.source())) {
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
        Map<String, DatasetField> byKey = new LinkedHashMap<>();
        fields.forEach(field -> byKey.put(field.key(), field));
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
                DatasetField declared = byKey.get(field);
                if (declared == null
                        || masked.contains(field)
                        || !catalog.containsKey(declared.source())
                                && !SYSTEM_FIELDS
                                        .containsKey(declared.source())
                        || isReference(catalog, declared)) {
                    throw new Refused("Trường sắp xếp không dùng"
                            + " được: " + field);
                }
                if (!"ASC".equals(direction)
                        && !"DESC".equals(direction)) {
                    throw new Refused(
                            "Hướng sắp xếp không hợp lệ: " + direction);
                }
                assertQueryable(compiled, declared.source());
                sort.add(new RecordQuery.SortKey(declared.source(),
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
        Map<String, DatasetField> byKey = new LinkedHashMap<>();
        fields.forEach(f -> byKey.put(f.key(), f));
        if (paramFilters != null) {
            for (ReportParameterPolicy.FilterBinding binding
                    : paramFilters) {
                DatasetField declared = byKey.get(binding.field());
                if (declared == null
                        || masked.contains(binding.field())
                        || !catalog.containsKey(declared.source())
                                && !SYSTEM_FIELDS.containsKey(
                                        declared.source())
                        || isReference(catalog, declared)) {
                    // Loc tren truong bi che la oracle do gia tri.
                    throw new Refused(
                            "Trường lọc không khả dụng cho báo cáo",
                            403);
                }
                assertQueryable(compiled, declared.source());
                paramNodes.add(new RecordQuery.FilterNode.Comparison(
                        declared.source(),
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
            // G2-next-C: a fixed filter binds either a declared
            // parameter (run-time value) or a literal authored
            // value (per-table section filter). Exactly one.
            boolean hasLiteral = entry.containsKey("value");
            Object parameterRaw = entry.get("parameter");
            String parameter = parameterRaw == null
                    ? null : String.valueOf(parameterRaw);
            if (hasLiteral == (parameter != null)) {
                throw new Refused(
                        "Bộ lọc phải khai đúng một trong tham số"
                                + " hoặc giá trị cố định: " + field);
            }
            String operator = String.valueOf(
                    entry.getOrDefault("operator", "EQ"));
            DatasetField declared = byKey.get(field);
            FieldDef filterField = catalog.get(field);
            if (declared == null || masked.contains(field)
                    || filterField != null
                            && (filterField.sensitive()
                                    || tainted.contains(field)
                                    || computedReadsAbsent(
                                            filterField, catalog))
                    || !catalog.containsKey(declared.source())
                            && !SYSTEM_FIELDS
                                    .containsKey(declared.source())
                    || isReference(catalog, declared)) {
                throw new Refused(
                        "Trường lọc không dùng được: " + field);
            }
            if (!hasLiteral && (boundParameters == null
                    || !boundParameters.containsKey(parameter))) {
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
            assertQueryable(compiled, declared.source());
            Object value = hasLiteral
                    ? literalFilterValue(entry.get("value"), field)
                    : boundParameters.get(parameter);
            if (op == RecordQuery.FilterOp.IN
                    || op == RecordQuery.FilterOp.RANGE) {
                // Multi-select (IN) and date-range (RANGE) bind a
                // list; a scalar under IN/RANGE, or a list under a
                // scalar operator, fails closed. An empty
                // multi-select restricts nothing; a one-bound
                // date range degrades to GTE/LTE because RANGE
                // downstream needs exactly two non-null bounds.
                if (!(value instanceof List<?> boundList)) {
                    throw new Refused(
                            "Bộ lọc " + operator
                                    + " cần tham số danh sách: "
                                    + parameter);
                }
                if (op == RecordQuery.FilterOp.IN) {
                    if (boundList.isEmpty()) {
                        continue;
                    }
                    if (boundList.size() > 100
                            || boundList.stream().anyMatch(
                                    boundItem -> boundItem == null)) {
                        throw new Refused(
                                "Bộ lọc IN không hợp lệ: "
                                        + parameter);
                    }
                    nodes.add(new RecordQuery.FilterNode
                            .Comparison(declared.source(), op,
                                    queryValues(boundList)));
                    continue;
                }
                if (boundList.size() != 2) {
                    throw new Refused(
                            "Bộ lọc RANGE cần [từ, đến]: "
                                    + parameter);
                }
                Object from = boundList.get(0);
                Object to = boundList.get(1);
                if (from != null && to != null) {
                    nodes.add(new RecordQuery.FilterNode
                            .Comparison(declared.source(), op,
                                    queryValues(boundList)));
                } else if (from != null) {
                    nodes.add(new RecordQuery.FilterNode
                            .Comparison(declared.source(),
                                    RecordQuery.FilterOp.GTE,
                                    queryValue(from)));
                } else if (to != null) {
                    nodes.add(new RecordQuery.FilterNode
                            .Comparison(declared.source(),
                                    RecordQuery.FilterOp.LTE,
                                    queryValue(to)));
                } else {
                    throw new Refused(
                            "Bộ lọc RANGE trống: " + parameter);
                }
                continue;
            }
            if (value instanceof List<?>) {
                throw new Refused(
                        "Bộ lọc " + operator
                                + " không nhận tham số danh sách: "
                                + parameter);
            }
            nodes.add(new RecordQuery.FilterNode.Comparison(
                    declared.source(), op, queryValue(value)));
        }
        nodes.addAll(paramNodes);
        return combine(nodes);
    }

    /** G2-next-C literal filter value: scalar or bounded
     *  scalar list only; anything else fails closed. The
     *  value still binds as a query parameter downstream. */
    private static Object literalFilterValue(
            Object raw, String field) {
        java.util.function.Predicate<Object> scalar = v ->
                v instanceof String text
                        ? text.length() <= 500
                        : v instanceof Number || v instanceof Boolean;
        if (scalar.test(raw)) {
            return raw;
        }
        if (raw instanceof List<?> list && list.size() <= 100
                && list.stream().allMatch(scalar)) {
            return list;
        }
        throw new Refused(
                "Giá trị lọc cố định không hợp lệ: " + field);
    }

    /** Filter comparison value: decimals/dates as exact strings. */
    private static Object queryValue(Object value) {
        if (value instanceof BigDecimal decimal) {
            return decimal.toPlainString();
        }
        if (value instanceof LocalDate
                || value instanceof LocalDateTime) {
            return value.toString();
        }
        return value;
    }

    private static List<Object> queryValues(List<?> values) {
        return values.stream()
                .map(ReportDatasetResolver::queryValue).toList();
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

    private List<DatasetField> datasetFields(
            Map<String, Object> dataset) {
        return parseFields(dataset.get("fields"),
                "nguồn dữ liệu");
    }

    @SuppressWarnings("unchecked")
    private List<DatasetField> parseFields(Object rawList,
                                           String what) {
        if (!(rawList instanceof List<?> list)
                || list.isEmpty()) {
            throw new Refused("Chưa khai trường nào cho " + what);
        }
        if (list.size() > MAX_FIELDS) {
            throw new Refused("Khai quá nhiều trường cho " + what);
        }
        List<DatasetField> fields = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        for (Object item : list) {
            if (!(item instanceof Map<?, ?> raw)) {
                throw new Refused("Khai báo trường không hợp lệ");
            }
            Map<String, Object> field = (Map<String, Object>) raw;
            String key = String.valueOf(field.get("key"));
            String source = field.get("source") == null ? key
                    : String.valueOf(field.get("source"));
            String type = String.valueOf(
                    field.getOrDefault("type", "STRING"));
            if (!FIELD_KEY.matcher(key).matches()
                    || !FIELD_KEY.matcher(source).matches()
                    || !seen.add(key)) {
                throw new Refused("Khoá trường không hợp lệ: "
                        + key);
            }
            fields.add(new DatasetField(key, source, type,
                    Boolean.TRUE.equals(field.get("sensitive"))));
        }
        return fields;
    }

    private static boolean isReference(
            Map<String, FieldDef> catalog, DatasetField field) {
        FieldDef def = catalog.get(field.source());
        return def != null && def.effectiveKind()
                == FieldKind.REFERENCE;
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
            case "money" -> "MONEY";
            case "decimal", "quantity", "integer", "long", "int",
                    "number", "double", "float" -> "NUMBER";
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
        return coerce(field, value,
                com.example.spike.report.domain.ReportMath.DEFAULT_ZONE);
    }

    private Object coerce(DatasetField field, Object value,
            java.time.ZoneId zone) {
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
                // robert4: an Instant is a point in time; the
                // report zone decides its wall date/time. The
                // old UTC naive conversion printed 7h early in
                // Asia/Ho_Chi_Minh and the wrong date at midnight.
                case "DATE" -> value instanceof Instant instant
                        ? LocalDateTime.ofInstant(instant, zone)
                                .toLocalDate()
                        : ReportParameters.dateValue(field.key(), value, zone);
                case "DATETIME" -> value instanceof Instant instant
                        ? LocalDateTime.ofInstant(instant, zone)
                        : ReportParameters.dateTimeValue(
                                field.key(), value, zone);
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
