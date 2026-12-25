package com.example.spike.report.dynamicreports;

import static ch.unibas.medizin.dynamicreports.report.builder.DynamicReports.cmp;
import static ch.unibas.medizin.dynamicreports.report.builder.DynamicReports.col;
import static ch.unibas.medizin.dynamicreports.report.builder.DynamicReports.ctab;
import static ch.unibas.medizin.dynamicreports.report.builder.DynamicReports.grp;
import static ch.unibas.medizin.dynamicreports.report.builder.DynamicReports.report;
import static ch.unibas.medizin.dynamicreports.report.builder.DynamicReports.sbt;
import static ch.unibas.medizin.dynamicreports.report.builder.DynamicReports.stl;
import static ch.unibas.medizin.dynamicreports.report.builder.DynamicReports.type;

import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;

import ch.unibas.medizin.dynamicreports.jasper.builder.JasperReportBuilder;
import ch.unibas.medizin.dynamicreports.report.builder.column.TextColumnBuilder;
import ch.unibas.medizin.dynamicreports.report.builder.crosstab.CrosstabBuilder;
import ch.unibas.medizin.dynamicreports.report.builder.group.ColumnGroupBuilder;
import ch.unibas.medizin.dynamicreports.report.builder.style.StyleBuilder;
import ch.unibas.medizin.dynamicreports.report.builder.subtotal.SubtotalBuilder;
import ch.unibas.medizin.dynamicreports.report.constant.Calculation;
import ch.unibas.medizin.dynamicreports.report.constant.HorizontalTextAlignment;
import ch.unibas.medizin.dynamicreports.report.constant.PageOrientation;
import ch.unibas.medizin.dynamicreports.report.constant.PageType;
import ch.unibas.medizin.dynamicreports.report.constant.WhenNoDataType;
import ch.unibas.medizin.dynamicreports.report.datasource.DRDataSource;
import net.sf.jasperreports.engine.JRException;
import net.sf.jasperreports.engine.JRParameter;
import net.sf.jasperreports.engine.JasperPrint;
import net.sf.jasperreports.engine.export.ooxml.JRDocxExporter;
import net.sf.jasperreports.engine.export.ooxml.JRXlsxExporter;
import net.sf.jasperreports.export.SimpleDocxReportConfiguration;
import net.sf.jasperreports.export.SimpleExporterInput;
import net.sf.jasperreports.export.SimpleOutputStreamExporterOutput;
import net.sf.jasperreports.export.SimpleXlsxReportConfiguration;
import net.sf.jasperreports.governors.MaxPagesGovernor;
import net.sf.jasperreports.governors.TimeoutGovernor;
import net.sf.jasperreports.pdf.JRPdfExporter;
import net.sf.jasperreports.pdf.SimplePdfExporterConfiguration;

/**
 * Narrow spike adapter from an already-authorised canonical table spec to
 * DynamicReports. It deliberately has no SQL, URL, expression, scriptlet,
 * class-name or template input: callers pass typed columns plus rows that
 * the server resolved under tenant/RBAC/ABAC. Extra row fields are
 * projected away before DynamicReports sees them; masked fields fail
 * closed instead of rendering a placeholder value.
 */
public final class DynamicReportsTableAdapter {

    public enum Format { PDF, XLSX, DOCX }

    public enum ColumnType { STRING, INTEGER, DECIMAL, MONEY, DATE, BOOLEAN }

    public record ColumnSpec(String key, String label, ColumnType type,
                             int width) {
    }

    public record GroupSpec(String fieldKey,
                            List<String> subtotalFieldKeys) {
        public GroupSpec {
            subtotalFieldKeys = subtotalFieldKeys == null
                    ? List.of() : List.copyOf(subtotalFieldKeys);
        }
    }

    public record CrosstabSpec(String rowFieldKey, String columnFieldKey,
                               String measureFieldKey) {
    }

