package com.example.spike.report.domain;

import com.example.spike.report.api.ReportValidationError;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Semantic validator for a parsed {@code ReportDefinition} (schema v1).
 * The JSON Schema in {@code contracts/report} checks shape; this class
 * checks everything a schema cannot: duplicate keys, dangling references,
 * group/sort consistency, band rules, printable-area bounds, expression
 * allowlists and aggregate scoping. Input is the definition already parsed
 * into plain maps/lists/scalars so the module needs no JSON dependency;
 * callers convert with their JSON library at the boundary.
 *
 * <p>Fail-closed: anything unrecognised is an error, never ignored.
 */
public final class ReportDefinitionValidator {

    public static final int SUPPORTED_SCHEMA_VERSION = 1;
    public static final int MAX_GROUPS = 2;
    public static final int MAX_EXPRESSION_DEPTH = 32;
    public static final int MAX_EXPRESSION_NODES = 500;
    public static final int MAX_ROWS_LIMIT = 100_000;

    private static final Pattern KEY = Pattern.compile("^[A-Za-z][A-Za-z0-9_]{0,63}$");
    private static final Set<String> SOURCE_TYPES =
            Set.of("RECORD_TYPE", "GRID_VIEW", "SAVED_QUERY", "DATA_OBJECT",
                    // Design-time sample only: the real render path
                    // refuses SAMPLE, sample render refuses the rest.
                    "SAMPLE");
    private static final Set<String> ELEMENT_TYPES = Set.of("TEXT", "FIELD",
            "IMAGE", "LINE", "SHAPE", "TABLE", "CHART", "BARCODE",
            "QR_CODE", "SIGNATURE", "PAGE_NUMBER", "CROSSTAB",
            "SUBREPORT", "CONTAINER", "PAGE_BREAK", "TOC", "CHECKBOX",
            "GAUGE", "SPARKLINE", "MAP");
    private static final Set<String> AGGREGATIONS =
            Set.of("SUM", "COUNT", "AVERAGE", "MIN", "MAX");
    private static final java.util.regex.Pattern REPORT_KEY =
            java.util.regex.Pattern.compile("^[a-z][a-z0-9_-]{1,63}$");
    public static final int MAX_CONTAINER_DEPTH = 3;
    public static final int MAX_SUBREPORTS = 10;
    private static final Set<String> BAND_TYPES = Set.of("TITLE", "PAGE_HEADER",
            "GROUP_HEADER", "DETAIL", "GROUP_FOOTER", "SUMMARY", "PAGE_FOOTER", "NO_DATA");
    private static final Set<String> GROUP_BANDS = Set.of("GROUP_HEADER", "GROUP_FOOTER");
    private static final Set<String> FUNCTIONS = Set.of("SUM", "COUNT", "AVERAGE", "MIN",
            "MAX", "ROUND", "ABS", "COALESCE", "FORMAT_DATE", "FORMAT_NUMBER");
    private static final Set<String> AGGREGATES = Set.of("SUM", "COUNT", "AVERAGE", "MIN", "MAX");
    private static final Set<String> OPERATORS = Set.of("ADD", "SUBTRACT", "MULTIPLY",
            "DIVIDE", "EQ", "NE", "GT", "GTE", "LT", "LTE", "AND", "OR", "NOT");
    private static final Set<String> LOCALES = Set.of("vi-VN", "en-US");
    private static final Set<String> FORMATS = Set.of("#,##0", "#,##0.##", "#,##0.00",
            "dd/MM/yyyy", "dd/MM/yyyy HH:mm", "yyyy-MM-dd", "0.00%");
    /** Page sizes in millimetres, portrait: width x height. */
    private static final Map<String, double[]> PAGE_MM = Map.of(
            "A4", new double[]{210, 297},
            "A5", new double[]{148, 210},
            "LETTER", new double[]{216, 279});
    private static final double PT_TO_MM = 25.4 / 72.0;
    private static final double EPSILON_MM = 0.5;

    /** Mutable per-run state: reference sets and the expression node budget. */
    private static final class Ctx {
        final List<ReportValidationError> errors = new ArrayList<>();
        final Set<String> fields = new HashSet<>();
        final Set<String> parameters = new HashSet<>();
        final Set<String> variables = new HashSet<>();
        final Set<String> groups = new HashSet<>();
        final Set<String> styles = new HashSet<>();
        int expressionNodes;
        int subreports;
        String reportKey;

