package com.example.spike.report.application;

import java.math.BigDecimal;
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

    private static final Pattern SOURCE_KEY =
            Pattern.compile("^[A-Za-z][A-Za-z0-9_-]{0,127}$");
    private static final Pattern FIELD_KEY =
            Pattern.compile("^[A-Za-z][A-Za-z0-9_]{0,63}$");
    private static final int MAX_FIELDS = 200;
    private static final int MAX_FILTERS = 20;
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
        for (DatasetField field : fields) {
            FieldDef catalogField = catalogFields.get(field.key());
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
        List<RecordQuery.SortKey> sort = sort(dataset, fields,
                catalogFields, masked, compiled);
        RecordQuery.FilterNode filter = filter(dataset, catalogFields,
                masked, compiled, boundParameters, paramFilters,
                fields);
        int definitionMaxRows = dataset.get("maxRows") instanceof Number n
                ? n.intValue() : cap;
        if (definitionMaxRows < 1) {
            throw new Refused("Giới hạn dòng không hợp lệ");
        }
        int effectiveCap = Math.min(cap, definitionMaxRows);
        RecordPage page;
        try {
            page = recordStore.query(actor, sourceKey,
                    new RecordQuery(filter, sort, null,
                            effectiveCap, 0));
        } catch (RecordStoreException e) {
            throw new Refused("Không đọc được nguồn dữ liệu báo cáo",
                    403);
        }
        boolean truncated = page.totalCount() > effectiveCap;
        if (truncated && !allowTruncate) {
            throw new Refused("Dữ liệu vượt giới hạn " + effectiveCap
                    + " dòng của báo cáo; hãy thu hẹp bộ lọc");
        }
        List<Map<String, Object>> rows = new ArrayList<>();
        for (RecordView view : page.items()) {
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
        return new Resolved(rows, page.totalCount(), truncated,
                List.copyOf(masked),
                fields.stream().map(DatasetField::key).toList(),
                "real");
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
            List<DatasetField> fields) {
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
            if (masked.contains(field)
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
        }
    }
}