    public record TableSpec(String title, List<ColumnSpec> columns,
                            List<GroupSpec> groups,
                            List<String> grandTotalFieldKeys,
                            CrosstabSpec crosstab) {
        public TableSpec {
            columns = columns == null ? List.of() : List.copyOf(columns);
            groups = groups == null ? List.of() : List.copyOf(groups);
            grandTotalFieldKeys = grandTotalFieldKeys == null
                    ? List.of() : List.copyOf(grandTotalFieldKeys);
        }

        public static TableSpec table(String title,
                                      List<ColumnSpec> columns,
                                      List<GroupSpec> groups,
                                      List<String> grandTotalFieldKeys) {
            return new TableSpec(title, columns, groups,
                    grandTotalFieldKeys, null);
        }

        public static TableSpec crosstab(String title,
                                         List<ColumnSpec> columns,
                                         CrosstabSpec crosstab) {
            return new TableSpec(title, columns, List.of(), List.of(),
                    crosstab);
        }
    }

    /** Rows already authorised by the server data layer. */
    public record AuthorizedRows(List<Map<String, Object>> rows,
                                 Set<String> visibleFieldKeys,
                                 Set<String> maskedFieldKeys) {
        public AuthorizedRows {
            rows = rows == null ? List.of() : List.copyOf(rows);
            visibleFieldKeys = visibleFieldKeys == null
                    ? Set.of() : Set.copyOf(visibleFieldKeys);
            maskedFieldKeys = maskedFieldKeys == null
                    ? Set.of() : Set.copyOf(maskedFieldKeys);
        }
    }

    public static final int MAX_ROWS = 10_000;
    public static final int MAX_COLUMNS = 50;
    public static final int MAX_GROUPS = 2;
    private static final int MAX_OUTPUT_BYTES = 20 * 1024 * 1024;
    private static final Pattern FIELD_KEY =
            Pattern.compile("[A-Za-z][A-Za-z0-9_]{0,63}");
    private static final Locale LOCALE = Locale.forLanguageTag("vi-VN");
    private static final ZoneId ZONE = ZoneId.of("Asia/Ho_Chi_Minh");

    public byte[] render(TableSpec spec, AuthorizedRows authorized,
                         Format format) throws JRException {
        Objects.requireNonNull(spec, "spec");
        Objects.requireNonNull(authorized, "authorized");
        Objects.requireNonNull(format, "format");
        Validated validated = validate(spec, authorized);
        List<Map<String, Object>> rows = projectAndSort(spec, authorized,
                validated, format == Format.XLSX);

        JasperReportBuilder builder = report()
                .setLocale(LOCALE)
                .setPageFormat(PageType.A4,
                        validated.totalWidth() > 520
                                ? PageOrientation.LANDSCAPE
                                : PageOrientation.PORTRAIT)
                .setIgnorePagination(format == Format.XLSX)
                .setWhenNoDataType(
                        WhenNoDataType.ALL_SECTIONS_NO_DETAIL)
                .setParameter(JRParameter.REPORT_LOCALE, LOCALE)
                .setParameter(JRParameter.REPORT_TIME_ZONE,
                        java.util.TimeZone.getTimeZone(ZONE))
                .title(cmp.text(spec.title()).setStyle(titleStyle()))
                .pageFooter(cmp.pageXofY().setStyle(baseStyle()))
                .setColumnTitleStyle(headerStyle())
                .setColumnStyle(baseStyle())
                .setGroupStyle(groupStyle())
                .setSubtotalStyle(subtotalStyle());

        if (spec.crosstab() != null) {
            builder.summary(crosstab(spec, validated));
        } else {
            builder.columns(validated.columns().values()
                    .toArray(new TextColumnBuilder<?>[0]));
            if (!validated.groups().isEmpty()) {
                builder.groupBy(validated.groups()
                        .toArray(new ColumnGroupBuilder[0]));
                for (int i = 0; i < spec.groups().size(); i++) {
                    List<SubtotalBuilder<?, ?>> subtotals = subtotals(
                            spec.groups().get(i).subtotalFieldKeys(),
                            validated);
                    if (!subtotals.isEmpty()) {
                        builder.subtotalsAtGroupFooter(
                                validated.groups().get(i),
                                subtotals.toArray(
                                        new SubtotalBuilder<?, ?>[0]));
                    }
                }
            }
            List<SubtotalBuilder<?, ?>> grand = subtotals(
                    spec.grandTotalFieldKeys(), validated);
            if (!grand.isEmpty()) {
                builder.subtotalsAtSummary(
                        grand.toArray(new SubtotalBuilder<?, ?>[0]));
            }
        }

        builder.setDataSource(dataSource(validated.fieldKeys(), rows));
        JasperPrint print;
        try {
            print = builder.toJasperPrint();
        } catch (ch.unibas.medizin.dynamicreports.report.exception
                .DRException e) {
            throw new JRException("DynamicReports render failed", e);
        }
        byte[] output = export(print, spec.title(), format);
        if (output.length > MAX_OUTPUT_BYTES) {
            throw new IllegalStateException(
                    "Báo cáo vượt giới hạn kích thước xuất");
        }
        return output;
    }