        void error(String code, String path, String message) {
            errors.add(new ReportValidationError(code, path, message));
        }
    }

    public List<ReportValidationError> validate(Map<String, Object> definition) {
        Ctx ctx = new Ctx();
        if (definition == null) {
            ctx.error("REPORT_EMPTY", "$", "Định nghĩa báo cáo trống");
            return ctx.errors;
        }
        Object version = definition.get("schemaVersion");
        if (!(version instanceof Number n) || n.intValue() != SUPPORTED_SCHEMA_VERSION) {
            ctx.error("REPORT_SCHEMA_VERSION", "$.schemaVersion",
                    "Phiên bản schema báo cáo không được hỗ trợ");
        }
        ctx.reportKey = str(definition.get("key"));
        Object locale = definition.get("locale");
        if (locale != null && !LOCALES.contains(String.valueOf(locale))) {
            ctx.error("REPORT_LOCALE", "$.locale", "Ngôn ngữ báo cáo không thuộc danh sách cho phép");
        }
        collectKeys(ctx, list(definition.get("parameters")), "$.parameters", ctx.parameters);
        collectKeys(ctx, list(definition.get("styles")), "$.styles", ctx.styles);
        validateDataset(ctx, map(definition.get("dataset")));
        List<Map<String, Object>> groups = list(definition.get("groups"));
        validateGroups(ctx, groups, map(definition.get("dataset")));
        validateVariables(ctx, list(definition.get("variables")));
        double printableMm = printableWidthMm(ctx, map(definition.get("page")));
        validateBands(ctx, list(definition.get("bands")), printableMm);
        if (ctx.expressionNodes > MAX_EXPRESSION_NODES) {
            ctx.error("REPORT_EXPRESSION_BUDGET", "$",
                    "Biểu thức vượt quá giới hạn " + MAX_EXPRESSION_NODES + " nút");
        }
        return ctx.errors;
    }

    private void validateDataset(Ctx ctx, Map<String, Object> dataset) {
        if (dataset == null) {
            ctx.error("REPORT_DATASET_MISSING", "$.dataset", "Báo cáo chưa khai nguồn dữ liệu");
            return;
        }
        if (!SOURCE_TYPES.contains(str(dataset.get("sourceType")))) {
            ctx.error("REPORT_DATASET_SOURCE", "$.dataset.sourceType",
                    "Loại nguồn dữ liệu không thuộc danh sách cho phép");
        }
        String sourceKey = str(dataset.get("sourceKey"));
        if (sourceKey == null || sourceKey.isBlank()
                || sourceKey.contains("://") || sourceKey.contains(";")) {
            ctx.error("REPORT_DATASET_SOURCE_KEY", "$.dataset.sourceKey",
                    "Nguồn dữ liệu phải là khoá đã đăng ký, không phải URL hay truy vấn");
        }
        collectKeys(ctx, list(dataset.get("fields")), "$.dataset.fields", ctx.fields);
        if (ctx.fields.isEmpty()) {
            ctx.error("REPORT_DATASET_FIELDS", "$.dataset.fields", "Nguồn dữ liệu chưa khai trường nào");
        }
        Object maxRows = dataset.get("maxRows");
        if (maxRows instanceof Number n && (n.intValue() < 1 || n.intValue() > MAX_ROWS_LIMIT)) {
            ctx.error("REPORT_DATASET_MAX_ROWS", "$.dataset.maxRows",
                    "Giới hạn dòng phải từ 1 đến " + MAX_ROWS_LIMIT);
        }
        for (Map<String, Object> sort : list(dataset.get("sort"))) {
            if (!ctx.fields.contains(str(sort.get("field")))) {
                ctx.error("REPORT_SORT_FIELD", "$.dataset.sort",
                        "Trường sắp xếp không tồn tại trong nguồn dữ liệu");
            }
        }
    }

