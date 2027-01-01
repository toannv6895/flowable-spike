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
    // Caps live in ReportLimits (one named home, schema-pinned);
    // these delegates keep the validator's public surface stable.
    public static final int MAX_GROUPS = ReportLimits.MAX_GROUPS;
    public static final int MAX_EXPRESSION_DEPTH =
            ReportLimits.MAX_EXPRESSION_DEPTH;
    public static final int MAX_EXPRESSION_NODES =
            ReportLimits.MAX_EXPRESSION_NODES;
    public static final int MAX_ROWS_LIMIT =
            ReportLimits.MAX_ROWS_LIMIT;
    public static final int MAX_ELEMENTS = ReportLimits.MAX_ELEMENTS;
    public static final double MAX_GEOMETRY_MM =
            ReportLimits.MAX_GEOMETRY_MM;
    /** Table row min-height bounds (mm), one shared source with
     * schema tableRowDef.minHeightMm and designer panel (3-40). */
    public static final double TABLE_ROW_MIN_HEIGHT_MIN_MM = 3;
    public static final double TABLE_ROW_MIN_HEIGHT_MAX_MM = 40;
    /** Diagnostic codes owned by the dependency-graph gate. */
    private static final Set<String> DAG_CODES = Set.of(
            "REPORT_DEPENDENCY_CYCLE", "REPORT_TAINT_AGGREGATE",
            "REPORT_TAINT_GROUP", "REPORT_TAINT_STRUCTURAL",
            "REPORT_VARIABLE_CALCULATION", "REPORT_VARIABLE_EVALUATION",
            "REPORT_VARIABLE_RESET", "REPORT_VARIABLE_INCREMENT",
            "REPORT_VARIABLE_DOUBLE_AGGREGATE",
            "REPORT_VARIABLE_AGGREGATE_EXPRESSION", "REPORT_PHASE_MIXED",
            "REPORT_CALCULATED_FIELD_UNSUPPORTED",
            "REPORT_COLUMN_DUPLICATE", "REPORT_EXPRESSION_KEY",
            "REPORT_EXPRESSION_TYPE", "REPORT_EXPRESSION_COST",
            "REPORT_EXPRESSION_AGGREGATE_OF_AGGREGATE",
            "REPORT_EXPRESSION_BUDGET", "REPORT_EXPRESSION_DEPTH");
    private static final Pattern HEX_COLOR =
            Pattern.compile("^#[0-9A-Fa-f]{6}$");

    private static final Pattern KEY = Pattern.compile("^[A-Za-z][A-Za-z0-9_]{0,63}$");
    public static final Set<String> SOURCE_TYPES =
            Set.of("RECORD_TYPE", "GRID_VIEW", "SAVED_QUERY", "DATA_OBJECT",
                    "SAMPLE");
    /** Dataset field types (contracts/report schema enum). An unknown
     * type must fail validation here: the compiler maps unknown types
     * to String, so a DECIMAL field carrying BigDecimal rows crashed
     * at fill with a raw ClassCastException (QA pagination). */
    public static final Set<String> FIELD_TYPES =
            Set.of("STRING", "NUMBER", "MONEY", "BOOLEAN", "DATE",
                    "DATETIME", "IMAGE_REF");
    public static final Set<String> BAND_TYPES = Set.of("TITLE", "PAGE_HEADER",
            "GROUP_HEADER", "DETAIL", "GROUP_FOOTER", "SUMMARY", "PAGE_FOOTER", "NO_DATA");
    private static final Set<String> GROUP_BANDS = Set.of("GROUP_HEADER", "GROUP_FOOTER");
    public static final Set<String> FUNCTIONS = Set.of("SUM", "COUNT", "AVERAGE", "MIN",
            "MAX", "DISTINCT_COUNT", "STDDEV", "VARIANCE",
            "ROUND", "ABS", "COALESCE", "FORMAT_DATE", "FORMAT_NUMBER",
            "AMOUNT_WORDS_VI",
            // S15 (patch-request Dev B): text/date/number helpers.
            "CONCAT", "UPPER", "LOWER", "TRIM", "LENGTH",
            "YEAR", "MONTH", "DAY", "FLOOR", "CEIL", "MOD",
            "IS_NULL", "COUNTIF");
    private static final Set<String> AGGREGATES =
            ReportAggregateMath.AGGREGATES;
    public static final Set<String> OPERATORS = Set.of("ADD", "SUBTRACT", "MULTIPLY",
            "DIVIDE", "EQ", "NE", "GT", "GTE", "LT", "LTE", "AND", "OR", "NOT");
    private static final Set<String> LOCALES = Set.of("vi-VN", "en-US");
    // Allowlist mirrors the designer presets exactly
    // (designerUi.formatPresets): offering 0.0% / #,##0 ₫ in the
    // UI while refusing them here blocked save (PAIRED28-C1).
    private static final Set<String> FORMATS = Set.of("#,##0", "#,##0.##", "#,##0.00",
            "#,##0 ₫", "#,##0\" đ\"", "#,##0;(#,##0)",
            "#,##0;[Red](#,##0)",
            "dd/MM/yyyy", "dd/MM/yyyy HH:mm", "dd/MM/yyyy HH:mm:ss",
            "yyyy-MM-dd", "HH:mm", "0.00%", "0.0%");
    private static final Set<String> NUMBER_FORMATS =
            Set.of("#,##0", "#,##0.##", "#,##0.00", "#,##0 ₫",
                    "#,##0\" đ\"", "#,##0;(#,##0)",
                    "#,##0;[Red](#,##0)", "0.00%", "0.0%");
    private static final Set<String> DATE_FORMATS =
            ReportMath.DATE_PATTERNS;
    // Custom formats typed in the designer (AutoComplete, team B
    // close): a fenced DecimalFormat/DateTimeFormatter subset.
    // Quoted literals are inert; unquoted letters, subpatterns
    // (';'), control chars and overlong patterns stay refused.
    private static final Pattern CUSTOM_NUMBER_FORMAT = Pattern.compile(
            "^[#0][#0,]*(\\.[#0]+)?(%|\u2030)?"
                    + "(\\s*(\"[^\"]{1,16}\"|[\u20ab\u0111$\u20ac\u00a5]))?$");
    private static final Pattern CUSTOM_DATE_FORMAT = Pattern.compile(
            "^[yMdHmsS:/\\- .']{4,32}$");
    static boolean isAllowedNumberFormat(String format) {
        return format != null && (NUMBER_FORMATS.contains(format)
                || (format.length() <= 64
                        && CUSTOM_NUMBER_FORMAT.matcher(format)
                                .matches()));
    }
    static boolean isAllowedDateFormat(String format) {
        return format != null && (DATE_FORMATS.contains(format)
                || (CUSTOM_DATE_FORMAT.matcher(format).matches()
                        && format.chars().anyMatch(c -> "yMdH"
                                .indexOf(c) >= 0)));
    }
    static boolean isAllowedFormat(String format) {
        return isAllowedNumberFormat(format)
                || isAllowedDateFormat(format);
    }
    /** Element catalog: 24 built-in + SPI descriptor type (parity28-d). */
    public static final Set<String> ELEMENT_TYPES = Set.of(
            "TEXT", "FIELD", "IMAGE", "LINE", "SHAPE", "TABLE", "CHART",
            "BARCODE", "QR_CODE", "SIGNATURE", "PAGE_NUMBER",
            "RICH_TEXT", "MATRIX", "CROSSTAB", "CONTAINER", "PAGE_BREAK",
            "TOC", "SUBREPORT", "CHECKBOX", "GAUGE", "SPARKLINE", "MAP",
            "HYPERLINK", "DATE_TIME", "SPI");
    public static final int MAX_SUBREPORTS =
            ReportLimits.MAX_SUBREPORTS;
    private static final Set<String> BASE_ELEMENT_PROPS = Set.of(
            "key", "type", "x", "y", "width", "height", "styleKey", "printWhen",
            "conditionalStyle", "bookmark", "rotationDeg");
    private static final Map<String, Set<String>> TYPE_PROPS = Map.ofEntries(
            Map.entry("TEXT", Set.of("text", "align")),
            Map.entry("FIELD", Set.of("expression", "format", "align")),
            Map.entry("IMAGE", Set.of("expression", "image")),
            Map.entry("TABLE", Set.of("table")),
            Map.entry("CHART", Set.of("chart")),
            Map.entry("BARCODE", Set.of("expression", "barcode")),
            Map.entry("QR_CODE", Set.of("expression", "barcode")),
            Map.entry("SIGNATURE", Set.of("text", "expression")),
            Map.entry("RICH_TEXT", Set.of("text")),
            Map.entry("MATRIX", Set.of("matrix")),
            Map.entry("CROSSTAB", Set.of("crosstab")),
            Map.entry("LINE", Set.of("direction")),
            Map.entry("SHAPE", Set.of("shapeKind")),
            Map.entry("CONTAINER", Set.of("container")),
            Map.entry("TOC", Set.of("toc")),
            Map.entry("SUBREPORT", Set.of("subreport")),
            Map.entry("CHECKBOX", Set.of("expression", "checkbox", "text")),
            Map.entry("GAUGE", Set.of("expression", "gauge", "format")),
            Map.entry("SPARKLINE", Set.of("sparkline")),
            Map.entry("MAP", Set.of("map")),
            Map.entry("HYPERLINK", Set.of("text", "hyperlink")),
            Map.entry("PAGE_NUMBER", Set.of("pageNumber")),
            Map.entry("DATE_TIME", Set.of("expression", "format")),
            Map.entry("SPI", Set.of("spi", "align")));
    public static final Set<String> CHART_TYPES =
            Set.of("COLUMN", "BAR", "LINE", "AREA", "PIE", "DOUGHNUT",
                    "STACKED_BAR", "STACKED_LINE", "STACKED_AREA",
                    "SCATTER", "TIME_SERIES",
                    "COLUMN_3D", "BAR_3D", "PIE_3D", "GANTT");
    public static final Set<String> BARCODE_SYMBOLOGIES =
            Set.of("CODE128", "CODE39", "EAN13", "EAN8", "UPCA", "UPCE",
                    "ITF", "DATAMATRIX", "QR");
    private static final Pattern REPORT_KEY =
            Pattern.compile("^[A-Za-z][A-Za-z0-9_-]{0,63}$");
    // Hyperlink fence (parity A4 + QASEC-02): one shared model
    // in ReportHyperlinkPolicy for validator, compiler and the
    // HTML href filter; javascript:/data:/file: fail closed.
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
        final Map<String, String> fieldTypes = new java.util.HashMap<>();
        final Map<String, String> parameterTypes = new java.util.HashMap<>();
        final Map<String, Map<String, Object>> variableDefs =
                new java.util.HashMap<>();
        final Set<String> elementKeys = new HashSet<>();
        // QASEC-02 cross-reference: bookmark anchors declared in
        // this definition vs hyperlink anchors pointing at them.
        final Set<String> bookmarkAnchors = new HashSet<>();
        final Map<String, String> hyperlinkAnchors =
                new java.util.LinkedHashMap<>();
        int expressionNodes;
        int elements;
        double landscapePrintableMm;
        int columnCount = 1;
        double columnWidthMm;
        List<Map<String, Object>> datasetFields = List.of();
        final Set<String> sensitiveFields = new HashSet<>();
        boolean draftSample;
        boolean literalOnly;
        String definitionKey;
        int subreports;

        void error(String code, String path, String message) {
            errors.add(new ReportValidationError(code, path, message));
        }
    }

    public List<ReportValidationError> validate(Map<String, Object> definition) {
        return validate(definition, false);
    }

    /**
     * Non-blocking findings (S12): mixed/deprecated table-engine
     * decisions from {@link ReportTableEngine#resolveReportEngine}.
     * These never reject a definition — a legacy DYNAMICJASPER or
     * mixed-engine report still renders through the one resolved
     * lowering — but they must surface wherever validation results
     * are shown, so the override is never silent.
     */
    public List<ReportValidationError> warnings(
            Map<String, Object> definition) {
        if (definition == null) {
            return List.of();
        }
        return ReportTableEngine.resolveReportEngine(definition)
                .findings();
    }

    /**
     * @param draftSample xem truoc nhap bang rows mau: chua chon
     *        nguon du lieu (sourceKey trong) van xem duoc bo cuc;
     *        URL/truy van lam sourceKey van bi chan, truong du lieu
     *        van bat buoc khai. Preview that/print/export khong dung
     *        bien the nay.
     */
    public List<ReportValidationError> validate(
            Map<String, Object> definition, boolean draftSample) {
        Ctx ctx = new Ctx();
        ctx.draftSample = draftSample;
        if (definition == null) {
            ctx.error("REPORT_EMPTY", "$", "Định nghĩa báo cáo trống");
            return ctx.errors;
        }
        // S13: shape against the canonical JSON Schema first,
        // on the same path for save/render/export/import, then
        // semantic checks. Shape errors lead the list; semantic
        // diagnostics still follow (the semantic validator is
        // defensive over malformed shapes, and partial
        // definitions under semantic test keep their codes).
        // Shape is checked on the migrated copy: every real
        // path migrates before validating, so a legacy
        // definition whose absent members migration stamps
        // (engine, repeatHeader, layout) is shape-valid exactly
        // where save/render/export accept it; unknown keys and
        // wrong types survive migration and still fail.
        ctx.errors.addAll(ReportSchemaShapeValidator.validate(
                ReportFlowLayout.migrate(definition)));
        ctx.definitionKey = str(definition.get("key"));
        Object version = definition.get("schemaVersion");
        if (!(version instanceof Number n) || n.intValue() != SUPPORTED_SCHEMA_VERSION) {
            ctx.error("REPORT_SCHEMA_VERSION", "$.schemaVersion",
                    "Phiên bản schema báo cáo không được hỗ trợ");
        }
        Object locale = definition.get("locale");
        if (locale != null && !LOCALES.contains(String.valueOf(locale))) {
            ctx.error("REPORT_LOCALE", "$.locale", "Ngôn ngữ báo cáo không thuộc danh sách cho phép");
        }
        Object timezone = definition.get("timezone");
        if (timezone != null) {
            try {
                java.time.ZoneId.of(String.valueOf(timezone).trim());
            } catch (RuntimeException invalidZone) {
                ctx.error("REPORT_TIMEZONE", "$.timezone",
                        "Múi giờ báo cáo không hợp lệ");
            }
        }
        validateIdentity(ctx, definition);
        // Fail-closed shape: an unknown top-level key is a typo
        // (e.g. "groupz") the compiler would silently ignore,
        // losing the authored feature without any diagnostic.
        checkUnknownKeys(ctx, definition, Set.of(
                "schemaVersion", "key", "name", "description",
                "locale", "timezone", "page", "dataset", "parameters",
                "styles", "groups", "variables", "bands",
                "layout", "views", "permissions", "version", "defaultFontFamily",
                "status", "contentHash"), "$",
                "REPORT_DEFINITION_PROPS");
        validateLayout(ctx, definition);
        collectKeys(ctx, list(definition.get("parameters")), "$.parameters", ctx.parameters);
        for (Map<String, Object> parameter : list(definition.get("parameters"))) {
            ctx.parameterTypes.put(str(parameter.get("key")), str(parameter.get("type")));
        }
        collectKeys(ctx, list(definition.get("styles")), "$.styles", ctx.styles);
        validateStyles(ctx, list(definition.get("styles")));
        Object defaultFont = definition.get("defaultFontFamily");
        if (defaultFont != null
                && !ReportFonts.isAllowedInDefinition(str(defaultFont))) {
            ctx.error("REPORT_STYLE_FONT_FAMILY",
                    "$.defaultFontFamily",
                    "Kiểu chữ không thuộc danh sách phông đóng gói cho phép");
        }
        validatePermissions(ctx, definition.get("permissions"));
        ctx.literalOnly = ReportLiteralOnly.isLiteralOnly(definition);
        validateDataset(ctx, map(definition.get("dataset")));
        validateParameters(ctx, list(definition.get("parameters")));
        List<Map<String, Object>> groups = list(definition.get("groups"));
        validateGroups(ctx, groups, map(definition.get("dataset")),
                definition);
        validateVariables(ctx, list(definition.get("variables")));
        double printableMm = printableWidthMm(ctx, map(definition.get("page")));
        validateBands(ctx, list(definition.get("bands")), printableMm);
        // QASEC-02: a hyperlink anchor must name a bookmark in
        // the same definition; unknown targets fail here, not
        // as a 500 at export time.
        for (var link : ctx.hyperlinkAnchors.entrySet()) {
            if (!ctx.bookmarkAnchors.contains(link.getKey())) {
                ctx.error("REPORT_HYPERLINK_ANCHOR_TARGET",
                        link.getValue(),
                        "Liên kết tới mốc nội bộ không tồn tại trong báo cáo; hãy thêm mốc mục lục cùng tên hoặc đổi đích liên kết");
            }
        }
        validateTableEngine(ctx, definition);
        // Flow-layout placement gate: overlap / band overflow /
        // font-vs-height were invisible to the absolute-band
        // validator, so designer canvas and PDF disagreed silently.
        for (ReportFlowLayout.Diagnostic diagnostic
                : ReportFlowLayout.diagnostics(definition)) {
            ctx.error(diagnostic.code(), diagnostic.path(),
                    diagnostic.message());
        }
        if (ctx.expressionNodes > MAX_EXPRESSION_NODES) {
            ctx.error("REPORT_EXPRESSION_BUDGET", "$",
                    "Biểu thức vượt quá giới hạn " + MAX_EXPRESSION_NODES + " nút");
        }
        // Dependency DAG gate: cycles, taint from sensitive data,
        // aggregate placement, expression types/keys/cost and variable
        // scope consistency. Codes the structural checks above already
        // report are not repeated here.
        for (ReportValidationError error
                : ReportDependencyGraph.build(definition).errors()) {
            boolean alreadyReported = ctx.errors.stream()
                    .anyMatch(e -> e.code().equals(error.code()));
            if (DAG_CODES.contains(error.code())
                    && !ctx.errors.contains(error)
                    && !(alreadyReported
                            && (error.code().equals(
                                    "REPORT_EXPRESSION_BUDGET")
                                || error.code().equals(
                                    "REPORT_EXPRESSION_DEPTH")))) {
                ctx.errors.add(error);
            }
        }
        return ctx.errors;
    }

    /**
     * Native capability gate: an explicit {@code engine=NATIVE}
     * on a definition the table component cannot express is a
     * design error naming every reason, never a silent fallback
     * to FLATTEN at render time. An absent engine is not judged
     * here — migration stamps it NATIVE or FLATTEN by the same
     * gate before save/render/JRXML export.
     */
    private void validateTableEngine(Ctx ctx,
                                     Map<String, Object> definition) {
        List<String> reasons = ReportTableEngine
                .nativeUnsupportedReasons(definition);
        if (reasons.isEmpty()) {
            return;
        }
        List<Map<String, Object>> bands =
                list(definition.get("bands"));
        for (int bi = 0; bi < bands.size(); bi++) {
            List<Map<String, Object>> elements =
                    list(bands.get(bi).get("elements"));
            for (int ei = 0; ei < elements.size(); ei++) {
                Map<String, Object> element = elements.get(ei);
                if (!"TABLE".equals(str(element.get("type")))) {
                    continue;
                }
                Map<String, Object> table =
                        map(element.get("table"));
                if (table == null || !"NATIVE".equals(
                        str(table.get("engine")))) {
                    continue;
                }
                // PARITY28-B: own-dataset/own-group tables
                // foreign-lower beside the winner; explicit
                // NATIVE there is honoured, not an error.
                if (ReportTableSemantics.hasOwnDataset(element)
                        || ReportTableSemantics
                                .hasOwnGroups(element)) {
                    continue;
                }
                ctx.error("REPORT_TABLE_ENGINE",
                        "$.bands[" + bi + "].elements[" + ei
                                + "].table.engine",
                        "Cách dựng Bảng gốc chưa hỗ trợ: "
                                + String.join(", ", reasons)
                                + "; chọn Dự phòng hoặc Tự động");
                return;
            }
        }
    }

    /** Optional flow-layout marker written by migration; absent
     *  means a legacy definition, which the compiler still prints
     *  through the same flow IR. */
    private void validateLayout(Ctx ctx, Map<String, Object> definition) {
        Object layout = definition.get("layout");
        if (layout == null) {
            return;
        }
        Map<String, Object> map = map(layout);
        boolean versionOk = map != null
                && map.get("version") instanceof Number n
                && Double.isFinite(n.doubleValue())
                && n.doubleValue() == ReportFlowLayout.LAYOUT_VERSION;
        if (map == null || !versionOk
                || !"FLOW".equals(str(map.get("mode")))
                || !Set.of("version", "mode")
                        .containsAll(map.keySet())) {
            ctx.error("REPORT_LAYOUT_VERSION", "$.layout",
                    "Phiên bản bố cục báo cáo không được hỗ trợ");
        }
    }

    /** Version/status/hash shape; values themselves are server-stamped. */
    private void validateIdentity(Ctx ctx, Map<String, Object> definition) {
        Object version = definition.get("version");
        if (version != null && (!(version instanceof Number n)
                || n.intValue() < 1
                || n.doubleValue() != n.intValue())) {
            ctx.error("REPORT_VERSION", "$.version",
                    "Phiên bản báo cáo phải là số nguyên từ 1");
        }
        Object status = definition.get("status");
        if (status != null && !"draft".equals(status)
                && !"published".equals(status)) {
            ctx.error("REPORT_STATUS", "$.status",
                    "Trạng thái báo cáo chỉ nhận draft hoặc published");
        }
        Object hash = definition.get("contentHash");
        if (hash != null && (!(hash instanceof String text)
                || !text.matches("sha256:[0-9a-f]{64}"))) {
            ctx.error("REPORT_CONTENT_HASH", "$.contentHash",
                    "Dấu vân tay nội dung báo cáo không hợp lệ");
        }
    }

    /**
     * Parameter declarations: no reserved system/identity names,
     * allowlisted types, enum options present, and any dataset
     * filter binding points at a declared field with an
     * allowlisted operator (values bind server-side, never
     * concatenated).
     */
    private void validateParameters(Ctx ctx,
                                    List<Map<String, Object>> parameters) {
        Map<String, Map<String, Object>> byKey =
                new java.util.LinkedHashMap<>();
        for (Map<String, Object> param : parameters) {
            if (str(param.get("key")) != null) {
                byKey.putIfAbsent(str(param.get("key")), param);
            }
        }
        Set<String> seenEarlier = new HashSet<>();
        for (Map<String, Object> param : parameters) {
            String key = str(param.get("key"));
            String path = "$.parameters." + key;
            if (ReportParameterPolicy.isReserved(key)) {
                ctx.error("REPORT_PARAMETER_RESERVED", path,
                        "Tham số không được dùng tên hệ thống");
            }
            String type = str(param.get("type"));
            if (!ReportParameterPolicy.TYPES.contains(type)) {
                ctx.error("REPORT_PARAMETER_TYPE", path,
                        "Kiểu tham số không thuộc danh sách cho phép");
            }
            boolean multi = Boolean.TRUE.equals(
                    param.get("multiValue"));
            if (param.get("multiValue") != null
                    && !(param.get("multiValue")
                            instanceof Boolean)) {
                ctx.error("REPORT_PARAMETER_TYPE", path,
                        "Chọn nhiều phải là đúng/sai");
            }
            if (multi && !ReportParameterPolicy.MULTI_TYPES
                    .contains(type)) {
                ctx.error("REPORT_PARAMETER_TYPE", path,
                        "Kiểu tham số này không chọn nhiều được");
            }
            String dependsOn = str(param.get("dependsOn"));
            if (param.get("dependsOn") != null
                    && (dependsOn == null
                            || dependsOn.equals(key)
                            || !byKey.containsKey(dependsOn)
                            || !seenEarlier.contains(dependsOn))) {
                // Cascade parent must be declared before the
                // child (prompt order), never itself or a cycle.
                ctx.error("REPORT_PARAMETER_CASCADE", path,
                        "Tham số phụ thuộc phải khai sau tham số cha");
            }
            if ("ENUM".equals(type)
                    && list(param.get("options")).isEmpty()) {
                ctx.error("REPORT_PARAMETER_OPTIONS", path,
                        "Tham số lựa chọn phải khai danh sách giá trị");
            }
            if (dependsOn != null
                    && list(param.get("options")).isEmpty()) {
                ctx.error("REPORT_PARAMETER_CASCADE", path,
                        "Tham số phụ thuộc phải khai lựa chọn "
                                + "theo tham số cha");
            }
            List<Map<String, Object>> options = list(param.get("options"));
            if (options.size() > ReportLimits.MAX_PARAMETER_OPTIONS) {
                ctx.error("REPORT_PARAMETER_OPTIONS", path,
                        "Tham số lựa chọn khai quá nhiều giá trị");
            }
            Set<String> optionValues = new HashSet<>();
            for (Map<String, Object> option : options) {
                Object value = option.get("value");
                String label = str(option.get("label"));
                Object parentValue = option.get("parentValue");
                boolean parentOk = dependsOn == null
                        ? parentValue == null
                        : parentValue != null
                                && (parentValue instanceof String
                                        || parentValue
                                                instanceof Number
                                        || parentValue
                                                instanceof Boolean);
                if (value == null || "".equals(value)
                        || !(value instanceof String
                            || value instanceof Number
                            || value instanceof Boolean)
                        || label == null || label.isBlank()
                        || !parentOk
                        || !optionValues.add(
                            value.getClass().getSimpleName()
                                + ":" + value
                                + "@" + parentValue)) {
                    ctx.error("REPORT_PARAMETER_OPTIONS", path,
                            "Lựa chọn phải có giá trị và nhãn, "
                                    + "không trùng giá trị"
                                    + (dependsOn == null ? ""
                                            : ", kèm giá trị cha"));
                    break;
                }
            }
            Object defaultValue = param.get("defaultValue");
            if (defaultValue != null && !"".equals(defaultValue)) {
                validateParameterDefault(ctx, param, type, multi,
                        options, defaultValue, path);
            }
            Map<String, Object> filter = map(param.get("filter"));
            if (param.get("filter") != null) {
                String op = filter == null ? null
                        : str(filter.get("op"));
                boolean opOk = multi ? "IN".equals(op)
                        : "DATE_RANGE".equals(type)
                                ? "RANGE".equals(op)
                                : op != null && !"IN".equals(op)
                                        && !"RANGE".equals(op);
                if (filter == null
                        || !ctx.fields.contains(str(filter.get("field")))
                        || !ReportParameterPolicy.FILTER_OPS
                                .contains(op)
                        || !opOk) {
                    ctx.error("REPORT_PARAMETER_FILTER", path,
                            "Liên kết lọc của tham số phải trỏ tới "
                                    + "trường đã khai với toán tử "
                                    + "cho phép (chọn nhiều: IN, "
                                    + "khoảng ngày: RANGE)");
                }
            }
            if (key != null) {
                seenEarlier.add(key);
            }
        }
    }

    /** Default value shape must match multi/range/enum rules. */
    private void validateParameterDefault(
            Ctx ctx, Map<String, Object> param, String type,
            boolean multi, List<Map<String, Object>> options,
            Object defaultValue, String path) {
        if ("DATE_RANGE".equals(type)) {
            try {
                ReportParameterPolicy.dateRange(
                        str(param.get("key")), defaultValue);
            } catch (RuntimeException e) {
                ctx.error("REPORT_PARAMETER_OPTIONS", path,
                        "Khoảng ngày mặc định không hợp lệ");
            }
            return;
        }
        if (multi) {
            if (!(defaultValue instanceof List<?> list)
                    || list.size()
                            > ReportParameterPolicy
                                    .MAX_MULTI_VALUES
                    || list.stream().anyMatch(item -> item == null
                            || !(item instanceof String
                                    || item instanceof Number
                                    || item instanceof Boolean))) {
                ctx.error("REPORT_PARAMETER_OPTIONS", path,
                        "Giá trị mặc định chọn nhiều phải là "
                                + "danh sách giá trị");
                return;
            }
            if ("ENUM".equals(type) && list.stream().anyMatch(
                    item -> options.stream().noneMatch(option ->
                            String.valueOf(option.get("value"))
                                    .equals(String.valueOf(item))))) {
                ctx.error("REPORT_PARAMETER_OPTIONS", path,
                        "Giá trị mặc định phải nằm trong danh sách lựa chọn");
            }
            return;
        }
        if (defaultValue instanceof List<?>
                || defaultValue instanceof Map<?, ?>) {
            ctx.error("REPORT_PARAMETER_OPTIONS", path,
                    "Giá trị mặc định phải là một giá trị");
            return;
        }
        if ("ENUM".equals(type)
                && options.stream().noneMatch(option ->
                        String.valueOf(option.get("value"))
                                .equals(String.valueOf(
                                        defaultValue)))) {
            ctx.error("REPORT_PARAMETER_OPTIONS", path,
                    "Giá trị mặc định phải nằm trong danh sách lựa chọn");
        }
    }

    /**
     * Permissions block shape. Enforcement is the ACL store, not
     * this metadata, but a malformed block must not save: on sync
     * it becomes allow entries, so unknown actions, blank or
     * duplicate groups and unbounded lists fail closed here.
     */
    private void validatePermissions(Ctx ctx, Object raw) {
        if (raw == null) {
            return;
        }
        Map<String, Object> permissions = map(raw);
        if (permissions == null) {
            ctx.error("REPORT_PERMISSIONS", "$.permissions",
                    "Phân quyền báo cáo không hợp lệ");
            return;
        }
        Set<String> actions = Set.of("viewGroups", "designGroups",
                "publishGroups", "exportGroups", "printGroups");
        for (Map.Entry<String, Object> entry : permissions.entrySet()) {
            String path = "$.permissions." + entry.getKey();
            if (!actions.contains(entry.getKey())) {
                ctx.error("REPORT_PERMISSIONS", path,
                        "Quyền báo cáo không thuộc danh sách cho phép");
                continue;
            }
            if (!(entry.getValue() instanceof List<?> groups)
                    || groups.size() > ReportLimits.MAX_PERMISSION_GROUPS) {
                ctx.error("REPORT_PERMISSIONS", path,
                        "Danh sách nhóm cho một quyền tối đa 100 nhóm");
                continue;
            }
            Set<String> seen = new HashSet<>();
            for (Object group : groups) {
                if (!(group instanceof String name)
                        || name.isBlank()
                        || name.length()
                                > ReportLimits.MAX_PERMISSION_GROUP_NAME_CHARS
                        || !seen.add(name)) {
                    ctx.error("REPORT_PERMISSIONS", path,
                            "Tên nhóm phân quyền không hợp lệ hoặc bị trùng");
                    break;
                }
            }
        }
    }

    /** Schema parity: font 6..72pt, colours #rrggbb. The renderer
     * feeds these to Color.decode/Jasper unchecked otherwise. */
    private void validateStyles(Ctx ctx,
                                List<Map<String, Object>> styles) {
        if (styles.size() > ReportLimits.MAX_STYLES) {
            ctx.error("REPORT_STYLE_LIMIT", "$.styles",
                    "Báo cáo khai quá nhiều kiểu trình bày");
        }
        for (Map<String, Object> style : styles) {
            String path = "$.styles." + str(style.get("key"));
            // Cross-report shared style (lane D): a style entry
            // may pin a tenant-scoped shared style by key+version
            // instead of inline props. Shape is checked here;
            // existence/tenant scope resolve fail-closed when the
            // service materialises it before validate/render, so
            // a definition can be saved before the shared style
            // is published but can never render another tenant's.
            Object sharedRef = style.get("sharedRef");
            if (sharedRef != null) {
                Map<String, Object> ref = map(sharedRef);
                String refKey = ref == null ? null
                        : str(ref.get("key"));
                Object refVersion = ref == null ? null
                        : ref.get("version");
                if (ref == null || refKey == null
                        || !refKey.matches("[a-z][a-z0-9-]{2,63}")
                        || !(refVersion instanceof Number rv)
                        || rv.intValue() < 1
                        || rv.doubleValue() != rv.intValue()) {
                    ctx.error("REPORT_SHARED_STYLE_REF",
                            path + ".sharedRef",
                            "Kiểu dùng chung phải khai khoá và phiên bản hợp lệ");
                }
                if (ref != null) {
                    checkUnknownKeys(ctx, ref,
                            Set.of("key", "version"),
                            path + ".sharedRef",
                            "REPORT_SHARED_STYLE_REF");
                }
            }
            Object fontSize = style.get("fontSizePt");
            if (fontSize != null
                    && (!(fontSize instanceof Number n)
                            || !Double.isFinite(n.doubleValue())
                            || n.doubleValue() < 6
                            || n.doubleValue() > 72)) {
                ctx.error("REPORT_STYLE_FONT", path + ".fontSizePt",
                        "Cỡ chữ phải từ 6 đến 72pt");
            }
            for (String prop : List.of("color", "backgroundColor",
                    "borderColor")) {
                Object colour = style.get(prop);
                if (colour != null
                        && !(colour instanceof String text
                                && HEX_COLOR.matcher(text).matches())) {
                    ctx.error("REPORT_STYLE_COLOR", path + "." + prop,
                            "Màu phải dạng #rrggbb");
                }
            }
            // Bundled fonts only: a free-form family has no glyphs
            // at print time and would silently fall back.
            Object fontFamily = style.get("fontFamily");
            if (fontFamily != null
                    && !ReportFonts.isAllowedInDefinition(str(fontFamily))) {
                ctx.error("REPORT_STYLE_FONT_FAMILY",
                        path + ".fontFamily",
                        "Kiểu chữ không thuộc danh sách phông đóng gói cho phép");
            }
            Object align = style.get("align");
            if (align != null && !Set.of(
                    "LEFT", "CENTER", "RIGHT", "JUSTIFY")
                    .contains(str(align))) {
                ctx.error("REPORT_STYLE_ALIGN", path + ".align",
                        "Căn chữ không thuộc danh sách cho phép");
            }
            Object lineSpacing = style.get("lineSpacing");
            if (lineSpacing != null
                    && (!(lineSpacing instanceof Number n)
                            || !Double.isFinite(n.doubleValue())
                            || n.doubleValue() < 0.8
                            || n.doubleValue() > 3)) {
                ctx.error("REPORT_STYLE_LINE_SPACING",
                        path + ".lineSpacing",
                        "Giãn dòng phải từ 0,8 đến 3");
            }
            Object borderWidth = style.get("borderWidthPt");
            if (borderWidth != null
                    && (!(borderWidth instanceof Number n)
                            || !Double.isFinite(n.doubleValue())
                            || n.doubleValue() < 0.25
                            || n.doubleValue() > 3)) {
                ctx.error("REPORT_STYLE_BORDER", path + ".borderWidthPt",
                        "Độ dày viền phải từ 0,25 đến 3pt");
            }
            for (String prop : List.of("underline", "strikethrough")) {
                Object flag = style.get(prop);
                if (flag != null && !(flag instanceof Boolean)) {
                    ctx.error("REPORT_STYLE_FLAG", path + "." + prop,
                            "Thuộc tính kiểu phải là đúng/sai");
                }
            }
        }
    }

    private void validateDataset(Ctx ctx, Map<String, Object> dataset) {
        if (dataset == null) {
            ctx.error("REPORT_DATASET_MISSING", "$.dataset", "Báo cáo chưa khai nguồn dữ liệu");
            return;
        }
        if (!in(SOURCE_TYPES, str(dataset.get("sourceType")))) {
            ctx.error("REPORT_DATASET_SOURCE", "$.dataset.sourceType",
                    "Loại nguồn dữ liệu không thuộc danh sách cho phép");
        } else if (!ctx.draftSample
                && Set.of("GRID_VIEW", "SAVED_QUERY", "DATA_OBJECT")
                        .contains(str(dataset.get("sourceType")))) {
            // Robert-3 F4: these types validate/save but the
            // resolver refuses them (no tenant/RBAC/ABAC +
            // EXPORT resolver yet). Fail closed at validate
            // with the reason instead of a dead declaration
            // that only fails at render. Draft sample preview
            // stays allowed for layout work.
            ctx.error("REPORT_DATASET_SOURCE_UNWIRED",
                    "$.dataset.sourceType",
                    "Loại nguồn dữ liệu này chưa được nối an toàn;"
                            + " hiện hỗ trợ Loại bản ghi");
        }
        String sourceKey = str(dataset.get("sourceKey"));
        // Paired C5 F-C5-2: a literal-only report (static text /
        // logo / literal codes, no field anywhere) needs no
        // source; every other definition keeps the hard gate.
        // A URL/query sourceKey is refused either way.
        if ((!ctx.draftSample && !ctx.literalOnly
                    && (sourceKey == null || sourceKey.isBlank()))
                || (sourceKey != null
                    && (sourceKey.contains("://")
                        || sourceKey.contains(";")))) {
            ctx.error("REPORT_DATASET_SOURCE_KEY", "$.dataset.sourceKey",
                    sourceKey == null || sourceKey.isBlank()
                            ? "Báo cáo dùng trường dữ liệu, bảng hoặc biểu đồ nên phải chọn nguồn dữ liệu; báo cáo chỉ gồm nội dung cố định (chữ, logo, mã) thì không cần nguồn"
                            : "Nguồn dữ liệu phải là khoá đã đăng ký, không phải URL hay truy vấn");
        }
        collectKeys(ctx, list(dataset.get("fields")), "$.dataset.fields", ctx.fields);
        ctx.datasetFields = list(dataset.get("fields"));
        for (Map<String, Object> field : ctx.datasetFields) {
            ctx.fieldTypes.put(str(field.get("key")), str(field.get("type")));
            if (!in(FIELD_TYPES, str(field.get("type")))) {
                ctx.error("REPORT_FIELD_TYPE",
                        "$.dataset.fields." + str(field.get("key"))
                                + ".type",
                        "Kiểu trường không thuộc danh sách cho phép");
            }
            if (Boolean.TRUE.equals(field.get("sensitive"))) {
                ctx.sensitiveFields.add(str(field.get("key")));
            }
            validateFieldSource(ctx, field, "$.dataset.fields");
        }
        if (ctx.fields.isEmpty() && !ctx.literalOnly) {
            ctx.error("REPORT_DATASET_FIELDS", "$.dataset.fields", "Nguồn dữ liệu chưa khai trường nào");
        }
        validateDetail(ctx, dataset);
        validateSecondary(ctx, dataset);
        Object maxRows = dataset.get("maxRows");
        if (maxRows instanceof Number n && (n.intValue() < 1 || n.intValue() > MAX_ROWS_LIMIT)) {
            ctx.error("REPORT_DATASET_MAX_ROWS", "$.dataset.maxRows",
                    "Giới hạn dòng phải từ 1 đến " + MAX_ROWS_LIMIT);
        }
        Set<String> headerKeys = new HashSet<>();
        for (Map<String, Object> field : ctx.datasetFields) {
            headerKeys.add(str(field.get("key")));
        }
        for (Map<String, Object> sort : list(dataset.get("sort"))) {
            // Sap xep chi tren truong dau chung tu: sap xep theo
            // dong con pha nhom master-detail.
            if (!headerKeys.contains(str(sort.get("field")))) {
                ctx.error("REPORT_SORT_FIELD", "$.dataset.sort",
                        "Trường sắp xếp phải là trường đầu chứng từ trong nguồn dữ liệu");
            }
        }
        // Fixed filters bind a declared parameter OR a literal
        // authored value (G2-next-C per-table section filter)
        // to a header field with an allowlisted operator; the
        // resolver also refuses sensitive/masked fields at
        // render time. Exactly one of parameter/value.
        List<Map<String, Object>> filters = list(dataset.get("filters"));
        if (filters.size() > ReportLimits.MAX_DATASET_FILTERS) {
            ctx.error("REPORT_DATASET_FILTER", "$.dataset.filters",
                    "Báo cáo khai quá nhiều bộ lọc cố định");
        }
        for (Map<String, Object> filter : filters) {
            boolean hasLiteral = filter.containsKey("value");
            boolean hasParameter = filter.get("parameter") != null;
            if (!headerKeys.contains(str(filter.get("field")))
                    || !ReportParameterPolicy.FILTER_OPS.contains(
                        str(filter.getOrDefault("operator", "EQ")))
                    || hasLiteral == hasParameter
                    || hasParameter && !ctx.parameters.contains(
                        str(filter.get("parameter")))
                    || hasLiteral
                        && !literalFilterValueOk(filter.get("value"))) {
                ctx.error("REPORT_DATASET_FILTER", "$.dataset.filters",
                        "Bộ lọc cố định phải trỏ tới trường đầu chứng từ, toán tử cho phép và đúng một trong tham số đã khai hoặc giá trị cố định");
            }
        }
    }

    /** G2-next-C literal filter value shape (scalar or
     *  bounded scalar list), mirror of the resolver fence. */
    private static boolean literalFilterValueOk(Object raw) {
        java.util.function.Predicate<Object> scalar = v ->
                v instanceof String text
                        ? text.length() <= 500
                        : v instanceof Number || v instanceof Boolean;
        if (scalar.test(raw)) {
            return true;
        }
        return raw instanceof List<?> list && list.size() <= 100
                && list.stream().allMatch(scalar);
    }

    private void validateFieldSource(Ctx ctx,
                                     Map<String, Object> field,
                                     String path) {
        String source = str(field.get("source"));
        if (source != null && !KEY.matcher(source).matches()) {
            ctx.error("REPORT_FIELD_SOURCE", path,
                    "Trường nguồn không hợp lệ");
        }
    }

    /**
     * Master-detail: dataset.detail{childField, fields[]} — khoa
     * ra cua dong con gop vao tap truong dataset (bieu thuc/cot/
     * placeholder dung chung), trung khoa voi dau chung tu la loi.
     */
    private void validateDetail(Ctx ctx,
                                Map<String, Object> dataset) {
        Object raw = dataset.get("detail");
        if (raw == null) {
            return;
        }
        Map<String, Object> detail = map(raw);
        if (detail == null) {
            ctx.error("REPORT_DETAIL", "$.dataset.detail",
                    "Khai báo dòng con không hợp lệ");
            return;
        }
        for (String prop : detail.keySet()) {
            if (!Set.of("childField", "fields").contains(prop)) {
                ctx.error("REPORT_DETAIL", "$.dataset.detail." + prop,
                        "Thuộc tính dòng con không thuộc danh sách cho phép");
            }
        }
        String childField = str(detail.get("childField"));
        if (childField == null || !KEY.matcher(childField).matches()) {
            ctx.error("REPORT_DETAIL", "$.dataset.detail.childField",
                    "Trường dòng con không hợp lệ");
        }
        List<Map<String, Object>> detailFields =
                list(detail.get("fields"));
        if (detailFields.isEmpty()
                || detailFields.size()
                        > ReportLimits.MAX_DATASET_FIELDS) {
            ctx.error("REPORT_DETAIL", "$.dataset.detail.fields",
                    "Dòng con phải khai từ 1 đến 200 trường");
            return;
        }
        for (Map<String, Object> field : detailFields) {
            String key = str(field.get("key"));
            if (key == null || !KEY.matcher(key).matches()) {
                ctx.error("REPORT_DETAIL", "$.dataset.detail.fields",
                        "Khoá trường dòng con không hợp lệ");
                continue;
            }
            if (!ctx.fields.add(key)) {
                ctx.error("REPORT_DETAIL", "$.dataset.detail.fields",
                        "Khoá trường trùng giữa đầu chứng từ và dòng con");
                continue;
            }
            ctx.fieldTypes.put(key, str(field.get("type")));
            if (Boolean.TRUE.equals(field.get("sensitive"))) {
                ctx.sensitiveFields.add(key);
            }
            validateFieldSource(ctx, field, "$.dataset.detail.fields");
        }
    }

    /** Named secondary datasets (round 3 Must 4): a second named
     *  source whose first row binds header/master fields as
     *  {@code name__field}, beside the detail lines dataset.
     *  Names/keys are allowlisted, prefixed keys join the field
     *  set, collisions fail closed. */
    private void validateSecondary(Ctx ctx,
                                   Map<String, Object> dataset) {
        Object raw = dataset.get("secondaryDatasets");
        if (raw == null) {
            return;
        }
        List<Map<String, Object>> secondaries = list(raw);
        if (secondaries.isEmpty()
                || secondaries.size()
                        > ReportLimits.MAX_SECONDARY_DATASETS) {
            ctx.error("REPORT_SECONDARY", "$.dataset.secondaryDatasets",
                    "Dataset phụ phải khai từ 1 đến 5 nguồn có tên");
            return;
        }
        java.util.Set<String> names = new java.util.HashSet<>();
        for (Map<String, Object> secondary : secondaries) {
            String name = str(secondary.get("name"));
            if (name == null || !KEY.matcher(name).matches()
                    || !names.add(name)) {
                ctx.error("REPORT_SECONDARY",
                        "$.dataset.secondaryDatasets",
                        "Tên dataset phụ không hợp lệ hoặc trùng");
                continue;
            }
            for (String prop : secondary.keySet()) {
                if (!Set.of("name", "sourceType", "sourceKey", "fields",
                        "joinField", "masterField").contains(prop)) {
                    ctx.error("REPORT_SECONDARY",
                            "$.dataset.secondaryDatasets." + prop,
                            "Thuộc tính dataset phụ không thuộc danh sách cho phép");
                }
            }
            String secondaryType = str(secondary.get("sourceType"));
            if (secondaryType != null
                    && !secondaryType.isBlank()
                    && (!SOURCE_TYPES.contains(secondaryType)
                            || (!ctx.draftSample
                                    && Set.of("GRID_VIEW",
                                            "SAVED_QUERY",
                                            "DATA_OBJECT")
                                            .contains(
                                                    secondaryType)))) {
                ctx.error("REPORT_DATASET_SOURCE_UNWIRED",
                        "$.dataset.secondaryDatasets.sourceType",
                        "Loại nguồn dữ liệu phụ chưa được nối an"
                                + " toàn; hiện hỗ trợ Loại bản ghi");
            }
            if (str(secondary.get("sourceKey")) == null
                    || str(secondary.get("sourceKey")).isBlank()) {
                ctx.error("REPORT_SECONDARY",
                        "$.dataset.secondaryDatasets.sourceKey",
                        "Dataset phụ chưa chọn nguồn");
            }
            // Join theo chung tu (teamB close): joinField (truong
            // cua nguon phu) + masterField (truong dataset chinh)
            // khai cung nhau hoac khong khai; nua voi la loi, khong
            // doan khoa. Khong khai = hanh vi cu (dong dau tien).
            String joinField = str(secondary.get("joinField"));
            String masterField = str(secondary.get("masterField"));
            if ((joinField == null) != (masterField == null)
                    || joinField != null
                    && (!KEY.matcher(joinField).matches()
                    || !KEY.matcher(masterField).matches())) {
                ctx.error("REPORT_SECONDARY",
                        "$.dataset.secondaryDatasets.joinField",
                        "Dataset phụ phải khai cả trường nối và trường chính");
            } else if (masterField != null
                    && !ctx.fields.contains(masterField)) {
                ctx.error("REPORT_SECONDARY",
                        "$.dataset.secondaryDatasets.masterField",
                        "Trường chính để nối dataset phụ chưa khai trong dataset");
            }
            List<Map<String, Object>> fields = list(
                    secondary.get("fields"));
            if (fields.isEmpty()
                    || fields.size()
                            > ReportLimits.MAX_DATASET_FIELDS) {
                ctx.error("REPORT_SECONDARY",
                        "$.dataset.secondaryDatasets.fields",
                        "Dataset phụ phải khai từ 1 đến 200 trường");
                continue;
            }
            for (Map<String, Object> field : fields) {
                String key = str(field.get("key"));
                if (key == null || !KEY.matcher(key).matches()) {
                    ctx.error("REPORT_SECONDARY",
                            "$.dataset.secondaryDatasets.fields",
                            "Khoá trường dataset phụ không hợp lệ");
                    continue;
                }
                String prefixed = name + "__" + key;
                if (!ctx.fields.add(prefixed)) {
                    ctx.error("REPORT_SECONDARY",
                            "$.dataset.secondaryDatasets.fields",
                            "Khoá trường dataset phụ trùng trường đã khai");
                    continue;
                }
                ctx.fieldTypes.put(prefixed, str(field.get("type")));
                if (Boolean.TRUE.equals(field.get("sensitive"))) {
                    ctx.sensitiveFields.add(prefixed);
                }
                validateFieldSource(ctx, field,
                        "$.dataset.secondaryDatasets.fields");
            }
            if (joinField != null && fields.stream().noneMatch(
                    f -> joinField.equals(str(f.get("key"))))) {
                ctx.error("REPORT_SECONDARY",
                        "$.dataset.secondaryDatasets.joinField",
                        "Trường nối phải nằm trong các trường dataset phụ đã khai");
            }
        }
    }

    private void validateGroups(Ctx ctx, List<Map<String, Object>> groups,
                                Map<String, Object> dataset,
                                Map<String, Object> definition) {
        if (groups.size() > MAX_GROUPS) {
            ctx.error("REPORT_GROUP_LIMIT", "$.groups",
                    "Báo cáo chỉ hỗ trợ tối đa " + MAX_GROUPS + " cấp nhóm");
        }
        collectKeys(ctx, groups, "$.groups", ctx.groups);
        List<String> groupFields = new ArrayList<>();
        for (int gi = 0; gi < groups.size(); gi++) {
            Map<String, Object> group = groups.get(gi);
            String groupPath = "$.groups[" + gi + "]";
            for (String key : group.keySet()) {
                if (!Set.of("key", "field", "label", "repeatHeader",
                        "startNewPage", "pageBreakPolicy",
                        "displayMode", "mergeColumnKeys", "nested")
                        .contains(key)) {
                    ctx.error("REPORT_GROUP_PAGE_BREAK",
                            groupPath + "." + key,
                            "Thuộc tính nhóm không hỗ trợ");
                }
            }
            String field = str(group.get("field"));
            if (field != null && groupFields.contains(field)) {
                // Two levels on one field can never break
                // independently: the inner subtotal scope is
                // identical to the outer one, silently.
                ctx.error("REPORT_GROUP_FIELD", groupPath + ".field",
                        "Trường nhóm bị trùng giữa các cấp nhóm");
            }
            groupFields.add(field);
            if (!ctx.fields.contains(field)) {
                ctx.error("REPORT_GROUP_FIELD", "$.groups",
                        "Trường nhóm không tồn tại trong nguồn dữ liệu");
            }
            if (group.containsKey("label")
                    && (!(group.get("label") instanceof String label)
                            || label.length()
                                    > ReportLimits.MAX_LABEL_CHARS)) {
                ctx.error("REPORT_GROUP_FIELD", groupPath + ".label",
                        "Nhãn nhóm phải là chữ tối đa 200 ký tự");
            }
            Object policy = group.get("pageBreakPolicy");
            if (group.containsKey("pageBreakPolicy")
                    && !Set.of("CONTINUOUS", "NEW_PAGE_PER_GROUP",
                            "KEEP_TOGETHER")
                            .contains(String.valueOf(policy))) {
                ctx.error("REPORT_GROUP_PAGE_BREAK",
                        groupPath + ".pageBreakPolicy",
                        "Chính sách ngắt trang nhóm không hợp lệ");
            }
            if (policy != null && group.get("startNewPage")
                    instanceof Boolean start
                    && start != "NEW_PAGE_PER_GROUP"
                            .equals(String.valueOf(policy))) {
                ctx.error("REPORT_GROUP_PAGE_BREAK",
                        groupPath + ".startNewPage",
                        "startNewPage mâu thuẫn pageBreakPolicy");
            }
            for (String flag : List.of("repeatHeader",
                    "startNewPage")) {
                if (group.containsKey(flag)
                        && !(group.get(flag) instanceof Boolean)) {
                    ctx.error("REPORT_GROUP_PAGE_BREAK",
                            groupPath + "." + flag,
                            "Cờ nhóm phải là đúng/sai");
                }
            }
            validateGroupDisplayMode(ctx, definition, group,
                    groupPath, field);
        }
        // Multilevel merge: one column claimed by two merge
        // groups would fight over one cell geometry.
        Map<String, String> claimedMergeColumns =
                new java.util.LinkedHashMap<>();
        for (Map<String, Object> group : groups) {
            if (!ReportGroupMerge.isMergeGroup(group)) {
                continue;
            }
            for (String columnKey : ReportGroupMerge
                    .mergeColumnKeys(definition, group)) {
                String owner = claimedMergeColumns.putIfAbsent(
                        columnKey, str(group.get("key")));
                if (owner != null
                        && !owner.equals(str(group.get("key")))) {
                    ctx.error("REPORT_GROUP_MERGE_COLUMN",
                            "$.groups",
                            "Cột gộp " + columnKey
                                    + " đã thuộc nhóm " + owner);
                }
            }
        }
        // MERGE_ROWS imposes the group-first stable sort at render
        // (ReportGroupMerge.sortedRows): a declared dataset sort is
        // the within-group order there, not a contiguity contract
        // the author must repeat. Master-detail keeps the strict
        // sort-prefix rule.
        boolean anyMerge = groups.stream()
                .anyMatch(ReportGroupMerge::isMergeGroup);
        if (!anyMerge && dataset != null && !groupFields.isEmpty()) {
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

    /**
     * Group display mode contract: displayMode is MASTER_DETAIL
     * (default, authored master header/footer bands) or MERGE_ROWS
     * (one merged cell per group in mergeColumnKeys, no master
     * header band). Fail-closed: an unknown mode, a merge column
     * that does not exist / does not bind the group field / binds a
     * sensitive or hidden or dynamic column, merge keys on a
     * master-detail group, or a GROUP_HEADER band on a merge group
     * are all design errors, never silently reinterpreted.
     */
    private void validateGroupDisplayMode(Ctx ctx,
            Map<String, Object> definition,
            Map<String, Object> group, String groupPath,
            String field) {
        Object rawMode = group.get("displayMode");
        if (rawMode != null
                && !ReportGroupMerge.MASTER_DETAIL.equals(rawMode)
                && !ReportGroupMerge.MERGE_ROWS.equals(rawMode)
                && !ReportGroupMerge.NESTED_SUMMARY.equals(rawMode)) {
            ctx.error("REPORT_GROUP_DISPLAY_MODE",
                    groupPath + ".displayMode",
                    "Kiểu hiển thị nhóm chỉ nhận MASTER_DETAIL,"
                            + " MERGE_ROWS hoặc NESTED_SUMMARY");
            return;
        }
        Object rawKeys = group.get("mergeColumnKeys");
        if (ReportGroupMerge.isNestedGroup(group)) {
            if (rawKeys instanceof List<?> keys && !keys.isEmpty()) {
                ctx.error("REPORT_GROUP_MERGE_COLUMN",
                        groupPath + ".mergeColumnKeys",
                        "Chỉ nhóm MERGE_ROWS mới khai cột gộp");
            }
            validateNestedGroup(ctx, definition, group, groupPath,
                    field);
            return;
        }
        if (group.get("nested") != null) {
            ctx.error("REPORT_GROUP_NESTED", groupPath + ".nested",
                    "Chỉ nhóm NESTED_SUMMARY mới khai cấu hình"
                            + " bảng tổng + chi tiết");
        }
        if (!ReportGroupMerge.isMergeGroup(group)) {
            if (rawKeys instanceof List<?> keys && !keys.isEmpty()) {
                ctx.error("REPORT_GROUP_MERGE_COLUMN",
                        groupPath + ".mergeColumnKeys",
                        "Chỉ nhóm MERGE_ROWS mới khai cột gộp");
            } else if (rawKeys != null
                    && !(rawKeys instanceof List<?>)) {
                ctx.error("REPORT_GROUP_MERGE_COLUMN",
                        groupPath + ".mergeColumnKeys",
                        "Cột gộp phải là danh sách khoá cột");
            }
            return;
        }
        if (field != null && ctx.sensitiveFields.contains(field)) {
            ctx.error("REPORT_GROUP_MERGE_COLUMN",
                    groupPath + ".field",
                    "Không gộp ô theo trường nhạy cảm");
        }
        String groupKey = str(group.get("key"));
        boolean hasHeaderBand = list(definition.get("bands")).stream()
                .anyMatch(band -> "GROUP_HEADER".equals(
                        str(band.get("type")))
                        && groupKey != null && groupKey.equals(
                                str(band.get("groupKey"))));
        if (hasHeaderBand) {
            ctx.error("REPORT_GROUP_DISPLAY_MODE", groupPath,
                    "Nhóm MERGE_ROWS không có dải đầu nhóm;"
                            + " tên nhóm nằm trong ô gộp của bảng");
        }
        List<Map<String, Object>> columns =
                ReportGroupMerge.tableColumns(definition);
        if (columns.isEmpty()) {
            ctx.error("REPORT_GROUP_MERGE_COLUMN", groupPath,
                    "Nhóm MERGE_ROWS cần một bảng chi tiết"
                            + " để gộp ô");
            return;
        }
        List<String> keys = new ArrayList<>();
        if (rawKeys == null) {
            keys.addAll(ReportGroupMerge.mergeColumnKeys(
                    definition, group));
            if (keys.isEmpty()) {
                ctx.error("REPORT_GROUP_MERGE_COLUMN",
                        groupPath + ".mergeColumnKeys",
                        "Không có cột bảng nào gắn trực tiếp"
                                + " trường nhóm để gộp ô");
                return;
            }
        } else if (!(rawKeys instanceof List<?> rawList)
                || rawList.isEmpty()) {
            ctx.error("REPORT_GROUP_MERGE_COLUMN",
                    groupPath + ".mergeColumnKeys",
                    "Cột gộp phải là danh sách khoá cột"
                            + " không rỗng");
            return;
        } else {
            for (Object item : rawList) {
                if (!(item instanceof String key) || key.isBlank()) {
                    ctx.error("REPORT_GROUP_MERGE_COLUMN",
                            groupPath + ".mergeColumnKeys",
                            "Khoá cột gộp phải là chữ");
                    return;
                }
                if (keys.contains(key)) {
                    ctx.error("REPORT_GROUP_MERGE_COLUMN",
                            groupPath + ".mergeColumnKeys",
                            "Khoá cột gộp bị trùng: " + key);
                    return;
                }
                keys.add(key);
            }
        }
        Map<String, Map<String, Object>> byKey =
                new java.util.LinkedHashMap<>();
        for (Map<String, Object> column : columns) {
            byKey.put(str(column.get("key")), column);
        }
        for (String key : keys) {
            Map<String, Object> column = byKey.get(key);
            String path = groupPath + ".mergeColumnKeys";
            if (column == null) {
                ctx.error("REPORT_GROUP_MERGE_COLUMN", path,
                        "Cột gộp không tồn tại trong bảng: " + key);
                continue;
            }
            String columnField = ReportGroupMerge.columnField(column);
            if (field == null || !field.equals(columnField)) {
                ctx.error("REPORT_GROUP_MERGE_COLUMN", path,
                        "Cột gộp phải gắn trực tiếp trường nhóm"
                                + " " + field + ": " + key);
            }
            if (columnField != null
                    && ctx.sensitiveFields.contains(columnField)) {
                ctx.error("REPORT_GROUP_MERGE_COLUMN", path,
                        "Không gộp ô theo trường nhạy cảm: " + key);
            }
            if (Boolean.FALSE.equals(column.get("visible"))) {
                ctx.error("REPORT_GROUP_MERGE_COLUMN", path,
                        "Cột gộp đang bị ẩn: " + key);
            }
            if (Boolean.TRUE.equals(column.get("dynamic"))) {
                ctx.error("REPORT_GROUP_MERGE_COLUMN", path,
                        "Cột gộp không được là cột động: " + key);
            }
        }
    }

    /** NESTED_SUMMARY contract (FE mirror): exactly one group
     *  level, a root-inheriting detail table, summary columns
     *  carrying group+grand aggregates, detail columns a
     *  non-empty subset, widths fitting the table, no authored
     *  group bands, no column groups/row number/carry/dynamic/
     *  image/span/sensitive columns in either sub-table. */
    private void validateNestedGroup(Ctx ctx,
            Map<String, Object> definition,
            Map<String, Object> group, String groupPath,
            String field) {
        String path = groupPath + ".nested";
        if (list(definition.get("groups")).size() != 1) {
            ctx.error("REPORT_GROUP_NESTED", groupPath,
                    "Bảng tổng + chi tiết chỉ hỗ trợ một cấp nhóm");
        }
        if (field != null && ctx.sensitiveFields.contains(field)) {
            ctx.error("REPORT_GROUP_NESTED", groupPath + ".field",
                    "Không nhóm bảng tổng theo trường nhạy cảm");
        }
        Map<String, Object> nested = map(group.get("nested"));
        if (nested == null || nested.isEmpty()) {
            ctx.error("REPORT_GROUP_NESTED", path,
                    "Nhóm NESTED_SUMMARY phải khai cấu hình nested");
            return;
        }
        for (String key : nested.keySet()) {
            if (!Set.of("summaryLabel", "summaryLabelWidthMm",
                    "summaryColumns", "detailColumns",
                    "detailIndentMm", "detailHeaderBackgroundColor",
                    "detailHeaderColor", "groupValueColor",
                    "grandTotalPosition").contains(key)) {
                ctx.error("REPORT_GROUP_NESTED", path + "." + key,
                        "Thuộc tính nested không hỗ trợ");
            }
        }
        String groupKey = str(group.get("key"));
        boolean authoredBand = list(definition.get("bands")).stream()
                .anyMatch(band -> (("GROUP_HEADER".equals(
                                str(band.get("type"))))
                        || "GROUP_FOOTER".equals(
                                str(band.get("type"))))
                        && groupKey != null && groupKey.equals(
                                str(band.get("groupKey")))
                        && !list(band.get("elements")).isEmpty());
        if (authoredBand) {
            ctx.error("REPORT_GROUP_NESTED", groupPath,
                    "Nhóm bảng tổng + chi tiết không có dải đầu/chân"
                            + " nhóm tự soạn; dòng tổng và đầu chi tiết"
                            + " do hệ thống dựng");
        }
        Map<String, Object> table = ReportGroupMerge
                .firstTable(definition);
        if (table == null
                || map(table.get("table")).get("groups") != null) {
            ctx.error("REPORT_GROUP_NESTED", groupPath,
                    "Bảng tổng + chi tiết cần một bảng chi tiết"
                            + " dùng nhóm của báo cáo");
            return;
        }
        Map<String, Object> tableProps = map(table.get("table"));
        Map<String, Object> rowNumber = map(
                tableProps.get("rowNumber"));
        Map<String, Object> carry = map(
                tableProps.get("carryForward"));
        if (!list(tableProps.get("columnGroups")).isEmpty()
                || (rowNumber != null && Boolean.TRUE.equals(
                        rowNumber.get("enabled")))
                || (carry != null && Boolean.TRUE.equals(
                        carry.get("pageTotal")))
                || (carry != null && Boolean.TRUE.equals(
                        carry.get("broughtForward")))
                || "NONE".equals(str(tableProps.get("headerMode")))
                || (tableProps.get("footerMode") != null
                        && !"SUMMARY".equals(
                                str(tableProps.get("footerMode"))))) {
            ctx.error("REPORT_GROUP_NESTED", path,
                    "Bảng tổng + chi tiết chưa hỗ trợ nhóm cột,"
                            + " đánh số dòng hoặc cộng chuyển trang");
        }
        double tableWidthMm = lengthMm(map(table.get("width")));
        Map<String, Map<String, Object>> byKey =
                new java.util.LinkedHashMap<>();
        for (Map<String, Object> column
                : ReportGroupMerge.tableColumns(definition)) {
            byKey.put(str(column.get("key")), column);
        }
        double summaryTotal = validateNestedColumns(ctx, nested,
                "summaryColumns", true, byKey, path);
        double detailTotal = validateNestedColumns(ctx, nested,
                "detailColumns", false, byKey, path);
        double labelWidth = nestedNumber(nested,
                "summaryLabelWidthMm", -1);
        double indent = nestedNumber(nested, "detailIndentMm", -1);
        Object label = nested.get("summaryLabel");
        Object grand = nested.get("grandTotalPosition");
        boolean scalarBad = labelWidth < 10 || labelWidth > 400
                || indent < 0 || indent > 40
                || (label != null && (!(label instanceof String text)
                        || text.length() > 200))
                || (grand != null && !Set.of("TOP", "BOTTOM")
                        .contains(String.valueOf(grand)));
        for (String colorProp : List.of(
                "detailHeaderBackgroundColor", "detailHeaderColor",
                "groupValueColor")) {
            Object color = nested.get(colorProp);
            if (color != null && !(color instanceof String hex
                    && hex.matches("#[0-9a-fA-F]{6}"))) {
                scalarBad = true;
            }
        }
        if (scalarBad) {
            ctx.error("REPORT_GROUP_NESTED", path,
                    "Cấu hình nested không hợp lệ: rộng nhãn 10-400mm,"
                            + " thụt lề 0-40mm, tổng cộng TOP/BOTTOM,"
                            + " màu dạng #RRGGBB");
        }
        if (tableWidthMm > 0
                && (labelWidth + summaryTotal > tableWidthMm + 0.6
                        || indent + detailTotal
                                > tableWidthMm + 0.6)) {
            ctx.error("REPORT_GROUP_NESTED", path,
                    "Cột bảng tổng/chi tiết vượt rộng bảng");
        }
    }

    private double nestedNumber(Map<String, Object> nested,
            String prop, double fallback) {
        Object raw = nested.get(prop);
        return raw instanceof Number n ? n.doubleValue() : fallback;
    }

    private double validateNestedColumns(Ctx ctx,
            Map<String, Object> nested, String prop,
            boolean summary,
            Map<String, Map<String, Object>> byKey, String path) {
        List<Map<String, Object>> items = list(nested.get(prop));
        if (items.isEmpty()) {
            ctx.error("REPORT_GROUP_NESTED", path + "." + prop,
                    "Danh sách cột nested không được rỗng");
            return 0;
        }
        Set<String> seen = new HashSet<>();
        double total = 0;
        for (Map<String, Object> item : items) {
            String key = str(item.get("key"));
            double width = nestedNumber(item, "widthMm", -1);
            Map<String, Object> column = byKey.get(key);
            String columnField = column == null ? null
                    : ReportGroupMerge.columnField(column);
            boolean bad = key == null || !seen.add(key)
                    || column == null
                    || Boolean.FALSE.equals(column.get("visible"))
                    || Boolean.TRUE.equals(column.get("dynamic"))
                    || "IMAGE".equals(str(column.get("contentType")))
                    || (column.get("colSpan") instanceof Number cs
                            && cs.doubleValue() != 1)
                    || (column.get("rowSpan") instanceof Number rs
                            && rs.doubleValue() != 1)
                    || (columnField != null
                            && ctx.sensitiveFields
                                    .contains(columnField))
                    || width < 5 || width > 400
                    || (summary
                            && (column.get("groupFooterExpression")
                                            == null
                                    || column.get("footerExpression")
                                            == null));
            if (bad) {
                ctx.error("REPORT_GROUP_NESTED",
                        path + "." + prop,
                        "Cột nested không hợp lệ: " + key
                                + (summary
                                        ? " (cột tổng cần tổng nhóm"
                                                + " và tổng cuối)"
                                        : ""));
            }
            total += Math.max(0, width);
        }
        return total;
    }

    private void validateVariables(Ctx ctx, List<Map<String, Object>> variables) {
        // Forward references are allowed: the dependency graph orders
        // variables topologically for the compiler and reports cycles
        // with their path, replacing the old declared-before rule.
        for (Map<String, Object> variable : variables) {
            String declared = str(variable.get("key"));
            if (declared != null && KEY.matcher(declared).matches()) {
                ctx.variables.add(declared);
                ctx.variableDefs.putIfAbsent(declared, variable);
            }
        }
        Set<String> seen = new HashSet<>();
        for (Map<String, Object> variable : variables) {
            String key = str(variable.get("key"));
            if (key == null || !KEY.matcher(key).matches()) {
                ctx.error("REPORT_KEY", "$.variables", "Khoá biến không hợp lệ");
                continue;
            }
            if (!seen.add(key)) {
                ctx.error("REPORT_KEY_DUPLICATE", "$.variables", "Khoá biến bị trùng");
            }
            String reset = str(variable.get("resetScope"));
            String increment = str(variable.get("incrementScope"));
            // Unknown scopes/calculations must not silently
            // compile to REPORT/NOTHING defaults.
            // Absent fields keep schema/compiler defaults
            // (NONE/REPORT/NOW) for legacy definitions; a
            // present-but-unknown value fails closed.
            if ((variable.get("calculation") != null
                    && !in(Set.of("SUM", "COUNT", "AVERAGE", "MIN",
                        "MAX", "DISTINCT_COUNT", "STDDEV",
                        "VARIANCE", "NONE"),
                        str(variable.get("calculation"))))
                    || (reset != null && !in(Set.of(
                        "REPORT", "PAGE", "GROUP"), reset))
                    || (increment != null && !in(Set.of(
                        "REPORT", "PAGE", "GROUP"), increment))
                    || (variable.get("evaluationTime") != null
                        && !in(Set.of("NOW", "PAGE", "GROUP",
                            "REPORT"),
                            str(variable.get("evaluationTime"))))) {
                ctx.error("REPORT_VARIABLE_SCOPE", "$.variables." + key,
                        "Cách tính, phạm vi đặt lại/tăng hoặc thời điểm tính của biến không thuộc danh sách cho phép");
            }
            if ("GROUP".equals(reset) && !ctx.groups.contains(str(variable.get("resetGroup")))) {
                ctx.error("REPORT_VARIABLE_GROUP", "$.variables",
                        "Biến đặt lại theo nhóm phải khai nhóm hợp lệ");
            }
            if ("GROUP".equals(increment)
                    && !ctx.groups.contains(str(variable.get("incrementGroup")))) {
                ctx.error("REPORT_VARIABLE_GROUP", "$.variables",
                        "Biến tăng theo nhóm phải khai nhóm hợp lệ");
            }
            validateExpression(ctx, map(variable.get("expression")),
                    "$.variables." + key + ".expression", true, false, 0);
        }
    }

    private double printableWidthMm(Ctx ctx, Map<String, Object> page) {
        if (page == null) {
            ctx.error("REPORT_PAGE_MISSING", "$.page", "Báo cáo chưa khai khổ trang");
            return 0;
        }
        boolean custom = ReportPageLayout.CUSTOM.equals(
                str(page.get("size")));
        double[] size = custom
                ? new double[]{
                        ReportPageLayout.customMm(page, "widthMm"),
                        ReportPageLayout.customMm(page, "heightMm")}
                : ReportPageLayout.PAGE_MM.get(str(page.get("size")));
        if (size == null) {
            ctx.error("REPORT_PAGE_SIZE", "$.page.size", "Khổ trang không thuộc danh sách cho phép");
            return 0;
        }
        if (custom && (!ReportPageLayout.validCustomMm(size[0])
                || !ReportPageLayout.validCustomMm(size[1]))) {
            ctx.error("REPORT_PAGE_SIZE", "$.page.widthMm",
                    "Khổ tuỳ chỉnh cần chiều rộng/cao từ "
                            + (int) ReportPageLayout.MIN_CUSTOM_MM
                            + " đến "
                            + (int) ReportPageLayout.MAX_CUSTOM_MM
                            + "mm");
            return 0;
        }
        if (!custom && (page.containsKey("widthMm")
                || page.containsKey("heightMm"))) {
            ctx.error("REPORT_PAGE_SIZE", "$.page.widthMm",
                    "Chiều rộng/cao chỉ dùng với khổ tuỳ chỉnh");
            return 0;
        }
        // Fail-closed page shape (QA đội E 2026-12-26): khoá lạ,
        // orientation lạ và watermark 100k ký tự từng qua validator
        // im lặng (watermark in 42pt mỗi trang, orientation sai bị
        // coi như PORTRAIT). Mẫu hoá đơn/phiếu thu chỉ cần
        // size/orientation/margins/watermark.
        checkUnknownKeys(ctx, page, Set.of("size", "orientation",
                "widthMm", "heightMm",
                "margins", "watermark", "columnCount",
                "backgroundPattern", "backgroundPatternColor",
                "columnSpacingMm", "printOrder", "titleNewPage",
                "summaryNewPage"),
                "$.page", "REPORT_PAGE_PROPS");
        // Multi-column layout (lane D): native JasperReports
        // columnCount/printOrder/titleNewPage/summaryNewPage,
        // bounds shared
        // with the compiler via ReportPageLayout.
        Object columnCount = page.get("columnCount");
        if (columnCount != null
                && (!(columnCount instanceof Number cn)
                        || cn.doubleValue() != cn.intValue()
                        || cn.intValue()
                                < ReportPageLayout.MIN_COLUMNS
                        || cn.intValue()
                                > ReportPageLayout.MAX_COLUMNS)) {
            ctx.error("REPORT_PAGE_COLUMNS", "$.page.columnCount",
                    "Số cột trang phải từ 1 đến "
                            + ReportPageLayout.MAX_COLUMNS);
        }
        Object columnSpacing = page.get("columnSpacingMm");
        if (columnSpacing != null
                && (!(columnSpacing instanceof Number cs)
                        || !Double.isFinite(cs.doubleValue())
                        || cs.doubleValue() < 0
                        || cs.doubleValue()
                                > ReportPageLayout.MAX_SPACING_MM)) {
            ctx.error("REPORT_PAGE_COLUMNS",
                    "$.page.columnSpacingMm",
                    "Khoảng cách cột phải từ 0 đến "
                            + (int) ReportPageLayout.MAX_SPACING_MM
                            + "mm");
        }
        Object printOrder = page.get("printOrder");
        if (printOrder != null && !ReportPageLayout.PRINT_ORDERS
                .contains(str(printOrder))) {
            ctx.error("REPORT_PAGE_PRINT_ORDER",
                    "$.page.printOrder",
                    "Thứ tự điền cột chỉ nhận VERTICAL hoặc HORIZONTAL");
        }
        Object titleNewPage = page.get("titleNewPage");
        if (titleNewPage != null
                && !(titleNewPage instanceof Boolean)) {
            ctx.error("REPORT_PAGE_TITLE_NEW_PAGE",
                    "$.page.titleNewPage",
                    "Tiêu đề trang riêng phải là đúng/sai");
        }
        Object summaryNewPage = page.get("summaryNewPage");
        if (summaryNewPage != null
                && !(summaryNewPage instanceof Boolean)) {
            ctx.error("REPORT_PAGE_SUMMARY_NEW_PAGE",
                    "$.page.summaryNewPage",
                    "Tổng kết trang riêng phải là đúng/sai");
        }
        String orientation = str(page.get("orientation"));
        if (orientation != null && !"PORTRAIT".equals(orientation)
                && !"LANDSCAPE".equals(orientation)) {
            ctx.error("REPORT_PAGE_ORIENTATION", "$.page.orientation",
                    "Hướng trang chỉ nhận PORTRAIT hoặc LANDSCAPE");
        }
        Object backgroundPattern = page.get("backgroundPattern");
        if (backgroundPattern != null
                && !ReportPageBackground.PATTERNS
                        .contains(str(backgroundPattern))) {
            ctx.error("REPORT_PAGE_BACKGROUND",
                    "$.page.backgroundPattern",
                    "Nền trang chỉ nhận NONE hoặc GUILLOCHE");
        }
        if (!ReportPageBackground.validColor(
                page.get("backgroundPatternColor"))) {
            ctx.error("REPORT_PAGE_BACKGROUND_COLOR",
                    "$.page.backgroundPatternColor",
                    "Màu nền trang phải dạng #rrggbb");
        }
        Object watermark = page.get("watermark");
        if (watermark != null && (!(watermark instanceof String text)
                || text.length()
                        > ReportLimits.MAX_WATERMARK_CHARS)) {
            ctx.error("REPORT_PAGE_WATERMARK", "$.page.watermark",
                    "Chữ mờ nền tối đa 100 ký tự");
        }
        double width = "LANDSCAPE".equals(orientation) ? size[1] : size[0];
        Map<String, Object> margins = map(page.get("margins"));
        double left = margins == null ? 0 : lengthMm(map(margins.get("left")));
        double right = margins == null ? 0 : lengthMm(map(margins.get("right")));
        double printable = width - left - right;
        ctx.landscapePrintableMm = Math.max(size[0], size[1]) - left - right;
        if (printable <= 0) {
            ctx.error("REPORT_PAGE_MARGINS", "$.page.margins", "Lề trang vượt quá chiều rộng trang");
        }
        ReportPageLayout.Layout layout = ReportPageLayout.of(page);
        ctx.columnCount = layout.columnCount();
        ctx.columnWidthMm = layout.columnWidthMm(printable);
        if (layout.multiColumn() && printable > 0
                && ctx.columnWidthMm
                        < ReportPageLayout.MIN_COLUMN_WIDTH_MM) {
            ctx.error("REPORT_PAGE_COLUMNS", "$.page.columnCount",
                    "Cột trang quá hẹp (dưới "
                            + (int) ReportPageLayout
                                    .MIN_COLUMN_WIDTH_MM
                            + "mm); giảm số cột hoặc khoảng cách cột");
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
        Set<String> groupBands = new HashSet<>();
        int detailCount = 0;
        for (Map<String, Object> band : bands) {
            String key = str(band.get("key"));
            String type = str(band.get("type"));
            String path = "$.bands." + key;
            if (key == null || !bandKeys.add(key)) {
                ctx.error("REPORT_KEY_DUPLICATE", "$.bands", "Khoá dải bị trùng hoặc trống");
            }
            if (!in(BAND_TYPES, type)) {
                ctx.error("REPORT_BAND_TYPE", path, "Loại dải không thuộc danh sách cho phép");
                continue;
            }
            if ("DETAIL".equals(type)) {
                detailCount++;
            }
            if (!in(GROUP_BANDS, type) && !singleBands.add(type)) {
                ctx.error("REPORT_BAND_DUPLICATE", path, "Loại dải này chỉ được khai một lần");
            }
            checkUnknownKeys(ctx, band, Set.of("key", "type",
                    "groupKey", "height", "elements", "printWhen",
                    "breakBefore", "breakAfter", "keepTogether",
                    "keepWithNext", "keepWithPrevious",
                    "repeatOnNewPage", "splitType"), path,
                    "REPORT_BAND_PROPS");
            for (String flag : List.of("breakBefore", "breakAfter",
                    "keepTogether", "keepWithNext",
                    "keepWithPrevious", "repeatOnNewPage")) {
                if (band.containsKey(flag)
                        && !(band.get(flag) instanceof Boolean)) {
                    ctx.error("REPORT_BAND_PROPS",
                            path + "." + flag,
                            "Thuộc tính dải phải là đúng/sai");
                }
            }
            if (Set.of("PAGE_HEADER", "PAGE_FOOTER", "NO_DATA")
                    .contains(type)
                    && (Boolean.TRUE.equals(band.get("breakBefore"))
                            || Boolean.TRUE.equals(
                                    band.get("breakAfter")))) {
                ctx.error("REPORT_BAND_PROPS", path,
                        "Ngắt trang không áp dụng cho dải đầu/cuối trang");
            }
            if (band.containsKey("splitType")
                    && !Set.of("STRETCH", "PREVENT", "IMMEDIATE")
                            .contains(String.valueOf(
                                    band.get("splitType")))) {
                ctx.error("REPORT_BAND_PROPS", path + ".splitType",
                        "Cách tách dải không thuộc danh sách cho phép");
            }
            String groupKey = str(band.get("groupKey"));
            if (in(GROUP_BANDS, type)
                    && !groupBands.add(type + ":" + groupKey)) {
                // A second header/footer for one group is
                // silently dropped or merged by the compiler;
                // the authored band must not disappear quietly.
                ctx.error("REPORT_BAND_DUPLICATE", path,
                        "Mỗi nhóm chỉ khai một dải đầu và một dải cuối");
            }
            if (in(GROUP_BANDS, type) && !ctx.groups.contains(groupKey)) {
                ctx.error("REPORT_BAND_GROUP", path,
                        "Dải đầu/cuối nhóm phải gắn với nhóm hợp lệ");
            }
            if (!in(GROUP_BANDS, type) && groupKey != null) {
                ctx.error("REPORT_BAND_GROUP", path, "Dải này không được khai nhóm");
            }
            if (lengthMm(map(band.get("height"))) > MAX_GEOMETRY_MM) {
                ctx.error("REPORT_BAND_HEIGHT", path + ".height",
                        "Chiều cao dải vượt giới hạn");
            }
            if (band.get("printWhen") != null) {
                validateExpression(ctx, map(band.get("printWhen")),
                        path + ".printWhen", false, false, 0, true);
            }
            for (Map<String, Object> element : list(band.get("elements"))) {
                validateElement(ctx, element, path, printableMm, type);
            }
        }
        if (detailCount != 1) {
            ctx.error("REPORT_BAND_DETAIL", "$.bands",
                    "Báo cáo phải có đúng một dải chi tiết");
        }
    }

    private void validateElement(Ctx ctx, Map<String, Object> element, String bandPath,
                                 double printableMm, String bandType) {
        validateElement(ctx, element, bandPath, printableMm, false, 0, 0,
                bandType);
    }

    private void validateElement(Ctx ctx, Map<String, Object> element, String bandPath,
                                 double printableMm, boolean inContainer,
                                 double containerWidthMm, double containerHeightMm,
                                 String bandType) {
        String key = str(element.get("key"));
        String type = str(element.get("type"));
        String path = bandPath + ".elements." + key;
        if (++ctx.elements == MAX_ELEMENTS + 1) {
            ctx.error("REPORT_ELEMENT_LIMIT", "$.bands",
                    "Báo cáo vượt quá " + MAX_ELEMENTS + " phần tử");
        }
        if (key == null || !KEY.matcher(key).matches()) {
            ctx.error("REPORT_KEY", path, "Khoá phần tử không hợp lệ");
        } else if (!ctx.elementKeys.add(key)) {
            ctx.error("REPORT_KEY_DUPLICATE", path, "Khoá phần tử bị trùng");
        }
        if (!in(ELEMENT_TYPES, type)) {
            ctx.error("REPORT_ELEMENT_TYPE", path,
                    "Loại phần tử không thuộc danh sách cho phép");
            return;
        }
        // Placement: whole-dataset aggregates repeat per row in
        // DETAIL and per page in page bands; a table is flattened
        // into the detail band by the compiler.
        if (!inContainer && bandType != null) {
            boolean aggregate = Set.of("CHART", "MATRIX", "CROSSTAB",
                    "SPARKLINE", "MAP", "TOC", "SUBREPORT")
                    .contains(type);
            if (aggregate && !"TITLE".equals(bandType)
                    && !"SUMMARY".equals(bandType)
                    && !("DETAIL".equals(bandType)
                            && Set.of("MATRIX", "CROSSTAB",
                                    "SUBREPORT").contains(type))) {
                ctx.error("REPORT_ELEMENT_PLACEMENT", path,
                        "Phần tử tổng hợp chỉ đặt ở dải Tiêu đề hoặc Tổng kết");
            } else if ("TABLE".equals(type)
                    && !"DETAIL".equals(bandType)
                    && "FLATTEN".equals(str(map(
                            element.get("table")).get("engine")))) {
                ctx.error("REPORT_ELEMENT_PLACEMENT", path,
                        "Bảng dự phòng chỉ đặt ở dải Chi tiết");
            } else if ("PAGE_NUMBER".equals(type)
                    && !"PAGE_HEADER".equals(bandType)
                    && !"PAGE_FOOTER".equals(bandType)) {
                ctx.error("REPORT_ELEMENT_PLACEMENT", path,
                        "Số trang chỉ đặt ở Đầu trang hoặc Chân trang");
            } else if ("PAGE_BREAK".equals(type)
                    && Set.of("DETAIL", "PAGE_HEADER", "PAGE_FOOTER",
                            "NO_DATA").contains(bandType)) {
                ctx.error("REPORT_ELEMENT_PLACEMENT", path,
                        "Ngắt trang không đặt ở dải này");
            }
        }
        double x = lengthMm(map(element.get("x")));
        double y = lengthMm(map(element.get("y")));
        double width = lengthMm(map(element.get("width")));
        double height = lengthMm(map(element.get("height")));
        for (String dimension : List.of("x", "y", "width", "height")) {
            Map<String, Object> length = map(element.get(dimension));
            if (length == null || !(length.get("value") instanceof Number n)
                    || !Double.isFinite(n.doubleValue())
                    || !("mm".equals(str(length.get("unit")))
                            || "pt".equals(str(length.get("unit"))))) {
                ctx.error("REPORT_ELEMENT_SIZE", path + "." + dimension,
                        "Kích thước phần tử phải là số hữu hạn với đơn vị mm/pt");
            }
        }
        if (width <= 0 || height <= 0 || x < 0 || y < 0) {
            ctx.error("REPORT_ELEMENT_SIZE", path, "Kích thước phần tử phải lớn hơn 0");
        }
        if (x > MAX_GEOMETRY_MM || y > MAX_GEOMETRY_MM
                || width > MAX_GEOMETRY_MM
                || height > MAX_GEOMETRY_MM) {
            ctx.error("REPORT_ELEMENT_SIZE", path,
                    "Kích thước phần tử vượt giới hạn");
        }
        Map<String, Object> tableProps = map(element.get("table"));
        boolean landscapeTable = "TABLE".equals(type) && tableProps != null
                && "LANDSCAPE".equals(str(tableProps.get("overflowPolicy")))
                && x + width <= ctx.landscapePrintableMm + EPSILON_MM;
        if (!inContainer && printableMm > 0 && !landscapeTable
                && x + width > printableMm + EPSILON_MM) {
            ctx.error("REPORT_ELEMENT_OVERFLOW", path,
                    "Phần tử vượt quá chiều rộng in được của trang");
        }
        if (inContainer && (x + width > containerWidthMm + EPSILON_MM
                || y + height > containerHeightMm + EPSILON_MM)) {
            ctx.error("REPORT_ELEMENT_OVERFLOW", path,
                    "Phần tử con vượt quá khung chứa");
        }
        String styleKey = str(element.get("styleKey"));
        if (styleKey != null && !ctx.styles.contains(styleKey)) {
            ctx.error("REPORT_STYLE_REF", path, "Kiểu trình bày không tồn tại");
        }
        // Element rotation (lane D): closed degree set, rotatable
        // types only; a table/chart rotated silently would break
        // pagination maths, so it fails here, not at print.
        Object rotation = element.get("rotationDeg");
        if (rotation != null) {
            if (!ReportRotatedText.isAllowed(rotation)) {
                ctx.error("REPORT_ELEMENT_ROTATION",
                        path + ".rotationDeg",
                        "Góc xoay chỉ nhận 0, 90, 270 hoặc -45 độ");
            } else if (ReportRotatedText.degreesOf(rotation) != 0
                    && !ReportRotatedText.ROTATABLE_TYPES
                            .contains(type)) {
                ctx.error("REPORT_ELEMENT_ROTATION",
                        path + ".rotationDeg",
                        "Phần tử này không hỗ trợ xoay");
            }
        }
        // Multi-column: detail/group elements live inside one
        // column; title/page/summary span the full width.
        if (!inContainer && ctx.columnCount > 1
                && ctx.columnWidthMm > 0 && bandType != null
                && Set.of("DETAIL", "GROUP_HEADER", "GROUP_FOOTER")
                        .contains(bandType)
                && x + width > ctx.columnWidthMm + EPSILON_MM) {
            ctx.error("REPORT_ELEMENT_COLUMN_OVERFLOW", path,
                    "Phần tử vượt quá chiều rộng một cột trang");
        }
        if (element.get("bookmark") != null) {
            validateBookmark(ctx, element, path);
            if (!Set.of("TEXT", "FIELD", "HYPERLINK", "DATE_TIME",
                    "RICH_TEXT", "SIGNATURE").contains(type)) {
                ctx.error("REPORT_BOOKMARK_TYPE", path + ".bookmark",
                        "Mốc mục lục chỉ đặt trên phần tử chữ");
            }
        }
        Set<String> allowedProps = new HashSet<>(BASE_ELEMENT_PROPS);
        allowedProps.addAll(TYPE_PROPS.getOrDefault(type, Set.of()));
        for (String prop : element.keySet()) {
            if (!allowedProps.contains(prop)) {
                ctx.error("REPORT_ELEMENT_PROPS", path + "." + prop,
                        "Thuộc tính không thuộc phần tử này");
            }
        }
        String elementAlign = str(element.get("align"));
        if (element.containsKey("align") && (elementAlign == null
                || !Set.of("LEFT", "CENTER", "RIGHT", "JUSTIFY")
                        .contains(elementAlign))) {
            ctx.error("REPORT_ELEMENT_PROPS", path + ".align",
                    "Căn lề phần tử không thuộc danh sách cho phép");
        }
        String format = str(element.get("format"));
        if (element.containsKey("format")
                && (format == null || !isAllowedFormat(format))) {
            ctx.error("REPORT_FORMAT", path, "Định dạng không thuộc danh sách cho phép");
        }
        if (element.get("printWhen") != null) {
            validateExpression(ctx, map(element.get("printWhen")),
                    path + ".printWhen", false, false, 0, true);
        }
        if (element.get("conditionalStyle") != null
                && !"TABLE".equals(type)) {
            validateConditionalStyle(ctx,
                    map(element.get("conditionalStyle")),
                    path + ".conditionalStyle");
        }
        boolean expressionAllowed = TYPE_PROPS.getOrDefault(type, Set.of())
                .contains("expression");
        if (expressionAllowed && element.get("expression") != null) {
            validateExpression(ctx, map(element.get("expression")),
                    path + ".expression", false, false, 0);
        }
        switch (type) {
            case "TEXT" -> validateTextProp(ctx, element, path, false);
            case "RICH_TEXT" -> validateTextProp(ctx, element, path, true);
            case "FIELD" -> {
                requireExpression(ctx, element, "expression", path,
                        "REPORT_FIELD_PROPS", "Phần tử trường phải khai biểu thức");
                checkFormatType(ctx, element, path);
            }
            case "IMAGE" -> validateImage(ctx, element, path);
            case "TABLE" -> validateTable(ctx, element, path, width, x,
                    printableMm);
            case "CHART" -> validateChart(ctx, element, path);
            case "BARCODE", "QR_CODE" -> validateBarcode(ctx, element, path, type);
            case "SIGNATURE" -> validateTextProp(ctx, element, path, false);
            case "MATRIX" -> validateMatrix(ctx, element, path);
            case "CROSSTAB" -> validateCrosstab(ctx, element, path);
            case "LINE" -> {
                String direction = str(element.get("direction"));
                if (direction != null
                        && !"HORIZONTAL".equals(direction)
                        && !"VERTICAL".equals(direction)) {
                    ctx.error("REPORT_LINE_DIRECTION", path,
                            "Hướng đường kẻ chỉ nhận ngang hoặc dọc");
                }
            }
            case "SHAPE" -> {
                String kind = str(element.get("shapeKind"));
                if (kind != null && !Set.of("RECTANGLE", "ELLIPSE",
                        "ROUNDED_RECTANGLE").contains(kind)) {
                    ctx.error("REPORT_SHAPE_KIND", path,
                            "Loại hình không thuộc danh sách cho phép");
                }
            }
            case "CONTAINER" -> validateContainer(ctx, element, path, width, height);
            case "TOC" -> validateToc(ctx, element, path);
            case "SPI" -> {
                Map<String, Object> spi = requireProps(ctx, element,
                        "spi", path, "REPORT_SPI_PROPS");
                if (spi != null) {
                    checkUnknownKeys(ctx, spi,
                            Set.of("key", "version", "properties"),
                            path + ".spi", "REPORT_SPI_PROPS");
                    String spiKey = str(spi.get("key"));
                    if (spiKey == null || !spiKey.matches(
                            "[a-z][a-z0-9-]{2,63}")) {
                        ctx.error("REPORT_SPI_PROPS",
                                path + ".spi.key",
                                "Khoá phần tử SPI không hợp lệ");
                    }
                    if (!(spi.get("version") instanceof Number)
                            || ((Number) spi.get("version"))
                                    .intValue() < 1) {
                        ctx.error("REPORT_SPI_PROPS",
                                path + ".spi.version",
                                "Phiên bản phần tử SPI phải >= 1");
                    }
                    // PAIRED28-C3 F3: bound aggregate/expression
                    // and factor are validated like any other
                    // expression (field refs, aggregate scope),
                    // never trusted from spi.properties blindly.
                    Map<String, Object> spiProps =
                            map(spi.get("properties"));
                    if (spiProps.get("expression") != null) {
                        validateExpression(ctx,
                                map(spiProps.get("expression")),
                                path + ".spi.properties.expression",
                                true, false, 0);
                    }
                    Object spiFactor = spiProps.get("factor");
                    if (spiFactor != null
                            && (!(spiFactor instanceof Number n)
                                    || !Double.isFinite(
                                            n.doubleValue())
                                    || n.doubleValue() == 0d)) {
                        ctx.error("REPORT_SPI_PROPS",
                                path + ".spi.properties.factor",
                                "Hệ số phần tử SPI không hợp lệ");
                    }
                }
            }
            case "SUBREPORT" -> validateSubreport(ctx, element, path);
            case "CHECKBOX" -> {
                requireExpression(ctx, element, "expression", path,
                        "REPORT_CHECKBOX_PROPS", "Ô chọn phải khai biểu thức đúng/sai");
                checkExpressionType(ctx, map(element.get("expression")),
                        path + ".expression", "REPORT_CHECKBOX_PROPS",
                        Set.of("BOOLEAN"),
                        "Ô chọn phải gắn biểu thức đúng/sai (BOOLEAN)");
                Map<String, Object> checkbox = map(element.get("checkbox"));
                if (checkbox != null) {
                    checkUnknownKeys(ctx, checkbox, Set.of("label"), path + ".checkbox",
                            "REPORT_CHECKBOX_PROPS");
                }
                String label = checkbox == null ? null
                        : str(checkbox.get("label"));
                if (label == null) {
                    label = str(element.get("text"));
                }
                if (label == null || label.isBlank()
                        || label.length()
                                > ReportLimits.MAX_CHECKBOX_LABEL_CHARS) {
                    ctx.error("REPORT_CHECKBOX_PROPS", path + ".checkbox.label",
                            "Nhãn ô chọn phải là chữ tối đa "
                                    + ReportLimits.MAX_CHECKBOX_LABEL_CHARS
                                    + " ký tự");
                }
            }
            case "GAUGE" -> {
                requireExpression(ctx, element, "expression", path,
                        "REPORT_GAUGE_PROPS", "Đồng hồ đo phải khai biểu thức giá trị");
                checkExpressionType(ctx, map(element.get("expression")),
                        path + ".expression", "REPORT_GAUGE_PROPS",
                        Set.of("NUMBER", "MONEY"),
                        "Đồng hồ đo phải gắn biểu thức số");
                Map<String, Object> gauge = requireProps(ctx, element, "gauge",
                        path, "REPORT_GAUGE_PROPS");
                if (gauge != null) {
                    checkUnknownKeys(ctx, gauge, Set.of("min", "max", "label"), path + ".gauge",
                            "REPORT_GAUGE_PROPS");
                    if (!(gauge.get("min") instanceof Number min)
                            || !(gauge.get("max") instanceof Number max)
                            || !Double.isFinite(min.doubleValue())
                            || !Double.isFinite(max.doubleValue())
                            || min.doubleValue() >= max.doubleValue()) {
                        ctx.error("REPORT_GAUGE_PROPS", path + ".gauge",
                                "Đồng hồ đo cần min < max, cả hai là số hữu hạn");
                    }
                    String gaugeLabel = str(gauge.get("label"));
                    if (gauge.containsKey("label")
                            && (gaugeLabel == null
                                    || gaugeLabel.length()
                                            > ReportLimits.MAX_GAUGE_LABEL_CHARS)) {
                        ctx.error("REPORT_GAUGE_PROPS",
                                path + ".gauge.label",
                                "Nhãn đồng hồ đo phải là chữ tối đa "
                                        + ReportLimits.MAX_GAUGE_LABEL_CHARS
                                        + " ký tự");
                    }
                }
                if (format != null && !isAllowedNumberFormat(format)) {
                    ctx.error("REPORT_FORMAT", path,
                            "Định dạng đồng hồ đo phải là định dạng số");
                }
            }
            case "SPARKLINE" -> {
                Map<String, Object> sparkline = requireProps(ctx, element, "sparkline",
                        path, "REPORT_SPARKLINE_PROPS");
                if (sparkline != null) {
                    checkUnknownKeys(ctx, sparkline,
                            Set.of("categoryExpression", "valueExpression",
                                    "valueField"),
                            path + ".sparkline", "REPORT_SPARKLINE_PROPS");
                    if (sparkline.get("valueField") != null) {
                        String valueField = str(sparkline.get("valueField"));
                        if (!ctx.fields.contains(valueField)) {
                            ctx.error("REPORT_SPARKLINE_FIELD",
                                    path + ".sparkline.valueField",
                                    "Trường xu hướng không tồn tại");
                        } else if (!Set.of("NUMBER", "MONEY").contains(
                                ctx.fieldTypes.get(valueField))) {
                            ctx.error("REPORT_SPARKLINE_FIELD",
                                    path + ".sparkline.valueField",
                                    "Trường xu hướng phải là số hoặc tiền");
                        }
                    } else {
                        requireNestedExpression(ctx, sparkline,
                                "categoryExpression",
                                path + ".sparkline",
                                "REPORT_SPARKLINE_PROPS");
                        requireNestedExpression(ctx, sparkline,
                                "valueExpression",
                                path + ".sparkline",
                                "REPORT_SPARKLINE_PROPS");
                        checkExpressionType(ctx,
                                map(sparkline.get("categoryExpression")),
                                path + ".sparkline.categoryExpression",
                                "REPORT_SPARKLINE_PROPS",
                                Set.of("STRING", "NUMBER", "MONEY",
                                        "BOOLEAN", "ENUM", "RECORD_REF"),
                                "Nhãn xu hướng phải là chữ hoặc số");
                        checkExpressionType(ctx,
                                map(sparkline.get("valueExpression")),
                                path + ".sparkline.valueExpression",
                                "REPORT_SPARKLINE_PROPS",
                                Set.of("NUMBER", "MONEY"),
                                "Giá trị xu hướng phải là biểu thức số");
                    }
                }
            }
            case "MAP" -> validateMap(ctx, element, path);
            case "HYPERLINK" -> validateHyperlink(ctx, element, path);
            case "DATE_TIME" -> {
                if (element.get("expression") != null) {
                    checkExpressionType(ctx,
                            map(element.get("expression")),
                            path + ".expression", "REPORT_DATE_TIME_PROPS",
                            Set.of("DATE", "DATETIME"),
                            "Ngày giờ phải gắn biểu thức ngày/giờ");
                }
                if (format != null && !isAllowedDateFormat(format)) {
                    ctx.error("REPORT_FORMAT", path,
                            "Định dạng ngày giờ không thuộc danh sách cho phép");
                }
            }
            case "PAGE_NUMBER" -> validatePageNumber(ctx, element, path);
            default -> {
                // LINE, SHAPE, PAGE_BREAK: no extra props.
            }
        }
    }

    private void validateTextProp(Ctx ctx, Map<String, Object> element, String path,
                                  boolean required) {
        Object text = element.get("text");
        if (text == null) {
            if (required) {
                ctx.error("REPORT_RICH_TEXT_PROPS", path + ".text",
                        "Văn bản định dạng phải khai nội dung text");
            }
            return;
        }
        if (!(text instanceof String s)
                || s.length() > ReportLimits.MAX_TEXT_CHARS) {
            ctx.error("REPORT_ELEMENT_PROPS", path + ".text",
                    "Nội dung chữ phải là chuỗi tối đa "
                            + ReportLimits.MAX_TEXT_CHARS + " ký tự");
            return;
        }
        // Placeholder {{field}} chi o TEXT (validateTextProp
        // required=true la RICH_TEXT: gia tri du lieu chen vao
        // markup la injection, chan tuong minh).
        if (ReportPlaceholder.malformed(s)) {
            ctx.error("REPORT_PLACEHOLDER", path + ".text",
                    "Placeholder phải dạng {{tênTrường}} với trường đã khai trong nguồn dữ liệu");
        }
        List<String> refs = ReportPlaceholder.fields(s);
        if (!refs.isEmpty() && required) {
            ctx.error("REPORT_PLACEHOLDER", path + ".text",
                    "Văn bản định dạng không nhận placeholder; hãy dùng phần tử Chữ");
        }
        for (String ref : refs) {
            if (!ctx.fields.contains(ref)) {
                ctx.error("REPORT_PLACEHOLDER_FIELD", path + ".text",
                        "Placeholder trỏ tới trường chưa khai trong nguồn dữ liệu: " + ref);
            }
        }
    }

    private void validateImage(Ctx ctx, Map<String, Object> element, String path) {
        validateImageProps(ctx, element, path);
        Map<String, Object> expression = map(element.get("expression"));
        if (expression == null) {
            ctx.error("REPORT_IMAGE_SOURCE", path + ".expression",
                    "Ảnh phải lấy từ trường dữ liệu hoặc tham số");
            return;
        }
        String kind = str(expression.get("kind"));
        if (!"FIELD".equals(kind) && !"PARAMETER".equals(kind)) {
            ctx.error("REPORT_IMAGE_SOURCE", path + ".expression",
                    "Ảnh chỉ nhận biểu thức trường/tham số; "
                            + "URL hay đường dẫn cố định bị cấm");
            return;
        }
        String ref = str(expression.get("ref"));
        String refType = "FIELD".equals(kind)
                ? ctx.fieldTypes.get(ref) : ctx.parameterTypes.get(ref);
        boolean typeOk = "IMAGE_REF".equals(refType)
                || "STRING".equals(refType);
        if (refType != null && !typeOk) {
            ctx.error("REPORT_IMAGE_SOURCE", path + ".expression",
                    "Trường/tham số ảnh phải có kiểu IMAGE_REF hoặc STRING");
        }
    }

    /** Paired C5 F-C5-1: sizing/align/alt props, fail-closed enums. */
    private void validateImageProps(Ctx ctx, Map<String, Object> element,
                                    String path) {
        if (!element.containsKey("image")) {
            return;
        }
        Map<String, Object> props = map(element.get("image"));
        if (props == null) {
            ctx.error("REPORT_IMAGE_PROPS", path + ".image",
                    "Cấu hình ảnh phải là đối tượng");
            return;
        }
        checkUnknownKeys(ctx, props,
                Set.of("sizing", "alignH", "alignV", "altText", "fit"),
                path + ".image", "REPORT_IMAGE_PROPS");
        String fit = str(props.get("fit"));
        if (fit != null && !Set.of("CONTAIN", "FILL", "CLIP")
                .contains(fit)) {
            ctx.error("REPORT_IMAGE_PROPS", path + ".image.fit",
                    "Cách vừa khung ảnh không thuộc danh sách cho phép");
        }
        String sizing = str(props.get("sizing"));
        if (sizing != null && !Set.of("FIT", "FIT_PROPORTIONAL",
                "STRETCH", "CLIP").contains(sizing)) {
            ctx.error("REPORT_IMAGE_PROPS", path + ".image.sizing",
                    "Cách vừa khung ảnh không thuộc danh sách cho phép");
        }
        String alignH = str(props.get("alignH"));
        if (alignH != null
                && !Set.of("LEFT", "CENTER", "RIGHT").contains(alignH)) {
            ctx.error("REPORT_IMAGE_PROPS", path + ".image.alignH",
                    "Căn ngang trong khung không thuộc danh sách cho phép");
        }
        String alignV = str(props.get("alignV"));
        if (alignV != null
                && !Set.of("TOP", "MIDDLE", "BOTTOM").contains(alignV)) {
            ctx.error("REPORT_IMAGE_PROPS", path + ".image.alignV",
                    "Căn dọc trong khung không thuộc danh sách cho phép");
        }
        Object alt = props.get("altText");
        if (alt != null && (!(alt instanceof String text)
                || text.length() > ReportLimits.MAX_ALT_TEXT_CHARS
                || text.chars().anyMatch(ch -> ch < 0x20))) {
            ctx.error("REPORT_IMAGE_PROPS", path + ".image.altText",
                    "Chữ thay thế ảnh tối đa 300 ký tự, không chứa ký tự điều khiển");
        }
    }

    private void validatePageNumber(Ctx ctx, Map<String, Object> element,
                                    String path) {
        Map<String, Object> props = map(element.get("pageNumber"));
        if (props == null) {
            if (element.containsKey("pageNumber")) {
                ctx.error("REPORT_PAGE_NUMBER_PROPS", path + ".pageNumber",
                        "Cấu hình số trang phải là đối tượng");
            }
            return;
        }
        checkUnknownKeys(ctx, props, Set.of("mode"),
                path + ".pageNumber", "REPORT_PAGE_NUMBER_PROPS");
        String mode = str(props.get("mode"));
        if (mode != null && !Set.of("CURRENT", "CURRENT_TOTAL").contains(mode)) {
            ctx.error("REPORT_PAGE_NUMBER_PROPS", path + ".pageNumber.mode",
                    "Số trang chỉ nhận trang hiện tại hoặc trang trên tổng");
        }
    }

    private void validateTableStyle(Ctx ctx, Map<String, Object> table,
                                    String path) {
        Map<String, Object> style = map(table.get("style"));
        if (style == null) {
            if (table.containsKey("style")) {
                ctx.error("REPORT_TABLE_PROPS", path + ".table.style",
                        "Kiểu bảng phải là đối tượng");
            }
        } else {
            checkUnknownKeys(ctx, style,
                    Set.of("borderPreset", "borderStyle", "borderColor",
                            "borderWidthPt", "headerBackgroundColor",
                            "headerColor", "headerBold", "headerItalic", "zebra",
                            "oddRowColor", "evenRowColor",
                            "footerBackgroundColor", "groupBackgroundColor",
                            "footerBold",
                            "footerSpacingMm", "cellPaddingPt", "fontFamily", "fontSizePt",
                            "cellPaddingVerticalPt", "borderSides"),
                    path + ".table.style", "REPORT_TABLE_PROPS");
            String preset = str(style.get("borderPreset"));
            if (preset != null && !Set.of("GRID", "HORIZONTAL", "OUTER",
                    "NONE").contains(preset)) {
                ctx.error("REPORT_TABLE_PROPS",
                        path + ".table.style.borderPreset",
                        "Kiểu viền bảng không thuộc danh sách cho phép");
            }
            if (style.containsKey("fontSizePt")
                    && (!(style.get("fontSizePt") instanceof Number size)
                            || !Double.isFinite(size.doubleValue())
                            || size.doubleValue() < 6
                            || size.doubleValue() > 24)) {
                ctx.error("REPORT_TABLE_PROPS",
                        path + ".table.style.fontSizePt",
                        "Cỡ chữ bảng phải từ 6 đến 24pt");
            }
            Object tableFont = style.get("fontFamily");
            if (tableFont != null
                    && !ReportFonts.isAllowedInDefinition(str(tableFont))) {
                ctx.error("REPORT_STYLE_FONT_FAMILY",
                        path + ".table.style.fontFamily",
                        "Kiểu chữ không thuộc danh sách phông đóng gói cho phép");
            }
            String borderStyle = str(style.get("borderStyle"));
            if (borderStyle != null && !Set.of("SOLID", "DASHED", "DOTTED",
                    "DOUBLE").contains(borderStyle)) {
                ctx.error("REPORT_TABLE_PROPS",
                        path + ".table.style.borderStyle",
                        "Kiểu nét viền không thuộc danh sách cho phép");
            }
            for (String colorProp : List.of("borderColor",
                    "headerBackgroundColor", "headerColor", "oddRowColor",
                    "evenRowColor", "footerBackgroundColor",
                            "groupBackgroundColor")) {
                Object raw = style.get(colorProp);
                if (raw != null && !(raw instanceof String hex
                        && hex.matches("#[0-9A-Fa-f]{6}"))) {
                    ctx.error("REPORT_TABLE_PROPS",
                            path + ".table.style." + colorProp,
                            "Màu bảng phải dạng #RRGGBB");
                }
            }
            for (String boolProp : List.of("headerBold", "headerItalic", "zebra",
                    "footerBold")) {
                if (style.containsKey(boolProp)
                        && !(style.get(boolProp) instanceof Boolean)) {
                    ctx.error("REPORT_TABLE_PROPS",
                            path + ".table.style." + boolProp,
                            "Thuộc tính kiểu bảng phải là đúng/sai");
                }
            }
            if (style.containsKey("borderWidthPt")
                    && (!(style.get("borderWidthPt") instanceof Number width)
                            || !Double.isFinite(width.doubleValue())
                            || width.doubleValue() < 0.25
                            || width.doubleValue() > 3)) {
                ctx.error("REPORT_TABLE_PROPS",
                        path + ".table.style.borderWidthPt",
                        "Độ dày viền phải từ 0,25 đến 3pt");
            }
            if (style.get("borderSides") instanceof Map<?, ?> sides) {
                for (Object side : sides.keySet()) {
                    if (!Set.of("top", "bottom", "left", "right")
                            .contains(String.valueOf(side))
                            || !(sides.get(side) instanceof Boolean)) {
                        ctx.error("REPORT_TABLE_PROPS",
                                path + ".table.style.borderSides",
                                "Viền từng cạnh phải là đúng/sai theo cạnh");
                    }
                }
            } else if (style.containsKey("borderSides")) {
                ctx.error("REPORT_TABLE_PROPS",
                        path + ".table.style.borderSides",
                        "Viền từng cạnh phải là đối tượng");
            }
            if (style.containsKey("cellPaddingPt")
                    && (!(style.get("cellPaddingPt") instanceof Number pad)
                            || !Double.isFinite(pad.doubleValue())
                            || pad.doubleValue() < 0
                            || pad.doubleValue() > 12)) {
                ctx.error("REPORT_TABLE_PROPS",
                        path + ".table.style.cellPaddingPt",
                        "Đệm ngang ô phải từ 0 đến 12pt");
            }
            if (style.containsKey("cellPaddingVerticalPt")
                    && (!(style.get("cellPaddingVerticalPt")
                            instanceof Number pad)
                            || !Double.isFinite(pad.doubleValue())
                            || pad.doubleValue() < 0
                            || pad.doubleValue() > 8)) {
                ctx.error("REPORT_TABLE_PROPS",
                        path + ".table.style.cellPaddingVerticalPt",
                        "Đệm dọc ô phải từ 0 đến 8pt");
            }
            if (style.containsKey("footerSpacingMm")
                    && (!(style.get("footerSpacingMm") instanceof Number gap)
                            || !Double.isFinite(gap.doubleValue())
                            || gap.doubleValue() < 0
                            || gap.doubleValue() > 20)) {
                ctx.error("REPORT_TABLE_PROPS",
                        path + ".table.style.footerSpacingMm",
                        "Khoảng cách chân bảng phải từ 0 đến 20mm");
            }
        }
        Map<String, Object> rowNumber = map(table.get("rowNumber"));
        if (rowNumber == null) {
            if (table.containsKey("rowNumber")) {
                ctx.error("REPORT_TABLE_PROPS", path + ".table.rowNumber",
                        "Cấu hình cột số thứ tự phải là đối tượng");
            }
            return;
        }
        checkUnknownKeys(ctx, rowNumber,
                Set.of("enabled", "scope", "label", "widthMm"),
                path + ".table.rowNumber", "REPORT_TABLE_PROPS");
        if (rowNumber.containsKey("enabled")
                && !(rowNumber.get("enabled") instanceof Boolean)) {
            ctx.error("REPORT_TABLE_PROPS",
                    path + ".table.rowNumber.enabled",
                    "Hiện cột số thứ tự phải là đúng/sai");
        }
        String scope = str(rowNumber.get("scope"));
        if (scope != null && !Set.of("REPORT", "GROUP").contains(scope)) {
            ctx.error("REPORT_TABLE_PROPS", path + ".table.rowNumber.scope",
                    "Đếm số thứ tự chỉ nhận toàn bảng hoặc mỗi nhóm");
        }
        String label = str(rowNumber.get("label"));
        if (rowNumber.containsKey("label")
                && (label == null || label.length()
                        > ReportLimits.MAX_ROW_NUMBER_LABEL_CHARS)) {
            ctx.error("REPORT_TABLE_PROPS", path + ".table.rowNumber.label",
                    "Nhãn số thứ tự tối đa 50 ký tự");
        }
        if (rowNumber.containsKey("widthMm")
                && (!(rowNumber.get("widthMm") instanceof Number width)
                        || !Double.isFinite(width.doubleValue())
                        || width.doubleValue() < 6
                        || width.doubleValue() > 30)) {
            ctx.error("REPORT_TABLE_PROPS", path + ".table.rowNumber.widthMm",
                    "Rộng cột số thứ tự phải từ 6 đến 30mm");
        }
    }

    private void validateTable(Ctx ctx, Map<String, Object> element, String path,
                               double widthMm, double xMm,
                               double printableMm) {
        // PARITY28-B: an own-dataset table validates its columns
        // against its own fields, never the report dataset.
        Map<String, Object> ownDataset = map(map(element.get("table"))
                .get("dataset"));
        if (ownDataset == null || ownDataset.isEmpty()) {
            validateTableInner(ctx, element, path, widthMm, xMm,
                    printableMm);
            validateTableSemantics(ctx, element, path, null);
            return;
        }
        Set<String> savedFields = new HashSet<>(ctx.fields);
        Map<String, String> savedTypes =
                new java.util.HashMap<>(ctx.fieldTypes);
        Set<String> savedSensitive =
                new HashSet<>(ctx.sensitiveFields);
        List<Map<String, Object>> savedDatasetFields =
                ctx.datasetFields;
        ctx.fields.clear();
        ctx.fieldTypes.clear();
        ctx.sensitiveFields.clear();
        List<Map<String, Object>> ownFields = new ArrayList<>(
                list(ownDataset.get("fields")));
        Map<String, Object> detail = map(ownDataset.get("detail"));
        if (detail != null) {
            ownFields.addAll(list(detail.get("fields")));
        }
        ctx.datasetFields = ownFields;
        for (Map<String, Object> field : ownFields) {
            ctx.fields.add(str(field.get("key")));
            ctx.fieldTypes.put(str(field.get("key")),
                    str(field.get("type")));
            if (Boolean.TRUE.equals(field.get("sensitive"))) {
                ctx.sensitiveFields.add(str(field.get("key")));
            }
        }
        try {
            validateTableInner(ctx, element, path, widthMm, xMm,
                    printableMm);
            validateTableSemantics(ctx, element, path, ownDataset);
        } finally {
            ctx.fields.clear();
            ctx.fields.addAll(savedFields);
            ctx.fieldTypes.clear();
            ctx.fieldTypes.putAll(savedTypes);
            ctx.sensitiveFields.clear();
            ctx.sensitiveFields.addAll(savedSensitive);
            ctx.datasetFields = savedDatasetFields;
        }
    }

    /** PARITY28-B table semantics: own dataset/groups, carry
     *  columns, token policy, conditional style. Fail-closed
     *  with a named reason for every unsupported shape. */
    private void validateTableSemantics(Ctx ctx,
            Map<String, Object> element, String path,
            Map<String, Object> ownDataset) {
        Map<String, Object> table = map(element.get("table"));
        if (table == null) {
            return;
        }
        List<Map<String, Object>> columns =
                list(table.get("columns"));
        Set<String> columnKeys = new HashSet<>();
        Map<String, Map<String, Object>> columnByKey =
                new java.util.HashMap<>();
        for (Map<String, Object> column : columns) {
            columnKeys.add(str(column.get("key")));
            columnByKey.put(str(column.get("key")), column);
        }
        if (ownDataset != null) {
            String dsPath = path + ".table.dataset";
            if (!in(SOURCE_TYPES,
                    str(ownDataset.get("sourceType")))) {
                ctx.error("REPORT_DATASET_SOURCE",
                        dsPath + ".sourceType",
                        "Loại nguồn dữ liệu của bảng không thuộc danh sách cho phép");
            } else if (!ctx.draftSample
                    && Set.of("GRID_VIEW", "SAVED_QUERY",
                            "DATA_OBJECT").contains(
                                    str(ownDataset
                                            .get("sourceType")))) {
                ctx.error("REPORT_DATASET_SOURCE_UNWIRED",
                        dsPath + ".sourceType",
                        "Loại nguồn dữ liệu của bảng chưa được nối"
                                + " an toàn; hiện hỗ trợ Loại bản ghi");
            }
            String sourceKey = str(ownDataset.get("sourceKey"));
            if ((!ctx.draftSample
                        && (sourceKey == null
                                || sourceKey.isBlank()))
                    || (sourceKey != null
                        && (sourceKey.contains("://")
                            || sourceKey.contains(";")))) {
                ctx.error("REPORT_DATASET_SOURCE_KEY",
                        dsPath + ".sourceKey",
                        "Nguồn dữ liệu của bảng phải là khoá đã đăng ký, không phải URL hay truy vấn");
            }
            if (list(ownDataset.get("fields")).isEmpty()) {
                ctx.error("REPORT_DATASET_FIELDS",
                        dsPath + ".fields",
                        "Nguồn dữ liệu của bảng chưa khai trường nào");
            }
            for (Map<String, Object> field
                    : list(ownDataset.get("fields"))) {
                if (!in(FIELD_TYPES, str(field.get("type")))) {
                    ctx.error("REPORT_FIELD_TYPE",
                            dsPath + ".fields."
                                    + str(field.get("key"))
                                    + ".type",
                            "Kiểu trường không thuộc danh sách cho phép");
                }
            }
            for (Map<String, Object> sort
                    : list(ownDataset.get("sort"))) {
                if (!ctx.fields.contains(str(sort.get("field")))) {
                    ctx.error("REPORT_SORT_FIELD",
                            dsPath + ".sort",
                            "Trường sắp xếp của bảng phải thuộc nguồn dữ liệu của bảng");
                }
            }
        }
        // Own groups (merge rules scoped to this table).
        if (table.get("groups") instanceof List) {
            List<Map<String, Object>> groups =
                    list(table.get("groups"));
            if (groups.size() > MAX_GROUPS) {
                ctx.error("REPORT_GROUP_LIMIT",
                        path + ".table.groups",
                        "Bảng chỉ hỗ trợ tối đa " + MAX_GROUPS
                                + " cấp nhóm");
            }
            Set<String> groupKeys = new HashSet<>();
            Set<String> mergeClaimed = new HashSet<>();
            for (int gi = 0; gi < groups.size(); gi++) {
                Map<String, Object> group = groups.get(gi);
                String groupPath = path + ".table.groups["
                        + gi + "]";
                if (!groupKeys.add(str(group.get("key")))) {
                    ctx.error("REPORT_KEY_DUPLICATE", groupPath,
                            "Khoá nhóm của bảng bị trùng");
                }
                if (!ctx.fields.contains(str(group.get("field")))) {
                    ctx.error("REPORT_GROUP_FIELD", groupPath,
                            "Trường nhóm của bảng phải thuộc nguồn dữ liệu của bảng");
                }
                String mode = str(group.get("displayMode"));
                if (mode != null
                        && !Set.of("MASTER_DETAIL", "MERGE_ROWS")
                                .contains(mode)) {
                    // Own-group (multi-table) NESTED_SUMMARY is
                    // not lowered yet: fail closed.
                    ctx.error("REPORT_GROUP_DISPLAY", groupPath,
                            "Cách hiển thị nhóm của bảng riêng chỉ"
                                    + " nhận khối chủ hoặc gộp dòng");
                }
                if (group.get("nested") != null) {
                    ctx.error("REPORT_GROUP_NESTED",
                            groupPath + ".nested",
                            "Bảng riêng chưa hỗ trợ bảng tổng"
                                    + " + chi tiết lồng nhau");
                }
                List<Object> mergeKeys = rawList(
                        group.get("mergeColumnKeys")) == null
                        ? List.of()
                        : new ArrayList<>(rawList(
                                group.get("mergeColumnKeys")));
                if ("MERGE_ROWS".equals(mode)) {
                    if (mergeKeys.isEmpty()) {
                        ctx.error("REPORT_GROUP_MERGE",
                                groupPath + ".mergeColumnKeys",
                                "Nhóm gộp dòng phải chọn cột gộp");
                    }
                    for (Object rawKey : mergeKeys) {
                        String columnKey = String.valueOf(rawKey);
                        Map<String, Object> column =
                                columnByKey.get(columnKey);
                        if (column == null) {
                            ctx.error("REPORT_GROUP_MERGE",
                                    groupPath + ".mergeColumnKeys",
                                    "Cột gộp không tồn tại trong bảng: "
                                            + columnKey);
                        } else if (!str(group.get("field"))
                                .equals(str(map(column
                                        .get("expression"))
                                        .get("ref")))) {
                            ctx.error("REPORT_GROUP_MERGE",
                                    groupPath + ".mergeColumnKeys",
                                    "Cột gộp phải gắn trực tiếp trường nhóm");
                        } else if (!mergeClaimed.add(columnKey)) {
                            ctx.error("REPORT_GROUP_MERGE",
                                    groupPath + ".mergeColumnKeys",
                                    "Một cột chỉ gộp theo một nhóm");
                        }
                        if (ctx.sensitiveFields.contains(
                                str(group.get("field")))) {
                            ctx.error("REPORT_GROUP_MERGE",
                                    groupPath,
                                    "Không gộp dòng theo trường nhạy cảm");
                        }
                    }
                } else if (!mergeKeys.isEmpty()) {
                    ctx.error("REPORT_GROUP_MERGE",
                            groupPath + ".mergeColumnKeys",
                            "Chỉ nhóm gộp dòng mới khai cột gộp");
                }
            }
        }
        // Carry-forward.
        Map<String, Object> carry = map(table.get("carryForward"));
        if (carry != null && !carry.isEmpty()) {
            String carryPath = path + ".table.carryForward";
            for (String prop : carry.keySet()) {
                if (!Set.of("pageTotal", "broughtForward",
                        "columnKeys", "pageTotalLabel",
                        "broughtForwardLabel").contains(prop)) {
                    ctx.error("REPORT_CARRY", carryPath + "." + prop,
                            "Thuộc tính cộng chuyển trang không hỗ trợ");
                }
            }
            boolean pageTotal = Boolean.TRUE.equals(
                    carry.get("pageTotal"));
            boolean brought = Boolean.TRUE.equals(
                    carry.get("broughtForward"));
            if (!pageTotal && !brought) {
                ctx.error("REPORT_CARRY", carryPath,
                        "Cộng chuyển trang phải bật Cộng cuối trang hoặc Mang sang");
            }
            if (pageTotal && "NONE".equals(
                    str(table.get("footerMode")))) {
                ctx.error("REPORT_CARRY", carryPath,
                        "Cộng cuối trang mâu thuẫn chân bảng Không hiện");
            }
            if (brought && table.get("headerMode") != null
                    && !"REPEAT".equals(
                            str(table.get("headerMode")))) {
                ctx.error("REPORT_CARRY", carryPath,
                        "Mang sang cần tiêu đề cột lặp mỗi trang");
            }
            List<Object> carryKeys = rawList(
                    carry.get("columnKeys")) == null ? List.of()
                    : new ArrayList<>(rawList(
                            carry.get("columnKeys")));
            if (carryKeys.isEmpty()) {
                boolean anyFooter = columns.stream().anyMatch(
                        c -> c.get("footerExpression") != null);
                if (!anyFooter) {
                    ctx.error("REPORT_CARRY",
                            carryPath + ".columnKeys",
                            "Chọn cột tiền cộng chuyển trang");
                }
            }
            String firstKey = columns.isEmpty() ? null
                    : str(columns.get(0).get("key"));
            for (Object rawKey : carryKeys) {
                String columnKey = String.valueOf(rawKey);
                Map<String, Object> column =
                        columnByKey.get(columnKey);
                if (column == null) {
                    ctx.error("REPORT_CARRY",
                            carryPath + ".columnKeys",
                            "Cột cộng chuyển trang không tồn tại: "
                                    + columnKey);
                    continue;
                }
                if (columnKey.equals(firstKey)) {
                    ctx.error("REPORT_CARRY",
                            carryPath + ".columnKeys",
                            "Cột đầu dành cho nhãn Cộng cuối trang/Mang sang, chọn cột tiền khác");
                }
                String ref = str(map(column.get("expression"))
                        .get("ref"));
                String type = ctx.fieldTypes.get(ref);
                if (column.get("footerExpression") == null
                        && !"NUMBER".equals(type)
                        && !"MONEY".equals(type)) {
                    ctx.error("REPORT_CARRY",
                            carryPath + ".columnKeys",
                            "Cột cộng chuyển trang phải là cột số/tiền hoặc có tổng chân bảng");
                }
            }
        }
        // T2 interactive table (Pageless/runtime): authored
        // filter/toggle/sortable/freeze + initial sort. Print
        // ignores it; unknown keys fail closed like carry.
        Map<String, Object> interactive =
                map(table.get("interactive"));
        if (interactive != null && !interactive.isEmpty()) {
            String interactivePath =
                    path + ".table.interactive";
            for (String prop : interactive.keySet()) {
                if (!Set.of("filter", "toggleGroups", "sortable",
                        "freezeHeader", "freezeColumns", "sort")
                        .contains(prop)) {
                    ctx.error("REPORT_TABLE_INTERACTIVE",
                            interactivePath + "." + prop,
                            "Thuộc tính tương tác bảng không hỗ trợ");
                }
            }
            for (String flag : List.of("filter", "toggleGroups",
                    "sortable", "freezeHeader")) {
                if (interactive.containsKey(flag)
                        && !(interactive.get(flag)
                                instanceof Boolean)) {
                    ctx.error("REPORT_TABLE_INTERACTIVE",
                            interactivePath + "." + flag,
                            "Thuộc tính tương tác bảng phải là đúng/sai");
                }
            }
            Object freeze = interactive.get("freezeColumns");
            if (freeze != null && (!(freeze instanceof Number)
                    || ((Number) freeze).doubleValue()
                            != Math.floor(
                                    ((Number) freeze)
                                            .doubleValue())
                    || ((Number) freeze).intValue() < 0
                    || ((Number) freeze).intValue() > 5)) {
                ctx.error("REPORT_TABLE_INTERACTIVE",
                        interactivePath + ".freezeColumns",
                        "Số cột cố định chỉ nhận 0 đến 5");
            }
            List<Object> sortKeys = rawList(
                    interactive.get("sort")) == null ? List.of()
                    : new ArrayList<>(rawList(
                            interactive.get("sort")));
            if (interactive.containsKey("sort")
                    && rawList(interactive.get("sort")) == null) {
                ctx.error("REPORT_TABLE_INTERACTIVE",
                        interactivePath + ".sort",
                        "Sắp xếp mặc định phải là danh sách");
            }
            if (sortKeys.size() > 3) {
                ctx.error("REPORT_TABLE_INTERACTIVE",
                        interactivePath + ".sort",
                        "Sắp xếp mặc định tối đa 3 trường");
            }
            java.util.Set<String> columnRefs =
                    new java.util.HashSet<>();
            for (Map<String, Object> column : columns) {
                String ref = str(map(column.get("expression"))
                        .get("ref"));
                if (ref != null) {
                    columnRefs.add(ref);
                }
            }
            for (Object rawKey : sortKeys) {
                Map<String, Object> key = map(rawKey);
                String field = key == null ? null
                        : str(key.get("field"));
                String direction = key == null ? null
                        : str(key.get("direction"));
                if (field == null || (!columnRefs.contains(field)
                        && !ctx.fieldTypes.containsKey(field))) {
                    ctx.error("REPORT_TABLE_INTERACTIVE",
                            interactivePath + ".sort",
                            "Trường sắp xếp mặc định không thuộc bảng: "
                                    + field);
                }
                if (!Set.of("ASC", "DESC").contains(
                        String.valueOf(direction))) {
                    ctx.error("REPORT_TABLE_INTERACTIVE",
                            interactivePath + ".sort",
                            "Chiều sắp xếp chỉ nhận tăng hoặc giảm");
                }
            }
        }
        // Token policy + conditional style per column.
        for (Map<String, Object> column : columns) {
            String columnPath = path + ".table.columns."
                    + str(column.get("key"));
            String tokenPolicy = str(column.get("tokenPolicy"));
            if (column.containsKey("tokenPolicy")
                    && !Set.of("EXPAND_COLUMN", "SCALE_FONT",
                            "BREAK_TOKEN").contains(
                                    String.valueOf(tokenPolicy))) {
                ctx.error("REPORT_TOKEN_POLICY",
                        columnPath + ".tokenPolicy",
                        "Khi nội dung dài chỉ nhận mở rộng cột, thu nhỏ chữ hoặc bẻ token");
            }
            if (column.get("conditionalStyle") != null) {
                validateConditionalStyle(ctx,
                        map(column.get("conditionalStyle")),
                        columnPath + ".conditionalStyle");
            }
        }
    }

    private void validateConditionalStyle(Ctx ctx,
            Map<String, Object> conditional, String path) {
        if (conditional == null || conditional.isEmpty()) {
            ctx.error("REPORT_CONDITIONAL_STYLE", path,
                    "Kiểu điều kiện phải khai biểu thức và kiểu");
            return;
        }
        for (String prop : conditional.keySet()) {
            if (!Set.of("expression", "style").contains(prop)) {
                ctx.error("REPORT_CONDITIONAL_STYLE",
                        path + "." + prop,
                        "Thuộc tính kiểu điều kiện không hỗ trợ");
            }
        }
        if (conditional.get("expression") == null) {
            ctx.error("REPORT_CONDITIONAL_STYLE",
                    path + ".expression",
                    "Kiểu điều kiện phải khai biểu thức điều kiện");
        } else {
            // Allowlist AST only: unknown functions/operators/
            // fields fail here, never raw expression text.
            validateExpression(ctx,
                    map(conditional.get("expression")),
                    path + ".expression", false, false, 0);
        }
        validateTableCell(ctx, conditional.get("style"),
                path + ".style");
    }

    private void validateTableInner(Ctx ctx, Map<String, Object> element, String path,
                               double widthMm, double xMm,
                               double printableMm) {
        Map<String, Object> table = requireProps(ctx, element, "table", path,
                "REPORT_TABLE_PROPS");
        if (table == null) {
            return;
        }
        checkUnknownKeys(ctx, table,
                Set.of("columns", "repeatHeader", "headerMode",
                        "overflowPolicy", "columnGroups", "style",
                        "rowNumber", "footerMode", "footerLabel",
                        "groupFooterLabel", "emptyDetailRow", "rows",
                        "widthMode", "engine", "dataset", "groups",
                        "carryForward", "interactive",
                        "sectionHeading", "summaryRow"),
                path + ".table", "REPORT_TABLE_PROPS");
        if (table.containsKey("footerMode")
                && !Set.of("SUMMARY", "PAGE", "NONE")
                        .contains(String.valueOf(table.get("footerMode")))) {
            ctx.error("REPORT_TABLE_PROPS", path + ".table.footerMode",
                    "Chân bảng chỉ nhận cuối báo cáo, lặp mỗi trang "
                            + "hoặc không hiện");
        }
        if (table.containsKey("emptyDetailRow")
                && !Set.of("HIDE", "SHOW")
                        .contains(String.valueOf(
                                table.get("emptyDetailRow")))) {
            ctx.error("REPORT_TABLE_PROPS",
                    path + ".table.emptyDetailRow",
                    "Dòng chi tiết rỗng chỉ nhận ẩn hoặc hiện");
        }
        validateFooterLabel(ctx, table.get("footerLabel"),
                path + ".table.footerLabel");
        validateFooterLabel(ctx, table.get("groupFooterLabel"),
                path + ".table.groupFooterLabel");
        validateSectionHeading(ctx, table.get("sectionHeading"),
                path + ".table.sectionHeading");
        validateSummaryRow(ctx, table.get("summaryRow"),
                path + ".table.summaryRow");
        // Deprecated render-only lowering never learned the
        // section heading / summary row: fail closed instead
        // of silently dropping them from the print.
        if ("DYNAMICJASPER".equals(str(table.get("engine")))
                && (table.get("sectionHeading") != null
                        || table.get("summaryRow") != null)) {
            ctx.error("REPORT_TABLE_PROPS", path + ".table.engine",
                    "Tiêu đề phần và dòng tổng đầu bảng chỉ dựng"
                            + " được bằng Chuẩn hoặc Dự phòng");
        }
        if (table.containsKey("repeatHeader")
                && !(table.get("repeatHeader") instanceof Boolean)) {
            ctx.error("REPORT_TABLE_PROPS", path + ".table.repeatHeader",
                    "repeatHeader phải là đúng/sai");
        }
        if (table.containsKey("headerMode")
                && !Set.of("REPEAT", "FIRST", "NONE")
                        .contains(String.valueOf(table.get("headerMode")))) {
            ctx.error("REPORT_TABLE_PROPS", path + ".table.headerMode",
                    "Tiêu đề cột chỉ nhận lặp mỗi trang, trang đầu "
                            + "hoặc không hiện");
        }
        if (table.containsKey("overflowPolicy")
                && ReportTableLayout.policy(table) == null) {
            ctx.error("REPORT_TABLE_PROPS", path + ".table.overflowPolicy",
                    "Cách xử lý tràn cột không thuộc danh sách cho phép");
        }
        if (table.containsKey("engine")
                && !Set.of("FLATTEN", "NATIVE", "DYNAMICJASPER")
                        .contains(String.valueOf(table.get("engine")))) {
            ctx.error("REPORT_TABLE_PROPS", path + ".table.engine",
                    "Cách dựng bảng không thuộc danh sách cho phép");
        }
        if (table.containsKey("widthMode")
                && !Set.of("CONTENT", "AUTHORED")
                        .contains(String.valueOf(table.get("widthMode")))) {
            ctx.error("REPORT_TABLE_PROPS", path + ".table.widthMode",
                    "Chiều rộng cột chỉ nhận theo nội dung hoặc "
                            + "theo thiết kế");
        }
        validateTableStyle(ctx, table, path);
        validateTableRows(ctx, table, path);
        validateColumnGroups(ctx, table.get("columnGroups"), path, 0,
                new int[]{0});
        List<?> rawColumns = rawList(table.get("columns"));
        List<Map<String, Object>> columns = list(table.get("columns"));
        if (rawColumns == null || rawColumns.isEmpty() || rawColumns.size() > ReportLimits.MAX_TABLE_COLUMNS
                || rawColumns.size() != columns.size()) {
            ctx.error("REPORT_TABLE_PROPS", path + ".table.columns",
                    "Bảng phải có từ 1 đến 50 cột hợp lệ");
            return;
        }
        Set<String> columnKeys = new HashSet<>();
        int dynamicCount = 0;
        for (Map<String, Object> column : columns) {
            checkUnknownKeys(ctx, column,
                    Set.of("key", "label", "width", "expression",
                            "footerExpression", "groupFooterExpression",
                            "format", "align", "visible", "fixed",
                            "minWidth", "preferredWidth", "maxWidth",
                            "flexWeight", "allowWrap", "allowShrink",
                            "dynamic", "headerAlign", "verticalAlign",
                            "wrapMode", "headerWrapMode", "colSpan",
                            "rowSpan", "cell",
                            "headerCell", "footerCell",
                            "shrinkPriority", "tokenPolicy",
                            "conditionalStyle", "contentType"),
                    path + ".table.columns", "REPORT_TABLE_PROPS");
            String columnKey = str(column.get("key"));
            String label = str(column.get("label"));
            if (columnKey == null || columnKey.isBlank()
                    || !columnKeys.add(columnKey)
                    || label == null || label.length()
                        > ReportLimits.MAX_LABEL_CHARS) {
                ctx.error("REPORT_TABLE_PROPS", path + ".table.columns",
                        "Cột bảng phải có khoá duy nhất và nhãn tối đa 200 ký tự");
            }
            for (String lengthProp : List.of("width", "minWidth",
                    "preferredWidth", "maxWidth")) {
                if (column.containsKey(lengthProp)) {
                    double value = lengthMm(map(column.get(lengthProp)));
                    if (value <= 0 || value > MAX_GEOMETRY_MM) {
                        ctx.error("REPORT_TABLE_PROPS",
                                path + ".table.columns",
                                "Chiều rộng cột phải lớn hơn 0");
                    }
                }
            }
            if (!column.containsKey("width")) {
                ctx.error("REPORT_TABLE_PROPS", path + ".table.columns",
                        "Cột bảng phải khai chiều rộng");
            }
            for (String boolProp : List.of("visible", "fixed", "allowWrap",
                    "allowShrink", "dynamic")) {
                if (column.containsKey(boolProp)
                        && !(column.get(boolProp) instanceof Boolean)) {
                    ctx.error("REPORT_TABLE_PROPS", path + ".table.columns",
                            "Thuộc tính cột phải là đúng/sai");
                }
            }
            if (column.containsKey("flexWeight")
                    && (!(column.get("flexWeight") instanceof Number flex)
                            || !Double.isFinite(flex.doubleValue())
                            || flex.doubleValue() < 0
                            || flex.doubleValue() > 100)) {
                ctx.error("REPORT_TABLE_PROPS", path + ".table.columns",
                        "Trọng số giãn cột phải từ 0 đến 100");
            }
            if (column.containsKey("shrinkPriority")
                    && (!(column.get("shrinkPriority")
                            instanceof Number priority)
                            || !Double.isFinite(priority.doubleValue())
                            || priority.doubleValue()
                                    != Math.floor(
                                            priority.doubleValue())
                            || priority.intValue() < 0
                            || priority.intValue() > 2)) {
                // Schema contract 0..2; the solver clamps, so an
                // out-of-range authored value would silently
                // mean a different tier than designed.
                ctx.error("REPORT_TABLE_PROPS", path + ".table.columns",
                        "Ưu tiên co cột phải là số nguyên từ 0 đến 2");
            }
            String align = str(column.get("align"));
            if (column.containsKey("align")
                    && (align == null || !Set.of("LEFT", "CENTER",
                            "RIGHT", "JUSTIFY").contains(align))) {
                ctx.error("REPORT_TABLE_PROPS", path + ".table.columns",
                        "Căn lề cột không thuộc danh sách cho phép");
            }
            String headerAlign = str(column.get("headerAlign"));
            if (column.containsKey("headerAlign")
                    && (headerAlign == null || !Set.of("LEFT",
                            "CENTER", "RIGHT", "JUSTIFY")
                            .contains(headerAlign))) {
                ctx.error("REPORT_TABLE_PROPS", path + ".table.columns",
                        "Căn lề tiêu đề cột không thuộc danh sách "
                                + "cho phép");
            }
            String verticalAlign = str(column.get("verticalAlign"));
            if (column.containsKey("verticalAlign")
                    && (verticalAlign == null || !Set.of("TOP",
                            "MIDDLE", "BOTTOM")
                            .contains(verticalAlign))) {
                ctx.error("REPORT_TABLE_PROPS", path + ".table.columns",
                        "Căn dọc ô không thuộc danh sách cho phép");
            }
            // Width contract: min <= max, fixed width inside max.
            double minW = column.containsKey("minWidth")
                    ? lengthMm(map(column.get("minWidth"))) : 0;
            double maxW = column.containsKey("maxWidth")
                    ? lengthMm(map(column.get("maxWidth"))) : 0;
            if (minW > 0 && maxW > 0 && minW > maxW) {
                ctx.error("REPORT_TABLE_PROPS", path + ".table.columns",
                        "Chiều rộng tối thiểu lớn hơn tối đa");
            }
            if (Boolean.TRUE.equals(column.get("fixed")) && maxW > 0
                    && lengthMm(map(column.get("width"))) > maxW) {
                ctx.error("REPORT_TABLE_PROPS", path + ".table.columns",
                        "Cột cố định rộng hơn trần tối đa");
            }
            // Wrap contract: explicit mode, no silent digit clipping.
            String wrapMode = str(column.get("wrapMode"));
            if (column.containsKey("wrapMode")
                    && (wrapMode == null
                            || !ReportTableLayout.WRAP_MODES
                                    .contains(wrapMode))) {
                ctx.error("REPORT_TABLE_PROPS", path + ".table.columns",
                        "Cách xuống dòng không thuộc danh sách cho phép");
            }
            if (wrapMode != null && column.containsKey("allowWrap")
                    && Boolean.FALSE.equals(column.get("allowWrap"))
                    != "CLIP".equals(wrapMode)) {
                ctx.error("REPORT_TABLE_PROPS", path + ".table.columns",
                        "wrapMode và allowWrap mâu thuẫn nhau");
            }
            String headerWrapMode = str(column.get("headerWrapMode"));
            if (column.containsKey("headerWrapMode")
                    && (headerWrapMode == null
                            || !ReportTableLayout.WRAP_MODES
                                    .contains(headerWrapMode))) {
                ctx.error("REPORT_TABLE_PROPS", path + ".table.columns",
                        "Cách xuống dòng tiêu đề cột không thuộc "
                                + "danh sách cho phép");
            }
            // A money/number/date column ellipsises its tail
            // even when the author omitted the format: the bound
            // field type carries the same one-line contract.
            String boundType = "FIELD".equals(str(map(
                    column.get("expression")).get("kind")))
                    ? ctx.fieldTypes.get(str(map(
                            column.get("expression")).get("ref")))
                    : null;
            if (("CLIP".equals(wrapMode) || "ELLIPSIS".equals(wrapMode))
                    && (column.get("format") != null
                            || Set.of("NUMBER", "MONEY", "DATE",
                                    "DATETIME").contains(
                                            boundType == null ? ""
                                                    : boundType))) {
                ctx.error("REPORT_TABLE_WRAP_FORMAT",
                        path + ".table.columns",
                        "Cột số/tiền/ngày không cắt cụt hay "
                                + "rút gọn; dùng WRAP hoặc SCALE_FONT");
            }
            if ("ELLIPSIS".equals(wrapMode)
                    && Boolean.TRUE.equals(column.get("dynamic"))) {
                ctx.error("REPORT_TABLE_WRAP_FORMAT",
                        path + ".table.columns",
                        "Cột động gồm nhiều kiểu trường, không rút "
                                + "gọn theo chữ được");
            }
            for (String spanProp : List.of("colSpan", "rowSpan")) {
                Object rawSpan = column.get(spanProp);
                // S4 fail-closed: detail span > 1 is not a
                // merged cell in any engine (native wrapper
                // dropped covered columns, rowSpan printed
                // once); refuse at save for every engine.
                // Header spans use columnGroups, footer spans
                // use footerLabel/groupFooterLabel.
                if (rawSpan != null && (!(rawSpan instanceof Number n)
                        || n.doubleValue()
                                != Math.floor(n.doubleValue())
                        || n.doubleValue() != 1)) {
                    ctx.error("REPORT_TABLE_SPAN_UNSUPPORTED",
                            path + ".table.columns",
                            "Gộp ô chi tiết chưa hỗ trợ; dùng nhóm cột "
                                    + "hoặc nhãn chân bảng gộp cột");
                }
            }
            for (String cellRole : List.of("cell", "headerCell",
                    "footerCell")) {
                validateTableCell(ctx, column.get(cellRole),
                        path + ".table.columns." + cellRole);
            }
            String contentType = str(column.get("contentType"));
            if (column.containsKey("contentType")
                    && (contentType == null || !Set.of("TEXT",
                            "IMAGE").contains(contentType))) {
                ctx.error("REPORT_TABLE_PROPS",
                        path + ".table.columns",
                        "Loại nội dung ô phải là TEXT hoặc IMAGE");
            }
            if ("IMAGE".equals(contentType)
                    && (column.get("footerExpression") != null
                            || column.get("groupFooterExpression")
                                    != null
                            || column.get("format") != null
                            || Boolean.TRUE.equals(
                                    column.get("dynamic")))) {
                // An image cell prints the row image only: no
                // aggregate, no number format, no dynamic fan-out
                // (nested/subreport cell is not a column type;
                // use a SUBREPORT element beside the table).
                ctx.error("REPORT_TABLE_PROPS",
                        path + ".table.columns",
                        "Cột ảnh không khai tổng/format/cột động");
            }
            String columnFormat = str(column.get("format"));
            if (column.containsKey("format")
                    && (columnFormat == null || !isAllowedFormat(columnFormat))) {
                ctx.error("REPORT_FORMAT", path + ".table.columns",
                        "Định dạng cột không thuộc danh sách cho phép");
            }
            boolean dynamic = Boolean.TRUE.equals(column.get("dynamic"));
            if (dynamic) {
                dynamicCount++;
                Map<String, Object> expression = map(column.get("expression"));
                if (expression == null
                        || !"FIELD".equals(str(expression.get("kind")))
                        || !"*".equals(str(expression.get("ref")))
                        || !Set.of("kind", "ref")
                                .containsAll(expression.keySet())) {
                    ctx.error("REPORT_TABLE_PROPS", path + ".table.columns",
                            "Cột động phải khai biểu thức trường *");
                }
                if (Boolean.FALSE.equals(column.get("visible"))) {
                    ctx.error("REPORT_TABLE_PROPS", path + ".table.columns",
                            "Mẫu cột động ẩn sẽ mở thành cột ẩn, "
                                    + "không hiển thị dữ liệu nào");
                }
                if (column.get("footerExpression") != null
                        || column.get("groupFooterExpression") != null) {
                    ctx.error("REPORT_TABLE_PROPS", path + ".table.columns",
                            "Cột động không khai biểu thức chân bảng");
                }
            } else if (column.get("expression") == null) {
                ctx.error("REPORT_TABLE_PROPS", path + ".table.columns",
                        "Cột bảng phải khai biểu thức");
            } else {
                validateExpression(ctx, map(column.get("expression")),
                        path + ".table.columns", false, false, 0);
            }
            if (column.get("footerExpression") != null) {
                validateExpression(ctx, map(column.get("footerExpression")),
                        path + ".table.columns.footer", true, false, 0);
            }
            if (column.get("groupFooterExpression") != null) {
                validateExpression(ctx,
                        map(column.get("groupFooterExpression")),
                        path + ".table.columns.groupFooter", true, false, 0);
            }
        }
        if (dynamicCount > 1) {
            ctx.error("REPORT_TABLE_PROPS", path + ".table.columns",
                    "Bảng chỉ khai tối đa một mẫu cột động");
        }
        // A groupFooterExpression with no group is dormant
        // template config (columns are reused with and without
        // grouping; the compiler emits the subtotal only when a
        // group exists), not a design error.
        // One shared solver for validator + compiler: overflow is a
        // design error inside the declared policy, never a silent cut.
        boolean landscapePolicy = "LANDSCAPE".equals(
                str(table.get("overflowPolicy")));
        ReportTableLayout.Parsed parsed = ReportTableLayout.parse(element,
                ctx.datasetFields,
                Math.max(0, ctx.landscapePrintableMm - xMm), 0.01,
                landscapePolicy ? Math.max(0, printableMm - xMm) : 0);
        for (ReportColumnLayout.Diagnostic diagnostic
                : parsed.result().diagnostics()) {
            if (diagnostic.error()
                    || "MIN_GT_PREFERRED".equals(diagnostic.code())) {
                ctx.error("REPORT_TABLE_LAYOUT", path + ".table",
                        diagnostic.message());
            }
        }
        validateFooterLabelSpan(ctx, table, parsed, path);
        if (parsed.policy()
                == ReportColumnLayout.OverflowPolicy.SPLIT_HORIZONTAL
                && parsed.result().pages().size() > 1) {
            ctx.error("REPORT_TABLE_SPLIT_UNSUPPORTED", path + ".table",
                    "Tách bảng theo chiều ngang chưa hỗ trợ in; "
                            + "không cắt cột, hãy thu hẹp hoặc xoay ngang");
        }
    }


    /** Row contract: min height, split policy, keep-together and
     *  widow/orphan row counts per table role. */
    private void validateTableRows(Ctx ctx, Map<String, Object> table,
                                   String path) {
        if (!table.containsKey("rows")) {
            return;
        }
        Map<String, Object> rows = map(table.get("rows"));
        if (rows == null) {
            ctx.error("REPORT_TABLE_PROPS", path + ".table.rows",
                    "Định nghĩa hàng bảng phải là đối tượng");
            return;
        }
        checkUnknownKeys(ctx, rows,
                Set.of("detail", "header", "groupHeader", "groupFooter",
                        "footer"),
                path + ".table.rows", "REPORT_TABLE_PROPS");
        for (String role : List.of("detail", "header", "groupHeader",
                "groupFooter", "footer")) {
            if (!rows.containsKey(role)) {
                continue;
            }
            Map<String, Object> row = map(rows.get(role));
            String rowPath = path + ".table.rows." + role;
            if (row == null) {
                ctx.error("REPORT_TABLE_PROPS", rowPath,
                        "Định nghĩa hàng phải là đối tượng");
                continue;
            }
            checkUnknownKeys(ctx, row,
                    Set.of("minHeightMm", "splitPolicy", "keepTogether",
                            "minRowsAtPageStart", "minRowsAtPageEnd"),
                    rowPath, "REPORT_TABLE_PROPS");
            if (row.containsKey("minHeightMm")
                    && (!(row.get("minHeightMm") instanceof Number h)
                            || !Double.isFinite(h.doubleValue())
                            || h.doubleValue()
                                    < TABLE_ROW_MIN_HEIGHT_MIN_MM
                            || h.doubleValue()
                                    > TABLE_ROW_MIN_HEIGHT_MAX_MM)) {
                ctx.error("REPORT_TABLE_PROPS", rowPath + ".minHeightMm",
                        "Chiều cao hàng tối thiểu phải từ "
                                + (int) TABLE_ROW_MIN_HEIGHT_MIN_MM
                                + " đến "
                                + (int) TABLE_ROW_MIN_HEIGHT_MAX_MM
                                + "mm");
            }
            String split = str(row.get("splitPolicy"));
            if (row.containsKey("splitPolicy")
                    && !"PREVENT".equals(split)) {
                // Report Gate RG-ROW-001: a table row (header
                // included) never breaks across pages.
                ctx.error("REPORT_TABLE_PROPS", rowPath + ".splitPolicy",
                        "Hàng bảng không được tách qua trang "
                                + "(chỉ PREVENT)");
            }
            if (row.containsKey("keepTogether")
                    && !(row.get("keepTogether") instanceof Boolean)) {
                ctx.error("REPORT_TABLE_PROPS", rowPath + ".keepTogether",
                        "Giữ hàng cùng nhau phải là đúng/sai");
            }
            for (String countProp : List.of("minRowsAtPageStart",
                    "minRowsAtPageEnd")) {
                Object raw = row.get(countProp);
                if (raw != null && (!(raw instanceof Number n)
                        || n.doubleValue() != Math.floor(n.doubleValue())
                        || n.intValue() < 0 || n.intValue() > 10)) {
                    ctx.error("REPORT_TABLE_PROPS",
                            rowPath + "." + countProp,
                            "Số hàng tối thiểu ở đầu/cuối trang "
                                    + "phải từ 0 đến 10");
                }
            }
        }
    }

    /** Cell contract per column role: padding, colours, font and
     *  border overrides over the table style. */
    private void validateTableCell(Ctx ctx, Object raw, String path) {
        if (raw == null) {
            return;
        }
        Map<String, Object> cell = map(raw);
        if (cell == null) {
            ctx.error("REPORT_TABLE_PROPS", path,
                    "Định nghĩa ô phải là đối tượng");
            return;
        }
        checkUnknownKeys(ctx, cell,
                Set.of("paddingPt", "paddingVerticalPt",
                        "backgroundColor", "color", "fontSizePt", "bold",
                        "italic", "lineSpacing",
                        "borderPreset", "borderEdges", "borderColor",
                        "borderWidthPt"),
                path, "REPORT_TABLE_PROPS");
        for (String colorProp : List.of("backgroundColor", "color",
                "borderColor")) {
            Object value = cell.get(colorProp);
            if (value != null && !(value instanceof String hex
                    && hex.matches("#[0-9A-Fa-f]{6}"))) {
                ctx.error("REPORT_TABLE_PROPS", path + "." + colorProp,
                        "Màu ô phải dạng #RRGGBB");
            }
        }
        if (cell.containsKey("paddingPt")
                && (!(cell.get("paddingPt") instanceof Number pad)
                        || !Double.isFinite(pad.doubleValue())
                        || pad.doubleValue() < 0
                        || pad.doubleValue() > 12)) {
            ctx.error("REPORT_TABLE_PROPS", path + ".paddingPt",
                    "Đệm ngang ô phải từ 0 đến 12pt");
        }
        if (cell.containsKey("paddingVerticalPt")
                && (!(cell.get("paddingVerticalPt") instanceof Number pad)
                        || !Double.isFinite(pad.doubleValue())
                        || pad.doubleValue() < 0
                        || pad.doubleValue() > 8)) {
            ctx.error("REPORT_TABLE_PROPS",
                    path + ".paddingVerticalPt",
                    "Đệm dọc ô phải từ 0 đến 8pt");
        }
        if (cell.containsKey("fontSizePt")
                && (!(cell.get("fontSizePt") instanceof Number size)
                        || !Double.isFinite(size.doubleValue())
                        || size.doubleValue() < 6
                        || size.doubleValue() > 24)) {
            ctx.error("REPORT_TABLE_PROPS", path + ".fontSizePt",
                    "Cỡ chữ ô phải từ 6 đến 24pt");
        }
        if (cell.containsKey("bold")
                && !(cell.get("bold") instanceof Boolean)) {
            ctx.error("REPORT_TABLE_PROPS", path + ".bold",
                    "Chữ đậm của ô phải là đúng/sai");
        }
        if (cell.containsKey("italic")
                && !(cell.get("italic") instanceof Boolean)) {
            ctx.error("REPORT_TABLE_PROPS", path + ".italic",
                    "Chữ nghiêng của ô phải là đúng/sai");
        }
        if (cell.containsKey("lineSpacing")
                && (!(cell.get("lineSpacing") instanceof Number spacing)
                        || !Double.isFinite(spacing.doubleValue())
                        || spacing.doubleValue() < 0.8
                        || spacing.doubleValue() > 3)) {
            ctx.error("REPORT_TABLE_PROPS", path + ".lineSpacing",
                    "Giãn dòng của ô phải từ 0,8 đến 3");
        }
        String preset = str(cell.get("borderPreset"));
        if (cell.containsKey("borderPreset")
                && (preset == null || !Set.of("GRID", "HORIZONTAL",
                        "OUTER", "NONE").contains(preset))) {
            ctx.error("REPORT_TABLE_PROPS", path + ".borderPreset",
                    "Kiểu viền ô không thuộc danh sách cho phép");
        }
        if (cell.containsKey("borderEdges")) {
            Map<String, Object> edges = map(cell.get("borderEdges"));
            if (edges == null || !Set.of("top", "right", "bottom",
                    "left").containsAll(edges.keySet())
                    || edges.values().stream().anyMatch(
                            v -> !(v instanceof Boolean))) {
                ctx.error("REPORT_TABLE_PROPS",
                        path + ".borderEdges",
                        "Viền từng cạnh phải là đúng/sai cho "
                                + "trên/phải/dưới/trái");
            }
        }
        if (cell.containsKey("borderWidthPt")
                && (!(cell.get("borderWidthPt") instanceof Number width)
                        || !Double.isFinite(width.doubleValue())
                        || width.doubleValue() < 0
                        || width.doubleValue() > 3)) {
            ctx.error("REPORT_TABLE_PROPS", path + ".borderWidthPt",
                    "Độ dày viền ô phải từ 0 đến 3pt");
        }
    }

    /** Footer label cell spanning the first leaf columns (the
     *  supported colSpan): shape check here, span-vs-totals check
     *  after the layout is solved. */
    private void validateFooterLabel(Ctx ctx, Object raw, String path) {
        if (raw == null) {
            return;
        }
        Map<String, Object> label = map(raw);
        if (label == null) {
            ctx.error("REPORT_TABLE_PROPS", path,
                    "Nhãn chân bảng phải là đối tượng");
            return;
        }
        checkUnknownKeys(ctx, label, Set.of("text", "colSpan", "align"),
                path, "REPORT_TABLE_PROPS");
        String text = str(label.get("text"));
        if (text == null || text.isBlank()
                || text.length() > ReportLimits.MAX_LABEL_CHARS) {
            ctx.error("REPORT_TABLE_PROPS", path + ".text",
                    "Nhãn chân bảng phải có chữ tối đa 200 ký tự");
        }
        Object colSpan = label.get("colSpan");
        if (colSpan != null && (!(colSpan instanceof Number n)
                || n.doubleValue() != Math.floor(n.doubleValue())
                || n.intValue() < 1 || n.intValue() > 50)) {
            ctx.error("REPORT_TABLE_PROPS", path + ".colSpan",
                    "Nhãn chân bảng gộp từ 1 đến 50 cột");
        }
        String align = str(label.get("align"));
        if (align != null && !Set.of("LEFT", "CENTER", "RIGHT",
                "JUSTIFY").contains(align)) {
            ctx.error("REPORT_TABLE_PROPS", path + ".align",
                    "Căn lề nhãn chân bảng không thuộc danh sách "
                            + "cho phép");
        }
    }

    /** Section heading above the table (multi-table sections):
     *  text plus bounded style/geometry, unknown keys rejected. */
    private void validateSectionHeading(Ctx ctx, Object raw,
            String path) {
        if (raw == null) {
            return;
        }
        Map<String, Object> heading = map(raw);
        if (heading == null) {
            ctx.error("REPORT_TABLE_PROPS", path,
                    "Tiêu đề phần phải là đối tượng");
            return;
        }
        checkUnknownKeys(ctx, heading,
                Set.of("text", "align", "bold", "italic",
                        "fontSizePt", "color", "backgroundColor",
                        "heightMm", "spacingBeforeMm",
                        "spacingAfterMm"),
                path, "REPORT_TABLE_PROPS");
        String text = str(heading.get("text"));
        if (text == null || text.isBlank()
                || text.length() > ReportLimits.MAX_LABEL_CHARS) {
            ctx.error("REPORT_TABLE_PROPS", path + ".text",
                    "Tiêu đề phần phải có chữ tối đa 200 ký tự");
        }
        String align = str(heading.get("align"));
        if (align != null && !Set.of("LEFT", "CENTER", "RIGHT",
                "JUSTIFY").contains(align)) {
            ctx.error("REPORT_TABLE_PROPS", path + ".align",
                    "Căn tiêu đề phần không thuộc danh sách"
                            + " cho phép");
        }
        validateSectionStyle(ctx, heading, path);
        validateMmRange(ctx, heading, "heightMm", 3, 40, path);
        validateMmRange(ctx, heading, "spacingBeforeMm", 0, 40,
                path);
        validateMmRange(ctx, heading, "spacingAfterMm", 0, 40,
                path);
    }

    /** Summary-row style of the first detail row: bounded
     *  style only, unknown keys rejected. An empty object is
     *  a no-op style and stays valid (panel toggle creates
     *  defaults, API authors may clear fields one by one). */
    private void validateSummaryRow(Ctx ctx, Object raw,
            String path) {
        if (raw == null) {
            return;
        }
        Map<String, Object> summary = map(raw);
        if (summary == null) {
            ctx.error("REPORT_TABLE_PROPS", path,
                    "Dòng tổng đầu bảng phải là đối tượng");
            return;
        }
        checkUnknownKeys(ctx, summary,
                Set.of("backgroundColor", "color", "bold",
                        "italic", "fontSizePt"),
                path, "REPORT_TABLE_PROPS");
        validateSectionStyle(ctx, summary, path);
    }

    private void validateSectionStyle(Ctx ctx,
            Map<String, Object> style, String path) {
        for (String colorProp : List.of("backgroundColor",
                "color")) {
            Object value = style.get(colorProp);
            if (value != null && !(value instanceof String hex
                    && hex.matches("#[0-9A-Fa-f]{6}"))) {
                ctx.error("REPORT_TABLE_PROPS",
                        path + "." + colorProp,
                        "Màu phải dạng #RRGGBB");
            }
        }
        if (style.containsKey("fontSizePt")
                && (!(style.get("fontSizePt") instanceof Number size)
                        || !Double.isFinite(size.doubleValue())
                        || size.doubleValue() < 6
                        || size.doubleValue() > 24)) {
            ctx.error("REPORT_TABLE_PROPS", path + ".fontSizePt",
                    "Cỡ chữ phải từ 6 đến 24pt");
        }
        for (String boolProp : List.of("bold", "italic")) {
            if (style.containsKey(boolProp)
                    && !(style.get(boolProp) instanceof Boolean)) {
                ctx.error("REPORT_TABLE_PROPS",
                        path + "." + boolProp,
                        "Chữ đậm/nghiêng phải là đúng/sai");
            }
        }
    }

    private void validateMmRange(Ctx ctx,
            Map<String, Object> holder, String prop,
            double min, double max, String path) {
        if (holder.containsKey(prop)
                && (!(holder.get(prop) instanceof Number value)
                        || !Double.isFinite(value.doubleValue())
                        || value.doubleValue() < min
                        || value.doubleValue() > max)) {
            ctx.error("REPORT_TABLE_PROPS", path + "." + prop,
                    "Giá trị phải từ " + (int) min + " đến "
                            + (int) max + "mm");
        }
    }

    private void validateFooterLabelSpan(Ctx ctx,
            Map<String, Object> table,
            ReportTableLayout.Parsed parsed, String path) {
        var leaves = parsed.result().leaves();
        Map<String, Map<String, Object>> byKey =
                new java.util.LinkedHashMap<>();
        for (Map<String, Object> column : parsed.columns()) {
            byKey.put(str(column.get("key")), column);
        }
        for (String[] spec : List.of(
                new String[]{"footerLabel", "footerExpression"},
                new String[]{"groupFooterLabel",
                        "groupFooterExpression"})) {
            Map<String, Object> label = map(table.get(spec[0]));
            if (label == null) {
                continue;
            }
            // Absent colSpan auto-spans before the first
            // total column (G2 P2, mirror of compiler/FE),
            // clamped to a column-group boundary so validate
            // and export agree (FG2 case 10/14).
            boolean authored = label.get("colSpan")
                    instanceof Number;
            int colSpan = label.get("colSpan") instanceof Number n
                    ? n.intValue()
                    : JasperDesignCompiler.footerLabelSpan(
                            leaves, byKey, label, spec[1],
                            table.get("columnGroups"));
            if (authored && JasperDesignCompiler
                    .footerLabelCutsColumnGroup(colSpan, leaves,
                            table.get("columnGroups"))) {
                ctx.error("REPORT_TABLE_PROPS",
                        path + ".table." + spec[0] + ".colSpan",
                        "Nhãn chân bảng cắt ngang nhóm cột;"
                                + " chọn số cột gộp trùng biên"
                                + " nhóm cột");
                continue;
            }
            if (!authored && colSpan == 0
                    && str(label.get("text")) != null
                    && !str(label.get("text")).isBlank()) {
                ctx.error("REPORT_TABLE_PROPS",
                        path + ".table." + spec[0],
                        "Nhãn chân bảng không có cột nào để đặt"
                                + " (cột đầu đã có ô tổng hoặc thuộc"
                                + " nhóm cột đầu tiên); bỏ nhãn, dời"
                                + " cột tổng hoặc đặt số cột gộp");
                continue;
            }
            if (colSpan > leaves.size()) {
                ctx.error("REPORT_TABLE_PROPS",
                        path + ".table." + spec[0] + ".colSpan",
                        "Nhãn chân bảng gộp nhiều cột hơn số cột "
                                + "hiển thị");
                continue;
            }
            for (int i = 0; i < colSpan; i++) {
                Map<String, Object> covered =
                        byKey.get(leaves.get(i).key());
                if (covered != null && covered.get(spec[1]) != null) {
                    ctx.error("REPORT_TABLE_PROPS",
                            path + ".table." + spec[0],
                            "Nhãn chân bảng che mất ô tổng của cột "
                                    + "được gộp");
                    break;
                }
            }
        }
    }

    private void validateColumnGroups(Ctx ctx, Object raw, String path,
                                      int depth, int[] count) {
        if (raw == null) {
            return;
        }
        if (!(raw instanceof List<?> groups)
                || groups.size() > ReportLimits.MAX_COLUMN_GROUPS
                || depth >= ReportColumnLayout.MAX_GROUP_DEPTH) {
            ctx.error("REPORT_TABLE_PROPS", path + ".table.columnGroups",
                    "Nhóm cột vượt giới hạn số lượng hoặc cấp lồng");
            return;
        }
        for (Object item : groups) {
            if (!(item instanceof Map)) {
                ctx.error("REPORT_TABLE_PROPS", path + ".table.columnGroups",
                        "Nhóm cột không hợp lệ");
                continue;
            }
            @SuppressWarnings("unchecked")
            Map<String, Object> group = (Map<String, Object>) item;
            if (++count[0] > 20) {
                ctx.error("REPORT_TABLE_PROPS", path + ".table.columnGroups",
                        "Bảng tối đa 20 nhóm cột");
                return;
            }
            checkUnknownKeys(ctx, group,
                    Set.of("key", "label", "children", "align",
                            "headerWrapMode"),
                    path + ".table.columnGroups", "REPORT_TABLE_PROPS");
            String groupAlign = str(group.get("align"));
            if (group.containsKey("align")
                    && (groupAlign == null || !Set.of("LEFT", "CENTER",
                            "RIGHT", "JUSTIFY").contains(groupAlign))) {
                ctx.error("REPORT_TABLE_PROPS",
                        path + ".table.columnGroups",
                        "Căn lề nhóm cột không thuộc danh sách "
                                + "cho phép");
            }
            String groupWrap = str(group.get("headerWrapMode"));
            if (group.containsKey("headerWrapMode")
                    && (groupWrap == null
                            || !ReportTableLayout.WRAP_MODES
                                    .contains(groupWrap))) {
                ctx.error("REPORT_TABLE_PROPS",
                        path + ".table.columnGroups",
                        "Cách xuống dòng tiêu đề nhóm cột không "
                                + "thuộc danh sách cho phép");
            }
            String key = str(group.get("key"));
            String label = str(group.get("label"));
            if (key == null || !KEY.matcher(key).matches()
                    || label == null || label.isBlank()
                    || label.length()
                            > ReportLimits.MAX_LABEL_CHARS) {
                ctx.error("REPORT_TABLE_PROPS", path + ".table.columnGroups",
                        "Nhóm cột phải có khoá và nhãn tối đa 200 ký tự");
            }
            Object children = group.get("children");
            if (!(children instanceof List<?> childList)
                    || childList.isEmpty()
                    || childList.size()
                            > ReportLimits.MAX_COLUMN_GROUP_CHILDREN) {
                ctx.error("REPORT_TABLE_PROPS", path + ".table.columnGroups",
                        "Nhóm cột phải có từ 1 đến 50 phần tử con");
                continue;
            }
            List<Object> nested = new ArrayList<>();
            for (Object child : childList) {
                if (child instanceof Map) {
                    nested.add(child);
                } else if (!(child instanceof String)) {
                    ctx.error("REPORT_TABLE_PROPS",
                            path + ".table.columnGroups",
                            "Phần tử con của nhóm cột không hợp lệ");
                }
            }
            if (!nested.isEmpty()) {
                validateColumnGroups(ctx, nested, path, depth + 1, count);
            }
        }
    }

    private void validateChart(Ctx ctx, Map<String, Object> element, String path) {
        Map<String, Object> chart = requireProps(ctx, element, "chart", path,
                "REPORT_CHART_PROPS");
        if (chart == null) {
            return;
        }
        checkUnknownKeys(ctx, chart,
                Set.of("chartType", "categoryExpression", "valueExpression",
                        "seriesExpression", "title", "showLegend",
                        "legendPosition", "categoryAxisTitle",
                        "categoryLabelAngle",
                        "valueAxisTitle", "showDataLabels",
                        "seriesColors", "startExpression",
                        "endExpression", "progressExpression",
                        "valueAxisStep", "valueAxisMin",
                        "valueAxisMax", "showGridlines",
                        "titleAlign", "valueAxisFormat",
                        "valueAxisDivisor", "dataLabelFormat",
                        "centerLabel", "barWidthRatio",
                        "startAngle"),
                path + ".chart", "REPORT_CHART_PROPS");
        if (!in(CHART_TYPES, str(chart.get("chartType")))) {
            ctx.error("REPORT_CHART_PROPS", path + ".chart.chartType",
                    "Loại biểu đồ không thuộc danh sách cho phép");
        }
        String title = str(chart.get("title"));
        if (chart.containsKey("title")
                && (title == null
                        || title.length()
                                > ReportLimits.MAX_CHART_TITLE_CHARS)) {
            ctx.error("REPORT_CHART_PROPS", path + ".chart.title",
                    "Tiêu đề biểu đồ phải là chữ tối đa "
                            + ReportLimits.MAX_CHART_TITLE_CHARS
                            + " ký tự");
        }
        for (String axisTitle : List.of("categoryAxisTitle",
                "valueAxisTitle")) {
            String axis = str(chart.get(axisTitle));
            if (chart.containsKey(axisTitle)
                    && (axis == null
                            || axis.length()
                                    > ReportLimits.MAX_CHART_AXIS_TITLE_CHARS)) {
                ctx.error("REPORT_CHART_PROPS",
                        path + ".chart." + axisTitle,
                        "Tiêu đề trục biểu đồ phải là chữ tối đa "
                                + ReportLimits.MAX_CHART_AXIS_TITLE_CHARS
                                + " ký tự");
            }
        }
        if (chart.containsKey("categoryLabelAngle")
                && (!(chart.get("categoryLabelAngle")
                        instanceof Number angle)
                    || !Double.isFinite(angle.doubleValue())
                    || angle.doubleValue() < -90
                    || angle.doubleValue() > 90)) {
            ctx.error("REPORT_CHART_PROPS",
                    path + ".chart.categoryLabelAngle",
                    "Góc nhãn trục nhóm phải từ -90 đến 90 độ");
        }
        // Chart geometry props (G2-B): authored axis/title/
        // label shape must fail closed, never silently print
        // engine defaults the designer did not show.
        String chartType0 = str(chart.get("chartType"));
        if (chart.containsKey("titleAlign")
                && !in(Set.of("LEFT", "CENTER", "RIGHT"),
                        str(chart.get("titleAlign")))) {
            ctx.error("REPORT_CHART_PROPS",
                    path + ".chart.titleAlign",
                    "Căn tiêu đề biểu đồ chỉ nhận trái/giữa/phải");
        }
        Object axisFormat = chart.get("valueAxisFormat");
        if (axisFormat != null
                && (!(axisFormat instanceof String af)
                        || af.length() > 40
                        || !af.matches("[#0,.%'a-zA-Z ]+")
                        || !(af.contains("0") || af.contains("#")))) {
            ctx.error("REPORT_CHART_PROPS",
                    path + ".chart.valueAxisFormat",
                    "Định dạng trục giá trị không hợp lệ");
        }
        Object divisor = chart.get("valueAxisDivisor");
        if (divisor != null
                && (!(divisor instanceof Number dn)
                        || !Double.isFinite(dn.doubleValue())
                        || dn.doubleValue() <= 0
                        || dn.doubleValue() > 1e12)) {
            ctx.error("REPORT_CHART_PROPS",
                    path + ".chart.valueAxisDivisor",
                    "Hệ số chia trục giá trị phải là số dương");
        }
        String labelFormat = str(chart.get("dataLabelFormat"));
        if (chart.containsKey("dataLabelFormat")
                && !in(Set.of("VALUE", "PERCENT",
                        "CATEGORY_VALUE", "CATEGORY_PERCENT"),
                        labelFormat)) {
            ctx.error("REPORT_CHART_PROPS",
                    path + ".chart.dataLabelFormat",
                    "Định dạng nhãn dữ liệu không hợp lệ");
        }
        if (labelFormat != null && labelFormat.contains("PERCENT")
                && !"PIE".equals(chartType0)
                && !"DOUGHNUT".equals(chartType0)) {
            ctx.error("REPORT_CHART_PROPS",
                    path + ".chart.dataLabelFormat",
                    "Nhãn phần trăm chỉ dùng cho biểu đồ tròn/vành");
        }
        Object centerLabel = chart.get("centerLabel");
        if (centerLabel != null
                && (!(centerLabel instanceof String cl)
                        || cl.length() > 100
                        || !"DOUGHNUT".equals(chartType0))) {
            ctx.error("REPORT_CHART_PROPS",
                    path + ".chart.centerLabel",
                    "Nhãn giữa chỉ dùng cho biểu đồ vành khuyên, "
                            + "tối đa 100 ký tự");
        }
        Object barRatio = chart.get("barWidthRatio");
        if (barRatio != null
                && (!(barRatio instanceof Number bn)
                        || !Double.isFinite(bn.doubleValue())
                        || bn.doubleValue() < 0.1
                        || bn.doubleValue() > 1)) {
            ctx.error("REPORT_CHART_PROPS",
                    path + ".chart.barWidthRatio",
                    "Tỷ lệ rộng cột phải từ 0,1 đến 1");
        }
        Object startAngle = chart.get("startAngle");
        if (startAngle != null
                && (!(startAngle instanceof Number sn)
                        || !Double.isFinite(sn.doubleValue())
                        || sn.doubleValue() < -360
                        || sn.doubleValue() > 360
                        || (!"PIE".equals(chartType0)
                                && !"DOUGHNUT".equals(chartType0)
                                && !"PIE_3D".equals(chartType0)))) {
            ctx.error("REPORT_CHART_PROPS",
                    path + ".chart.startAngle",
                    "Góc bắt đầu chỉ dùng cho biểu đồ tròn/vành, "
                            + "-360 đến 360 độ");
        }
        boolean gantt = "GANTT".equals(str(chart.get("chartType")));
        requireNestedExpression(ctx, chart, "categoryExpression",
                path + ".chart", "REPORT_CHART_PROPS");
        if (gantt) {
            // Gantt reads task (category) + start/end dates and an
            // optional progress fraction. A valueExpression kept
            // hidden across a type switch (S2) is ignored here and
            // restores on switching back; it is not refused.
            requireNestedExpression(ctx, chart, "startExpression",
                    path + ".chart", "REPORT_CHART_PROPS");
            requireNestedExpression(ctx, chart, "endExpression",
                    path + ".chart", "REPORT_CHART_PROPS");
            for (String dateProp : List.of("startExpression",
                    "endExpression")) {
                checkExpressionType(ctx, map(chart.get(dateProp)),
                        path + ".chart." + dateProp, "REPORT_CHART_PROPS",
                        Set.of("DATE", "DATETIME"),
                        "Ngày bắt đầu/kết thúc Gantt phải là biểu thức "
                                + "ngày/giờ");
            }
            if (chart.get("progressExpression") != null) {
                checkExpressionType(ctx,
                        map(chart.get("progressExpression")),
                        path + ".chart.progressExpression",
                        "REPORT_CHART_PROPS", Set.of("NUMBER"),
                        "Tiến độ Gantt phải là biểu thức số 0-1");
            }
        } else {
            requireNestedExpression(ctx, chart, "valueExpression",
                    path + ".chart", "REPORT_CHART_PROPS");
            // S2: start/end/progress kept hidden across a
            // GANTT→flat switch are ignored, not refused.
        }
        // A string/boolean/date value passed validation and then
        // crashed the fill with a raw ClassCastException (retest
        // 2026-12-25); the binding type is known at design time.
        String categoryChartType = str(chart.get("chartType"));
        checkExpressionType(ctx, map(chart.get("categoryExpression")),
                path + ".chart.categoryExpression", "REPORT_CHART_PROPS",
                "TIME_SERIES".equals(categoryChartType)
                        ? Set.of("DATE", "DATETIME")
                        : "SCATTER".equals(categoryChartType)
                        ? Set.of("NUMBER", "MONEY")
                        : Set.of("STRING", "NUMBER", "MONEY", "BOOLEAN",
                                "ENUM", "RECORD_REF"),
                "TIME_SERIES".equals(categoryChartType)
                        ? "Trục thời gian phải là biểu thức ngày/giờ"
                        : "SCATTER".equals(categoryChartType)
                        ? "Trục X biểu đồ phân tán phải là biểu thức số"
                        : "Nhãn biểu đồ phải là chữ hoặc số");
        if (!gantt) {
            checkExpressionType(ctx, map(chart.get("valueExpression")),
                    path + ".chart.valueExpression", "REPORT_CHART_PROPS",
                    Set.of("NUMBER", "MONEY"),
                    "Giá trị biểu đồ phải là biểu thức số");
        }
        String chartType = str(chart.get("chartType"));
        boolean stacked = chartType != null
                && chartType.startsWith("STACKED_");
        if (stacked && chart.get("seriesExpression") == null) {
            ctx.error("REPORT_CHART_PROPS",
                    path + ".chart.seriesExpression",
                    "Biểu đồ xếp chồng phải khai biểu thức chuỗi");
        }
        if (chart.get("seriesExpression") != null) {
            checkExpressionType(ctx,
                    map(chart.get("seriesExpression")),
                    path + ".chart.seriesExpression",
                    "REPORT_CHART_PROPS",
                    Set.of("STRING", "NUMBER", "MONEY", "BOOLEAN",
                            "ENUM", "RECORD_REF"),
                    "Chuỗi biểu đồ phải là chữ hoặc số");
        }
    }

    private void validateBarcode(Ctx ctx, Map<String, Object> element, String path,
                                 String type) {
        requireExpression(ctx, element, "expression", path,
                "REPORT_BARCODE_PROPS", "Mã vạch/QR phải khai biểu thức giá trị");
        Map<String, Object> barcode = map(element.get("barcode"));
        // No barcode props yet (palette default): CODE128 / QR.
        String symbology = "QR_CODE".equals(type) ? "QR" : "CODE128";
        if (barcode != null) {
            checkUnknownKeys(ctx, barcode, Set.of("symbology", "showText"),
                    path + ".barcode", "REPORT_BARCODE_PROPS");
            if (barcode.get("symbology") != null) {
                symbology = str(barcode.get("symbology"));
            }
            if (barcode.containsKey("showText")
                    && !(barcode.get("showText") instanceof Boolean)) {
                ctx.error("REPORT_BARCODE_PROPS", path + ".barcode.showText",
                        "showText phải là đúng/sai");
            }
        }
        if (!in(BARCODE_SYMBOLOGIES, symbology)
                || ("QR_CODE".equals(type) && !"QR".equals(symbology))
                || ("BARCODE".equals(type) && "QR".equals(symbology))) {
            ctx.error("REPORT_BARCODE_PROPS", path + ".barcode.symbology",
                    "Loại mã phải là CODE128, CODE39, EAN13, EAN8, UPCA, "
                            + "UPCE, ITF, DATAMATRIX hoặc QR "
                            + "(QR_CODE chỉ nhận QR)");
            return;
        }
        Map<String, Object> expression = map(element.get("expression"));
        if (expression != null && "LITERAL".equals(str(expression.get("kind")))) {
            Object value = expression.get("value");
            String text = value == null ? "" : String.valueOf(value);
            boolean valid = switch (symbology) {
                case "EAN13" -> validEan13(text);
                case "EAN8" -> validGs1Digits(text, 7, 3);
                case "UPCA" -> validGs1Digits(text, 11, 3);
                case "UPCE" -> validUpcE(text);
                case "ITF" -> text.matches("\\d{2,80}")
                        && text.length() % 2 == 0;
                // CODE39 alphabet only (lowercase is normalised to
                // uppercase at render, label shows the scanned form).
                case "CODE39" -> !text.isEmpty() && text.length() <= 80
                        && text.toUpperCase(java.util.Locale.ROOT).chars()
                                .allMatch(c -> "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ-. $/+%"
                                        .indexOf(c) >= 0);
                // DataMatrix via ZXing is Latin-1 only; Vietnamese
                // literals fail here, not at fill time.
                case "DATAMATRIX" -> !text.isEmpty() && text.length() <= 1000
                        && text.chars().allMatch(c -> c <= 0xFF);
                // CODE128 encodes ASCII only: a Vietnamese literal
                // passed validation and crashed the fill (retest
                // 2026-12-25). QR keeps full Unicode.
                case "CODE128" -> !text.isEmpty() && text.length() <= 80
                        && text.chars().allMatch(c -> c >= 32 && c <= 126);
                default -> !text.isEmpty() && text.length() <= 2000;
            };
            if (!valid) {
                ctx.error("REPORT_BARCODE_PROPS", path + ".expression",
                        "Giá trị cố định không hợp lệ cho loại mã " + symbology);
            }
        }
    }

    private void validateMatrix(Ctx ctx, Map<String, Object> element, String path) {
        Map<String, Object> matrix = requireProps(ctx, element, "matrix", path,
                "REPORT_MATRIX_PROPS");
        if (matrix == null) {
            return;
        }
        checkUnknownKeys(ctx, matrix,
                Set.of("rowField", "colField", "valueExpression", "aggregation",
                        "rowOrder", "colOrder"),
                path + ".matrix", "REPORT_MATRIX_PROPS");
        String rowField = str(matrix.get("rowField"));
        String colField = str(matrix.get("colField"));
        if (!ctx.fields.contains(rowField)) {
            ctx.error("REPORT_MATRIX_PROPS", path + ".matrix.rowField",
                    "Trường hàng của ma trận không tồn tại");
        }
        if (!ctx.fields.contains(colField)) {
            ctx.error("REPORT_MATRIX_PROPS", path + ".matrix.colField",
                    "Trường cột của ma trận không tồn tại");
        }
        if (rowField != null && rowField.equals(colField)) {
            ctx.error("REPORT_MATRIX_PROPS", path + ".matrix",
                    "Trường hàng và trường cột của ma trận phải khác nhau");
        }
        if (!in(Set.of("SUM", "COUNT", "AVERAGE"), str(matrix.get("aggregation")))) {
            ctx.error("REPORT_MATRIX_PROPS", path + ".matrix.aggregation",
                    "Phép tổng hợp ma trận phải là SUM, COUNT hoặc AVERAGE");
        }
        validateOrderList(ctx, matrix, "rowOrder",
                path + ".matrix", "REPORT_MATRIX_PROPS");
        validateOrderList(ctx, matrix, "colOrder",
                path + ".matrix", "REPORT_MATRIX_PROPS");
        requireNestedExpression(ctx, matrix, "valueExpression",
                path + ".matrix", "REPORT_MATRIX_PROPS");
        if (!"COUNT".equals(str(matrix.get("aggregation")))) {
            checkExpressionType(ctx, map(matrix.get("valueExpression")),
                    path + ".matrix.valueExpression",
                    "REPORT_MATRIX_PROPS", Set.of("NUMBER", "MONEY"),
                    "Giá trị ma trận phải là biểu thức số");
        }
    }

    /** S8 domain order list: <=64 unique non-blank strings. */
    private void validateOrderList(Ctx ctx, Map<String, Object> spec,
                                   String key, String path,
                                   String code) {
        if (!spec.containsKey(key) || spec.get(key) == null) {
            return;
        }
        Object raw = spec.get(key);
        boolean ok = raw instanceof List<?> list
                && list.size() <= 64
                && list.stream().allMatch(item ->
                        item instanceof String text
                                && !text.isBlank()
                                && text.length() <= 200)
                && new java.util.HashSet<>(list).size()
                        == list.size();
        if (!ok) {
            ctx.error(code, path + "." + key,
                    "Thứ tự miền phải là danh sách chữ duy nhất"
                            + " tối đa 64 mục");
        }
    }

    private void validateCrosstab(Ctx ctx, Map<String, Object> element,
                                  String path) {
        Map<String, Object> spec = requireProps(ctx, element, "crosstab",
                path, "REPORT_CROSSTAB_PROPS");
        if (spec == null) {
            return;
        }
        checkUnknownKeys(ctx, spec, Set.of("rowField", "columnField",
                "measureField", "aggregation", "rowLabel", "format",
                "showTotals", "rowOrder", "columnOrder"),
                path + ".crosstab",
                "REPORT_CROSSTAB_PROPS");
        for (String field : List.of("rowField", "columnField",
                "measureField")) {
            if (!ctx.fields.contains(str(spec.get(field)))) {
                ctx.error("REPORT_CROSSTAB_FIELDS",
                        path + ".crosstab." + field,
                        "Trường bảng chéo không tồn tại");
            }
        }
        if (str(spec.get("rowField")) != null
                && str(spec.get("rowField"))
                        .equals(str(spec.get("columnField")))) {
            ctx.error("REPORT_CROSSTAB_FIELDS", path + ".crosstab",
                    "Trường hàng và cột của bảng chéo phải khác nhau");
        }
        String measureType = ctx.fieldTypes.get(
                str(spec.get("measureField")));
        if (measureType != null && !"COUNT".equals(
                        str(spec.get("aggregation")))
                && !"DISTINCT_COUNT".equals(
                        str(spec.get("aggregation")))
                && !"NUMBER".equals(measureType)
                && !"MONEY".equals(measureType)) {
            ctx.error("REPORT_CROSSTAB_FIELDS",
                    path + ".crosstab.measureField",
                    "Trường đo của bảng chéo phải là số hoặc tiền");
        }
        String aggregation = str(spec.get("aggregation"));
        if (!in(AGGREGATES, aggregation)) {
            ctx.error("REPORT_CROSSTAB_AGGREGATION",
                    path + ".crosstab.aggregation",
                    "Tổng hợp bảng chéo không thuộc danh sách cho phép");
        }
        if (str(spec.get("measureField")) != null
                && !"COUNT".equals(aggregation)
                && (str(spec.get("measureField")).equals(
                                str(spec.get("rowField")))
                        || str(spec.get("measureField")).equals(
                                str(spec.get("columnField"))))) {
            ctx.error("REPORT_CROSSTAB_FIELDS",
                    path + ".crosstab.measureField",
                    "Trường đo phải khác trường hàng và trường cột");
        }
        if (spec.containsKey("showTotals")
                && !(spec.get("showTotals") instanceof Boolean)) {
            ctx.error("REPORT_CROSSTAB_PROPS",
                    path + ".crosstab.showTotals",
                    "Hiện tổng bảng chéo phải là đúng/sai");
        }
        if (spec.containsKey("rowLabel")
                && (!(spec.get("rowLabel") instanceof String rowLabel)
                        || rowLabel.length()
                                > ReportLimits.MAX_LABEL_CHARS)) {
            ctx.error("REPORT_CROSSTAB_PROPS",
                    path + ".crosstab.rowLabel",
                    "Nhãn hàng bảng chéo phải là chữ tối đa 200 ký tự");
        }
        validateOrderList(ctx, spec, "rowOrder",
                path + ".crosstab", "REPORT_CROSSTAB_PROPS");
        validateOrderList(ctx, spec, "columnOrder",
                path + ".crosstab", "REPORT_CROSSTAB_PROPS");
        String format = str(spec.get("format"));
        if (spec.containsKey("format")
                && !isAllowedNumberFormat(format)) {
            ctx.error("REPORT_FORMAT", path + ".crosstab.format",
                    "Định dạng bảng chéo phải là định dạng số");
        }
    }

    private void validateContainer(Ctx ctx, Map<String, Object> element, String path,
                                   double widthMm, double heightMm) {
        Map<String, Object> container = requireProps(ctx, element, "container", path,
                "REPORT_CONTAINER_PROPS");
        if (container == null) {
            return;
        }
        checkUnknownKeys(ctx, container, Set.of("children", "elements"),
                path + ".container", "REPORT_CONTAINER_PROPS");
        Object raw = container.get("children") != null
                ? container.get("children") : container.get("elements");
        List<?> rawChildren = rawList(raw);
        List<Map<String, Object>> children = list(raw);
        if (rawChildren == null || rawChildren.isEmpty()
                || rawChildren.size()
                        > ReportLimits.MAX_CONTAINER_CHILDREN
                || rawChildren.size() != children.size()) {
            ctx.error("REPORT_CONTAINER_PROPS", path + ".container.children",
                    "Khung chứa phải có từ 1 đến "
                            + ReportLimits.MAX_CONTAINER_CHILDREN
                            + " phần tử con hợp lệ");
            return;
        }
        for (Map<String, Object> child : children) {
            String childType = str(child.get("type"));
            if (Set.of("CONTAINER", "SUBREPORT", "PAGE_BREAK", "TABLE",
                    "CHART", "MATRIX", "CROSSTAB", "SPARKLINE", "MAP",
                    "TOC", "PAGE_NUMBER").contains(childType)) {
                ctx.error("CONTAINER".equals(childType)
                                || "SUBREPORT".equals(childType)
                                ? "REPORT_CONTAINER_NESTED"
                                : "REPORT_CONTAINER_CHILD",
                        path + ".container.children",
                        "Phần tử này không đặt trong khung chứa");
                continue;
            }
            validateElement(ctx, child, path + ".container", 0, true,
                    widthMm, heightMm, null);
        }
    }

    private void validateToc(Ctx ctx, Map<String, Object> element, String path) {
        Map<String, Object> toc = requireProps(ctx, element, "toc", path,
                "REPORT_TOC_PROPS");
        if (toc == null) {
            return;
        }
        checkUnknownKeys(ctx, toc, Set.of("maxLevel", "entries"),
                path + ".toc", "REPORT_TOC_PROPS");
        List<Map<String, Object>> entries = list(toc.get("entries"));
        Object maxLevelRaw = toc.get("maxLevel");
        Integer maxLevel = null;
        if (maxLevelRaw != null) {
            if (maxLevelRaw instanceof Number n
                    && n.doubleValue() == Math.floor(n.doubleValue())
                    && n.intValue() >= 1 && n.intValue() <= 3) {
                maxLevel = n.intValue();
            } else {
                ctx.error("REPORT_TOC_PROPS", path + ".toc.maxLevel",
                        "Mức mục lục tối đa phải là số nguyên từ 1 đến 3");
            }
        }
        if (!entries.isEmpty()) {
            if (entries.size() > ReportLimits.MAX_TOC_ENTRIES) {
                ctx.error("REPORT_TOC_ENTRIES", path + ".toc.entries",
                        "Mục lục tối đa 100 mục");
            }
            for (Map<String, Object> entry : entries) {
                checkUnknownKeys(ctx, entry, Set.of("label", "level", "anchorKey"),
                        path + ".toc.entries", "REPORT_TOC_ENTRY");
                String anchorKey = str(entry.get("anchorKey"));
                if (entry.containsKey("anchorKey")
                        && (anchorKey == null
                        || !KEY.matcher(anchorKey).matches())) {
                    ctx.error("REPORT_TOC_ENTRY",
                            path + ".toc.entries",
                            "Mốc mục lục phải là khoá phần tử hợp lệ");
                }
                String label = str(entry.get("label"));
                Object level = entry.get("level");
                if (label == null || label.isBlank()
                        || label.length()
                                > ReportLimits.MAX_LABEL_CHARS
                        || level != null && (!(level instanceof Number n)
                                || n.intValue() < 1
                                || n.intValue() > 3
                                || maxLevel != null
                                        && n.intValue() > maxLevel)) {
                    ctx.error("REPORT_TOC_ENTRY", path + ".toc.entries",
                            "Mục lục cần nhãn và cấp từ 1 đến 3");
                }
            }
            return;
        }
        if (maxLevel == null && maxLevelRaw == null) {
            ctx.error("REPORT_TOC_PROPS", path + ".toc.maxLevel",
                    "Mức mục lục tối đa phải là số nguyên từ 1 đến 3");
        }
        ctx.error("REPORT_ELEMENT_NOT_RENDERABLE", path,
                "Mục lục (TOC) chưa render được: định nghĩa chưa khai "
                        + "mục lục entries cho phần tử chữ");
    }

    private void validateSubreport(Ctx ctx, Map<String, Object> element, String path) {
        ctx.subreports++;
        if (ctx.subreports > MAX_SUBREPORTS) {
            ctx.error("REPORT_SUBREPORT_LIMIT", path,
                    "Báo cáo tối đa " + MAX_SUBREPORTS + " báo cáo con");
        }
        Map<String, Object> subreport = requireProps(ctx, element, "subreport", path,
                "REPORT_SUBREPORT_PROPS");
        if (subreport != null) {
            checkUnknownKeys(ctx, subreport,
                    Set.of("reportKey", "parameters", "placeholder"),
                    path + ".subreport", "REPORT_SUBREPORT_PROPS");
            String reportKey = str(subreport.get("reportKey"));
            // ELE-05: an explicit placeholder (not yet picked)
            // is saveable/renderable as an empty frame; a real
            // key keeps the strict pattern + self checks.
            boolean placeholder = Boolean.TRUE.equals(
                    subreport.get("placeholder"));
            if (placeholder
                    && (reportKey == null || reportKey.isBlank())) {
                // no key yet: nothing to validate
            } else if (reportKey == null
                    || !REPORT_KEY.matcher(reportKey).matches()) {
                ctx.error("REPORT_SUBREPORT_KEY", path + ".subreport.reportKey",
                        "Khoá báo cáo con phải theo mẫu ^[A-Za-z][A-Za-z0-9_-]{0,63}$");
            } else if (reportKey.equals(ctx.definitionKey)) {
                ctx.error("REPORT_SUBREPORT_SELF", path + ".subreport.reportKey",
                        "Báo cáo con không được tự chứa chính báo cáo này");
            }
            List<?> rawParameters = rawList(subreport.get("parameters"));
            List<Map<String, Object>> parameters = list(subreport.get("parameters"));
            if (subreport.containsKey("parameters")
                    && (rawParameters == null
                            || rawParameters.size()
                                    > ReportLimits.MAX_SUBREPORT_PARAMETERS
                            || rawParameters.size() != parameters.size())) {
                ctx.error("REPORT_SUBREPORT_PROPS", path + ".subreport.parameters",
                        "Tham số báo cáo con tối đa 20 mục hợp lệ");
            } else {
                Set<String> seen = new HashSet<>();
                for (Map<String, Object> parameter : parameters) {
                    checkUnknownKeys(ctx, parameter, Set.of("key", "expression"),
                            path + ".subreport.parameters", "REPORT_SUBREPORT_PROPS");
                    String parameterKey = str(parameter.get("key"));
                    if (parameterKey == null || !KEY.matcher(parameterKey).matches()
                            || !seen.add(parameterKey)) {
                        ctx.error("REPORT_SUBREPORT_PROPS",
                                path + ".subreport.parameters",
                                "Khoá tham số báo cáo con không hợp lệ hoặc bị trùng");
                    }
                    requireNestedExpression(ctx, parameter, "expression",
                            path + ".subreport.parameters", "REPORT_SUBREPORT_PROPS");
                }
            }
        }
    }

    private void validateMap(Ctx ctx, Map<String, Object> element, String path) {
        Map<String, Object> mapProps = requireProps(ctx, element, "map", path,
                "REPORT_MAP_PROPS");
        if (mapProps == null) {
            return;
        }
        checkUnknownKeys(ctx, mapProps,
                Set.of("latitudeField", "longitudeField", "labelField",
                        "regionField", "valueField", "aggregation"),
                path + ".map", "REPORT_MAP_PROPS");
        if (mapProps.get("regionField") != null) {
            if (!ctx.fields.contains(str(mapProps.get("regionField")))) {
                ctx.error("REPORT_MAP_FIELDS", path + ".map.regionField",
                        "Trường vùng của bản đồ không tồn tại");
            }
            if (mapProps.get("valueField") != null
                    && !ctx.fields.contains(
                            str(mapProps.get("valueField")))) {
                ctx.error("REPORT_MAP_FIELDS", path + ".map.valueField",
                        "Trường giá trị của bản đồ không tồn tại");
            } else if (mapProps.get("valueField") != null
                    && !"COUNT".equals(str(mapProps.get("aggregation")))
                    && !Set.of("NUMBER", "MONEY").contains(
                            ctx.fieldTypes.get(
                                    str(mapProps.get("valueField"))))) {
                ctx.error("REPORT_MAP_FIELDS", path + ".map.valueField",
                        "Trường giá trị của bản đồ vùng phải là số hoặc tiền");
            }
            String aggregation = str(mapProps.get("aggregation"));
            if (aggregation != null && !"SUM".equals(aggregation)
                    && !"COUNT".equals(aggregation)) {
                ctx.error("REPORT_MAP_AGGREGATION",
                        path + ".map.aggregation",
                        "Bản đồ vùng chỉ tổng hợp SUM hoặc COUNT");
            }
            return;
        }
        for (String coordinate : List.of("latitudeField", "longitudeField")) {
            String field = str(mapProps.get(coordinate));
            if (!ctx.fields.contains(field)) {
                ctx.error("REPORT_MAP_PROPS", path + ".map." + coordinate,
                        "Trường toạ độ của bản đồ không tồn tại");
            } else if (!Set.of("NUMBER", "MONEY").contains(
                    ctx.fieldTypes.get(field))) {
                // Record decimal fields arrive as MONEY; a
                // coordinate is numeric either way.
                ctx.error("REPORT_MAP_PROPS", path + ".map." + coordinate,
                        "Trường toạ độ của bản đồ phải là số");
            }
        }
        if (mapProps.get("labelField") != null
                && !ctx.fields.contains(str(mapProps.get("labelField")))) {
            ctx.error("REPORT_MAP_PROPS", path + ".map.labelField",
                    "Trường nhãn của bản đồ không tồn tại");
        }
        if (str(mapProps.get("latitudeField")) != null
                && str(mapProps.get("latitudeField"))
                        .equals(str(mapProps.get("longitudeField")))) {
            ctx.error("REPORT_MAP_PROPS", path + ".map",
                    "Vĩ độ và kinh độ phải khác nhau");
        }
    }

    private void validateHyperlink(Ctx ctx, Map<String, Object> element, String path) {
        String text = str(element.get("text"));
        if (text == null || text.isEmpty()
                || text.length() > ReportLimits.MAX_LABEL_CHARS) {
            ctx.error("REPORT_HYPERLINK_PROPS", path + ".text",
                    "Liên kết phải khai chữ hiển thị tối đa 200 ký tự");
        }
        Map<String, Object> hyperlink = requireProps(ctx, element, "hyperlink", path,
                "REPORT_HYPERLINK_PROPS");
        if (hyperlink == null) {
            return;
        }
        checkUnknownKeys(ctx, hyperlink, Set.of("url", "anchor"),
                path + ".hyperlink", "REPORT_HYPERLINK_PROPS");
        String anchor = str(hyperlink.get("anchor"));
        String url = str(hyperlink.get("url"));
        if ((anchor == null) == (url == null)) {
            ctx.error("REPORT_HYPERLINK_PROPS", path + ".hyperlink",
                    "Liên kết khai đúng một đích: URL ngoài hoặc mốc nội bộ");
            return;
        }
        if (anchor != null) {
            if (!ReportHyperlinkPolicy.isAnchorKey(anchor)) {
                ctx.error("REPORT_HYPERLINK_ANCHOR",
                        path + ".hyperlink.anchor",
                        "Mốc nội bộ phải là khoá chữ/số/gạch, tối đa 64 ký tự");
            } else {
                ctx.hyperlinkAnchors.put(anchor,
                        path + ".hyperlink.anchor");
            }
            return;
        }
        if (ReportHyperlinkPolicy.urlIssue(url) != null) {
            ctx.error("REPORT_HYPERLINK_URL", path + ".hyperlink.url",
                    "Liên kết chỉ nhận địa chỉ http://, https:// hoặc mailto: cố định, không chứa thông tin đăng nhập");
        }
    }

    /** PARITY28-E bookmark: PDF outline + internal anchor target.
     *  Anchor is a plain key (never a URL/path), label is printed
     *  outline text capped like TOC entries, level 1-3. */
    private void validateBookmark(Ctx ctx, Map<String, Object> element,
                                  String path) {
        Map<String, Object> bookmark = map(element.get("bookmark"));
        if (bookmark == null) {
            ctx.error("REPORT_BOOKMARK_PROPS", path + ".bookmark",
                    "Mốc mục lục phải là đối tượng anchor/label/level");
            return;
        }
        checkUnknownKeys(ctx, bookmark, Set.of("anchor", "label", "level"),
                path + ".bookmark", "REPORT_BOOKMARK_PROPS");
        String anchor = str(bookmark.get("anchor"));
        if (!ReportHyperlinkPolicy.isAnchorKey(anchor)) {
            ctx.error("REPORT_BOOKMARK_ANCHOR", path + ".bookmark.anchor",
                    "Mốc nội bộ phải là khoá chữ/số/gạch, tối đa 64 ký tự");
        } else {
            ctx.bookmarkAnchors.add(anchor);
        }
        String label = str(bookmark.get("label"));
        if (label == null || label.isBlank()
                || label.length() > ReportLimits.MAX_LABEL_CHARS) {
            ctx.error("REPORT_BOOKMARK_LABEL", path + ".bookmark.label",
                    "Nhãn mục lục tối đa 200 ký tự");
        }
        Object level = bookmark.get("level");
        if (level != null && (!(level instanceof Number n)
                || n.intValue() < 1 || n.intValue() > 3
                || n.doubleValue() != n.intValue())) {
            ctx.error("REPORT_BOOKMARK_LEVEL", path + ".bookmark.level",
                    "Cấp mục lục từ 1 đến 3");
        }
    }


    private Map<String, Object> requireProps(Ctx ctx, Map<String, Object> element,
                                             String prop, String path, String code) {
        Map<String, Object> props = map(element.get(prop));
        if (props == null) {
            ctx.error(code, path + "." + prop,
                    "Phần tử phải khai thuộc tính " + prop);
        }
        return props;
    }

    private void checkUnknownKeys(Ctx ctx, Map<String, Object> props,
                                  Set<String> allowed, String path, String code) {
        for (String prop : props.keySet()) {
            if (!allowed.contains(prop)) {
                ctx.error(code, path + "." + prop,
                        "Thuộc tính không thuộc danh sách cho phép");
            }
        }
    }

    private void requireExpression(Ctx ctx, Map<String, Object> element, String prop,
                                   String path, String code, String message) {
        if (map(element.get(prop)) == null) {
            ctx.error(code, path + "." + prop, message);
        }
    }

    private void requireNestedExpression(Ctx ctx, Map<String, Object> props,
                                         String prop, String path, String code) {
        Map<String, Object> expression = map(props.get(prop));
        if (expression == null) {
            ctx.error(code, path + "." + prop, "Phải khai biểu thức " + prop);
            return;
        }
        validateExpression(ctx, expression, path + "." + prop, false, false, 0);
    }

    /** Null-safe membership for immutable allowlist sets. */
    private static boolean in(Set<String> allowed, String value) {
        return value != null && allowed.contains(value);
    }

    private static List<?> rawList(Object value) {
        return value instanceof List<?> raw ? raw : null;
    }


    private void validateExpression(Ctx ctx, Map<String, Object> expr, String path,
                                    boolean aggregateScope, boolean insideAggregate, int depth) {
        validateExpression(ctx, expr, path, aggregateScope,
                insideAggregate, depth, false);
    }

    /**
     * @param aggregateScope true inside a variable or table footer, the only
     *                       places aggregate functions may appear
     * @param insideAggregate true when already under an aggregate function
     * @param countIfScope true only in a band/element printWhen, the only
     *                       place COUNTIF(condition) over the whole
     *                       dataset may appear (F-C6-AGG-PRINTWHEN)
     */
    private void validateExpression(Ctx ctx, Map<String, Object> expr, String path,
                                    boolean aggregateScope, boolean insideAggregate, int depth,
                                    boolean countIfScope) {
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
                            "Giá trị cố định tối đa 500 ký tự");
                }
                if (value instanceof Number number) {
                    // Same bounds as parameters: an unbounded literal
                    // (1E+1000000) is a format/arithmetic bomb.
                    try {
                        java.math.BigDecimal decimal =
                                new java.math.BigDecimal(number.toString());
                        if (decimal.precision() > 38
                                || decimal.scale() > 20
                                || decimal.scale() < -20) {
                            ctx.error("REPORT_EXPRESSION_LITERAL", path,
                                    "Giá trị số cố định vượt giới hạn");
                        }
                    } catch (NumberFormatException e) {
                        ctx.error("REPORT_EXPRESSION_LITERAL", path,
                                "Giá trị số cố định không hợp lệ");
                    }
                }
            }
            case "FIELD" -> requireRef(ctx, ctx.fields, expr, path, "Trường dữ liệu không tồn tại");
            case "PARAMETER" -> requireRef(ctx, ctx.parameters, expr, path,
                    "Tham số không tồn tại");
            case "VARIABLE" -> requireRef(ctx, ctx.variables, expr, path,
                    "Biến không tồn tại");
            case "FUNCTION" -> {
                String function = str(expr.get("function"));
                if (!in(FUNCTIONS, function)) {
                    ctx.error("REPORT_EXPRESSION_FUNCTION", path,
                            "Hàm không thuộc danh sách cho phép");
                }
                boolean aggregate = in(AGGREGATES, function);
                boolean countIf = "COUNTIF".equals(function);
                if (aggregate && !aggregateScope) {
                    ctx.error("REPORT_EXPRESSION_AGGREGATE_SCOPE", path,
                            "Hàm tổng hợp chỉ dùng trong biến hoặc chân bảng");
                }
                if (aggregate && insideAggregate) {
                    ctx.error("REPORT_EXPRESSION_AGGREGATE_NESTED", path,
                            "Không lồng hàm tổng hợp trong hàm tổng hợp");
                }
                if (countIf && (!countIfScope || insideAggregate)) {
                    ctx.error("REPORT_EXPRESSION_AGGREGATE_SCOPE", path,
                            "COUNTIF chỉ dùng trong điều kiện hiện "
                                    + "(printWhen) của dải hoặc phần tử, "
                                    + "không lồng trong hàm tổng hợp");
                }
                List<Map<String, Object>> fnArgs = list(expr.get("args"));
                boolean arityOk = switch (function == null ? ""
                        : function) {
                    case "SUM", "COUNT", "AVERAGE", "MIN", "MAX",
                            "DISTINCT_COUNT", "STDDEV", "VARIANCE",
                            "ABS",
                            "FORMAT_DATE", "FORMAT_NUMBER", "AMOUNT_WORDS_VI",
                            "UPPER", "LOWER", "TRIM", "LENGTH",
                            "YEAR", "MONTH", "DAY", "FLOOR", "CEIL",
                            "IS_NULL", "COUNTIF" ->
                            fnArgs.size() == 1;
                    case "ROUND" -> fnArgs.size() == 1
                            || fnArgs.size() == 2;
                    case "MOD" -> fnArgs.size() == 2;
                    case "COALESCE", "CONCAT" -> fnArgs.size() >= 2
                            && fnArgs.size() <= 10;
                    default -> true;
                };
                if (in(FUNCTIONS, function) && !arityOk) {
                    ctx.error("REPORT_EXPRESSION_ARITY", path,
                            "Số đối số của hàm không đúng");
                }
                if (countIf && fnArgs.size() == 1) {
                    String condType = expressionType(ctx, fnArgs.get(0), 0);
                    if (condType != null && !"BOOLEAN".equals(condType)) {
                        ctx.error("REPORT_EXPRESSION_TYPE", path,
                                "COUNTIF cần điều kiện đúng/sai theo dòng "
                                        + "(đang gắn kiểu " + condType + ")");
                    }
                }
                for (Map<String, Object> arg : fnArgs) {
                    // COUNTIF's argument is a row-level condition:
                    // no aggregate and no nested COUNTIF inside it.
                    validateExpression(ctx, arg, path,
                            countIf ? false : aggregateScope,
                            insideAggregate || aggregate || countIf,
                            depth + 1, false);
                }
            }
            case "BINARY" -> {
                if (!in(OPERATORS, str(expr.get("operator")))) {
                    ctx.error("REPORT_EXPRESSION_OPERATOR", path,
                            "Toán tử không thuộc danh sách cho phép");
                }
                List<Map<String, Object>> args = list(expr.get("args"));
                boolean unary = "NOT".equals(str(expr.get("operator")));
                if (args.size() != (unary ? 1 : 2)) {
                    ctx.error("REPORT_EXPRESSION_ARITY", path, "Số đối số của toán tử không đúng");
                }
                for (Map<String, Object> arg : args) {
                    validateExpression(ctx, arg, path, aggregateScope, insideAggregate, depth + 1, countIfScope);
                }
            }
            case "CONDITIONAL" -> {
                List<Map<String, Object>> args = list(expr.get("args"));
                if (args.size() != 3) {
                    ctx.error("REPORT_EXPRESSION_ARITY", path,
                            "Biểu thức điều kiện cần đúng 3 phần: điều kiện, đúng, sai");
                }
                for (Map<String, Object> arg : args) {
                    validateExpression(ctx, arg, path, aggregateScope, insideAggregate, depth + 1, countIfScope);
                }
            }
            default -> ctx.error("REPORT_EXPRESSION_KIND", path,
                    "Loại biểu thức không thuộc danh sách cho phép");
        }
    }


    /**
     * Static type of an expression when it can be known at design
     * time, else null (unknown never blocks: runtime data may still
     * be right). Retest 2026-12-25: chart/gauge/sparkline/matrix
     * bound to a STRING/BOOLEAN/DATE field passed validation and
     * crashed the fill with a raw ClassCastException; checkbox and
     * date-time bindings silently printed the wrong state/blank.
     */
    private String expressionType(Ctx ctx, Map<String, Object> expr,
                                  int depth) {
        if (expr == null || depth > 8) {
            return null;
        }
        String kind = str(expr.get("kind"));
        switch (kind == null ? "" : kind) {
            case "FIELD" -> {
                return ctx.fieldTypes.get(str(expr.get("ref")));
            }
            case "PARAMETER" -> {
                return ctx.parameterTypes.get(str(expr.get("ref")));
            }
            case "VARIABLE" -> {
                Map<String, Object> variable =
                        ctx.variableDefs.get(str(expr.get("ref")));
                if (variable == null) {
                    return null;
                }
                String calculation = str(variable.get("calculation"));
                if (calculation != null && !"NONE".equals(calculation)) {
                    return "COUNT".equals(calculation)
                            || !"MIN".equals(calculation)
                                    && !"MAX".equals(calculation)
                            ? "NUMBER"
                            : expressionType(ctx,
                                    map(variable.get("expression")),
                                    depth + 1);
                }
                return expressionType(ctx,
                        map(variable.get("expression")), depth + 1);
            }
            case "LITERAL" -> {
                Object value = expr.get("value");
                if (value instanceof Number) {
                    return "NUMBER";
                }
                if (value instanceof Boolean) {
                    return "BOOLEAN";
                }
                if (value instanceof String) {
                    return "STRING";
                }
                return null;
            }
            case "FUNCTION" -> {
                String function = str(expr.get("function"));
                List<Map<String, Object>> args = list(expr.get("args"));
                return switch (function == null ? "" : function) {
                    case "SUM", "COUNT", "COUNTIF", "AVERAGE", "DISTINCT_COUNT",
                            "STDDEV", "VARIANCE", "ROUND", "ABS",
                            "LENGTH", "YEAR", "MONTH", "DAY",
                            "FLOOR", "CEIL", "MOD" ->
                            "NUMBER";
                    case "MIN", "MAX" -> args.isEmpty() ? null
                            : expressionType(ctx, args.get(0), depth + 1);
                    case "FORMAT_DATE", "FORMAT_NUMBER", "AMOUNT_WORDS_VI",
                            "CONCAT", "UPPER", "LOWER", "TRIM" -> "STRING";
                    case "IS_NULL" -> "BOOLEAN";
                    case "COALESCE" -> {
                        String type = null;
                        for (Map<String, Object> arg : args) {
                            String argType = expressionType(ctx, arg,
                                    depth + 1);
                            if (argType != null) {
                                if (type == null) {
                                    type = argType;
                                } else if (!type.equals(argType)) {
                                    yield null;
                                }
                            }
                        }
                        yield type;
                    }
                    default -> null;
                };
            }
            case "BINARY" -> {
                String operator = str(expr.get("operator"));
                return switch (operator == null ? "" : operator) {
                    case "ADD", "SUBTRACT", "MULTIPLY", "DIVIDE" ->
                            "NUMBER";
                    case "EQ", "NE", "GT", "GTE", "LT", "LTE", "AND",
                            "OR", "NOT" -> "BOOLEAN";
                    default -> null;
                };
            }
            case "CONDITIONAL" -> {
                List<Map<String, Object>> args = list(expr.get("args"));
                if (args.size() != 3) {
                    return null;
                }
                String thenType = expressionType(ctx, args.get(1),
                        depth + 1);
                String elseType = expressionType(ctx, args.get(2),
                        depth + 1);
                return thenType != null && thenType.equals(elseType)
                        ? thenType : null;
            }
            default -> {
                return null;
            }
        }
    }

    private void checkExpressionType(Ctx ctx, Map<String, Object> expr,
                                     String path, String code,
                                     Set<String> allowed, String message) {
        String type = expressionType(ctx, expr, 0);
        if (type != null && !allowed.contains(type)) {
            ctx.error(code, path, message + " (đang gắn kiểu " + type + ")");
        }
    }

    /** FIELD format family must match the bound value type: a date
     * pattern on money printed blank, a number pattern on text was
     * silently ignored (retest 2026-12-25). */
    private void checkFormatType(Ctx ctx, Map<String, Object> element,
                                 String path) {
        String format = str(element.get("format"));
        if (format == null) {
            return;
        }
        if (isAllowedNumberFormat(format)) {
            checkExpressionType(ctx, map(element.get("expression")),
                    path + ".expression", "REPORT_FORMAT",
                    Set.of("NUMBER", "MONEY"),
                    "Định dạng số chỉ dùng cho biểu thức số");
        } else if (isAllowedDateFormat(format)) {
            checkExpressionType(ctx, map(element.get("expression")),
                    path + ".expression", "REPORT_FORMAT",
                    Set.of("DATE", "DATETIME"),
                    "Định dạng ngày chỉ dùng cho biểu thức ngày/giờ");
        }
    }

    /** 12 digits (check digit computed at render) or 13 verified. */
    private static boolean validEan13(String text) {
        return validGs1Digits(text, 12, 1);
    }

    /** GS1 payload (check computed) or payload+check (verified). */
    private static boolean validGs1Digits(String text, int payload,
                                          int firstWeight) {
        if (!text.matches("\\d{" + payload + "," + (payload + 1) + "}")) {
            return false;
        }
        if (text.length() == payload) {
            return true;
        }
        int sum = 0;
        for (int i = 0; i < payload; i++) {
            int weight = i % 2 == 0 ? firstWeight : 4 - firstWeight;
            sum += (text.charAt(i) - '0') * weight;
        }
        return (10 - sum % 10) % 10 == text.charAt(payload) - '0';
    }

    /** UPC-E: [0|1] + 6 digits (+ optional verified check digit). */
    private static boolean validUpcE(String text) {
        if (!text.matches("[01]\\d{6,7}")) {
            return false;
        }
        if (text.length() == 7) {
            return true;
        }
        try {
            ReportBarcodeRenderer.normaliseUpcE(text);
            return true;
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    private void requireRef(Ctx ctx, Set<String> known, Map<String, Object> expr,
                            String path, String message) {
        if (!known.contains(str(expr.get("ref")))) {
            ctx.error("REPORT_EXPRESSION_REF", path, message);
        }
    }

    private void collectKeys(Ctx ctx, List<Map<String, Object>> items, String path,
                             Set<String> into) {
        for (Map<String, Object> item : items) {
            String key = str(item.get("key"));
            if (key == null || !KEY.matcher(key).matches()) {
                ctx.error("REPORT_KEY", path, "Khoá không hợp lệ");
            } else if (!into.add(key)) {
                ctx.error("REPORT_KEY_DUPLICATE", path, "Khoá bị trùng");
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