    private record Validated(Map<String, ColumnSpec> specs,
                             Map<String, TextColumnBuilder<?>> columns,
                             List<ColumnGroupBuilder> groups,
                             List<String> fieldKeys, int totalWidth) {
    }

    private Validated validate(TableSpec spec, AuthorizedRows authorized) {
        if (spec.title() == null || spec.title().isBlank()
                || spec.title().length() > 200) {
            throw new IllegalArgumentException("Tiêu đề báo cáo không hợp lệ");
        }
        if (spec.columns().isEmpty()
                || spec.columns().size() > MAX_COLUMNS) {
            throw new IllegalArgumentException("Số cột báo cáo không hợp lệ");
        }
        if (spec.groups().size() > MAX_GROUPS) {
            throw new IllegalArgumentException("Tối đa hai cấp nhóm");
        }
        if (authorized.rows().size() > MAX_ROWS) {
            throw new IllegalArgumentException(
                    "Báo cáo vượt trần " + MAX_ROWS + " dòng");
        }
        if (spec.crosstab() != null && !spec.groups().isEmpty()) {
            throw new IllegalArgumentException(
                    "Crosstab spike không kết hợp group detail");
        }

        Map<String, ColumnSpec> specs = new LinkedHashMap<>();
        Map<String, TextColumnBuilder<?>> columns = new LinkedHashMap<>();
        int totalWidth = 0;
        for (ColumnSpec column : spec.columns()) {
            validateField(column.key(), authorized);
            if (specs.putIfAbsent(column.key(), column) != null) {
                throw new IllegalArgumentException(
                        "Trùng trường báo cáo: " + column.key());
            }
            if (column.label() == null || column.label().isBlank()
                    || column.label().length() > 120
                    || column.type() == null
                    || column.width() < 30 || column.width() > 300) {
                throw new IllegalArgumentException(
                        "Cột báo cáo không hợp lệ: " + column.key());
            }
            totalWidth += column.width();
            columns.put(column.key(), column(column));
        }

        List<ColumnGroupBuilder> groups = new ArrayList<>();
        Set<String> grouped = new LinkedHashSet<>();
        for (GroupSpec group : spec.groups()) {
            requireColumn(group.fieldKey(), specs, authorized);
            if (!grouped.add(group.fieldKey())) {
                throw new IllegalArgumentException(
                        "Trùng trường nhóm: " + group.fieldKey());
            }
            for (String subtotal : group.subtotalFieldKeys()) {
                requireNumeric(subtotal, specs, authorized);
            }
            groups.add(grp.group(columns.get(group.fieldKey())));
        }
        for (String grand : spec.grandTotalFieldKeys()) {
            requireNumeric(grand, specs, authorized);
        }
        if (spec.crosstab() != null) {
            requireColumn(spec.crosstab().rowFieldKey(), specs, authorized);
            requireColumn(spec.crosstab().columnFieldKey(), specs,
                    authorized);
            requireNumeric(spec.crosstab().measureFieldKey(), specs,
                    authorized);
            if (specs.get(spec.crosstab().rowFieldKey()).type()
                    != ColumnType.STRING
                    || specs.get(spec.crosstab().columnFieldKey()).type()
                    != ColumnType.STRING) {
                throw new IllegalArgumentException(
                        "Crosstab spike chỉ nhận trục chữ");
            }
        }
        return new Validated(specs, columns, groups,
                List.copyOf(specs.keySet()), totalWidth);
    }