    private void validateGroups(Ctx ctx, List<Map<String, Object>> groups,
                                Map<String, Object> dataset) {
        if (groups.size() > MAX_GROUPS) {
            ctx.error("REPORT_GROUP_LIMIT", "$.groups",
                    "Báo cáo chỉ hỗ trợ tối đa " + MAX_GROUPS + " cấp nhóm");
        }
        collectKeys(ctx, groups, "$.groups", ctx.groups);
        List<String> groupFields = new ArrayList<>();
        for (Map<String, Object> group : groups) {
            String field = str(group.get("field"));
            groupFields.add(field);
            if (!ctx.fields.contains(field)) {
                ctx.error("REPORT_GROUP_FIELD", "$.groups",
                        "Trường nhóm không tồn tại trong nguồn dữ liệu");
            }
        }
        if (dataset != null && !groupFields.isEmpty()) {
            List<Map<String, Object>> sort = list(dataset.get("sort"));
            for (int i = 0; i < groupFields.size(); i++) {
                if (i >= sort.size() || !groupFields.get(i).equals(str(sort.get(i).get("field")))) {
                    ctx.error("REPORT_GROUP_SORT", "$.dataset.sort",
                            "Thứ tự sắp xếp phải bắt đầu bằng các trường nhóm theo đúng thứ tự");
                    break;
                }
            }
        }
    }

    private void validateVariables(Ctx ctx, List<Map<String, Object>> variables) {
        Set<String> declaredBefore = new HashSet<>();
        for (Map<String, Object> variable : variables) {
            String key = str(variable.get("key"));
            if (key == null || !KEY.matcher(key).matches()) {
                ctx.error("REPORT_KEY", "$.variables", "Khoá biến không hợp lệ");
                continue;
            }
            if (!ctx.variables.add(key)) {
                ctx.error("REPORT_KEY_DUPLICATE", "$.variables", "Khoá biến bị trùng: " + key);
            }
            String reset = str(variable.get("resetScope"));
            String increment = str(variable.get("incrementScope"));
            if ("GROUP".equals(reset) && !ctx.groups.contains(str(variable.get("resetGroup")))) {
                ctx.error("REPORT_VARIABLE_GROUP", "$.variables",
                        "Biến đặt lại theo nhóm phải khai nhóm hợp lệ");
            }
            if ("GROUP".equals(increment)
                    && !ctx.groups.contains(str(variable.get("incrementGroup")))) {
                ctx.error("REPORT_VARIABLE_GROUP", "$.variables",
                        "Biến tăng theo nhóm phải khai nhóm hợp lệ");
            }
            // A variable may only reference variables declared before it:
            // validate its expression against the earlier set, then publish.
            Set<String> saved = new HashSet<>(ctx.variables);
            ctx.variables.retainAll(declaredBefore);
            validateExpression(ctx, map(variable.get("expression")),
                    "$.variables." + key + ".expression", true, false, 0);
            ctx.variables.clear();
            ctx.variables.addAll(saved);
            declaredBefore.add(key);
        }
    }

    private double printableWidthMm(Ctx ctx, Map<String, Object> page) {
        if (page == null) {
            ctx.error("REPORT_PAGE_MISSING", "$.page", "Báo cáo chưa khai khổ trang");
            return 0;
        }
        double[] size = PAGE_MM.get(str(page.get("size")));
        if (size == null) {
            ctx.error("REPORT_PAGE_SIZE", "$.page.size", "Khổ trang không thuộc danh sách cho phép");
            return 0;
        }
        double width = "LANDSCAPE".equals(str(page.get("orientation"))) ? size[1] : size[0];
        Map<String, Object> margins = map(page.get("margins"));
        double left = margins == null ? 0 : lengthMm(map(margins.get("left")));
        double right = margins == null ? 0 : lengthMm(map(margins.get("right")));
        double printable = width - left - right;
        if (printable <= 0) {
            ctx.error("REPORT_PAGE_MARGINS", "$.page.margins", "Lề trang vượt quá chiều rộng trang");
        }
        return printable;
    }