    private void validateField(String key, AuthorizedRows authorized) {
        if (key == null || !FIELD_KEY.matcher(key).matches()) {
            throw new IllegalArgumentException(
                    "Tên trường không hợp lệ: " + key);
        }
        if (authorized.maskedFieldKeys().contains(key)) {
            throw new SecurityException(
                    "Trường bị che không được render: " + key);
        }
        if (!authorized.visibleFieldKeys().contains(key)) {
            throw new SecurityException(
                    "Trường ngoài phạm vi quyền: " + key);
        }
    }

    private void requireColumn(String key, Map<String, ColumnSpec> specs,
                               AuthorizedRows authorized) {
        validateField(key, authorized);
        if (!specs.containsKey(key)) {
            throw new IllegalArgumentException(
                    "Trường chưa khai trong cột: " + key);
        }
    }

    private void requireNumeric(String key, Map<String, ColumnSpec> specs,
                                AuthorizedRows authorized) {
        requireColumn(key, specs, authorized);
        ColumnType type = specs.get(key).type();
        if (type != ColumnType.INTEGER && type != ColumnType.DECIMAL
                && type != ColumnType.MONEY) {
            throw new IllegalArgumentException(
                    "Trường tổng phải là số: " + key);
        }
    }

    private TextColumnBuilder<?> column(ColumnSpec spec) {
        TextColumnBuilder<?> column = switch (spec.type()) {
            case STRING -> col.column(spec.label(), spec.key(),
                    type.stringType());
            case INTEGER -> col.column(spec.label(), spec.key(),
                    type.integerType());
            case DECIMAL, MONEY -> col.column(spec.label(), spec.key(),
                    type.bigDecimalType());
            case DATE -> col.column(spec.label(), spec.key(),
                    type.dateType());
            case BOOLEAN -> col.column(spec.label(), spec.key(),
                    type.booleanType());
        };
        column.setWidth(spec.width());
        column.setStyle(baseStyle());
        column.setTitleStyle(headerStyle());
        switch (spec.type()) {
            case INTEGER -> {
                column.setPattern("#,##0");
                column.setHorizontalTextAlignment(
                        HorizontalTextAlignment.RIGHT);
            }
            case DECIMAL -> {
                column.setPattern("#,##0.00");
                column.setHorizontalTextAlignment(
                        HorizontalTextAlignment.RIGHT);
            }
            case MONEY -> {
                column.setPattern("#,##0 \"₫\"");
                column.setHorizontalTextAlignment(
                        HorizontalTextAlignment.RIGHT);
            }
            case DATE -> column.setPattern("dd/MM/yyyy");
            case BOOLEAN -> column.setHorizontalTextAlignment(
                    HorizontalTextAlignment.CENTER);
            case STRING -> {
                // Left aligned by default.
            }
        }
        return column;
    }

    private List<SubtotalBuilder<?, ?>> subtotals(List<String> keys,
                                                  Validated validated) {
        List<SubtotalBuilder<?, ?>> result = new ArrayList<>();
        for (String key : keys) {
            @SuppressWarnings("unchecked")
            TextColumnBuilder<? extends Number> numericColumn =
                    (TextColumnBuilder<? extends Number>) validated
                            .columns().get(key);
            SubtotalBuilder<?, ?> subtotal = sbt.sum(numericColumn);
            subtotal.setStyle(subtotalStyle());
            result.add(subtotal);
        }
        return result;
    }