    private void validateBands(Ctx ctx, List<Map<String, Object>> bands, double printableMm) {
        if (bands.isEmpty()) {
            ctx.error("REPORT_BANDS_EMPTY", "$.bands", "Báo cáo chưa có dải nội dung nào");
            return;
        }
        Set<String> bandKeys = new HashSet<>();
        Set<String> singleBands = new HashSet<>();
        int detailCount = 0;
        for (Map<String, Object> band : bands) {
            String key = str(band.get("key"));
            String type = str(band.get("type"));
            String path = "$.bands." + key;
            if (key == null || !bandKeys.add(key)) {
                ctx.error("REPORT_KEY_DUPLICATE", "$.bands", "Khoá dải bị trùng hoặc trống");
            }
            if (!BAND_TYPES.contains(type)) {
                ctx.error("REPORT_BAND_TYPE", path, "Loại dải không thuộc danh sách cho phép");
                continue;
            }
            if ("DETAIL".equals(type)) {
                detailCount++;
            }
            if (!GROUP_BANDS.contains(type) && !singleBands.add(type)) {
                ctx.error("REPORT_BAND_DUPLICATE", path, "Loại dải này chỉ được khai một lần");
            }
            String groupKey = str(band.get("groupKey"));
            if (GROUP_BANDS.contains(type) && !ctx.groups.contains(groupKey)) {
                ctx.error("REPORT_BAND_GROUP", path,
                        "Dải đầu/cuối nhóm phải gắn với nhóm hợp lệ");
            }
            if (!GROUP_BANDS.contains(type) && groupKey != null) {
                ctx.error("REPORT_BAND_GROUP", path, "Dải này không được khai nhóm");
            }
            if (band.get("printWhen") != null) {
                validateExpression(ctx, map(band.get("printWhen")),
                        path + ".printWhen", false, false, 0);
            }
            for (Map<String, Object> element : list(band.get("elements"))) {
                validateElement(ctx, element, path, printableMm, 0);
            }
        }
        if (detailCount != 1) {
            ctx.error("REPORT_BAND_DETAIL", "$.bands",
                    "Báo cáo phải có đúng một dải chi tiết");
        }
    }

    private void validateElement(Ctx ctx, Map<String, Object> element, String bandPath,
                                 double printableMm, int depth) {
        String key = str(element.get("key"));
        String path = bandPath + ".elements." + key;
        double x = lengthMm(map(element.get("x")));
        double width = lengthMm(map(element.get("width")));
        double height = lengthMm(map(element.get("height")));
        if (width <= 0 || height <= 0 || x < 0) {
            ctx.error("REPORT_ELEMENT_SIZE", path, "Kích thước phần tử phải lớn hơn 0");
        }
        if (printableMm > 0 && x + width > printableMm + EPSILON_MM) {
            ctx.error("REPORT_ELEMENT_OVERFLOW", path,
                    "Phần tử vượt quá chiều rộng in được của trang");
        }
        String styleKey = str(element.get("styleKey"));
        if (styleKey != null && !ctx.styles.contains(styleKey)) {
            ctx.error("REPORT_STYLE_REF", path, "Kiểu trình bày không tồn tại");
        }
        String format = str(element.get("format"));
        if (format != null && !FORMATS.contains(format)) {
            ctx.error("REPORT_FORMAT", path, "Định dạng không thuộc danh sách cho phép");
        }
        String type = str(element.get("type"));
        if (!ELEMENT_TYPES.contains(type)) {
            ctx.error("REPORT_ELEMENT_TYPE", path,
                    "Loại phần tử không thuộc danh sách cho phép");
            return;
        }
        validateElementSpec(ctx, element, type, path, printableMm, depth);
        if (element.get("expression") != null) {
            validateExpression(ctx, map(element.get("expression")),
                    path + ".expression", false, false, 0);
        }
        if (element.get("printWhen") != null) {
            validateExpression(ctx, map(element.get("printWhen")),
                    path + ".printWhen", false, false, 0);
        }
        Map<String, Object> table = map(element.get("table"));
        if (table != null) {
            double columnsMm = 0;
            for (Map<String, Object> column : list(table.get("columns"))) {
                columnsMm += lengthMm(map(column.get("width")));
                validateExpression(ctx, map(column.get("expression")),
                        path + ".table.columns", false, false, 0);
                if (column.get("footerExpression") != null) {
                    validateExpression(ctx, map(column.get("footerExpression")),
                            path + ".table.columns.footer", true, false, 0);
                }
            }
            if (columnsMm > width + EPSILON_MM) {
                ctx.error("REPORT_TABLE_WIDTH", path,
                        "Tổng chiều rộng cột vượt quá chiều rộng bảng");
            }
        }
        Map<String, Object> chart = map(element.get("chart"));
        if (chart != null) {
            validateExpression(ctx, map(chart.get("categoryExpression")),
                    path + ".chart.category", false, false, 0);
            validateExpression(ctx, map(chart.get("valueExpression")),
                    path + ".chart.value", false, false, 0);
        }
    }