    private CrosstabBuilder crosstab(TableSpec spec, Validated validated) {
        CrosstabSpec crosstab = spec.crosstab();
        ColumnSpec row = validated.specs().get(crosstab.rowFieldKey());
        ColumnSpec column = validated.specs()
                .get(crosstab.columnFieldKey());
        ColumnSpec measure = validated.specs()
                .get(crosstab.measureFieldKey());
        return ctab.crosstab()
                .headerCell(cmp.text(row.label() + " / " + column.label())
                        .setStyle(headerStyle()))
                .setCellWidth(Math.max(90, measure.width()))
                .setCellHeight(18)
                .rowGroups(ctab.rowGroup(row.key(), String.class)
                        .setTotalHeader("Tổng " + row.label())
                        .setHeaderStyle(headerStyle()))
                .columnGroups(ctab.columnGroup(column.key(), String.class)
                        .setTotalHeader("Tổng")
                        .setHeaderStyle(headerStyle()))
                .measures(ctab.measure(measure.label(), measure.key(),
                                BigDecimal.class, Calculation.SUM)
                        .setStyle(baseStyle())
                        .setTitleStyle(headerStyle()));
    }

    private List<Map<String, Object>> projectAndSort(
            TableSpec spec, AuthorizedRows authorized,
            Validated validated, boolean spreadsheet) {
        List<Map<String, Object>> rows = new ArrayList<>();
        for (Map<String, Object> source : authorized.rows()) {
            Map<String, Object> row = new LinkedHashMap<>();
            for (ColumnSpec column : spec.columns()) {
                Object value = normalize(column, source.get(column.key()));
                if (spreadsheet) {
                    value = sanitizeSpreadsheetCell(value);
                }
                row.put(column.key(), value);
            }
            rows.add(row);
        }
        List<String> sortKeys = new ArrayList<>();
        for (GroupSpec group : spec.groups()) {
            sortKeys.add(group.fieldKey());
        }
        if (spec.crosstab() != null) {
            sortKeys.add(spec.crosstab().rowFieldKey());
            sortKeys.add(spec.crosstab().columnFieldKey());
        }
        if (!sortKeys.isEmpty()) {
            Comparator<Map<String, Object>> comparator = null;
            for (String key : sortKeys) {
                Comparator<Map<String, Object>> next = Comparator.comparing(
                        row -> String.valueOf(row.get(key)),
                        Comparator.nullsFirst(String::compareTo));
                comparator = comparator == null ? next
                        : comparator.thenComparing(next);
            }
            rows.sort(comparator);
        }
        return rows;
    }

    private Object normalize(ColumnSpec column, Object value) {
        if (value == null) {
            return null;
        }
        try {
            return switch (column.type()) {
                case STRING -> String.valueOf(value);
                case INTEGER -> value instanceof Number number
                        ? number.intValue()
                        : Integer.valueOf(String.valueOf(value).trim());
                case DECIMAL, MONEY -> value instanceof BigDecimal decimal
                        ? decimal
                        : new BigDecimal(String.valueOf(value).trim());
                case DATE -> toDate(value);
                case BOOLEAN -> value instanceof Boolean bool ? bool
                        : Boolean.valueOf(String.valueOf(value));
            };
        } catch (RuntimeException e) {
            throw new IllegalArgumentException(
                    "Giá trị không đúng kiểu trường " + column.key(), e);
        }
    }

    private Date toDate(Object value) {
        if (value instanceof Date date) {
            return date;
        }
        if (value instanceof LocalDate date) {
            return Date.from(date.atStartOfDay(ZONE).toInstant());
        }
        if (value instanceof LocalDateTime dateTime) {
            return Date.from(dateTime.atZone(ZONE).toInstant());
        }
        if (value instanceof Instant instant) {
            return Date.from(instant);
        }
        return Date.from(LocalDate.parse(String.valueOf(value).trim())
                .atStartOfDay(ZONE).toInstant());
    }