    /** Per-type spec checks for the catalog elements (fail-closed). */
    private void validateElementSpec(Ctx ctx, Map<String, Object> element,
                                     String type, String path,
                                     double printableMm, int depth) {
        switch (type) {
            case "SIGNATURE" -> {
                if (str(element.get("text")) == null
                        && element.get("expression") == null) {
                    ctx.error("REPORT_ELEMENT_TEXT", path,
                            "Phần tử chữ cần nội dung hoặc biểu thức");
                }
            }
            case "FIELD", "BARCODE", "QR_CODE", "CHECKBOX" -> {
                if (element.get("expression") == null) {
                    ctx.error("REPORT_ELEMENT_EXPRESSION", path,
                            "Phần tử cần biểu thức giá trị");
                }
            }
            case "SHAPE" -> {
                String kind = str(element.get("shapeKind"));
                if (kind != null && !Set.of("RECTANGLE", "ELLIPSE",
                        "ROUNDED_RECTANGLE").contains(kind)) {
                    ctx.error("REPORT_SHAPE_KIND", path,
                            "Hình khối không thuộc danh sách cho phép");
                }
            }
            case "LINE" -> {
                String direction = str(element.get("direction"));
                if (direction != null && !Set.of("HORIZONTAL",
                        "VERTICAL").contains(direction)) {
                    ctx.error("REPORT_LINE_DIRECTION", path,
                            "Hướng đường kẻ không hợp lệ");
                }
            }
            case "CONTAINER" -> {
                if (depth >= MAX_CONTAINER_DEPTH) {
                    ctx.error("REPORT_CONTAINER_DEPTH", path,
                            "Khung chứa lồng quá sâu");
                    return;
                }
                List<Map<String, Object>> children =
                        list(map(element.get("container")) == null ? null
                                : map(element.get("container"))
                                        .get("elements"));
                if (children.isEmpty() || children.size() > 100) {
                    ctx.error("REPORT_CONTAINER_ELEMENTS", path,
                            "Khung chứa cần từ 1 đến 100 phần tử con");
                }
                for (Map<String, Object> child : children) {
                    validateElement(ctx, child, path, printableMm,
                            depth + 1);
                }
            }
            case "CROSSTAB" -> {
                Map<String, Object> spec = map(element.get("crosstab"));
                if (spec == null
                        || !ctx.fields.contains(str(spec.get("rowField")))
                        || !ctx.fields.contains(str(spec.get("columnField")))
                        || !ctx.fields.contains(str(spec.get("measureField")))) {
                    ctx.error("REPORT_CROSSTAB_FIELDS", path,
                            "Bảng chéo cần trường dòng, cột và giá trị hợp lệ");
                } else if (!AGGREGATIONS.contains(
                        str(spec.get("aggregation")))) {
                    ctx.error("REPORT_CROSSTAB_AGGREGATION", path,
                            "Phép tổng hợp bảng chéo không hợp lệ");
                }
                if (spec != null && spec.get("format") != null
                        && !FORMATS.contains(str(spec.get("format")))) {
                    ctx.error("REPORT_FORMAT", path,
                            "Định dạng không thuộc danh sách cho phép");
                }
            }
            case "SUBREPORT" -> {
                ctx.subreports++;
                if (ctx.subreports > MAX_SUBREPORTS) {
                    ctx.error("REPORT_SUBREPORT_LIMIT", path,
                            "Quá nhiều báo cáo con");
                }
                Map<String, Object> spec = map(element.get("subreport"));
                String reportKey = spec == null ? null
                        : str(spec.get("reportKey"));
                if (reportKey == null
                        || !REPORT_KEY.matcher(reportKey).matches()) {
                    ctx.error("REPORT_SUBREPORT_KEY", path,
                            "Báo cáo con phải tham chiếu khoá đã đăng ký");
                } else if (reportKey.equals(ctx.reportKey)) {
                    ctx.error("REPORT_SUBREPORT_SELF", path,
                            "Báo cáo không được chứa chính nó");
                }
                if (spec != null) {
                    for (Map<String, Object> mapping
                            : list(spec.get("parameters"))) {
                        if (!KEY.matcher(String.valueOf(
                                mapping.get("key"))).matches()) {
                            ctx.error("REPORT_SUBREPORT_PARAMETER", path,
                                    "Tham số báo cáo con không hợp lệ");
                        }
                        validateExpression(ctx,
                                map(mapping.get("expression")),
                                path + ".subreport.parameters",
                                false, false, 0);
                    }
                }
            }
            case "TOC" -> {
                List<Map<String, Object>> entries =
                        list(map(element.get("toc")) == null ? null
                                : map(element.get("toc")).get("entries"));
                if (entries.isEmpty() || entries.size() > 100) {
                    ctx.error("REPORT_TOC_ENTRIES", path,
                            "Mục lục cần từ 1 đến 100 mục");
                }
                for (Map<String, Object> entry : entries) {
                    String label = str(entry.get("label"));
                    Object level = entry.get("level");
                    if (label == null || label.isBlank()
                            || label.length() > 200
                            || (level instanceof Number n
                                    && (n.intValue() < 1
                                            || n.intValue() > 3))) {
                        ctx.error("REPORT_TOC_ENTRY", path,
                                "Mục mục lục không hợp lệ");
                    }
                }
            }
            case "GAUGE" -> {
                Map<String, Object> spec = map(element.get("gauge"));
                if (element.get("expression") == null || spec == null
                        || !(spec.get("min") instanceof Number min)
                        || !(spec.get("max") instanceof Number max)
                        || max.doubleValue() <= min.doubleValue()) {
                    ctx.error("REPORT_GAUGE_RANGE", path,
                            "Đồng hồ đo cần biểu thức và khoảng min < max");
                }
            }
            case "SPARKLINE" -> {
                Map<String, Object> spec = map(element.get("sparkline"));
                if (spec == null
                        || !ctx.fields.contains(str(spec.get("valueField")))) {
                    ctx.error("REPORT_SPARKLINE_FIELD", path,
                            "Đường xu hướng cần trường giá trị hợp lệ");
                }
            }
            case "MAP" -> {
                Map<String, Object> spec = map(element.get("map"));
                if (spec == null
                        || !ctx.fields.contains(str(spec.get("regionField")))
                        || (!"COUNT".equals(str(spec.get("aggregation")))
                                && !ctx.fields.contains(
                                        str(spec.get("valueField"))))) {
                    ctx.error("REPORT_MAP_FIELDS", path,
                            "Bản đồ cần trường vùng và giá trị hợp lệ");
                } else if (!Set.of("SUM", "COUNT").contains(
                        str(spec.get("aggregation")))) {
                    ctx.error("REPORT_MAP_AGGREGATION", path,
                            "Phép tổng hợp bản đồ chỉ nhận tổng hoặc đếm");
                }
            }
            default -> {
                // TABLE/CHART/IMAGE/PAGE_NUMBER/PAGE_BREAK: checked
                // by the shared expression/table/chart paths.
            }
        }
    }