    /**
     * OWASP spreadsheet injection guard. Typed numbers stay numeric;
     * only text whose first meaningful character can start a formula is
     * neutralised for XLSX.
     */
    static Object sanitizeSpreadsheetCell(Object value) {
        if (!(value instanceof String text) || text.isEmpty()) {
            return value;
        }
        int i = 0;
        while (i < text.length()
                && " \t\r\n".indexOf(text.charAt(i)) >= 0) {
            i++;
        }
        if (i >= text.length()) {
            return value;
        }
        char first = text.charAt(i);
        if ("=+-@\uFF1D\uFF0B\uFF0D\uFF20".indexOf(first) >= 0) {
            return "'" + text;
        }
        return value;
    }

    private DRDataSource dataSource(List<String> fieldKeys,
                                    List<Map<String, Object>> rows) {
        DRDataSource dataSource = new DRDataSource(
                fieldKeys.toArray(new String[0]));
        for (Map<String, Object> row : rows) {
            Object[] values = fieldKeys.stream().map(row::get).toArray();
            dataSource.add(values);
        }
        return dataSource;
    }

    private byte[] export(JasperPrint print, String title, Format format)
            throws JRException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        switch (format) {
            case PDF -> {
                JRPdfExporter exporter = new JRPdfExporter();
                exporter.setExporterInput(new SimpleExporterInput(print));
                exporter.setExporterOutput(
                        new SimpleOutputStreamExporterOutput(out));
                SimplePdfExporterConfiguration config =
                        new SimplePdfExporterConfiguration();
                config.setMetadataTitle(title);
                exporter.setConfiguration(config);
                exporter.exportReport();
            }
            case XLSX -> {
                JRXlsxExporter exporter = new JRXlsxExporter();
                exporter.setExporterInput(new SimpleExporterInput(print));
                exporter.setExporterOutput(
                        new SimpleOutputStreamExporterOutput(out));
                SimpleXlsxReportConfiguration config =
                        new SimpleXlsxReportConfiguration();
                config.setOnePagePerSheet(false);
                config.setDetectCellType(true);
                config.setWhitePageBackground(false);
                config.setRemoveEmptySpaceBetweenRows(true);
                config.setRemoveEmptySpaceBetweenColumns(true);
                config.setIgnorePageMargins(true);
                config.setIgnoreGraphics(false);
                exporter.setConfiguration(config);
                exporter.exportReport();
            }
            case DOCX -> {
                JRDocxExporter exporter = new JRDocxExporter();
                exporter.setExporterInput(new SimpleExporterInput(print));
                exporter.setExporterOutput(
                        new SimpleOutputStreamExporterOutput(out));
                exporter.setConfiguration(
                        new SimpleDocxReportConfiguration());
                exporter.exportReport();
            }
        }
        return out.toByteArray();
    }

    private StyleBuilder baseStyle() {
        return stl.style().setFontName("DejaVu Sans").setFontSize(10);
    }

    private StyleBuilder titleStyle() {
        return stl.style(baseStyle()).bold().setFontSize(16)
                .setHorizontalTextAlignment(HorizontalTextAlignment.CENTER);
    }

    private StyleBuilder headerStyle() {
        return stl.style(baseStyle()).bold()
                .setHorizontalTextAlignment(HorizontalTextAlignment.CENTER)
                .setBackgroundColor(new java.awt.Color(226, 232, 240));
    }

    private StyleBuilder groupStyle() {
        return stl.style(baseStyle()).bold()
                .setBackgroundColor(new java.awt.Color(241, 245, 249));
    }

    private StyleBuilder subtotalStyle() {
        return stl.style(baseStyle()).bold()
                .setHorizontalTextAlignment(HorizontalTextAlignment.RIGHT);
    }

    // Referenced to make the intended governor contract explicit for a
    // production integration. DynamicReports owns fill in this spike, so
    // row/output caps above are enforced by the adapter; a production
    // path must apply the same Jasper governors as JasperReportRenderer
    // before fill rather than trusting this spike boundary.
    @SuppressWarnings("unused")
    private static final String[] GOVERNOR_PROPERTIES = {
            MaxPagesGovernor.PROPERTY_MAX_PAGES,
            TimeoutGovernor.PROPERTY_TIMEOUT
    };
}