    /**
     * @param aggregateScope true inside a variable or table footer, the only
     *                       places aggregate functions may appear
     * @param insideAggregate true when already under an aggregate function
     */
    private void validateExpression(Ctx ctx, Map<String, Object> expr, String path,
                                    boolean aggregateScope, boolean insideAggregate, int depth) {
        if (expr == null) {
            ctx.error("REPORT_EXPRESSION_EMPTY", path, "Biểu thức trống");
            return;
        }
        ctx.expressionNodes++;
        if (depth > MAX_EXPRESSION_DEPTH) {
            ctx.error("REPORT_EXPRESSION_DEPTH", path, "Biểu thức lồng quá sâu");
            return;
        }
        String kind = str(expr.get("kind"));
        switch (kind == null ? "" : kind) {
            case "LITERAL" -> {
                Object value = expr.get("value");
                if (value != null && !(value instanceof String)
                        && !(value instanceof Number) && !(value instanceof Boolean)) {
                    ctx.error("REPORT_EXPRESSION_LITERAL", path,
                            "Giá trị cố định chỉ nhận chữ, số, đúng/sai hoặc trống");
                }
                if (value instanceof String text && text.length() > 500) {
                    ctx.error("REPORT_EXPRESSION_LITERAL", path,
                            "Giá trị cố định vượt quá 500 ký tự");
                }
            }
            case "FIELD" -> requireRef(ctx, ctx.fields, expr, path, "Trường dữ liệu không tồn tại");
            case "PARAMETER" -> requireRef(ctx, ctx.parameters, expr, path,
                    "Tham số không tồn tại");
            case "VARIABLE" -> requireRef(ctx, ctx.variables, expr, path,
                    "Biến không tồn tại hoặc khai báo sau điểm dùng");
            case "FUNCTION" -> {
                String function = str(expr.get("function"));
                if (!FUNCTIONS.contains(function)) {
                    ctx.error("REPORT_EXPRESSION_FUNCTION", path,
                            "Hàm không thuộc danh sách cho phép");
                }
                List<Map<String, Object>> fnArgs = list(expr.get("args"));
                int arity = fnArgs.size();
                boolean arityOk = switch (function == null ? "" : function) {
                    case "SUM", "COUNT", "AVERAGE", "MIN", "MAX", "ABS",
                            "FORMAT_DATE", "FORMAT_NUMBER" -> arity == 1;
                    case "ROUND" -> arity == 1 || arity == 2;
                    case "COALESCE" -> arity >= 2 && arity <= 10;
                    default -> false;
                };
                if (FUNCTIONS.contains(function) && !arityOk) {
                    ctx.error("REPORT_EXPRESSION_ARITY", path,
                            "Số đối số của hàm không đúng");
                }
                boolean aggregate = AGGREGATES.contains(function);
                if (aggregate && !aggregateScope) {
                    ctx.error("REPORT_EXPRESSION_AGGREGATE_SCOPE", path,
                            "Hàm tổng hợp chỉ dùng trong biến hoặc chân bảng");
                }
                if (aggregate && insideAggregate) {
                    ctx.error("REPORT_EXPRESSION_AGGREGATE_NESTED", path,
                            "Không lồng hàm tổng hợp trong hàm tổng hợp");
                }
                for (Map<String, Object> arg : list(expr.get("args"))) {
                    validateExpression(ctx, arg, path, aggregateScope,
                            insideAggregate || aggregate, depth + 1);
                }
            }
            case "BINARY" -> {
                if (!OPERATORS.contains(str(expr.get("operator")))) {
                    ctx.error("REPORT_EXPRESSION_OPERATOR", path,
                            "Toán tử không thuộc danh sách cho phép");
                }
                List<Map<String, Object>> args = list(expr.get("args"));
                boolean unary = "NOT".equals(str(expr.get("operator")));
                if (args.size() != (unary ? 1 : 2)) {
                    ctx.error("REPORT_EXPRESSION_ARITY", path, "Số đối số của toán tử không đúng");
                }
                for (Map<String, Object> arg : args) {
                    validateExpression(ctx, arg, path, aggregateScope, insideAggregate, depth + 1);
                }
            }
            case "CONDITIONAL" -> {
                List<Map<String, Object>> args = list(expr.get("args"));
                if (args.size() != 3) {
                    ctx.error("REPORT_EXPRESSION_ARITY", path,
                            "Biểu thức điều kiện cần đúng 3 phần: điều kiện, đúng, sai");
                }
                for (Map<String, Object> arg : args) {
                    validateExpression(ctx, arg, path, aggregateScope, insideAggregate, depth + 1);
                }
            }
            default -> ctx.error("REPORT_EXPRESSION_KIND", path,
                    "Loại biểu thức không thuộc danh sách cho phép");
        }
    }

    private void requireRef(Ctx ctx, Set<String> known, Map<String, Object> expr,
                            String path, String message) {
        String ref = str(expr.get("ref"));
        if (ref == null || !KEY.matcher(ref).matches()
                || !known.contains(ref)) {
            ctx.error("REPORT_EXPRESSION_REF", path, message);
        }
    }

    private void collectKeys(Ctx ctx, List<Map<String, Object>> items, String path,
                             Set<String> into) {
        for (Map<String, Object> item : items) {
            String key = str(item.get("key"));
            if (key == null || !KEY.matcher(key).matches()) {
                ctx.error("REPORT_KEY", path, "Khoá không hợp lệ: " + key);
            } else if (!into.add(key)) {
                ctx.error("REPORT_KEY_DUPLICATE", path, "Khoá bị trùng: " + key);
            }
        }
    }

    private static double lengthMm(Map<String, Object> length) {
        if (length == null || !(length.get("value") instanceof Number n)) {
            return 0;
        }
        return "pt".equals(str(length.get("unit"))) ? n.doubleValue() * PT_TO_MM : n.doubleValue();
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> map(Object value) {
        return value instanceof Map ? (Map<String, Object>) value : null;
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> list(Object value) {
        if (!(value instanceof List<?> raw)) {
            return List.of();
        }
        List<Map<String, Object>> out = new ArrayList<>();
        for (Object item : raw) {
            if (item instanceof Map) {
                out.add((Map<String, Object>) item);
            }
        }
        return out;
    }

    private static String str(Object value) {
        return value instanceof String s ? s : null;
    }
}
