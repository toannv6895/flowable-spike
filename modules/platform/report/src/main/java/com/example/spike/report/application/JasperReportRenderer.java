package com.example.spike.report.application;

import java.io.ByteArrayOutputStream;
import java.util.jar.JarFile;
import java.util.ArrayList;
import java.nio.file.StandardCopyOption;
import java.nio.file.Path;
import java.nio.file.Files;
import java.io.InputStream;
import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TimeZone;

import com.example.spike.report.api.ReportValidationError;
import com.example.spike.report.domain.ElementImages;
import com.example.spike.report.domain.JasperDesignCompiler;
import com.example.spike.report.domain.ReportDefinitionValidator;
import com.example.spike.report.domain.ReportCountIf;
import com.example.spike.report.domain.ReportFinalTotals;
import com.example.spike.report.domain.ReportContentProfile;
import com.example.spike.report.domain.ReportFlowLayout;
import com.example.spike.report.domain.ReportGroupMerge;
import com.example.spike.report.domain.ReportExpressionEvaluator;
import com.example.spike.report.domain.DynamicJasperReportCompiler;
import com.example.spike.report.domain.ReportTableEngine;
import com.example.spike.report.domain.ReportTableSemantics;

import net.sf.jasperreports.engine.DefaultJasperReportsContext;
import net.sf.jasperreports.engine.JRException;
import net.sf.jasperreports.engine.JRParameter;
import net.sf.jasperreports.engine.JasperCompileManager;
import net.sf.jasperreports.engine.JasperFillManager;
import net.sf.jasperreports.engine.JasperPrint;
import net.sf.jasperreports.engine.JasperReport;
import net.sf.jasperreports.engine.JRPrintPage;
import net.sf.jasperreports.engine.JRLineBox;
import net.sf.jasperreports.engine.JRPrintElement;
import net.sf.jasperreports.engine.JRPrintFrame;
import net.sf.jasperreports.engine.JRPrintRectangle;
import net.sf.jasperreports.engine.JRPrintText;
import net.sf.jasperreports.engine.base.JRBasePrintElement;
import net.sf.jasperreports.engine.type.ModeEnum;
import net.sf.jasperreports.engine.JREmptyDataSource;
import net.sf.jasperreports.engine.data.JRMapCollectionDataSource;
import net.sf.jasperreports.engine.design.JasperDesign;
import net.sf.jasperreports.engine.export.HtmlExporter;
import net.sf.jasperreports.engine.export.JRCsvExporter;
import net.sf.jasperreports.engine.export.JRGraphics2DExporter;
import net.sf.jasperreports.engine.export.JRRtfExporter;
import net.sf.jasperreports.engine.export.JRTextExporter;
import net.sf.jasperreports.engine.export.oasis.JROdtExporter;
import net.sf.jasperreports.engine.export.ooxml.JRDocxExporter;
import net.sf.jasperreports.engine.export.ooxml.JRPptxExporter;
import net.sf.jasperreports.engine.export.ooxml.JRXlsxExporter;
import net.sf.jasperreports.engine.fill.JRSwapFileVirtualizer;
import net.sf.jasperreports.engine.util.JRSwapFile;
import net.sf.jasperreports.export.SimpleCsvExporterConfiguration;
import net.sf.jasperreports.export.SimpleDocxReportConfiguration;
import net.sf.jasperreports.export.SimpleGraphics2DExporterOutput;
import net.sf.jasperreports.export.SimpleGraphics2DReportConfiguration;
import net.sf.jasperreports.export.SimpleHtmlExporterConfiguration;
import net.sf.jasperreports.export.SimpleHtmlExporterOutput;
import net.sf.jasperreports.export.SimpleHtmlReportConfiguration;
import net.sf.jasperreports.export.SimpleOdtReportConfiguration;
import net.sf.jasperreports.export.SimplePptxExporterConfiguration;
import net.sf.jasperreports.export.SimplePptxReportConfiguration;
import net.sf.jasperreports.export.SimpleRtfReportConfiguration;
import net.sf.jasperreports.export.SimpleTextExporterConfiguration;
import net.sf.jasperreports.export.SimpleTextReportConfiguration;
import net.sf.jasperreports.export.SimpleExporterInput;
import net.sf.jasperreports.export.SimpleOutputStreamExporterOutput;
import net.sf.jasperreports.export.SimpleWriterExporterOutput;
import net.sf.jasperreports.export.SimpleXlsxReportConfiguration;
import net.sf.jasperreports.governors.MaxPagesGovernor;
import net.sf.jasperreports.governors.MaxPagesGovernorException;
import net.sf.jasperreports.governors.TimeoutGovernorException;
import net.sf.jasperreports.governors.TimeoutGovernor;
import net.sf.jasperreports.pdf.JRPdfExporter;
import net.sf.jasperreports.pdf.SimplePdfExporterConfiguration;

/**
 * Render definition da validate bang rows da phan quyen. PDF la
 * canonical preview/print; XLSX la xuat du lieu; DOCX best-effort.
 * Chinh sach governor nhat quan (2026-12-25): tran du lieu
 * 10.000 dong o tang service; PDF/DOCX tran 500 trang (10.000
 * dong layout chuan A4 = 304 trang, do that ~2s PDF / ~0,5s
 * DOCX, output < 0,3MB) nen du lieu hop le khong bi chan oan;
 * XLSX la xuat du lieu khong phan trang nen khong tran trang.
 * Vuot tran trang thi tu choi som: uoc tinh can duoi so trang
 * truoc khi fill, governor trong fill lam backstop; thong bao
 * than thien kem goi y loc/chia ky/xuat Excel, khong loi
 * generic. Timeout 30s, output cap 20MB, bulkhead o service
 * va virtualizer swap-file la tran tai nguyen con lai. Tham so
 * chi nhan khoa da khai trong definition (allowlist o
 * ReportParameters, kiem lai tai day); tham so he thong do
 * renderer tu dat sau cung, client khong de duoc.
 */
public final class JasperReportRenderer {

    public enum Format {
        PDF, XLSX, DOCX, HTML, CSV, PNG, RTF, TEXT, ODT, PPTX;

        /** File extension for downloads (TEXT ships as .txt). */
        public String extension() {
            return this == TEXT ? "txt" : name().toLowerCase();
        }
    }

    /** Data exports fill without pagination (one logical cell
     * stays whole); document/image formats keep page geometry. */
    static boolean isDataExport(Format format) {
        return format == Format.XLSX || format == Format.CSV;
    }

    /** Tran trang PDF/DOCX mac dinh; XLSX khong ap tran trang. */
    public static final int DEFAULT_MAX_PAGES = 500;

    /** Gioi han render; mac dinh cho duong dong bo. */
    public record Limits(int maxPages, long timeoutMillis,
                         int maxOutputBytes,
                         int virtualizerThresholdRows) {
        public static Limits defaults() {
            return new Limits(DEFAULT_MAX_PAGES, 30_000L,
                    20 * 1024 * 1024, 1_000);
        }
    }

    /** Definition khong qua validator. */
    public static final class InvalidDefinition extends RuntimeException {
        private final List<ReportValidationError> errors;

        public InvalidDefinition(List<ReportValidationError> errors) {
            super("Định nghĩa báo cáo không hợp lệ: " + errors);
            this.errors = errors;
        }

        public List<ReportValidationError> errors() {
            return errors;
        }
    }

    /**
     * Server-resolved subreport: definition + authorised rows supplied
     * by the service layer after tenant/RBAC checks on that report.
     * A definition never embeds another definition, so a template
     * cannot smuggle an unreviewed report past the validator.
     */
    public record SubreportInput(Map<String, Object> definition,
                                 List<Map<String, Object>> rows,
                                 java.util.Set<String> maskedFields) {
        public SubreportInput(Map<String, Object> definition,
                              List<Map<String, Object>> rows) {
            this(definition, rows, java.util.Set.of());
        }
    }

    /** PARITY28-B per-table authorised rows (own subDataset). */
    public record TableInput(List<Map<String, Object>> rows,
                             java.util.Set<String> maskedFields) {
        public TableInput {
            rows = rows == null ? List.of() : rows;
            maskedFields = maskedFields == null
                    ? java.util.Set.of() : maskedFields;
        }
    }

    public static final String SAMPLE_WATERMARK = "DỮ LIỆU MẪU";
    private static final int MAX_SUBREPORT_DEPTH = 2;

    /** Output vuot cap byte. */
    public static class OutputTooLarge extends RuntimeException {
        public OutputTooLarge(int cap) {
            super("Báo cáo quá lớn cho một lần xuất. Hãy lọc hẹp "
                    + "hơn hoặc chia theo kỳ, hoặc xuất Excel để "
                    + "lấy đủ dữ liệu.");
        }

        protected OutputTooLarge(String message) {
            super(message);
        }
    }

    /** Excel hard cell limit: 32.767 characters per cell. */
    public static final int XLSX_MAX_CELL_CHARS = 32_767;

    /**
     * One XLSX cell exceeds the Excel 32.767-character limit.
     * Refused explicitly (413 via the service OutputTooLarge
     * mapping) instead of writing a file Excel must repair by
     * truncating the value.
     */
    public static final class XlsxCellTooLong
            extends OutputTooLarge {
        public XlsxCellTooLong(int length) {
            super("Một ô dữ liệu dài " + length + " ký tự, vượt "
                    + "giới hạn 32.767 ký tự của một ô Excel. "
                    + "Hãy xuất PDF/Word hoặc rút ngắn nội dung "
                    + "ô đó.");
        }
    }

    /**
     * PDF/DOCX vuot tran trang: tu choi than thien (khong loi
     * generic/raw code), kem so trang uoc tinh neu biet truoc
     * fill de nguoi dung loc/chia ky hoac chuyen sang Excel.
     */
    public static final class PageLimitExceeded
            extends RuntimeException {
        private final Format format;
        private final int maxPages;
        private final int estimatedPages;
        private final int rowCount;

        public PageLimitExceeded(Format format, int maxPages,
                                 int estimatedPages, int rowCount) {
            super(message(format, maxPages, estimatedPages));
            this.format = format;
            this.maxPages = maxPages;
            this.estimatedPages = estimatedPages;
            this.rowCount = rowCount;
        }

        private static String message(Format format, int maxPages,
                                      int estimatedPages) {
            String kind = switch (format) {
                case DOCX -> "Word";
                case XLSX -> "Excel";
                case TEXT -> "văn bản";
                case PPTX -> "PowerPoint";
                default -> format.name();
            };
            String estimate = estimatedPages > 0
                    ? " dự kiến khoảng " + estimatedPages + " trang,"
                    : "";
            return "Báo cáo " + kind + estimate + " vượt giới hạn "
                    + maxPages + " trang cho một lần xuất. Hãy lọc "
                    + "hẹp hơn hoặc chia theo kỳ, hoặc xuất Excel "
                    + "để lấy đủ dữ liệu.";
        }

        public Format format() {
            return format;
        }

        public int maxPages() {
            return maxPages;
        }

        /** So trang uoc tinh truoc fill; -1 neu governor chan. */
        public int estimatedPages() {
            return estimatedPages;
        }

        public int rowCount() {
            return rowCount;
        }
    }

    /** Fill vuot timeout governor: dung som, bao than thien. */
    public static final class RenderTimeout extends RuntimeException {
        public RenderTimeout() {
            super("Báo cáo tạo quá lâu nên đã dừng để bảo vệ hệ "
                    + "thống. Hãy lọc hẹp hơn hoặc chia theo kỳ, "
                    + "hoặc xuất Excel để lấy đủ dữ liệu.");
        }
    }

    private final ReportDefinitionValidator validator =
            new ReportDefinitionValidator();
    private final Limits limits;

    // Compiled-report cache theo hash dinh nghia + governor limits
    // (giu tu report-designer 4503e956, them tran 64 entry): preview
    // lap lai khong compile JRXML + javac moi lan.
    private static final int COMPILE_CACHE_MAX = 64;
    private static final java.util.concurrent.locks.ReentrantLock
            COMPILE_LOCK = new java.util.concurrent.locks
                    .ReentrantLock();
    private record CompiledReport(JasperReport report,
                                  Map<String, Object>
                                          fillParameters) {
    }

    // Bounded access-order LRU (D2): clear-all on overflow made
    // every concurrent preview recompile; evict eldest only.
    private static final java.util.Map<String, CompiledReport>
            COMPILE_CACHE = java.util.Collections.synchronizedMap(
                    new java.util.LinkedHashMap<>(128, 0.75f, true) {
                        @Override
                        protected boolean removeEldestEntry(
                                java.util.Map.Entry<String,
                                        CompiledReport> eldest) {
                            return size() > COMPILE_CACHE_MAX;
                        }
                    });

    public JasperReportRenderer() {
        this(Limits.defaults());
    }

    public JasperReportRenderer(Limits limits) {
        this.limits = limits;
    }

    public Limits limits() {
        return limits;
    }

    static {
        ensureCompilerClasspath();
        // D1 fence on the default context too: static shortcuts
        // and DynamicJasper internal compiles must not fall back
        // to class-filter OFF.
        ReportJasperContext.installDefaults();
    }

    /**
     * JasperReports compiles report expressions with javac, which
     * cannot see jars nested inside the Spring Boot fat jar
     * (BOOT-INF/lib). Extract the JasperReports jar once and point
     * the compiler classpath at it; on a plain classpath (tests,
     * exploded deployment) the code source is already a real file.
     */
    private static void ensureCompilerClasspath() {
        try {
            var source = JasperReport.class.getProtectionDomain()
                    .getCodeSource();
            if (source == null || source.getLocation() == null) {
                return;
            }
            String location = source.getLocation().toString();
            String classpath = null;
            if (location.contains("BOOT-INF/lib/")) {
                // jar:file:/app.jar!/BOOT-INF/lib/x.jar!/ (Boot 3)
                // jar:nested:/app.jar/!BOOT-INF/lib/x.jar!/ (Boot 4)
                int boot = location.indexOf("BOOT-INF/lib/");
                String outer = location.substring(0, boot)
                        .replaceFirst("^jar:(file:|nested:)", "")
                        .replaceAll("[!/]+$", "");
                classpath = extractBootClasspath(Path.of(outer));
            } else if (location.startsWith("file:")
                    && location.endsWith(".jar")) {
                classpath = Path.of(source.getLocation().toURI())
                        .toString();
            }
            if (classpath != null && !classpath.isEmpty()) {
                String existing = System.getProperty("java.class.path", "");
                DefaultJasperReportsContext.getInstance().setProperty(
                        "net.sf.jasperreports.compiler.classpath",
                        classpath + File.pathSeparator + existing);
            }
        } catch (Exception ignored) {
            // Plain-classpath runs compile without this; a failure here
            // surfaces as the usual Jasper compile error at render.
        }
    }

    /**
     * Extracts what the Jasper expression compiler (javac) must see
     * from a Spring Boot fat jar: the JasperReports jars, the chart
     * engine and ZXing (barcode), plus this module's domain classes
     * that generated expressions call (ReportMath, barcode/image
     * runtime gates, chart customisers). Nested jars and
     * BOOT-INF/classes are invisible to javac otherwise.
     */
    static String extractBootClasspath(Path outerJar) throws java.io.IOException {
        Path dir = Files.createTempDirectory("jasperreports-compiler-");
        dir.toFile().deleteOnExit();
        List<String> entries = new ArrayList<>();
        Path classesDir = dir.resolve("classes");
        boolean classesAdded = false;
        try (JarFile jar = new JarFile(outerJar.toFile())) {
            var jarEntries = jar.entries();
            while (jarEntries.hasMoreElements()) {
                var entry = jarEntries.nextElement();
                String name = entry.getName();
                if (entry.isDirectory()) {
                    continue;
                }
                if (name.startsWith("BOOT-INF/lib/")
                        && name.endsWith(".jar")
                        && isCompilerJar(name.substring("BOOT-INF/lib/".length()))) {
                    Path extracted = dir.resolve(
                            Path.of(name).getFileName().toString());
                    try (InputStream in = jar.getInputStream(entry)) {
                        Files.copy(in, extracted,
                                StandardCopyOption.REPLACE_EXISTING);
                    }
                    extracted.toFile().deleteOnExit();
                    entries.add(extracted.toString());
                } else if (name.startsWith(
                        "BOOT-INF/classes/com/example/spike/report/domain/")
                        && name.endsWith(".class")) {
                    Path target = classesDir.resolve(
                            name.substring("BOOT-INF/classes/".length()));
                    Files.createDirectories(target.getParent());
                    try (InputStream in = jar.getInputStream(entry)) {
                        Files.copy(in, target,
                                StandardCopyOption.REPLACE_EXISTING);
                    }
                    target.toFile().deleteOnExit();
                    if (!classesAdded) {
                        entries.add(classesDir.toString());
                        classesAdded = true;
                    }
                }
            }
        }
        return String.join(File.pathSeparator, entries);
    }

    private static boolean isCompilerJar(String fileName) {
        // Module report la jar long BOOT-INF/lib/spike-report-*.jar
        // (khong nam o BOOT-INF/classes): bieu thuc Jasper goi
        // ReportMath/barcode/image domain, javac phai thay jar nay
        // neu khong moi truong DATE/barcode loi compile o fat jar.
        return fileName.startsWith("jasperreports")
                || fileName.startsWith("spike-report-")
                || fileName.startsWith("jfreechart")
                // DynamicJasper adapter: generated expressions call
                // the server AST CustomExpression (spike-report jar)
                // whose interface lives in the DynamicJasper jar.
                || fileName.startsWith("DynamicJasper-")
                || fileName.startsWith("commons-beanutils-")
                // ZXing core artifact name is plain "core-<version>.jar".
                || fileName.matches("core-3\\..*\\.jar");
    }

    public JasperPrint fill(Map<String, Object> definition,
                            List<Map<String, Object>> rows,
                            Map<String, Object> parameters)
            throws JRException {
        return fillInternal(definition, rows, parameters, false,
                Format.PDF, Map.of(), false, 0,
                new java.util.HashSet<>(), java.util.Set.of()).print();
    }

    /** Fill with runtime field masking (tainted outputs print ***). */
    public JasperPrint fill(Map<String, Object> definition,
                            List<Map<String, Object>> rows,
                            Map<String, Object> parameters,
                            java.util.Set<String> maskedFieldKeys)
            throws JRException {
        return fillInternal(definition, rows, parameters, false,
                Format.PDF, Map.of(), false, 0,
                new java.util.HashSet<>(),
                maskedFieldKeys == null ? java.util.Set.of()
                        : maskedFieldKeys).print();
    }

    public JasperPrint fill(Map<String, Object> definition,
                            List<Map<String, Object>> rows,
                            Map<String, Object> parameters,
                            Map<String, SubreportInput> subreports)
            throws JRException {
        return fillInternal(definition, rows, parameters, false,
                Format.PDF,
                subreports == null ? Map.of() : subreports, false, 0,
                new java.util.HashSet<>(), java.util.Set.of()).print();
    }

    /**
     * Spreadsheet formula injection guard for XLSX cells (OWASP
     * CSV injection, hardened 2026-12-25): a text cell whose
     * first meaningful character is =, +, -, @, | or % (or a
     * full-width variant), possibly after leading space, tab,
     * CR, LF, other control characters, NBSP, BOM or zero-width
     * characters, is neutralised with a leading apostrophe.
     * Plain numbers spelled as text stay untouched (typed
     * numeric cells are the SUM path; text numbers stay text).
     * Applies to row values, parameter values and, via
     * {@link #guardPrintTextForXlsx}, static/computed print
     * text that never passed through row sanitisation.
     */
    static Object sanitizeCell(Object value) {
        if (!(value instanceof String text) || text.isEmpty()) {
            return value;
        }
        int i = 0;
        while (i < text.length() && isSkippablePrefix(text.charAt(i))) {
            i++;
        }
        if (i >= text.length()) {
            return value;
        }
        char first = text.charAt(i);
        boolean trigger = "=+-@|%\uFF1D\uFF0B\uFF0D\uFF20\uFF5C"
                .indexOf(first) >= 0
                || first == '\uFF05' || first == '\u2212';
        if (!trigger || isPlainNumber(text.trim())) {
            return value;
        }
        return "'" + text;
    }

    /** Whitespace/control characters Excel or CSV readers skip. */
    private static boolean isSkippablePrefix(char c) {
        return c <= ' ' || c == '\u007F' || c == '\u00A0'
                || c == '\uFEFF' || (c >= '\u2000' && c <= '\u200D')
                || c == '\u2028' || c == '\u2029' || c == '\u202F'
                || c == '\u205F' || c == '\u3000';
    }

    private static boolean isPlainNumber(String text) {
        try {
            new java.math.BigDecimal(text);
            return true;
        } catch (NumberFormatException e) {
            return false;
        }
    }

    private static List<Map<String, Object>> sanitizeRows(
            List<Map<String, Object>> rows) {
        if (rows == null) {
            return rows;
        }
        return rows.stream().map(row -> {
            Map<String, Object> copy = new HashMap<>();
            row.forEach((k, v) -> copy.put(k, sanitizeCell(v)));
            return copy;
        }).toList();
    }

    private static Map<String, Object> sanitizeParameters(
            Map<String, Object> parameters) {
        if (parameters == null) {
            return parameters;
        }
        Map<String, Object> copy = new HashMap<>();
        parameters.forEach((k, v) -> copy.put(k,
                sanitizeCell(v)));
        return copy;
    }

    /**
     * Last XLSX gate at print level: static template text and
     * computed expressions never pass row sanitisation, and
     * with detectCellType on, a print text starting with "="
     * would become a live Excel formula. Neutralise any print
     * text the cell guard would rewrite, except formatted
     * number/date text (pattern present and the value is a
     * formatted number/date, e.g. a negative amount), which
     * must stay numeric for SUM. Mutates copies in place in
     * the page element lists, frames included.
     */
    private static void guardPrintTextForXlsx(JasperPrint print) {
        // Excel cell cap gate: with ignore-pagination fill each
        // logical cell is one print text, so an over-limit cell
        // is visible here before the exporter writes a file
        // Excel would repair by truncation.
        for (JRPrintPage page : print.getPages()) {
            assertCellLengths(page.getElements());
        }
        for (JRPrintPage page : print.getPages()) {
            List<net.sf.jasperreports.engine.JRPrintElement> elements =
                    new ArrayList<>(page.getElements());
            if (guardElements(print, elements)) {
                page.setElements(elements);
            }
        }
    }

    private static void assertCellLengths(
            List<net.sf.jasperreports.engine.JRPrintElement> elements) {
        for (var element : elements) {
            if (element instanceof net.sf.jasperreports.engine
                    .JRPrintFrame frame) {
                assertCellLengths(frame.getElements());
            } else if (element instanceof JRPrintText text
                    && text.getFullText() != null
                    && text.getFullText().length()
                            > XLSX_MAX_CELL_CHARS) {
                throw new XlsxCellTooLong(
                        text.getFullText().length());
            }
        }
    }

    private static boolean guardElements(
            JasperPrint print,
            List<net.sf.jasperreports.engine.JRPrintElement> elements) {
        boolean changed = false;
        for (int i = 0; i < elements.size(); i++) {
            var element = elements.get(i);
            if (element instanceof net.sf.jasperreports.engine
                    .JRPrintFrame frame) {
                // Frame element list is mutable in place.
                if (guardElements(print, frame.getElements())) {
                    changed = true;
                }
            } else if (element instanceof JRPrintText text
                    && text.getFullText() != null
                    && needsPrintGuard(text)) {
                var copy = copyWithFontSize(print, text,
                        text.getFontSize());
                copy.setText((String) sanitizeCell(
                        text.getFullText()));
                elements.set(i, copy);
                changed = true;
            }
        }
        return changed;
    }

    private static boolean needsPrintGuard(JRPrintText text) {
        String value = text.getFullText();
        if (sanitizeCell(value) == value) {
            return false;
        }
        if (text.getPattern() == null) {
            return true;
        }
        // Formatted number/date: a leading - or + is part of
        // the value; =, @, |, % never are.
        int i = 0;
        while (i < value.length() && isSkippablePrefix(value.charAt(i))) {
            i++;
        }
        return i < value.length() && "=|%@\uFF1D\uFF20\uFF5C\uFF05"
                .indexOf(value.charAt(i)) >= 0;
    }

    private record Filled(JasperPrint print,
                          JRSwapFileVirtualizer virtualizer) {
    }

    /**
     * Lower-bound page estimate from definition geometry:
     * detail height per row over printable page height, title
     * and summary once, page header/footer reserved per page,
     * plus the synthesised table header (per page when REPEAT,
     * once when FIRST) and table footer bands the compiler adds.
     * Wrapping, groups and subreports only add pages, so an
     * estimate above the limit is a certain refusal and can
     * happen before any fill cost; an estimate below it proves
     * nothing and the governor remains the backstop. Returns
     * -1 when geometry cannot bound the result (no detail
     * band, printWhen on detail, degenerate page).
     */
    public static int estimatePages(Map<String, Object> definition,
                             int rowCount) {
        if (definition == null || rowCount <= 0) {
            return -1;
        }
        Map<String, Object> page = asMap(definition.get("page"));
        double[] size = com.example.spike.report.domain
                .ReportPageLayout.sizeMm(page);
        boolean landscape = "LANDSCAPE".equals(
                String.valueOf(page.get("orientation")));
        double pageHeight = landscape ? size[0] : size[1];
        Map<String, Object> margins = asMap(page.get("margins"));
        double printable = pageHeight - lengthMm(margins.get("top"))
                - lengthMm(margins.get("bottom"));
        double detailMm = 0;
        double perPageMm = 0;
        double onceMm = 0;
        int pageBreaksPerRow = 0;
        boolean hasDetail = false;
        boolean countedTable = false;
        for (Map<String, Object> band
                : asMapList(definition.get("bands"))) {
            String type = String.valueOf(band.get("type"));
            double height = lengthMm(band.get("height"));
            switch (type) {
                case "DETAIL" -> {
                    hasDetail = true;
                    if (band.get("printWhen") != null) {
                        return -1;
                    }
                    detailMm += detailHeightMm(band, height);
                    for (Map<String, Object> element
                            : asMapList(band.get("elements"))) {
                        if ("PAGE_BREAK".equals(
                                String.valueOf(element.get("type")))) {
                            pageBreaksPerRow++;
                        }
                        if ("TABLE".equals(String.valueOf(
                                element.get("type")))
                                && !countedTable) {
                            countedTable = true;
                            Map<String, Object> table =
                                    asMap(element.get("table"));
                            // Header/footer band height in the
                            // compiler: clamp(element height,
                            // 14pt, 18pt), at least one line.
                            double bandMm = Math.max(
                                    14 * 25.4 / 72.0, Math.min(
                                            18 * 25.4 / 72.0,
                                            lengthMm(element
                                                    .get("height"))));
                            String mode = String.valueOf(
                                    table.get("headerMode"));
                            if ("REPEAT".equals(mode)
                                    || (!"FIRST".equals(mode)
                                            && !"NONE".equals(mode)
                                            && !Boolean.FALSE.equals(
                                                    table.get(
                                                            "repeatHeader")))) {
                                perPageMm += bandMm;
                            } else if ("FIRST".equals(mode)
                                    || Boolean.FALSE.equals(table
                                            .get("repeatHeader"))) {
                                onceMm += bandMm;
                            }
                            boolean hasFooter = false;
                            boolean hasGroupFooter = false;
                            for (Map<String, Object> column
                                    : asMapList(
                                            table.get("columns"))) {
                                hasFooter |= column.get(
                                        "footerExpression") != null;
                                hasGroupFooter |= column.get(
                                        "groupFooterExpression")
                                        != null;
                            }
                            if (hasFooter) {
                                onceMm += bandMm;
                            }
                            if (hasGroupFooter
                                    && !asMapList(definition
                                            .get("groups"))
                                            .isEmpty()) {
                                onceMm += bandMm;
                            }
                        }
                    }
                }
                case "PAGE_HEADER", "PAGE_FOOTER" -> perPageMm += height;
                case "TITLE", "SUMMARY" -> onceMm += height;
                default -> {
                }
            }
        }
        double usable = printable - perPageMm;
        if (!hasDetail || usable <= 0 || detailMm <= 0) {
            return -1;
        }
        int byHeight = (int) Math.ceil(
                (onceMm + rowCount * detailMm) / usable);
        // Fragmentation planner (slice E, wired by integrator):
        // orphan/widow/keep-together can only add pages over the
        // height bound, so the plan stays a lower bound. Group
        // count is unknown here, so rows plan as one block with
        // the first group's policy; NEW_PAGE_PER_GROUP therefore
        // still underestimates, never over-refuses.
        java.util.List<Map<String, Object>> groups =
                asMapList(definition.get("groups"));
        if (!groups.isEmpty()) {
            String policyName = String.valueOf(
                    groups.get(0).get("pageBreakPolicy"));
            com.example.spike.report.domain
                    .ReportFragmentationPlanner.Policy policy =
                    switch (policyName) {
                        case "NEW_PAGE_PER_GROUP" ->
                            com.example.spike.report.domain
                                .ReportFragmentationPlanner.Policy
                                .NEW_PAGE_PER_GROUP;
                        case "KEEP_TOGETHER" ->
                            com.example.spike.report.domain
                                .ReportFragmentationPlanner.Policy
                                .KEEP_TOGETHER;
                        default ->
                            com.example.spike.report.domain
                                .ReportFragmentationPlanner.Policy
                                .CONTINUOUS;
                    };
            double groupHeaderMm = 0;
            double groupFooterMm = 0;
            for (Map<String, Object> band
                    : asMapList(definition.get("bands"))) {
                String type = String.valueOf(band.get("type"));
                if ("GROUP_HEADER".equals(type)) {
                    groupHeaderMm = Math.max(groupHeaderMm,
                            lengthMm(band.get("height")));
                } else if ("GROUP_FOOTER".equals(type)) {
                    groupFooterMm = Math.max(groupFooterMm,
                            lengthMm(band.get("height")));
                }
            }
            java.util.List<Double> rowHeights =
                    java.util.Collections.nCopies(
                            Math.min(rowCount, 100_000), detailMm);
            var plan = com.example.spike.report.domain
                    .ReportFragmentationPlanner.plan(
                            java.util.List.of(
                                new com.example.spike.report.domain
                                    .ReportFragmentationPlanner
                                    .GroupBlock("estimate",
                                            groupHeaderMm,
                                            rowHeights,
                                            groupFooterMm)),
                            usable, 0, 1, 1, policy);
            byHeight = Math.max(byHeight, plan.pageCount());
        }
        int byBreaks = pageBreaksPerRow > 0
                ? rowCount * pageBreaksPerRow : 0;
        // Robert-3 F5: multi-column detail flows through
        // columnCount columns per page; ignoring it over-
        // estimates up to 8x and false-refuses legal reports
        // with 413. Divide the height bound (lower bound
        // contract preserved); page breaks stay per-row.
        int columnCount = page.get("columnCount") instanceof Number n
                ? Math.max(1, Math.min(8, n.intValue())) : 1;
        if (columnCount > 1) {
            byHeight = (int) Math.ceil(
                    byHeight / (double) columnCount);
        }
        return Math.max(1, Math.max(byHeight, byBreaks));
    }

    /**
     * Printed detail height: a table in the detail band prints
     * one capped row per record (canvas band height is not
     * the row height); other detail content prints at least
     * its band height, more when elements overflow the band.
     */
    private static double detailHeightMm(Map<String, Object> band,
                                         double bandHeightMm) {
        double contentMm = 0;
        boolean hasTable = false;
        for (Map<String, Object> element
                : asMapList(band.get("elements"))) {
            if ("TABLE".equals(String.valueOf(element.get("type")))) {
                hasTable = true;
                double rowMm = Math.min(18 * 25.4 / 72.0,
                        lengthMm(element.get("height")));
                contentMm = Math.max(contentMm,
                        rowMm > 0 ? rowMm : 18 * 25.4 / 72.0);
            } else {
                contentMm = Math.max(contentMm,
                        lengthMm(element.get("y"))
                                + lengthMm(element.get("height")));
            }
        }
        return hasTable ? Math.max(contentMm, 1)
                : Math.max(bandHeightMm, contentMm);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> asMap(Object value) {
        return value instanceof Map<?, ?> map
                ? (Map<String, Object>) map : Map.of();
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> asMapList(Object value) {
        if (!(value instanceof List<?> list)) {
            return List.of();
        }
        return list.stream()
                .filter(item -> item instanceof Map<?, ?>)
                .map(item -> (Map<String, Object>) item)
                .toList();
    }

    private static double lengthMm(Object length) {
        Map<String, Object> map = asMap(length);
        if (!(map.get("value") instanceof Number number)) {
            return 0;
        }
        double value = number.doubleValue();
        return "pt".equals(String.valueOf(map.get("unit")))
                ? value * 25.4 / 72.0 : value;
    }

    /** Identity sentinel: JSON parameters cannot forge it. */
    private static final Object TOC_RESOLVED = new Object();

    private static boolean hasTocAnchors(
            Map<String, Object> definition) {
        for (Map<String, Object> element
                : JasperDesignCompiler.allElements(definition)) {
            if (!"TOC".equals(String.valueOf(element.get("type")))) {
                continue;
            }
            List<Map<String, Object>> entries = tocEntries(element);
            for (int i = 0; i < entries.size(); i++) {
                if (JasperDesignCompiler.tocAnchorKey(
                        definition, entries.get(i), i) != null) {
                    return true;
                }
            }
        }
        return false;
    }

    @SuppressWarnings("unchecked")
    private static java.util.List<Map<String, Object>> tocEntries(
            Map<String, Object> element) {
        Object toc = element.get("toc");
        if (toc instanceof Map<?, ?> map
                && map.get("entries") instanceof java.util.List<?> list) {
            return list.stream().filter(Map.class::isInstance)
                    .map(m -> (Map<String, Object>) m).toList();
        }
        return java.util.List.of();
    }

    private static Map<String, Map<String, Integer>> tocPages(
            Map<String, Object> definition, JasperPrint print) {
        Map<String, Map<String, Integer>> out = new HashMap<>();
        if (print == null) {
            return out;
        }
        for (Map<String, Object> element
                : JasperDesignCompiler.allElements(definition)) {
            if (!"TOC".equals(String.valueOf(element.get("type")))) {
                continue;
            }
            Map<String, Integer> pages = new HashMap<>();
            List<Map<String, Object>> entries = tocEntries(element);
            for (int i = 0; i < entries.size(); i++) {
                String anchor = JasperDesignCompiler.tocAnchorKey(
                        definition, entries.get(i), i);
                if (anchor != null && !pages.containsKey(anchor)) {
                    Object label = entries.get(i).get("label");
                    int page = findAnchorPage(print, anchor,
                            label == null ? null
                                    : String.valueOf(label));
                    if (page > 0) {
                        pages.put(anchor, page);
                    }
                }
            }
            if (!pages.isEmpty()) {
                out.put(String.valueOf(element.get("key")), pages);
            }
        }
        return out;
    }

    private static int findAnchorPage(JasperPrint print, String anchor,
            String label) {
        for (int i = 0; i < print.getPages().size(); i++) {
            if (containsKey(print.getPages().get(i).getElements(),
                    anchor)) {
                return i + 1;
            }
        }
        // FLATTEN table anchor: detail cells carry no table
        // key, only the TOC anchor slug as anchor name
        // (compiler tocAnchorName). First occurrence is the
        // table's first row page.
        if (label != null && !label.isBlank()) {
            String slug = JasperDesignCompiler.tocAnchorName(
                    label, anchor);
            for (int i = 0; i < print.getPages().size(); i++) {
                if (containsAnchorName(
                        print.getPages().get(i).getElements(),
                        slug)) {
                    return i + 1;
                }
            }
        }
        return -1;
    }

    private static boolean containsAnchorName(
            java.util.List<JRPrintElement> elements, String label) {
        for (JRPrintElement element : elements) {
            if (element instanceof net.sf.jasperreports.engine
                    .JRPrintText text
                    && label.equals(text.getAnchorName())) {
                return true;
            }
            if (element instanceof JRPrintFrame frame
                    && containsAnchorName(frame.getElements(),
                            label)) {
                return true;
            }
        }
        return false;
    }

    private static boolean containsKey(
            java.util.List<JRPrintElement> elements, String anchor) {
        for (JRPrintElement element : elements) {
            // Team F TOC: native table components carry key
            // "native-table:<elementKey>" and summary elements
            // "summary:<elementKey>"; the authored anchor is the
            // bare element key, so a table anchor never resolved
            // its page (paired C6 TOC entry without number).
            String key = element.getKey();
            if (anchor.equals(key)
                    || ("native-table:" + anchor).equals(key)
                    || ("summary:" + anchor).equals(key)
                    // FLATTEN table cells carry no table key;
                    // the toc-bookmark marker (compiler) and
                    // cell keys are the only trace.
                    || ("toc-bookmark:" + anchor).equals(key)) {
                return true;
            }
            if (element instanceof JRPrintFrame frame
                    && containsKey(frame.getElements(), anchor)) {
                return true;
            }
        }
        return false;
    }

    private Filled fillInternal(Map<String, Object> definition,
                                List<Map<String, Object>> rows,
                                Map<String, Object> parameters,
                                boolean draftSample, Format format,
                                Map<String, SubreportInput> subreports,
                                boolean sampleSource, int depth,
                                java.util.Set<String> chain,
                                java.util.Set<String> maskedFieldKeys)
            throws JRException {
        return fillInternal(definition, rows, parameters,
                draftSample, format, subreports, sampleSource,
                depth, chain, maskedFieldKeys, Map.of());
    }

    private Filled fillInternal(Map<String, Object> definition,
                                List<Map<String, Object>> rows,
                                Map<String, Object> parameters,
                                boolean draftSample, Format format,
                                Map<String, SubreportInput> subreports,
                                boolean sampleSource, int depth,
                                java.util.Set<String> chain,
                                java.util.Set<String> maskedFieldKeys,
                                Map<String, TableInput> tables)
            throws JRException {
        // SPI backstop (PARITY28-D): service layer expands with
        // tenant scope; anything reaching the renderer
        // unexpanded may only use GLOBAL approved descriptors
        // (fail-closed). Expansion runs before PARITY28-B
        // foreign-table lowering inside fillInternalOnce, so a
        // report with both SPI and own-dataset tables lowers
        // both; neither fence is dropped.
        definition = ReportSpiRegistry.current()
                .expand(definition, null);
        // TOC real page numbers (PARITY28-C): fill once, locate
        // each anchor element key in the print, refill with the
        // page map. TOC height is fixed, so pagination cannot
        // shift. Data exports (XLSX/CSV, PARITY28-D) are
        // unpaginated: entries print label only there, never a
        // fabricated page 1. Both passes carry the PARITY28-B
        // own-dataset tables, so TOC + multi-table compose.
        if (depth == 0 && !isDataExport(format)
                && (parameters == null
                || parameters.get("__toc_resolved") != TOC_RESOLVED)
                && hasTocAnchors(definition)) {
            Map<String, Object> firstParams = new HashMap<>(
                    parameters == null ? Map.of() : parameters);
            firstParams.put("__toc_resolved", TOC_RESOLVED);
            Filled first = fillInternal(definition, rows, firstParams,
                    draftSample, format, subreports, sampleSource,
                    depth, new java.util.HashSet<>(chain),
                    maskedFieldKeys, tables);
            Map<String, Map<String, Integer>> pages =
                    tocPages(definition, first.print());
            if (pages.isEmpty()) {
                return first;
            }
            Map<String, Object> secondParams = new HashMap<>(firstParams);
            pages.forEach((key, map) ->
                    secondParams.put("__toc_" + key, map));
            Filled second = fillInternal(definition, rows, secondParams,
                    draftSample, format, subreports, sampleSource,
                    depth, new java.util.HashSet<>(chain),
                    maskedFieldKeys, tables);
            if (first.virtualizer() != null) {
                first.virtualizer().cleanup();
            }
            return second;
        }
        Filled filled = fillInternalOnce(definition, rows,
                parameters, draftSample, format, subreports,
                sampleSource, depth, chain, maskedFieldKeys,
                tables);
        // QA28-B-2 orphan closing: Jasper summary has no
        // keep-with-previous, so a small closing (Tổng cộng
        // label/note/signature) that misses the last detail
        // page by a few points strands alone on a new page.
        // Detect that exact shape and refill once reserving
        // the closing height at the page bottom: the last
        // detail rows move with the closing, no row is lost
        // or duplicated, and reports without the orphan keep
        // their original pagination byte-for-byte.
        // Authored summaryNewPage: the closing alone on the
        // last page is the design, not an orphan; the reserve
        // refill must not pull detail rows onto that page.
        // Authored breakBefore on the SUMMARY band is the same
        // design intent as page.summaryNewPage (L34 lowering);
        // the orphan refill must not defeat either.
        boolean authoredSummaryPage = Boolean.TRUE.equals(
                        asMap(definition.get("page"))
                                .get("summaryNewPage"))
                || (definition.get("bands") instanceof java.util.List<?> bl
                        && bl.stream().anyMatch(b -> b instanceof Map<?, ?> bm
                                && "SUMMARY".equals(bm.get("type"))
                                && Boolean.TRUE.equals(
                                        bm.get("breakBefore"))));
        boolean orphan = summaryOrphaned(definition, filled.print())
                && !authoredSummaryPage;
        // QA28-B-1 boundary: when exactly one detail row
        // spills to the last page, Jasper has already counted
        // it at column-header evaluation, so the summary-only
        // header suppress (REPORT_COUNT < total) also hides
        // the REPEAT header above that row. Same reserve
        // refill shifts pagination so the header prints.
        boolean headerMissing = repeatHeaderMissing(
                definition, filled.print());
        if (depth != 0 || isDataExport(format)
                || rows == null || rows.isEmpty()
                || (!orphan && !headerMissing)) {
            return filled;
        }
        double reserveMm = Math.max(
                orphan ? summaryReserveMm(definition) : 0,
                headerMissing ? 10 : 0);
        if (reserveMm <= 0) {
            return filled;
        }
        java.util.Set<String> retryChain =
                new java.util.HashSet<>(chain);
        retryChain.remove(String.valueOf(definition.get("key")));
        Filled retry = fillInternalOnce(
                withBottomReserve(definition, reserveMm), rows,
                parameters, draftSample, format, subreports,
                sampleSource, depth, retryChain, maskedFieldKeys,
                tables);
        if ((!summaryOrphaned(definition, retry.print())
                        && !repeatHeaderMissing(definition,
                                retry.print()))
                || retry.print().getPages().size()
                        <= filled.print().getPages().size()) {
            if (filled.virtualizer() != null) {
                filled.virtualizer().cleanup();
            }
            return retry;
        }
        if (retry.virtualizer() != null) {
            retry.virtualizer().cleanup();
        }
        return filled;
    }

    /** Last page carries authored summary/footer elements but
     *  no detail row: the closing is orphaned. Print keys are
     *  the authored element keys since PARITY28-C (TOC anchor
     *  lookup), so summary membership comes from the
     *  definition, not only the legacy "summary:" tag. */
    private static boolean summaryOrphaned(
            Map<String, Object> definition, JasperPrint print) {
        if (print == null || print.getPages().size() < 2) {
            return false;
        }
        java.util.Set<String> summaryKeys = new java.util.HashSet<>();
        if (definition != null
                && definition.get("bands") instanceof List<?> bands) {
            for (Object rawBand : bands) {
                if (rawBand instanceof Map<?, ?> band
                        && "SUMMARY".equals(
                                String.valueOf(band.get("type")))
                        && band.get("elements")
                                instanceof List<?> elements) {
                    for (Object rawElement : elements) {
                        if (rawElement instanceof Map<?, ?> element
                                && element.get("key") != null) {
                            summaryKeys.add(String.valueOf(
                                    element.get("key")));
                        }
                    }
                }
            }
        }
        java.util.List<JRPrintElement> last = print.getPages()
                .get(print.getPages().size() - 1).getElements();
        boolean[] flags = new boolean[2];
        collectOrphanFlags(last, flags, summaryKeys);
        return flags[0] && !flags[1];
    }

    private static void collectOrphanFlags(
            java.util.List<JRPrintElement> elements,
            boolean[] flags, java.util.Set<String> summaryKeys) {
        for (JRPrintElement element : elements) {
            String key = element.getKey();
            if (key != null && (key.startsWith("summary:")
                    || key.startsWith("tfoot:")
                    || summaryKeys.contains(key))) {
                flags[0] = true;
            }
            if (key != null && (key.startsWith("detail:")
                    || key.startsWith("merge:"))) {
                flags[1] = true;
            }
            if (element instanceof JRPrintFrame frame) {
                collectOrphanFlags(frame.getElements(), flags, summaryKeys);
            }
        }
    }

    /** REPEAT page carrying detail rows but no column header
     *  row (thead:* keys), page 1 excluded (title/master may
     *  carry its own header geometry). */
    private static boolean repeatHeaderMissing(
            Map<String, Object> definition, JasperPrint print) {
        if (print == null || print.getPages().size() < 2
                || definition == null
                || !(definition.get("bands") instanceof List<?> bands)) {
            return false;
        }
        boolean repeat = false;
        for (Object rawBand : bands) {
            if (!(rawBand instanceof Map<?, ?> band)
                    || !(band.get("elements")
                            instanceof List<?> elements)) {
                continue;
            }
            for (Object rawElement : elements) {
                if (rawElement instanceof Map<?, ?> element
                        && "TABLE".equals(
                                String.valueOf(element.get("type")))
                        && element.get("table")
                                instanceof Map<?, ?> table
                        && "REPEAT".equals(String.valueOf(
                                table.get("headerMode")))) {
                    repeat = true;
                }
            }
        }
        if (!repeat) {
            return false;
        }
        for (int i = 1; i < print.getPages().size(); i++) {
            boolean[] flags = new boolean[2];
            collectHeaderFlags(print.getPages().get(i)
                    .getElements(), flags);
            if (flags[0] && !flags[1]) {
                return true;
            }
        }
        return false;
    }

    private static void collectHeaderFlags(
            java.util.List<JRPrintElement> elements,
            boolean[] flags) {
        for (JRPrintElement element : elements) {
            String key = element.getKey();
            if (key != null && (key.startsWith("detail:")
                    || key.startsWith("merge:"))) {
                flags[0] = true;
            }
            if (key != null && key.startsWith("thead:")) {
                flags[1] = true;
            }
            if (element instanceof JRPrintFrame frame) {
                collectHeaderFlags(frame.getElements(), flags);
            }
        }
    }

    /** Authored SUMMARY band height (mm), the reserve that
     *  keeps the closing with the last detail rows. */
    private static double summaryReserveMm(
            Map<String, Object> definition) {
        if (definition == null
                || !(definition.get("bands") instanceof List<?> bands)) {
            return 0;
        }
        for (Object raw : bands) {
            if (raw instanceof Map<?, ?> band
                    && "SUMMARY".equals(
                            String.valueOf(band.get("type")))) {
                double height = lengthMm(band.get("height"));
                // A closing taller than half a page is a page
                // of its own by design (chart/signature block);
                // reserving it would distort every page.
                return height > 0 && height <= 120 ? height : 0;
            }
        }
        return 10;
    }

    /**
     * Reserve the closing height by growing the PAGE_FOOTER
     * band and shifting its elements down by the same amount:
     * the detail column shrinks (last rows move with the
     * closing) while the page number stays at the page bottom.
     * Without a page footer band, grow the bottom margin.
     */
    private static Map<String, Object> withBottomReserve(
            Map<String, Object> definition, double reserveMm) {
        Map<String, Object> copy = new HashMap<>(definition);
        if (definition.get("bands") instanceof List<?> bands) {
            java.util.List<Object> copiedBands =
                    new ArrayList<>();
            boolean reserved = false;
            for (Object raw : bands) {
                if (raw instanceof Map<?, ?> band
                        && "PAGE_FOOTER".equals(
                                String.valueOf(band.get("type")))) {
                    Map<String, Object> bandCopy =
                            new HashMap<>(
                                    (Map<String, Object>) band);
                    bandCopy.put("height", Map.of("value",
                            lengthMm(band.get("height"))
                                    + reserveMm,
                            "unit", "mm"));
                    if (band.get("elements")
                            instanceof List<?> elements) {
                        java.util.List<Object> copiedElements =
                                new ArrayList<>();
                        for (Object rawElement : elements) {
                            if (rawElement
                                    instanceof Map<?, ?> element) {
                                Map<String, Object> elementCopy =
                                        new HashMap<>(
                                                (Map<String, Object>)
                                                        element);
                                elementCopy.put("y",
                                        Map.of("value",
                                                lengthMm(element
                                                        .get("y"))
                                                        + reserveMm,
                                                "unit", "mm"));
                                copiedElements.add(elementCopy);
                            } else {
                                copiedElements.add(rawElement);
                            }
                        }
                        bandCopy.put("elements", copiedElements);
                    }
                    copiedBands.add(bandCopy);
                    reserved = true;
                } else {
                    copiedBands.add(raw);
                }
            }
            if (reserved) {
                copy.put("bands", copiedBands);
                return copy;
            }
        }
        Map<String, Object> page = definition.get("page")
                instanceof Map<?, ?> rawPage
                ? new HashMap<>((Map<String, Object>) rawPage)
                : new HashMap<>();
        Map<String, Object> margins = page.get("margins")
                instanceof Map<?, ?> rawMargins
                ? new HashMap<>((Map<String, Object>) rawMargins)
                : new HashMap<>();
        double bottom = lengthMm(margins.get("bottom"));
        margins.put("bottom", Map.of("value",
                bottom + reserveMm, "unit", "mm"));
        page.put("margins", margins);
        copy.put("page", page);
        return copy;
    }

    private Filled fillInternalOnce(Map<String, Object> definition,
                                List<Map<String, Object>> rows,
                                Map<String, Object> parameters,
                                boolean draftSample, Format format,
                                Map<String, SubreportInput> subreports,
                                boolean sampleSource, int depth,
                                java.util.Set<String> chain,
                                java.util.Set<String> maskedFieldKeys)
            throws JRException {
        return fillInternalOnce(definition, rows, parameters,
                draftSample, format, subreports, sampleSource,
                depth, chain, maskedFieldKeys, Map.of());
    }

    private Filled fillInternalOnce(Map<String, Object> definition,
                                List<Map<String, Object>> rows,
                                Map<String, Object> parameters,
                                boolean draftSample, Format format,
                                Map<String, SubreportInput> subreports,
                                boolean sampleSource, int depth,
                                java.util.Set<String> chain,
                                java.util.Set<String> maskedFieldKeys,
                                Map<String, TableInput> tables)
            throws JRException {
        // Legacy definitions print through the canonical flow
        // layout: migrate once at the render boundary (idempotent)
        // so validation, compilation and totals all see the same
        // geometry the designer canvas shows.
        definition = ReportFlowLayout.migrate(definition);
        String sourceType = definition.get("dataset")
                instanceof Map<?, ?> ds
                ? String.valueOf(ds.get("sourceType")) : "";
        if (!draftSample && sampleSource
                != "SAMPLE".equals(sourceType)) {
            // Hard separation: sample data never renders through the
            // real path and real sources never render as sample.
            throw new InvalidDefinition(List.of(
                    new ReportValidationError("REPORT_SAMPLE_SOURCE",
                            "$.dataset.sourceType",
                            sampleSource
                                    ? "Xem mẫu chỉ nhận nguồn dữ liệu mẫu"
                                    : "Dữ liệu mẫu không xuất được như"
                                            + " báo cáo thật")));
        }
        if (depth > MAX_SUBREPORT_DEPTH
                || !chain.add(String.valueOf(definition.get("key")))) {
            throw new InvalidDefinition(List.of(
                    new ReportValidationError("REPORT_SUBREPORT_CYCLE",
                            "$.bands",
                            "Báo cáo con lồng quá sâu hoặc vòng lặp")));
        }
        List<ReportValidationError> errors =
                validator.validate(definition, draftSample);
        if (!errors.isEmpty()) {
            throw new InvalidDefinition(errors);
        }
        // MERGE_ROWS coalesces non-contiguous equal group values:
        // stable group-first order before profile, totals, catalog
        // aggregates and fill all see the same row sequence.
        rows = ReportGroupMerge.sortedRows(definition, rows);
        // C7-F2: zebra conditional style reads a synthetic row
        // index; REPORT_COUNT is null in that style context.
        if (rows != null && !rows.isEmpty()) {
            List<Map<String, Object>> indexed = new ArrayList<>();
            for (int i = 0; i < rows.size(); i++) {
                Map<String, Object> copy =
                        new java.util.LinkedHashMap<>(rows.get(i));
                copy.put("__zebraIndex", i);
                indexed.add(copy);
            }
            rows = indexed;
        }
        // PARITY28-B mixed lowering: a table that cannot share
        // the report lowering (MERGE_ROWS beside native tables,
        // own-dataset table in a FLATTEN report) rides a
        // synthetic subreport over its scoped dataset/groups
        // with its own authorised rows.
        java.util.List<Map<String, Object>> foreign =
                ReportTableSemantics.foreignTables(definition,
                        ReportTableEngine.resolveReportEngine(
                                definition).engine());
        if (!foreign.isEmpty()) {
            Map<String, SubreportInput> merged =
                    new HashMap<>(subreports);
            for (Map<String, Object> table : foreign) {
                String tableKey = String.valueOf(
                        table.get("key"));
                TableInput input = tables.get(tableKey);
                Map<String, Object> scoped =
                        ReportTableSemantics.foreignDefinition(
                                definition, table);
                merged.put(ReportTableSemantics
                                .foreignReportKey(table),
                        new SubreportInput(scoped,
                                input == null ? rows
                                        : input.rows(),
                                input == null ? maskedFieldKeys
                                        : input.maskedFields()));
            }
            subreports = merged;
            definition = ReportTableSemantics.parentWithForeign(
                    definition, foreign);
        }
        guardDynamicJasperCrosstab(definition, rows);
        if (!isDataExport(format) && limits.maxPages() > 0) {
            int estimated = estimatePages(definition,
                    rows == null ? 0 : rows.size());
            if (estimated > limits.maxPages()) {
                throw new PageLimitExceeded(format,
                        limits.maxPages(), estimated,
                        rows == null ? 0 : rows.size());
            }
        }
        int outermostGroupCount = outermostGroupCount(definition,
                rows);
        CompiledReport compiled = compiledReportInternal(definition,
                format, maskedFieldKeys, depth > 0,
                ReportContentProfile.profile(definition, rows,
                        maskedFieldKeys,
                        tables.entrySet().stream().collect(
                                java.util.stream.Collectors.toMap(
                                        Map.Entry::getKey,
                                        e -> e.getValue().rows())),
                        tables.entrySet().stream().collect(
                                java.util.stream.Collectors.toMap(
                                        Map.Entry::getKey,
                                        e -> e.getValue()
                                                .maskedFields()))),
                outermostGroupCount);
        JasperReport report = compiled.report();
        Map<String, Object> bindable = parameters;
        if (parameters != null
                && parameters.get("__toc_resolved") == TOC_RESOLVED) {
            bindable = new HashMap<>(parameters);
            bindable.keySet().removeIf(k -> k.startsWith("__toc_"));
        }
        Map<String, Object> bound = ReportParameters.bind(
                definition, bindable);
        Map<String, Object> params = new HashMap<>(bound);
        if (parameters != null
                && parameters.get("__toc_resolved") == TOC_RESOLVED) {
            parameters.forEach((k, v) -> {
                if (k.startsWith("__toc_")
                        && !"__toc_resolved".equals(k)) {
                    params.put(k, v);
                }
            });
        }
        String locale = String.valueOf(
                definition.getOrDefault("locale", "vi-VN"));
        params.put(JRParameter.REPORT_LOCALE,
                Locale.forLanguageTag(locale));
        params.put(JRParameter.REPORT_TIME_ZONE,
                TimeZone.getTimeZone(com.example.spike.report.domain.ReportMath.zoneOfDefinition(definition)));
        if (isDataExport(format)) {
            // XLSX/CSV is a data export, not a paginated document:
            // filling with page breaks splits a wrapped long
            // cell across print pages and the XLSX exporter
            // then keeps only the first page chunk, silently
            // truncating the value (retest 2026-12-25: a
            // 40.000-char note in a 30mm column exported
            // 1.952 chars). One continuous page keeps every
            // cell whole; the 32.767-char Excel cell cap is
            // refused explicitly at the XLSX print gate.
            params.put(JRParameter.IS_IGNORE_PAGINATION, true);
        }
        JRSwapFileVirtualizer virtualizer = null;
        if (rows != null
                && rows.size() > limits.virtualizerThresholdRows()) {
            String dir = System.getProperty("java.io.tmpdir");
            virtualizer = new JRSwapFileVirtualizer(10,
                    new JRSwapFile(dir, 4096, 100), true);
            params.put(JRParameter.REPORT_VIRTUALIZER, virtualizer);
        }
        addCatalogParameters(params, definition, rows, subreports,
                sampleSource, depth, chain, format);
        // Final REPORT totals for percentage denominators, computed
        // from the authorised rows only; client parameters cannot set
        // these renderer-owned names.
        params.putAll(ReportFinalTotals.compute(definition, rows, bound,
                maskedFieldKeys));
        // COUNTIF printWhen over the whole authorised dataset,
        // precomputed like final totals (ReportCountIf).
        params.putAll(ReportCountIf.compute(definition, rows, bound,
                maskedFieldKeys));
        // Distinct outermost group count: a one-group subtotal
        // beside a grand total duplicates the same money, so the
        // compiler hides that subtotal row (see tableFooterBand).
        java.util.List<java.util.Map<String, Object>> groupDefs =
                definition.get("groups") instanceof java.util.List<?> raw
                        ? raw.stream()
                                .filter(java.util.Map.class::isInstance)
                                .map(m -> (java.util.Map<String, Object>) m)
                                .toList()
                        : java.util.List.of();
        if (!groupDefs.isEmpty()) {
            String groupKey = String.valueOf(
                    groupDefs.get(0).get("key"));
            String groupField = String.valueOf(
                    groupDefs.get(0).get("field"));
            long distinct = outermostGroupCount;
            params.put(com.example.spike.report.domain
                    .JasperDesignCompiler
                    .groupCountParameter(groupKey),
                    (int) Math.min(Integer.MAX_VALUE, distinct));
            params.put(com.example.spike.report.domain
                    .JasperDesignCompiler.TOTAL_ROWS_PARAMETER,
                    rows == null ? 0 : rows.size());
        }
        // Renderer-owned DynamicJasper CustomExpression objects;
        // merged after client parameters so they cannot be
        // overridden, but locale/timezone stay renderer-owned too:
        // DynamicJasper registers its own REPORT_LOCALE (JVM
        // default) into that map, which would print vi-VN money
        // with comma grouping in footer variables.
        params.putAll(compiled.fillParameters());
        // PARITY28-B: outermost group count per table from
        // that table's own rows.
        for (java.util.Map<String, Object> table
                : com.example.spike.report.domain
                        .ReportTableSemantics.tables(definition)) {
            java.util.List<java.util.Map<String, Object>> own =
                    com.example.spike.report.domain
                            .ReportTableSemantics.groupsOf(
                                    definition, table);
            if (own.isEmpty()) {
                continue;
            }
            String gKey = String.valueOf(own.get(0).get("key"));
            String gField = String.valueOf(own.get(0).get("field"));
            TableInput input = tables.get(
                    String.valueOf(table.get("key")));
            java.util.List<java.util.Map<String, Object>> ownRows =
                    input != null ? input.rows() : rows;
            long distinct = ownRows == null ? 0 : ownRows.stream()
                    .map(row -> String.valueOf(row.get(gField)))
                    .distinct().count();
            params.put(com.example.spike.report.domain
                    .JasperDesignCompiler.groupCountParameter(gKey),
                    (int) Math.min(Integer.MAX_VALUE, distinct));
        }
        // S9 header suppress: total rows always, grouped or not.
        params.put(com.example.spike.report.domain
                .JasperDesignCompiler.TOTAL_ROWS_PARAMETER,
                rows == null ? 0 : rows.size());
        params.put(JRParameter.REPORT_LOCALE,
                Locale.forLanguageTag(locale));
        params.put(JRParameter.REPORT_TIME_ZONE,
                TimeZone.getTimeZone(com.example.spike.report.domain.ReportMath.zoneOfDefinition(definition)));
        @SuppressWarnings("unchecked")
        Collection<Map<String, ?>> data =
                (Collection<Map<String, ?>>) (Collection<?>) rows;
        // Native table: the authorised rows travel only through
        // the renderer-owned hidden parameter into the table
        // subdataset; the main report fills one empty row so free
        // bands (title/page/summary/chart) print exactly once.
        // Masked fields are stripped from the copy as defence in
        // depth behind the compiler taint gate.
        // S12: fill sees the same one lowering the compiler
        // built — a FLATTEN table in a report resolving NATIVE
        // needs its __native_rows_* parameter, and a NATIVE
        // table in a report resolving DYNAMICJASPER must not
        // switch the main datasource to the empty native row.
        java.util.Map<String, Object> lowered =
                ReportTableEngine.loweredDefinition(definition);
        java.util.Map<String, Object> nativeTable =
                JasperDesignCompiler.nativeTableElement(lowered);
        if (nativeTable != null) {
            java.util.List<java.util.Map<String, Object>> nativeRows =
                    new ArrayList<>();
            if (rows != null) {
                for (java.util.Map<String, Object> row : rows) {
                    java.util.Map<String, Object> copy =
                            new HashMap<>(row);
                    if (maskedFieldKeys != null) {
                        maskedFieldKeys.forEach(copy::remove);
                    }
                    // S8 hidden tie-breaker aliases for the
                    // native subdataset sort (compiler
                    // addTieSortField); masked values were
                    // removed above, so no ordering oracle.
                    for (java.util.Map.Entry<String, Object> e
                            : new ArrayList<>(copy.entrySet())) {
                        if (!e.getKey().startsWith("__")) {
                            copy.put("__tie_" + e.getKey(),
                                    e.getValue());
                            copy.put("__tie2_" + e.getKey(),
                                    e.getValue());
                        }
                    }
                    nativeRows.add(copy);
                }
            }
            for (java.util.Map<String, Object> table
                    : JasperDesignCompiler
                            .nativeTableElements(lowered)) {
                TableInput input = tables.get(
                        String.valueOf(table.get("key")));
                if (input == null) {
                    params.put(JasperDesignCompiler
                            .nativeRowsParameter(table),
                            nativeRows);
                    continue;
                }
                // Own subDataset: this table's authorised rows,
                // merge-sorted by its own groups, masked fields
                // stripped, tie aliases copied like the root.
                java.util.List<java.util.Map<String, Object>>
                        ownRows = new ArrayList<>();
                int ownIndex = 0;
                for (java.util.Map<String, Object> row
                        : ReportGroupMerge.sortedRows(
                                ReportTableSemantics
                                        .scopedDefinition(
                                                definition,
                                                table),
                                input.rows())) {
                    java.util.Map<String, Object> copy =
                            new HashMap<>(row);
                    // Per-table row index in printed order:
                    // zebra / summary-first-row clones key on
                    // __zebraIndex inside the subdataset, and
                    // own-dataset rows never passed the root
                    // indexing above.
                    copy.put("__zebraIndex", ownIndex++);
                    input.maskedFields().forEach(copy::remove);
                    for (java.util.Map.Entry<String, Object> e
                            : new ArrayList<>(copy.entrySet())) {
                        if (!e.getKey().startsWith("__")) {
                            copy.put("__tie_" + e.getKey(),
                                    e.getValue());
                            copy.put("__tie2_" + e.getKey(),
                                    e.getValue());
                        }
                    }
                    ownRows.add(copy);
                }
                params.put(JasperDesignCompiler
                        .nativeRowsParameter(table), ownRows);
            }
            // Native free bands (title/page/summary) print on the
            // empty main row: their FIELD/placeholder/printWhen
            // reads bind to first-row hidden parameters, supplied
            // here from the first authorised row in renderer row
            // order (resolver-sorted, merge-group sorted above).
            // Masked fields are stripped
            // to null without being read -- the compiler taint gate
            // already prints *** for masked values and refuses
            // masked printWhen, this is defence in depth. Put
            // after client/catalog parameters so a template or
            // caller can never override the document header values;
            // no rows means every first-row value is null (blank
            // header, printWhen comparisons false), never a crash.
            Map<String, Object> firstRow =
                    rows == null || rows.isEmpty()
                            ? null : rows.get(0);
            for (String field : JasperDesignCompiler
                    .nativeFirstRowFields(lowered)) {
                params.put(JasperDesignCompiler
                                .nativeFirstRowParameter(field),
                        firstRow == null
                                || (maskedFieldKeys != null
                                        && maskedFieldKeys
                                                .contains(field))
                                ? null : firstRow.get(field));
            }
        }
        boolean dynamicJasper = ReportTableEngine
                .resolveReportEngine(definition).engine()
                == ReportTableEngine.DYNAMICJASPER;
        @SuppressWarnings("unchecked")
        Collection<Map<String, ?>> fillData = dynamicJasper
                ? (Collection<Map<String, ?>>) (Collection<?>)
                        dynamicJasperRows(definition, rows,
                                maskedFieldKeys)
                : data;
        try {
            JasperPrint print = JasperFillManager
                    .getInstance(ReportJasperContext.create())
                    .fill(
                    report, params,
                    nativeTable != null
                            ? new JREmptyDataSource(1)
                            : new JRMapCollectionDataSource(fillData));
            // MERGE_ROWS rowspan stretch + continuation repeat;
            // no-op for master-detail prints (no merge anchors).
            ReportGroupMerge.applyToPrint(print);
            if (dynamicJasper) {
                deferFinalNoteAfterGrandTotal(print);
            }
            shrinkFormattedTextToFit(print);
            guardFontCoverage(print);
            if (!isDataExport(format) && limits.maxPages() > 0
                    && print.getPages().size() > limits.maxPages()) {
                throw new PageLimitExceeded(format,
                        limits.maxPages(), -1,
                        rows == null ? 0 : rows.size());
            }
            return new Filled(print, virtualizer);
        } catch (MaxPagesGovernorException governor) {
            if (virtualizer != null) {
                virtualizer.cleanup();
            }
            throw new PageLimitExceeded(format, limits.maxPages(),
                    -1, rows == null ? 0 : rows.size());
        } catch (TimeoutGovernorException governor) {
            if (virtualizer != null) {
                virtualizer.cleanup();
            }
            throw new RenderTimeout();
        } catch (JRException | RuntimeException e) {
            if (virtualizer != null) {
                virtualizer.cleanup();
            }
            // QA MISSING F-03: a coded refusal raised inside a
            // generated expression (barcode data invalid for its
            // symbology) reaches here wrapped by Jasper; surface
            // the coded IllegalArgumentException itself so the
            // service maps it to 400 with the code, not a generic
            // 500. Uncoded failures keep their original shape.
            IllegalArgumentException coded = codedRefusal(e);
            if (coded != null) {
                throw coded;
            }
            throw e;
        }
    }

    /** Round 3 Must 2 fail-closed: text no bundled font can
     *  render must stop the export with the code point named,
     *  never print blank/tofu silently (case-16). Data exports
     *  (XLSX/CSV) keep the code points in the file itself, so
     *  the guard runs on the shared fill for every format and
     *  the message tells the author exactly what to fix. */
    private static void guardFontCoverage(JasperPrint print) {
        for (JRPrintPage page : print.getPages()) {
            guardFontCoverage(page.getElements());
        }
    }

    /** Recurse into frames: table/matrix cells print as
     *  JRPrintText nested in JRPrintFrame, so a top-level-only
     *  scan let uncovered glyphs in cells vanish silently
     *  (Đội A, 2026-12-29). */
    private static void guardFontCoverage(
            java.util.List<net.sf.jasperreports.engine
                    .JRPrintElement> elements) {
        for (net.sf.jasperreports.engine.JRPrintElement element
                : elements) {
            if (element instanceof JRPrintFrame frame) {
                guardFontCoverage(frame.getElements());
            } else if (element instanceof JRPrintText text) {
                int cp = com.example.spike.report.domain
                        .ReportFonts.firstUncoveredCodePoint(
                                text.getFullText());
                if (cp >= 0) {
                    throw new IllegalArgumentException(
                            "FONT_COVERAGE U+"
                            + Integer.toHexString(cp)
                                    .toUpperCase()
                            + " ("
                            + Character.UnicodeScript.of(cp)
                            + ") chua co phong dong goi; "
                            + "sua noi dung hoac bo sung phong");
                }
            }
        }
    }
    /**
     * The coded (REPORT_*) IllegalArgumentException in a cause
     * chain, or null. Only our own authored refusals carry that
     * prefix; anything else is an internal failure and must not
     * be re-labelled as a client error.
     */
    static IllegalArgumentException codedRefusal(Throwable error) {
        Throwable current = error;
        for (int depth = 0; current != null && depth < 20;
                depth++) {
            if (current instanceof IllegalArgumentException coded
                    && coded.getMessage() != null
                    && coded.getMessage().startsWith("REPORT_")) {
                return coded;
            }
            if (current.getCause() == current) {
                break;
            }
            current = current.getCause();
        }
        return null;
    }

    /**
     * Report Gate RG-ORD-001 supplement for DynamicJasper: its
     * group-footer note prints inside the last group footer, i.e.
     * between the final Cộng and the grand total, breaking the
     * table row flow. Swap the final note row with the grand-total
     * row so closing order is detail -> Cộng -> TỔNG CỘNG -> Ghi
     * chú with continuous footer geometry. No-op when the note is
     * already after the grand total or on another page.
     */
    private static void deferFinalNoteAfterGrandTotal(
            JasperPrint print) {
        for (JRPrintPage page : print.getPages()) {
            List<net.sf.jasperreports.engine.JRPrintElement> elements =
                    new ArrayList<>(page.getElements());
            JRPrintText grand = null;
            JRPrintText note = null;
            for (var element : elements) {
                if (element instanceof JRPrintText text
                        && text.getFullText() != null) {
                    if (text.getFullText().contains("TỔNG CỘNG")) {
                        grand = text;
                    }
                    if (text.getFullText().strip()
                            .startsWith("Ghi chú:")) {
                        note = text;
                    }
                }
            }
            if (grand == null || note == null
                    || note.getY() >= grand.getY()) {
                continue;
            }
            int noteY = note.getY();
            int grandY = grand.getY();
            int rowHeight = Math.max(note.getHeight(),
                    grand.getHeight());
            boolean changed = false;
            net.sf.jasperreports.engine.JRPrintElement noteCopy = null;
            int lastGrandIndex = -1;
            for (int i = 0; i < elements.size(); i++) {
                if (elements.get(i) instanceof JRPrintText text
                        && Math.abs(text.getY() - grandY) <= 1) {
                    var copy = copyWithFontSize(print, text,
                            text.getFontSize());
                    copy.setY(noteY);
                    copy.setHeight(rowHeight);
                    elements.set(i, copy);
                    lastGrandIndex = i;
                    changed = true;
                } else if (elements.get(i) == note) {
                    var copy = copyWithFontSize(print, note,
                            note.getFontSize());
                    // Below the moved grand-total row, not at its
                    // old y: the two rows can be closer than the
                    // grand row height (blank footer cells grew
                    // it), and swapping y verbatim overlapped the
                    // note with the total.
                    copy.setY(noteY + rowHeight);
                    copy.setHeight(rowHeight);
                    elements.set(i, copy);
                    noteCopy = copy;
                    changed = true;
                }
            }
            if (noteCopy != null && lastGrandIndex >= 0) {
                // Keep stream order == visual order: exporters write
                // elements in list order, and text extraction (and
                // DOCX reading order) otherwise sees the deferred
                // note before the grand total it now follows.
                elements.remove(noteCopy);
                int grandIndex = -1;
                for (int i = 0; i < elements.size(); i++) {
                    if (elements.get(i) instanceof JRPrintText text
                            && Math.abs(text.getY() - noteY) <= 1) {
                        grandIndex = i;
                    }
                }
                elements.add(grandIndex + 1, noteCopy);
            }
            if (changed) {
                page.setElements(elements);
            }
        }
    }

    /**
     * Jasper SCALE_FONT stops shrinking once the wrapped text fits the
     * box height, but its line breaker splits after the minus sign and
     * underestimates the line count, so a very large negative amount in
     * a narrow column still loses its tail in PDF. Measure formatted
     * (number/date) text with real font metrics and shrink it to the
     * column width so the whole value prints on one line.
     *
     * <p>Slice A (2026-12-26): the available width is the cell inner
     * width (element width minus left/right padding and border), not
     * {@code width - 2}: with the default 4pt+4pt cell padding the old
     * estimate let a 987.653.333.345.679 detail cell and the grand
     * total overflow their inner box by ~9%, and the PDF exporter
     * wrapped the last digit onto a second line. The pass also
     * recurses into frames (crosstab/matrix/container cells live
     * there, so their huge measures never shrank), treats a newline
     * inside a formatted value as the wrap artefact it is instead of
     * skipping the cell, and marks a cell whose first strong
     * character is RTL as an RTL paragraph so Arabic/Hebrew values
     * shape in logical order in PDF/DOCX.
     */
    private static void shrinkFormattedTextToFit(JasperPrint print) {
        java.awt.font.FontRenderContext frc =
                new java.awt.font.FontRenderContext(null, true, true);
        Map<String, java.awt.Font> fonts = new HashMap<>();
        for (JRPrintPage page : print.getPages()) {
            List<net.sf.jasperreports.engine.JRPrintElement> elements =
                    new ArrayList<>(page.getElements());
            if (shrinkElements(print, elements, frc, fonts)) {
                page.setElements(elements);
            }
        }
    }

    private static boolean shrinkElements(JasperPrint print,
            List<net.sf.jasperreports.engine.JRPrintElement> elements,
            java.awt.font.FontRenderContext frc,
            Map<String, java.awt.Font> fonts) {
        boolean changed = false;
        for (int i = 0; i < elements.size(); i++) {
            var element = elements.get(i);
            if (element instanceof net.sf.jasperreports.engine
                    .JRPrintFrame frame) {
                // Frame element list is mutable in place.
                if (shrinkElements(print, frame.getElements(), frc,
                        fonts)) {
                    changed = true;
                }
                continue;
            }
            if (!(element instanceof JRPrintText text)
                    || text.getFullText() == null
                    || text.getFullText().isBlank()
                    || (text.getRotation() != null
                            && text.getRotation()
                                    != net.sf.jasperreports.engine.type
                                            .RotationEnum.NONE)) {
                continue;
            }
            boolean rtl = firstStrongIsRtl(text.getFullText())
                    && text.getRunDirection()
                            != net.sf.jasperreports.engine.type
                                    .RunDirectionEnum.RTL;
            float size = text.getFontSize();
            float shrunk = size;
            if (text.getPattern() != null) {
                // A formatted number/date is one logical line; a
                // newline in the print text is Jasper's wrap, and
                // measuring the joined value is what stops the
                // tail digit wrapping in the exporter.
                String value = text.getFullText()
                        .replace("\n", "").replace("\r", "");
                String key = text.isBold() + "|" + text.isItalic()
                        + "|" + size;
                java.awt.Font font = fonts.computeIfAbsent(key, k ->
                        new java.awt.Font(
                                // "Report Sans" is a Jasper font set
                                // (DejaVu Sans + Noto Emoji); digits
                                // and dates always come from DejaVu,
                                // so measure with that face, never an
                                // AWT substitute for the set name.
                                "DejaVu Sans",
                                (text.isBold() ? java.awt.Font.BOLD : 0)
                                        | (text.isItalic()
                                                ? java.awt.Font.ITALIC : 0),
                                Math.round(size)).deriveFont(size));
                double textWidth = font.getStringBounds(value, frc)
                        .getWidth();
                int padLeft = 0;
                int padRight = 0;
                if (text.getLineBox() != null) {
                    if (text.getLineBox().getLeftPadding() != null) {
                        padLeft = text.getLineBox().getLeftPadding();
                    }
                    if (text.getLineBox().getRightPadding() != null) {
                        padRight = text.getLineBox().getRightPadding();
                    }
                }
                // Inner width minus a 2pt border/rounding guard.
                double available = text.getWidth() - padLeft
                        - padRight - 2.0;
                if (textWidth > available && available > 0) {
                    // Floor 2pt, not 3.5pt: a 30-digit amount in a
                    // 24mm column still overflowed at 3.5pt and lost
                    // its tail in PDF (QA pagination torture). A
                    // tiny but complete number beats a clipped one;
                    // XLSX keeps the full numeric cell either way.
                    shrunk = (float) Math.max(2.0,
                            size * available / textWidth);
                }
            }
            if (shrunk < size || rtl) {
                // JRTemplatePrintText is immutable (setFontSize is
                // a no-op), so swap in a mutable copy.
                var copy = copyWithFontSize(print, text, shrunk);
                if (rtl) {
                    copy.setRunDirection(net.sf.jasperreports.engine
                            .type.RunDirectionEnum.RTL);
                }
                if (shrunk < size) {
                    // One line now: drop the wrap offsets Jasper
                    // computed at the larger size.
                    copy.setLineBreakOffsets(
                            JRPrintText.ZERO_LINE_BREAK_OFFSETS);
                    copy.setText(text.getFullText()
                            .replace("\n", "").replace("\r", ""));
                }
                elements.set(i, copy);
                changed = true;
            }
        }
        return changed;
    }

    /** First strong directional character is RTL (Arabic/Hebrew). */
    private static boolean firstStrongIsRtl(String text) {
        for (int i = 0; i < text.length();) {
            int cp = text.codePointAt(i);
            i += Character.charCount(cp);
            byte direction = Character.getDirectionality(cp);
            if (direction == Character.DIRECTIONALITY_RIGHT_TO_LEFT
                    || direction
                            == Character.DIRECTIONALITY_RIGHT_TO_LEFT_ARABIC
                    || direction
                            == Character.DIRECTIONALITY_RIGHT_TO_LEFT_EMBEDDING
                    || direction
                            == Character.DIRECTIONALITY_RIGHT_TO_LEFT_OVERRIDE) {
                return true;
            }
            if (direction == Character.DIRECTIONALITY_LEFT_TO_RIGHT
                    || direction
                            == Character.DIRECTIONALITY_LEFT_TO_RIGHT_EMBEDDING
                    || direction
                            == Character.DIRECTIONALITY_LEFT_TO_RIGHT_OVERRIDE) {
                return false;
            }
        }
        return false;
    }

    /** Mutable copy of a print text element at a smaller font size. */
    private static JRPrintText copyWithFontSize(JasperPrint print,
                                                JRPrintText source,
                                                float fontSize) {
        var copy = new net.sf.jasperreports.engine.base.JRBasePrintText(
                source.getDefaultStyleProvider());
        for (java.lang.reflect.Method getter
                : JRPrintText.class.getMethods()) {
            String name = getter.getName();
            if (getter.getParameterCount() != 0
                    || getter.getReturnType() == void.class
                    || !(name.startsWith("get") || name.startsWith("is"))
                    || name.equals("getClass")
                    || name.equals("getFullText")
                    || name.equals("getPropertiesMap")
                    || name.equals("getOrigin")) {
                continue;
            }
            String suffix = name.startsWith("get")
                    ? name.substring(3) : name.substring(2);
            try {
                java.lang.reflect.Method setter = copy.getClass()
                        .getMethod("set" + suffix,
                                getter.getReturnType());
                setter.invoke(copy, getter.invoke(source));
            } catch (ReflectiveOperationException ignored) {
                // No matching setter (derived/read-only property).
            }
        }
        copy.setText(source.getFullText());
        // JRBasePrintText has no setLineBox, so the reflection copy
        // above drops cell padding and borders: a shrunk footer
        // total lost its grid box. Copy the line box by hand.
        if (source.getLineBox() != null && copy.getLineBox() != null) {
            var from = source.getLineBox();
            var to = copy.getLineBox();
            to.setPadding(from.getOwnPadding());
            to.setTopPadding(from.getOwnTopPadding());
            to.setLeftPadding(from.getOwnLeftPadding());
            to.setBottomPadding(from.getOwnBottomPadding());
            to.setRightPadding(from.getOwnRightPadding());
            if (from.getPen() != null) {
                to.copyPen(from.getPen());
            }
            if (from.getTopPen() != null) {
                to.copyTopPen(from.getTopPen());
            }
            if (from.getLeftPen() != null) {
                to.copyLeftPen(from.getLeftPen());
            }
            if (from.getBottomPen() != null) {
                to.copyBottomPen(from.getBottomPen());
            }
            if (from.getRightPen() != null) {
                to.copyRightPen(from.getRightPen());
            }
        }
        for (String name : source.getPropertiesMap().getPropertyNames()) {
            copy.getPropertiesMap().setProperty(name,
                    source.getPropertiesMap().getProperty(name));
        }
        copy.setFontSize(fontSize);
        copy.setTextHeight(fontSize * 1.16f);
        return copy;
    }

    /** Tran trang hieu luc: XLSX khong phan trang (0 = tat). */
    private int effectiveMaxPages(Format format) {
        return isDataExport(format) ? 0 : limits.maxPages();
    }

    private JasperReport compiledReport(
            Map<String, Object> definition, Format format,
            java.util.Set<String> maskedFieldKeys,
            boolean asSubreport,
            Map<String, Map<String, ReportContentProfile
                    .ColumnContent>> contentProfile)
            throws JRException {
        return compiledReportInternal(definition, format,
                maskedFieldKeys, asSubreport, contentProfile, -1)
                .report();
    }

    private CompiledReport compiledReportInternal(
            Map<String, Object> definition, Format format,
            java.util.Set<String> maskedFieldKeys,
            boolean asSubreport,
            Map<String, Map<String, ReportContentProfile
                    .ColumnContent>> contentProfile,
            int outermostGroupCount)
            throws JRException {
        // Content geometry is part of the compiled design: the
        // cache key carries the rounded profile, so two datasets
        // with different money magnitudes never share a layout.
        // S12: MERGE_ROWS over a legacy DYNAMICJASPER table
        // resolves FLATTEN — it must not silently take the
        // DynamicJasper compiler (no dynamic rowspan there).
        boolean dynamicJasper = ReportTableEngine
                .resolveReportEngine(definition).engine()
                == ReportTableEngine.DYNAMICJASPER;
        String cacheKey = compileCacheKey(definition, format,
                maskedFieldKeys) + (asSubreport ? ":sub" : "")
                + ":content=" + contentProfile
                + (dynamicJasper
                        ? ":dj:groups=" + outermostGroupCount : "");
        CompiledReport cached = COMPILE_CACHE.get(cacheKey);
        if (cached != null) {
            return cached;
        }
        // Fresh compiler per definition: it holds per-compile state
        // (synthetic footer aggregate variables); sharing one instance
        // across definitions leaks that state into the next compile
        // (variable referenced but never added) and races under
        // concurrent renders. Masked keys flow into the DAG taint gate.
        if (dynamicJasper) {
            if (asSubreport) {
                throw new InvalidDefinition(List.of(
                        new ReportValidationError(
                                "REPORT_DYNAMICJASPER_UNSUPPORTED",
                                "$.bands",
                                "Cách dựng bảng tự động chưa hỗ trợ "
                                        + "báo cáo con")));
            }
            DynamicJasperReportCompiler.Compiled djCompiled;
            COMPILE_LOCK.lock();
            try {
                djCompiled = new DynamicJasperReportCompiler()
                        .compileWithParameters(definition,
                                maskedFieldKeys, contentProfile,
                                outermostGroupCount);
            } catch (JasperDesignCompiler.MaskedDependency masked) {
                throw maskedDependency(masked);
            } finally {
                COMPILE_LOCK.unlock();
            }
            applyGovernorProperties(djCompiled.report(), format);
            CompiledReport compiled = new CompiledReport(
                    djCompiled.report(), djCompiled.fillParameters());
            COMPILE_CACHE.put(cacheKey, compiled);
            return compiled;
        }
        JasperDesign design;
        try {
            design = new JasperDesignCompiler()
                    .compile(definition, maskedFieldKeys,
                            asSubreport, contentProfile);
        } catch (JasperDesignCompiler.MaskedDependency masked) {
            throw new InvalidDefinition(List.of(new ReportValidationError(
                    "REPORT_MASKED_AGGREGATE", "$.bands",
                    "Dữ liệu bị che quyền đang nuôi tổng hợp/nhóm/biểu đồ "
                            + masked.nodeIds()
                            + "; báo cáo bị từ chối thay vì lộ giá trị "
                            + "qua tổng hoặc tỷ lệ")));
        }
        applyGovernors(design, format);
        // Jasper's class compiler writes a temp .java/.class named
        // from the report name; concurrent compiles of the same
        // report with different content geometry collide on that
        // file ("Error loading byte data" in-process, "error
        // reading ... .java" across processes sharing /tmp, seen
        // 2026-12-26 with parallel report slices on one host).
        // Give every compile its own temp directory and still
        // serialize the compile step in-process; design building
        // and filling stay parallel. The directory is removed
        // after the compile either way.
        java.nio.file.Path compileTemp = null;
        try {
            compileTemp = java.nio.file.Files.createTempDirectory(
                    "report-compile-");
            design.getPropertiesMap().setProperty(
                    "net.sf.jasperreports.compiler.temp.dir",
                    compileTemp.toString());
        } catch (java.io.IOException ignored) {
            // Fall back to the shared temp dir + lock below.
            compileTemp = null;
        }
        JasperReport report;
        COMPILE_LOCK.lock();
        try {
            report = JasperCompileManager
                    .getInstance(ReportJasperContext.create())
                    .compile(design);
        } finally {
            COMPILE_LOCK.unlock();
            if (compileTemp != null) {
                try (var stream = java.nio.file.Files
                        .list(compileTemp)) {
                    stream.forEach(path -> {
                        try {
                            java.nio.file.Files.deleteIfExists(path);
                        } catch (java.io.IOException ignored) {
                            // Temp cleanup is best-effort.
                        }
                    });
                } catch (java.io.IOException ignored) {
                    // Temp cleanup is best-effort.
                }
                try {
                    java.nio.file.Files.deleteIfExists(compileTemp);
                } catch (java.io.IOException ignored) {
                    // Temp cleanup is best-effort.
                }
            }
        }
        int maxPages = effectiveMaxPages(format);
        report.getPropertiesMap().setProperty(
                MaxPagesGovernor.PROPERTY_MAX_PAGES_ENABLED,
                String.valueOf(maxPages > 0));
        report.getPropertiesMap().setProperty(
                MaxPagesGovernor.PROPERTY_MAX_PAGES,
                String.valueOf(Math.max(maxPages, 1)));
        report.getPropertiesMap().setProperty(
                TimeoutGovernor.PROPERTY_TIMEOUT_ENABLED, "true");
        report.getPropertiesMap().setProperty(
                TimeoutGovernor.PROPERTY_TIMEOUT,
                String.valueOf(limits.timeoutMillis()));
        CompiledReport compiled = new CompiledReport(report,
                Map.of());
        COMPILE_CACHE.put(cacheKey, compiled);
        return compiled;
    }

    private InvalidDefinition maskedDependency(
            JasperDesignCompiler.MaskedDependency masked) {
        return new InvalidDefinition(List.of(new ReportValidationError(
                "REPORT_MASKED_AGGREGATE", "$.bands",
                "Dữ liệu bị che quyền đang nuôi tổng hợp/nhóm/biểu đồ "
                        + masked.nodeIds()
                        + "; báo cáo bị từ chối thay vì lộ giá trị "
                        + "qua tổng hoặc tỷ lệ")));
    }

    private void applyGovernorProperties(JasperReport report,
                                         Format format) {
        int maxPages = effectiveMaxPages(format);
        report.getPropertiesMap().setProperty(
                MaxPagesGovernor.PROPERTY_MAX_PAGES_ENABLED,
                String.valueOf(maxPages > 0));
        report.getPropertiesMap().setProperty(
                MaxPagesGovernor.PROPERTY_MAX_PAGES,
                String.valueOf(Math.max(maxPages, 1)));
        report.getPropertiesMap().setProperty(
                TimeoutGovernor.PROPERTY_TIMEOUT_ENABLED, "true");
        report.getPropertiesMap().setProperty(
                TimeoutGovernor.PROPERTY_TIMEOUT,
                String.valueOf(limits.timeoutMillis()));
    }

    /** Distinct outermost groups (null/blank coalesced to one). */
    private int outermostGroupCount(Map<String, Object> definition,
                                    List<Map<String, Object>> rows) {
        java.util.List<java.util.Map<String, Object>> groups =
                definition.get("groups") instanceof java.util.List<?> raw
                        ? raw.stream()
                                .filter(java.util.Map.class::isInstance)
                                .map(m -> (java.util.Map<String, Object>) m)
                                .toList()
                        : java.util.List.of();
        if (groups.isEmpty() || rows == null) {
            return -1;
        }
        String field = String.valueOf(groups.get(0).get("field"));
        long distinct = rows.stream()
                .map(row -> {
                    Object value = row.get(field);
                    return value == null
                            || String.valueOf(value).isBlank()
                            ? null : value;
                })
                .distinct().count();
        return (int) Math.min(Integer.MAX_VALUE, distinct);
    }

    /**
     * DynamicJasper fill rows: authorised rows copied with masked
     * fields stripped (defence in depth behind the compiler taint
     * gate), stable-sorted group-first then dataset sort, with the
     * synthetic row-number field injected when the table enables it.
     */
    /**
     * DynamicJasper crosstab silently drops column buckets past
     * what fits the page (QA 2026-12-27 F2: 60 buckets in, 10 out,
     * no error). Fail closed past the proven fit instead of
     * printing a partial matrix.
     */
    private void guardDynamicJasperCrosstab(
            Map<String, Object> definition,
            List<Map<String, Object>> rows) {
        if (ReportTableEngine.resolveReportEngine(definition)
                        .engine()
                        != ReportTableEngine.DYNAMICJASPER
                || rows == null) {
            return;
        }
        for (Map<String, Object> element
                : JasperDesignCompiler.allElements(definition)) {
            if (!"CROSSTAB".equals(
                    String.valueOf(element.get("type")))) {
                continue;
            }
            Map<String, Object> spec = element.get("crosstab")
                    instanceof Map<?, ?> raw
                    ? (Map<String, Object>) raw : Map.of();
            String columnField = String.valueOf(
                    spec.get("columnField"));
            long buckets = rows.stream()
                    .map(row -> row.get(columnField))
                    .distinct().count();
            if (buckets > 10) {
                throw new InvalidDefinition(List.of(
                        new ReportValidationError(
                                "REPORT_DYNAMICJASPER_UNSUPPORTED",
                                "$.bands",
                                "Bảng chéo quá nhiều cột cho cách "
                                        + "dựng tự động; chọn cách "
                                        + "dựng chuẩn")));
            }
        }
    }

    private List<Map<String, Object>> dynamicJasperRows(
            Map<String, Object> definition,
            List<Map<String, Object>> rows,
            java.util.Set<String> maskedFieldKeys) {
        List<Map<String, Object>> out = new ArrayList<>();
        if (rows != null) {
            for (Map<String, Object> row : rows) {
                Map<String, Object> copy = new HashMap<>(row);
                if (maskedFieldKeys != null) {
                    maskedFieldKeys.forEach(copy::remove);
                }
                out.add(copy);
            }
        }
        java.util.List<java.util.Map<String, Object>> groups =
                definition.get("groups") instanceof java.util.List<?> raw
                        ? raw.stream()
                                .filter(java.util.Map.class::isInstance)
                                .map(m -> (java.util.Map<String, Object>) m)
                                .toList()
                        : java.util.List.of();
        java.util.Map<String, Object> dataset =
                definition.get("dataset") instanceof java.util.Map<?, ?> ds
                        ? (java.util.Map<String, Object>) ds
                        : java.util.Map.of();
        java.util.List<java.util.Map<String, Object>> sorts =
                dataset.get("sort") instanceof java.util.List<?> raw
                        ? raw.stream()
                                .filter(java.util.Map.class::isInstance)
                                .map(m -> (java.util.Map<String, Object>) m)
                                .toList()
                        : java.util.List.of();
        java.util.Map<String, String> groupDirections =
                new java.util.HashMap<>();
        for (java.util.Map<String, Object> sort : sorts) {
            groupDirections.putIfAbsent(
                    String.valueOf(sort.get("field")),
                    String.valueOf(sort.get("direction")));
        }
        out.sort((a, b) -> {
            for (java.util.Map<String, Object> group : groups) {
                int cmp = compareValues(
                        a.get(String.valueOf(group.get("field"))),
                        b.get(String.valueOf(group.get("field"))));
                if (cmp != 0) {
                    // B4: group direction is authorable; the
                    // group loop must honour DESC instead of
                    // returning ASC before the sort loop runs.
                    return "DESC".equals(groupDirections.get(
                            String.valueOf(group.get("field"))))
                            ? -cmp : cmp;
                }
            }
            for (java.util.Map<String, Object> sort : sorts) {
                int cmp = compareValues(
                        a.get(String.valueOf(sort.get("field"))),
                        b.get(String.valueOf(sort.get("field"))));
                if (cmp != 0) {
                    return "DESC".equals(
                            String.valueOf(sort.get("direction")))
                            ? -cmp : cmp;
                }
            }
            return 0;
        });
        Map<String, Object> tableElement = ReportTableEngine
                .tableElement(definition,
                        ReportTableEngine.DYNAMICJASPER);
        java.util.Map<String, Object> table = tableElement == null
                ? java.util.Map.of()
                : (java.util.Map<String, Object>) tableElement
                        .getOrDefault("table", java.util.Map.of());
        java.util.Map<String, Object> rowNumber =
                table.get("rowNumber") instanceof java.util.Map<?, ?> rn
                        ? (java.util.Map<String, Object>) rn
                        : java.util.Map.of();
        if (Boolean.TRUE.equals(rowNumber.get("enabled"))) {
            boolean groupScope = "GROUP".equals(
                    String.valueOf(rowNumber.get("scope")))
                    && !groups.isEmpty();
            String groupField = groupScope
                    ? String.valueOf(groups.get(0).get("field")) : null;
            int counter = 0;
            Object previous = null;
            boolean first = true;
            for (Map<String, Object> row : out) {
                Object current = groupScope
                        ? row.get(groupField) : null;
                if (first || (groupScope
                        && !java.util.Objects.equals(previous,
                                current))) {
                    counter = 0;
                    first = false;
                }
                previous = current;
                row.put(DynamicJasperReportCompiler
                        .ROW_NUMBER_FIELD, ++counter);
            }
        }
        return out;
    }

    private int compareValues(Object a, Object b) {
        if (a == null || String.valueOf(a).isBlank()) {
            return b == null || String.valueOf(b).isBlank() ? 0 : -1;
        }
        if (b == null || String.valueOf(b).isBlank()) {
            return 1;
        }
        if (a instanceof String && b instanceof String) {
            int cmp = java.text.Collator.getInstance(
                    java.util.Locale.forLanguageTag("vi-VN"))
                    .compare((String) a, (String) b);
            return cmp != 0 ? cmp
                    : ((String) a).compareTo((String) b);
        }
        if (a instanceof Comparable<?> comparable
                && a.getClass().isInstance(b)) {
            @SuppressWarnings("unchecked")
            int cmp = ((Comparable<Object>) comparable).compareTo(b);
            return cmp;
        }
        return String.valueOf(a).compareTo(String.valueOf(b));
    }

    private String compileCacheKey(Map<String, Object> definition,
                                   Format format,
                                   java.util.Set<String> maskedFieldKeys) {
        // Canonical content hash: Map.toString collides for crafted
        // string values ({x="1, y=2"} vs {x="1", y="2"}), which
        // would serve another definition's compiled report.
        java.util.List<String> masked = new java.util.ArrayList<>(
                maskedFieldKeys == null ? java.util.Set.of()
                        : maskedFieldKeys);
        java.util.Collections.sort(masked);
        // D2: key carries engine + fence + locale/font inputs,
        // never tenant/user/row values. Masked field names stay
        // (they change the compiled taint gate, names only).
        String locale = String.valueOf(
                definition.getOrDefault("locale", "vi-VN"));
        return com.example.spike.report.domain.ReportContentHash
                .of(definition)
                + ":" + format.name()
                + ":engine=" + jasperEngineVersion()
                + ":fence=" + ReportJasperContext.configHash()
                + ":locale=" + locale
                + ":fonts=" + fontSetHash()
                + ":" + effectiveMaxPages(format)
                + ":" + limits.timeoutMillis()
                + ":masked=" + String.join(",", masked);
    }

    private void applyGovernors(JasperDesign design,
                                Format format) {
        int maxPages = effectiveMaxPages(format);
        design.getPropertiesMap().setProperty(
                MaxPagesGovernor.PROPERTY_MAX_PAGES_ENABLED,
                String.valueOf(maxPages > 0));
        design.getPropertiesMap().setProperty(
                MaxPagesGovernor.PROPERTY_MAX_PAGES,
                String.valueOf(Math.max(maxPages, 1)));
        design.getPropertiesMap().setProperty(
                TimeoutGovernor.PROPERTY_TIMEOUT_ENABLED, "true");
        design.getPropertiesMap().setProperty(
                TimeoutGovernor.PROPERTY_TIMEOUT,
                String.valueOf(limits.timeoutMillis()));
    }

    public byte[] render(Map<String, Object> definition,
                         List<Map<String, Object>> rows,
                         Map<String, Object> parameters,
                         Format format) throws JRException {
        return render(definition, rows, parameters, format, false);
    }

    public byte[] render(Map<String, Object> definition,
                         List<Map<String, Object>> rows,
                         Map<String, Object> parameters,
                         Format format,
                         Map<String, SubreportInput> subreports)
            throws JRException {
        return renderInternal(definition, rows, parameters, format,
                false, subreports == null ? Map.of() : subreports,
                false, java.util.Set.of());
    }

    /**
     * Sample export/preview: definition must declare sourceType
     * SAMPLE, watermark is forced (template cannot remove it) and the
     * caller audits {@code sample=true}. There is no flag that turns
     * this into a real export.
     */
    public byte[] renderSample(Map<String, Object> definition,
                               List<Map<String, Object>> rows,
                               Map<String, Object> parameters,
                               Format format) throws JRException {
        Map<String, Object> marked = new HashMap<>(definition);
        @SuppressWarnings("unchecked")
        Map<String, Object> page = definition.get("page")
                instanceof Map<?, ?> raw
                ? new HashMap<>((Map<String, Object>) raw)
                : new HashMap<>();
        page.put("watermark", SAMPLE_WATERMARK);
        marked.put("page", page);
        byte[] out = renderInternal(marked, rows, parameters, format,
                false, Map.of(), true, java.util.Set.of());
        if (format == Format.HTML) {
            String html = new String(out,
                    java.nio.charset.StandardCharsets.UTF_8);
            String banner = "<div style=\"font-weight:bold;"
                    + "font-size:20px;text-align:center\">"
                    + SAMPLE_WATERMARK + "</div>";
            html = html.replaceFirst("(?i)(<body[^>]*>)",
                    "$1" + java.util.regex.Matcher
                            .quoteReplacement(banner));
            return html.getBytes(
                    java.nio.charset.StandardCharsets.UTF_8);
        }
        if (format == Format.RTF) {
            String rtf = new String(out,
                    java.nio.charset.StandardCharsets.UTF_8);
            StringBuilder esc = new StringBuilder();
            for (char c : SAMPLE_WATERMARK.toCharArray()) {
                if (c < 128) {
                    esc.append(c);
                } else {
                    esc.append("\\u").append((int) c).append('?');
                }
            }
            String para = "{\\pard\\qc\\b\\fs32 " + esc
                    + "\\par}";
            int at = rtf.indexOf("{\\shp");
            if (at < 0) {
                at = rtf.indexOf("\\viewkind");
            }
            if (at >= 0) {
                rtf = rtf.substring(0, at) + para + rtf.substring(at);
            }
            return rtf.getBytes(
                    java.nio.charset.StandardCharsets.UTF_8);
        }
        if (format == Format.XLSX || format == Format.DOCX
                || format == Format.ODT || format == Format.PPTX) {
            // Background-band watermark is dropped by the OOXML/ODF
            // exporters; inject an explicit text marking so a sample
            // file can never pass as real data.
            return injectSampleMarking(out, format);
        }
        if (format == Format.CSV || format == Format.TEXT) {
            // The diagonal watermark is a raster; text formats
            // cannot carry it, so the sample marking rides as an
            // explicit first line instead of vanishing.
            byte[] mark = (SAMPLE_WATERMARK + "\n").getBytes(
                    java.nio.charset.StandardCharsets.UTF_8);
            byte[] joined = new byte[mark.length + out.length];
            System.arraycopy(mark, 0, joined, 0, mark.length);
            System.arraycopy(out, 0, joined, mark.length,
                    out.length);
            return joined;
        }
        return out;
    }

    /** Zip-entry text injection for sample marking (OOXML/ODF). */
    private static byte[] injectSampleMarking(byte[] zip, Format format)
            throws JRException {
        try {
            var bos = new ByteArrayOutputStream();
            try (var zin = new java.util.zip.ZipInputStream(
                    new java.io.ByteArrayInputStream(zip));
                 var zout = new java.util.zip.ZipOutputStream(bos)) {
                java.util.zip.ZipEntry e;
                java.util.List<Object[]> entries =
                        new java.util.ArrayList<>();
                while ((e = zin.getNextEntry()) != null) {
                    entries.add(new Object[] {e.getName(),
                            zin.readAllBytes()});
                }
                // ODF mimetype must lead the archive.
                entries.sort((a, b) -> Boolean.compare(
                        !"mimetype".equals(a[0]),
                        !"mimetype".equals(b[0])));
                for (Object[] entry : entries) {
                    byte[] data = (byte[]) entry[1];
                    String name = (String) entry[0];
                    String marked = markEntry(name, data, format);
                    var ne = new java.util.zip.ZipEntry(name);
                    if (name.equals("mimetype")) {
                        // ODF: mimetype first + stored.
                        ne.setMethod(java.util.zip.ZipEntry.STORED);
                        ne.setSize(data.length);
                        var crc = new java.util.zip.CRC32();
                        crc.update(data);
                        ne.setCrc(crc.getValue());
                    }
                    zout.putNextEntry(ne);
                    zout.write(marked == null ? data : marked.getBytes(
                            java.nio.charset.StandardCharsets.UTF_8));
                    zout.closeEntry();
                }
            }
            return bos.toByteArray();
        } catch (IOException ex) {
            throw new JRException("sample marking failed", ex);
        }
    }

    private static String markEntry(String name, byte[] data,
                                    Format format) {
        String xml = null;
        switch (format) {
            case XLSX -> {
                if (!name.matches("xl/worksheets/sheet\\d+\\.xml")) {
                    return null;
                }
                xml = new String(data,
                        java.nio.charset.StandardCharsets.UTF_8);
                if (xml.contains("<headerFooter")) {
                    return null;
                }
                String hf = "<headerFooter><oddHeader>&amp;C&amp;"
                        + "\"Arial,Bold\"&amp;14 " + SAMPLE_WATERMARK
                        + "</oddHeader><oddFooter>&amp;C&amp;"
                        + "\"Arial,Bold\"&amp;14 " + SAMPLE_WATERMARK
                        + "</oddFooter></headerFooter>";
                int at = xml.indexOf("<drawing");
                if (at < 0) {
                    at = xml.indexOf("</worksheet>");
                }
                return at < 0 ? null
                        : xml.substring(0, at) + hf + xml.substring(at);
            }
            case DOCX -> {
                if (!name.equals("word/document.xml")) {
                    return null;
                }
                xml = new String(data,
                        java.nio.charset.StandardCharsets.UTF_8);
                String para = "<w:p><w:r><w:rPr><w:b/>"
                        + "<w:sz w:val=\"32\"/></w:rPr><w:t>"
                        + SAMPLE_WATERMARK + "</w:t></w:r></w:p>";
                return xml.replaceFirst("(<w:body[^>]*>)",
                        "$1" + java.util.regex.Matcher
                                .quoteReplacement(para));
            }
            case ODT -> {
                if (!name.equals("content.xml")) {
                    return null;
                }
                xml = new String(data,
                        java.nio.charset.StandardCharsets.UTF_8);
                return xml.replaceFirst("(<office:text[^>]*>)",
                        "$1<text:p>" + SAMPLE_WATERMARK + "</text:p>");
            }
            case PPTX -> {
                if (!name.matches("ppt/slides/slide\\d+\\.xml")) {
                    return null;
                }
                xml = new String(data,
                        java.nio.charset.StandardCharsets.UTF_8);
                String shape = "<p:sp><p:nvSpPr><p:cNvPr id=\"9999\""
                        + " name=\"SampleMark\"/><p:cNvSpPr/><p:nvPr/>"
                        + "</p:nvSpPr><p:spPr><a:xfrm><a:off x=\"0\""
                        + " y=\"0\"/><a:ext cx=\"9144000\""
                        + " cy=\"457200\"/></a:xfrm><a:prstGeom"
                        + " prst=\"rect\"><a:avLst/></a:prstGeom>"
                        + "</p:spPr><p:txBody><a:bodyPr/><a:lstStyle/>"
                        + "<a:p><a:r><a:rPr lang=\"vi-VN\" sz=\"2400\""
                        + " b=\"1\"/><a:t>" + SAMPLE_WATERMARK
                        + "</a:t></a:r></a:p></p:txBody></p:sp>";
                int at = xml.indexOf("</p:spTree>");
                return at < 0 ? null
                        : xml.substring(0, at) + shape
                                + xml.substring(at);
            }
            default -> {
                return null;
            }
        }
    }

    /** draftSample: chi cho preview/sample chua chon nguon du lieu. */
    public byte[] render(Map<String, Object> definition,
                         List<Map<String, Object>> rows,
                         Map<String, Object> parameters,
                         Format format, boolean draftSample)
            throws JRException {
        return render(definition, rows, parameters, format, draftSample,
                java.util.Set.of());
    }

    /**
     * Render with runtime field masking: tainted outputs print *** and
     * tainted aggregates/groups/charts refuse (see compiler DAG gate).
     */
    public byte[] render(Map<String, Object> definition,
                         List<Map<String, Object>> rows,
                         Map<String, Object> parameters,
                         Format format, boolean draftSample,
                         java.util.Set<String> maskedFieldKeys)
            throws JRException {
        return renderInternal(definition, rows, parameters, format,
                draftSample, Map.of(), false,
                maskedFieldKeys == null ? java.util.Set.of()
                        : maskedFieldKeys);
    }

    public byte[] render(Map<String, Object> definition,
                         List<Map<String, Object>> rows,
                         Map<String, Object> parameters,
                         Format format, boolean draftSample,
                         java.util.Set<String> maskedFieldKeys,
                         Map<String, SubreportInput> subreports)
            throws JRException {
        return renderInternal(definition, rows, parameters, format,
                draftSample,
                subreports == null ? Map.of() : subreports, false,
                maskedFieldKeys == null ? java.util.Set.of()
                        : maskedFieldKeys);
    }

    /** PARITY28-B multi-table render: each own-dataset table
     *  reads its authorised rows; tables without an entry read
     *  the report rows. */
    public byte[] render(Map<String, Object> definition,
                         List<Map<String, Object>> rows,
                         Map<String, Object> parameters,
                         Format format, boolean draftSample,
                         java.util.Set<String> maskedFieldKeys,
                         Map<String, SubreportInput> subreports,
                         Map<String, TableInput> tables)
            throws JRException {
        return renderInternal(definition, rows, parameters, format,
                draftSample,
                subreports == null ? Map.of() : subreports, false,
                maskedFieldKeys == null ? java.util.Set.of()
                        : maskedFieldKeys,
                tables == null ? Map.of() : tables);
    }

    /** PARITY28-B multi-table fill (tests/oracle). */
    public JasperPrint fill(Map<String, Object> definition,
                            List<Map<String, Object>> rows,
                            Map<String, Object> parameters,
                            java.util.Set<String> maskedFieldKeys,
                            Map<String, TableInput> tables)
            throws JRException {
        return fillInternal(definition, rows, parameters, false,
                Format.PDF, Map.of(), false, 0,
                new java.util.HashSet<>(),
                maskedFieldKeys == null ? java.util.Set.of()
                        : maskedFieldKeys,
                tables == null ? Map.of() : tables).print();
    }

    private byte[] renderInternal(Map<String, Object> definition,
                                  List<Map<String, Object>> rows,
                                  Map<String, Object> parameters,
                                  Format format, boolean draftSample,
                                  Map<String, SubreportInput> subreports,
                                  boolean sampleSource,
                                  java.util.Set<String> maskedFieldKeys)
            throws JRException {
        return renderInternal(definition, rows, parameters, format,
                draftSample, subreports, sampleSource,
                maskedFieldKeys, Map.of());
    }

    private byte[] renderInternal(Map<String, Object> definition,
                                  List<Map<String, Object>> rows,
                                  Map<String, Object> parameters,
                                  Format format, boolean draftSample,
                                  Map<String, SubreportInput> subreports,
                                  boolean sampleSource,
                                  java.util.Set<String> maskedFieldKeys,
                                  Map<String, TableInput> tables)
            throws JRException {
        // PARITY28-D: XLSX and CSV are both data exports, so
        // formula sanitisation covers root rows, parameters
        // AND PARITY28-B own-dataset table rows (B sanitised
        // tables for XLSX only; CSV keeps the same fence).
        boolean spreadsheet = isDataExport(format);
        Map<String, TableInput> safeTables = tables;
        if (spreadsheet && !tables.isEmpty()) {
            Map<String, TableInput> sanitized = new HashMap<>();
            tables.forEach((key, input) -> sanitized.put(key,
                    new TableInput(sanitizeRows(input.rows()),
                            input.maskedFields())));
            safeTables = sanitized;
        }
        Filled filled = fillInternal(definition,
                spreadsheet ? sanitizeRows(rows) : rows,
                spreadsheet ? sanitizeParameters(parameters)
                        : parameters,
                draftSample, format, subreports, sampleSource, 0,
                new java.util.HashSet<>(), maskedFieldKeys,
                safeTables);
        BoundedOutputStream out = new BoundedOutputStream(
                limits.maxOutputBytes());
        try {
            JasperPrint print = filled.print();
            switch (format) {
                case PDF -> {
                    JRPdfExporter exporter = new JRPdfExporter(
                            ReportJasperContext.create());
                    exporter.setExporterInput(
                            new SimpleExporterInput(print));
                    exporter.setExporterOutput(
                            new SimpleOutputStreamExporterOutput(out));
                    SimplePdfExporterConfiguration config =
                            new SimplePdfExporterConfiguration();
                    config.setMetadataTitle(safeTitle(definition));
                    exporter.setConfiguration(config);
                    exporter.exportReport();
                }
                case XLSX -> {
                    guardPrintTextForXlsx(print);
                    JRXlsxExporter exporter = new JRXlsxExporter(
                            ReportJasperContext.create());
                    exporter.setExporterInput(
                            new SimpleExporterInput(print));
                    exporter.setExporterOutput(
                            new SimpleOutputStreamExporterOutput(out));
                    SimpleXlsxReportConfiguration config =
                            new SimpleXlsxReportConfiguration();
                    config.setOnePagePerSheet(false);
                    // detectCellType=true: so/ngay that (co
                    // pattern hoac kieu so) ghi numeric/date
                    // cell de Excel SUM/sap xep duoc, giu
                    // numFmt so/tien/phan tram/ngay. Text
                    // khong bi bien thanh so/cong thuc vi
                    // sanitizeCell (dong/tham so) va
                    // guardPrintTextForXlsx (text tinh/bieu
                    // thuc) da vo hieu hoa trigger = + - @ | %
                    // ke ca sau khoang trang/control.
                    config.setDetectCellType(true);
                    config.setWhitePageBackground(false);
                    // Print setup that a real spreadsheet honours
                    // (QA gate 2026-12-26 F1): fill ignores
                    // pagination, so the sheet page format is one
                    // tall page and Jasper cannot derive a paper
                    // size -- Calc/Excel then default to Letter
                    // with zero margins and clip the amount
                    // column. Restore the authored page geometry
                    // from the print (width/orientation/margins
                    // already reflect any landscape flip) and fit
                    // to one page wide, as tall as needed.
                    config.setIgnorePageMargins(false);
                    config.setFitWidth(1);
                    config.setFitHeight(0);
                    int[] paper = paperSizePt(print);
                    config.setPrintPageWidth(paper[0]);
                    config.setPrintPageHeight(paper[1]);
                    if (print.getTopMargin() != null) {
                        config.setPrintPageTopMargin(
                                print.getTopMargin());
                    }
                    if (print.getBottomMargin() != null) {
                        config.setPrintPageBottomMargin(
                                print.getBottomMargin());
                    }
                    if (print.getLeftMargin() != null) {
                        config.setPrintPageLeftMargin(
                                print.getLeftMargin());
                    }
                    if (print.getRightMargin() != null) {
                        config.setPrintPageRightMargin(
                                print.getRightMargin());
                    }
                    exporter.setConfiguration(config);
                    exporter.exportReport();
                }
                case RTF -> exportRtf(print, out);
                case TEXT -> exportText(print, out);
                case ODT -> exportOdt(print, out);
                case PPTX -> exportPptx(print, definition, out);
                case HTML -> exportHtml(print, out);
                case CSV -> exportCsv(print, out);
                case PNG -> exportPng(print, out);
                case DOCX -> {
                    // The DOCX grid exporter turns every print
                    // frame into its own row: a native table
                    // component (one frame per cell) exported as
                    // one cell per row with no gridSpan/vMerge
                    // structure. Unwrap borderless transparent
                    // frames to their children at absolute
                    // coordinates so the grid matches the print
                    // geometry (same cells PDF/XLSX already see).
                    // Only leaf cell frames unwrap: unwrapping
                    // container/band frames lost the last detail
                    // row of a group at a page break in DOCX.
                    unwrapPrintFramesForDocx(print);
                    JRDocxExporter exporter = new JRDocxExporter(
                            ReportJasperContext.create());
                    exporter.setExporterInput(
                            new SimpleExporterInput(print));
                    exporter.setExporterOutput(
                            new SimpleOutputStreamExporterOutput(out));
                    SimpleDocxReportConfiguration config =
                            new SimpleDocxReportConfiguration();
                    // QA gate 2026-12-26 F2: exact row height
                    // clips wrapped cell text in Writer/Word when
                    // their font metrics differ from fill metrics;
                    // flexible height lets the row grow (atLeast).
                    config.setFlexibleRowHeight(true);
                    config.setFramesAsNestedTables(false);
                    exporter.setConfiguration(config);
                    exporter.exportReport();
                }
            }
            byte[] exported = out.toByteArray();
            // Merged-cell border repair (column-group span,
            // uncovered leaf header, footer label span): Excel
            // needs the border on every cell of a merged range,
            // Word must not draw the interior edge of a vertical
            // merge. See ReportOfficeExportBorders.
            return switch (format) {
                case XLSX -> ReportOfficeExportBorders
                        .fixXlsxMergedBorders(exported);
                case DOCX -> ReportOfficeExportBorders
                        .fixDocxMergedBorders(exported);
                case PDF, HTML, CSV, PNG, RTF, TEXT, ODT, PPTX ->
                        exported;
            };
        } catch (OutputTooLarge tooLarge) {
            throw tooLarge;
        } catch (JRException | RuntimeException e) {
            // Exporter co the boc OutputTooLarge vao exception
            // rieng (ExceptionConverter) lam mat cause chain.
            if (out.exceeded) {
                throw new OutputTooLarge(limits.maxOutputBytes());
            }
            IllegalArgumentException coded = codedRefusal(e);
            if (coded != null) {
                throw coded;
            }
            throw e;
        } finally {
            if (filled.virtualizer() != null) {
                filled.virtualizer().cleanup();
            }
        }
    }


    static String jasperEngineVersion() {
        Package pkg = JasperReport.class.getPackage();
        String version = pkg == null ? null
                : pkg.getImplementationVersion();
        return version == null || version.isBlank()
                ? "unknown" : version;
    }

    static String fontSetHash() {
        return Integer.toHexString(com.example.spike.report.domain
                .ReportFonts.FAMILIES.hashCode());
    }

    /** HTML export: same JasperPrint as PDF (preview/export share
     * one fill), images embedded, hyperlinks ignored (href fence
     * is defence in depth; a report link must not become a
     * clickable javascript:/file: URL in an exported file). */
    private static void exportHtml(JasperPrint print,
                                   BoundedOutputStream out)
            throws JRException {
        HtmlExporter exporter = new HtmlExporter(
                ReportJasperContext.create());
        exporter.setExporterInput(new SimpleExporterInput(print));
        exporter.setExporterOutput(new SimpleHtmlExporterOutput(
                out, "UTF-8"));
        SimpleHtmlReportConfiguration reportConfig =
                new SimpleHtmlReportConfiguration();
        reportConfig.setEmbedImage(true);
        // Authored https hyperlinks stay clickable; the href
        // filter + validator scheme allowlist block javascript:/file:.
        reportConfig.setIgnoreHyperlink(false);
        reportConfig.setWhitePageBackground(true);
        exporter.setConfiguration(reportConfig);
        SimpleHtmlExporterConfiguration config =
                new SimpleHtmlExporterConfiguration();
        config.setHtmlHeader("<!DOCTYPE html><html lang=\"vi\">"
                + "<head><meta charset=\"UTF-8\"></head><body>");
        config.setHtmlFooter("</body></html>");
        exporter.setConfiguration(config);
        exporter.exportReport();
    }

    /** CSV export: data export like XLSX (ignore-pagination fill,
     * row/parameter/print-text formula guard) plus Jasper's own
     * escapeFormula and a UTF-8 BOM so Excel reads Vietnamese. */
    private static void exportCsv(JasperPrint print,
                                  BoundedOutputStream out)
            throws JRException {
        guardPrintTextForCsv(print);
        JRCsvExporter exporter = new JRCsvExporter(
                ReportJasperContext.create());
        exporter.setExporterInput(new SimpleExporterInput(print));
        exporter.setExporterOutput(new SimpleWriterExporterOutput(
                out, "UTF-8"));
        SimpleCsvExporterConfiguration config =
                new SimpleCsvExporterConfiguration();
        config.setFieldDelimiter(",");
        config.setRecordDelimiter("\r\n");
        config.setWriteBOM(true);
        config.setEscapeFormula(true);
        exporter.setConfiguration(config);
        exporter.exportReport();
    }

    /** RTF export (MISSING-A): JasperReports core JRRtfExporter
     * (already-adopted LGPL-3.0 library, no new dependency) on the
     * same paginated JasperPrint as PDF, so page cap, output cap
     * and the Report Gate geometry apply unchanged. */
    private static void exportRtf(JasperPrint print,
                                  BoundedOutputStream out)
            throws JRException {
        JRRtfExporter exporter = new JRRtfExporter(
                ReportJasperContext.create());
        exporter.setExporterInput(new SimpleExporterInput(print));
        exporter.setExporterOutput(new SimpleWriterExporterOutput(
                out, "UTF-8"));
        SimpleRtfReportConfiguration config =
                new SimpleRtfReportConfiguration();
        // Authored https hyperlinks stay clickable like HTML/DOCX;
        // the validator scheme allowlist blocks javascript:/file:.
        config.setIgnoreHyperlink(false);
        exporter.setConfiguration(config);
        exporter.exportReport();
    }

    /** Plain-text export (MISSING-A): JRTextExporter on the same
     * paginated print. Character grid is derived from the authored
     * page width so a full-width table line is not clipped at a
     * fixed 80 columns; UTF-8 with BOM so Vietnamese opens
     * correctly in Windows editors, CRLF line endings. */
    private static void exportText(JasperPrint print,
                                   BoundedOutputStream out)
            throws JRException {
        JRTextExporter exporter = new JRTextExporter(
                ReportJasperContext.create());
        exporter.setExporterInput(new SimpleExporterInput(print));
        exporter.setExporterOutput(new SimpleWriterExporterOutput(
                out, "UTF-8"));
        SimpleTextReportConfiguration reportConfig =
                new SimpleTextReportConfiguration();
        int pageWidth = Math.max(1, print.getPageWidth());
        int pageHeight = Math.max(1, print.getPageHeight());
        // ~5pt per character keeps A4 portrait near 119 columns:
        // wide enough for the authored table, still monospace.
        // Narrower only when a formatted value would otherwise
        // be silently truncated (see textCharWidth).
        float charWidth = textCharWidth(print);
        float charHeight = 10.0f;
        reportConfig.setCharWidth(charWidth);
        reportConfig.setCharHeight(charHeight);
        reportConfig.setPageWidthInChars(
                Math.max(40, Math.round(pageWidth / charWidth)));
        reportConfig.setPageHeightInChars(
                Math.max(20, Math.round(pageHeight / charHeight)));
        exporter.setConfiguration(reportConfig);
        SimpleTextExporterConfiguration config =
                new SimpleTextExporterConfiguration();
        config.setLineSeparator("\r\n");
        config.setPageSeparator("\r\n");
        config.setTrimLineRight(true);
        exporter.setConfiguration(config);
        // UTF-8 BOM, same rationale as CSV (Excel/editors on
        // Windows otherwise guess a legacy code page).
        try {
            out.write(new byte[] {(byte) 0xEF, (byte) 0xBB,
                    (byte) 0xBF});
        } catch (java.io.IOException e) {
            throw new JRException(e);
        }
        exporter.exportReport();
    }

    /**
     * Character width for TEXT export. The default 5pt grid
     * silently truncated a formatted VARIANCE footer in a
     * 22.5mm column to "118.749.99" (QA MISSING F-04) — a
     * partial number reads as a different amount, the exact
     * failure the money-no-ellipsis gate forbids in PDF. PDF
     * shrinks the font to fit; TEXT cannot, so the grid narrows
     * instead: charWidth drops just enough that every formatted
     * (pattern) value fits its cell on one line. Reports whose
     * formatted values already fit keep the 5pt grid byte-for-
     * byte. The 0.25pt floor bounds the grid (A4 portrait stays
     * under ~2,400 columns) for pathological values.
     */
    private static float textCharWidth(JasperPrint print) {
        float charWidth = 5.0f;
        for (JRPrintPage page : print.getPages()) {
            charWidth = textCharWidth(page.getElements(), charWidth);
        }
        return Math.max(0.25f, charWidth);
    }

    private static float textCharWidth(
            List<net.sf.jasperreports.engine.JRPrintElement> elements,
            float charWidth) {
        for (var element : elements) {
            if (element instanceof JRPrintFrame frame) {
                charWidth = textCharWidth(frame.getElements(),
                        charWidth);
                continue;
            }
            if (!(element instanceof JRPrintText text)
                    || text.getPattern() == null
                    || text.getFullText() == null
                    || (text.getRotation() != null
                            && text.getRotation()
                                    != net.sf.jasperreports.engine
                                            .type.RotationEnum.NONE)) {
                continue;
            }
            // A formatted number/date is one logical line; a
            // newline is Jasper's wrap artefact (same reading as
            // shrinkFormattedTextToFit).
            String value = text.getFullText()
                    .replace("\n", "").replace("\r", "").trim();
            if (value.isEmpty()) {
                continue;
            }
            int padLeft = 0;
            int padRight = 0;
            if (text.getLineBox() != null) {
                if (text.getLineBox().getLeftPadding() != null) {
                    padLeft = text.getLineBox().getLeftPadding();
                }
                if (text.getLineBox().getRightPadding() != null) {
                    padRight = text.getLineBox().getRightPadding();
                }
            }
            double available = text.getWidth() - padLeft - padRight;
            if (available <= 0) {
                continue;
            }
            // 2% guard for the exporter's rounding of the cell
            // box onto the character grid.
            float required = (float) (available * 0.98
                    / value.length());
            charWidth = Math.min(charWidth, required);
        }
        return charWidth;
    }

    /** ODT export (MISSING-A): JROdtExporter grid layout like
     * DOCX, so native-table cell frames unwrap first and row
     * height stays flexible under Writer font metrics. */
    private static void exportOdt(JasperPrint print,
                                  BoundedOutputStream out)
            throws JRException {
        unwrapPrintFramesForDocx(print);
        JROdtExporter exporter = new JROdtExporter(
                ReportJasperContext.create());
        exporter.setExporterInput(new SimpleExporterInput(print));
        exporter.setExporterOutput(
                new SimpleOutputStreamExporterOutput(out));
        SimpleOdtReportConfiguration config =
                new SimpleOdtReportConfiguration();
        config.setFlexibleRowHeight(true);
        config.setIgnoreHyperlink(false);
        exporter.setConfiguration(config);
        exporter.exportReport();
    }

    /** PPTX export (MISSING-A): JRPptxExporter, one slide per
     * print page at authored geometry; page cap therefore bounds
     * slide count exactly as it bounds PDF pages. */
    private void exportPptx(JasperPrint print,
                                   Map<String, Object> definition,
                                   BoundedOutputStream out)
            throws JRException {
        JRPptxExporter exporter = new JRPptxExporter(
                ReportJasperContext.create());
        exporter.setExporterInput(new SimpleExporterInput(print));
        exporter.setExporterOutput(
                new SimpleOutputStreamExporterOutput(out));
        SimplePptxReportConfiguration reportConfig =
                new SimplePptxReportConfiguration();
        reportConfig.setIgnoreHyperlink(false);
        exporter.setConfiguration(reportConfig);
        SimplePptxExporterConfiguration config =
                new SimplePptxExporterConfiguration();
        config.setMetadataTitle(safeTitle(definition));
        exporter.setConfiguration(config);
        exporter.exportReport();
    }

    /** Print-text formula guard for CSV: same neutralisation as
     * XLSX but without the Excel cell-length cap. */
    private static void guardPrintTextForCsv(JasperPrint print) {
        for (JRPrintPage page : print.getPages()) {
            List<net.sf.jasperreports.engine.JRPrintElement> elements =
                    new ArrayList<>(page.getElements());
            if (guardElements(print, elements)) {
                page.setElements(elements);
            }
        }
    }

    /** PNG export: every page rendered at 2x and stacked
     * vertically into one image; page cap already applied at
     * fill, output byte cap applies to the encoded PNG. */
    private static void exportPng(JasperPrint print,
                                  BoundedOutputStream out)
            throws JRException {
        int pages = Math.max(1, print.getPages().size());
        // Governor policy: valid data at the row cap exports in
        // every format, so a many-page report scales down to fit
        // one image (height cap 60.000px) instead of refusing;
        // small reports render at 2x.
        float zoom = Math.min(2.0f, 60_000f
                / Math.max(1, print.getPageHeight() * pages));
        int width = Math.max(1,
                Math.round(print.getPageWidth() * zoom));
        int pageHeight = Math.max(1,
                Math.round(print.getPageHeight() * zoom));
        long totalHeight = (long) pageHeight * pages;
        java.awt.image.BufferedImage image =
                new java.awt.image.BufferedImage(width,
                        (int) totalHeight,
                        java.awt.image.BufferedImage.TYPE_INT_RGB);
        java.awt.Graphics2D graphics = image.createGraphics();
        try {
            graphics.setColor(java.awt.Color.WHITE);
            graphics.fillRect(0, 0, width, (int) totalHeight);
            for (int page = 0; page < pages; page++) {
                JRGraphics2DExporter exporter =
                        new JRGraphics2DExporter(
                                ReportJasperContext.create());
                exporter.setExporterInput(
                        new SimpleExporterInput(print));
                SimpleGraphics2DExporterOutput output =
                        new SimpleGraphics2DExporterOutput();
                java.awt.Graphics2D pageGraphics =
                        (java.awt.Graphics2D) graphics.create(0,
                                page * pageHeight, width,
                                pageHeight);
                output.setGraphics2D(pageGraphics);
                exporter.setExporterOutput(output);
                SimpleGraphics2DReportConfiguration config =
                        new SimpleGraphics2DReportConfiguration();
                config.setZoomRatio(zoom);
                config.setWhitePageBackground(true);
                config.setPageIndex(page);
                exporter.setConfiguration(config);
                try {
                    exporter.exportReport();
                } finally {
                    pageGraphics.dispose();
                }
            }
        } finally {
            graphics.dispose();
        }
        try {
            if (!javax.imageio.ImageIO.write(image, "png", out)) {
                throw new JRException("PNG encoder unavailable");
            }
        } catch (java.io.IOException e) {
            if (out.exceeded) {
                throw new OutputTooLarge(20 * 1024 * 1024);
            }
            throw new JRException(e);
        }
    }

    private static void unwrapPrintFramesForDocx(
            JasperPrint print) {
        for (JRPrintPage page : print.getPages()) {
            List<JRPrintElement> flat = new ArrayList<>();
            unwrapElements(page.getElements(), 0, 0, flat);
            page.setElements(flat);
        }
    }

    // A frame carrying a rectangle (an authored container's
    // full-size border) stays wrapped: unwrapping exposes the
    // rectangle as a grid element spanning every row of the
    // container, and the DOCX grid exporter then drops text
    // above it. Native table cell frames carry no rectangle
    // (borders are line-box pens), so they still unwrap.
    private static void unwrapElements(
            List<JRPrintElement> elements, int offsetX,
            int offsetY, List<JRPrintElement> out) {
        for (JRPrintElement element : elements) {
            if (element instanceof JRPrintFrame frame
                    && isBorderlessTransparent(frame)
                    && frame.getElements().stream().noneMatch(
                            e -> e instanceof JRPrintFrame
                                    || e instanceof JRPrintRectangle)) {
                unwrapElements(frame.getElements(),
                        offsetX + frame.getX(),
                        offsetY + frame.getY(), out);
            } else {
                if ((offsetX != 0 || offsetY != 0)
                        && element instanceof JRBasePrintElement base) {
                    base.setX(base.getX() + offsetX);
                    base.setY(base.getY() + offsetY);
                }
                out.add(element);
            }
        }
    }

    private static boolean isBorderlessTransparent(
            JRPrintFrame frame) {
        if (frame.getMode() == ModeEnum.OPAQUE
                && frame.getBackcolor() != null) {
            return false;
        }
        JRLineBox box = frame.getLineBox();
        if (box == null) {
            return true;
        }
        return penWidth(box.getTopPen()) <= 0
                && penWidth(box.getBottomPen()) <= 0
                && penWidth(box.getLeftPen()) <= 0
                && penWidth(box.getRightPen()) <= 0;
    }

    private static float penWidth(
            net.sf.jasperreports.engine.base.JRBoxPen pen) {
        return pen == null || pen.getLineWidth() == null ? 0f
                : pen.getLineWidth();
    }

    /**
     * Authored paper size in points for XLSX print setup. The
     * print width/orientation survive ignore-pagination fill;
     * the height does not (one tall page), so match the width
     * against the supported sizes (A4/A5/Letter, either
     * orientation) and return the paired dimension. Unknown
     * widths keep the print width with an A4-ratio height so
     * fit-to-width still applies instead of Letter defaults.
     */
    private static int[] paperSizePt(JasperPrint print) {
        int width = print.getPageWidth();
        int[][] sizes = {{595, 842}, {420, 595}, {612, 792}};
        for (int[] size : sizes) {
            if (Math.abs(width - size[0]) <= 2) {
                return new int[]{size[0], size[1]};
            }
            if (Math.abs(width - size[1]) <= 2) {
                return new int[]{size[1], size[0]};
            }
        }
        return new int[]{width,
                (int) Math.round(width * 297.0 / 210.0)};
    }

    /**
     * Fills renderer-owned hidden parameters: sparkline/map images
     * aggregated from authorised rows and compiled subreports. A
     * subreport element without a server-resolved input is refused,
     * never rendered blank or fetched by key here.
     */
    private void addCatalogParameters(
            Map<String, Object> params, Map<String, Object> definition,
            List<Map<String, Object>> rows,
            Map<String, SubreportInput> subreports, boolean sampleSource,
            int depth, java.util.Set<String> chain, Format format)
            throws JRException {
        for (Map<String, Object> element
                : JasperDesignCompiler.allElements(definition)) {
            String type = String.valueOf(element.get("type"));
            String key = String.valueOf(element.get("key"));
            switch (type) {
                case "SPARKLINE" -> {
                    Map<String, Object> spec = specOf(element,
                            "sparkline");
                    if (spec.get("valueField") != null) {
                        String field = String.valueOf(
                                spec.get("valueField"));
                        List<java.math.BigDecimal> series = rows.stream()
                                .map(row -> row.get(field)
                                        instanceof java.math.BigDecimal bd
                                        ? bd
                                        : row.get(field)
                                                instanceof Number n
                                                ? new java.math
                                                        .BigDecimal(
                                                                n.toString())
                                                : null)
                                .toList();
                        params.put("__spark_" + key,
                                ElementImages.sparkline(series));
                    }
                }
                case "MAP" -> {
                    Map<String, Object> spec = specOf(element, "map");
                    if (spec.get("regionField") != null) {
                        params.put("__map_" + key,
                                ElementImages.tileMap(ElementImages
                                        .aggregateByRegion(rows,
                                                String.valueOf(spec.get(
                                                        "regionField")),
                                                String.valueOf(spec.get(
                                                        "valueField")),
                                                String.valueOf(spec.get(
                                                        "aggregation")))));
                    }
                }
                case "CHART" -> {
                    Map<String, Object> spec = specOf(element,
                            "chart");
                    params.put("__chartdata_" + key,
                            chartDataSource(spec, rows, params));
                }
                case "SUBREPORT" -> {
                    Map<String, Object> spec = specOf(element,
                            "subreport");
                    String reportKey = String.valueOf(
                            spec.get("reportKey"));
                    SubreportInput input = subreports.get(reportKey);
                    if (input == null && Boolean.TRUE.equals(
                            spec.get("placeholder"))) {
                        // ELE-05: empty warning frame, the rest
                        // of the report still previews/exports.
                        input = new SubreportInput(
                                placeholderSubreportDefinition(),
                                List.of(), java.util.Set.of());
                    }
                    if (input == null) {
                        throw new InvalidDefinition(List.of(
                                new ReportValidationError(
                                        "REPORT_SUBREPORT_UNRESOLVED",
                                        "$.bands",
                                        "Báo cáo con chưa được máy chủ"
                                                + " phân giải: "
                                                + reportKey)));
                    }
                    // Compile (validates) the nested definition and
                    // refuse cycles before Jasper sees it.
                    // Subreport rows are resolved by the service with
                    // their own masking; the parent masked set does not
                    // transfer across definitions.
                    fillInternal(input.definition(), input.rows(),
                            Map.of(), false, format, subreports,
                            sampleSource, depth + 1,
                            new java.util.HashSet<>(chain),
                            input.maskedFields() == null
                                    ? java.util.Set.of()
                                    : input.maskedFields());
                    params.put("__sub_" + key,
                            compiledReport(
                                    ReportFlowLayout.migrate(
                                            input.definition()),
                                    format,
                                    input.maskedFields() == null
                                            ? java.util.Set.of()
                                            : input.maskedFields(),
                                    true,
                                    ReportContentProfile.profile(
                                            input.definition(),
                                            input.rows(),
                                            input.maskedFields())));
                    // S6 binding: a native child fills its main
                    // dataset with one empty row and reads rows
                    // only through __native_rows_* parameters,
                    // exactly like a top-level native report.
                    // Passing child rows as the main datasource
                    // repeated the (empty) table once per row.
                    Map<String, Object> childDef =
                            ReportFlowLayout.migrate(
                                    input.definition());
                    java.util.List<Map<String, Object>> childRows =
                            com.example.spike.report.domain
                                    .ReportGroupMerge.sortedRows(
                                            childDef, input.rows());
                    java.util.Set<String> childMasked =
                            input.maskedFields() == null
                                    ? java.util.Set.of()
                                    : input.maskedFields();
                    Map<String, Object> childParams =
                            new HashMap<>();
                    String childLocale = String.valueOf(
                            childDef.getOrDefault("locale",
                                    "vi-VN"));
                    childParams.put(JRParameter.REPORT_LOCALE,
                            Locale.forLanguageTag(childLocale));
                    childParams.put(JRParameter.REPORT_TIME_ZONE,
                            TimeZone.getTimeZone(com.example.spike.report.domain
                                    .ReportMath.zoneOfDefinition(childDef)));
                    if (isDataExport(format)) {
                        childParams.put(
                                JRParameter.IS_IGNORE_PAGINATION,
                                true);
                    }
                    addCatalogParameters(childParams, childDef,
                            childRows, subreports, sampleSource,
                            depth + 1,
                            new java.util.HashSet<>(chain),
                            format);
                    childParams.putAll(ReportFinalTotals.compute(
                            childDef, childRows, Map.of(),
                            childMasked));
                    childParams.putAll(ReportCountIf.compute(
                            childDef, childRows, Map.of(),
                            childMasked));
                    java.util.Map<String, Object> childLowered =
                            ReportTableEngine
                                    .loweredDefinition(childDef);
                    java.util.Map<String, Object> childNative =
                            JasperDesignCompiler
                                    .nativeTableElement(
                                            childLowered);
                    if (childNative != null) {
                        java.util.List<Map<String, Object>>
                                nativeRows = new ArrayList<>();
                        if (childRows != null) {
                            for (Map<String, Object> row
                                    : childRows) {
                                Map<String, Object> copy =
                                        new HashMap<>(row);
                                childMasked.forEach(copy::remove);
                                nativeRows.add(copy);
                            }
                        }
                        for (Map<String, Object> table
                                : JasperDesignCompiler
                                        .nativeTableElements(
                                                childLowered)) {
                            childParams.put(JasperDesignCompiler
                                    .nativeRowsParameter(table),
                                    nativeRows);
                        }
                        Map<String, Object> firstRow =
                                childRows == null
                                        || childRows.isEmpty()
                                        ? null : childRows.get(0);
                        for (String field : JasperDesignCompiler
                                .nativeFirstRowFields(
                                        childLowered)) {
                            childParams.put(JasperDesignCompiler
                                    .nativeFirstRowParameter(field),
                                    firstRow == null
                                            || childMasked.contains(
                                                    field)
                                            ? null
                                            : firstRow.get(field));
                        }
                    }
                    params.put("__subparams_" + key, childParams);
                    if (childNative != null) {
                        params.put("__subdata_" + key,
                                new JREmptyDataSource(1));
                    } else {
                        @SuppressWarnings("unchecked")
                        Collection<Map<String, ?>> data =
                                (Collection<Map<String, ?>>)
                                        (Collection<?>) childRows;
                        params.put("__subdata_" + key,
                                new JRMapCollectionDataSource(data));
                    }
                }
                default -> {
                }
            }
        }
    }

    /**
     * One row per chart category in first-appearance order,
     * duplicate categories summed with BigDecimal. Category and
     * value expressions evaluate per authorised row; masked or
     * missing inputs refuse through the evaluator instead of
     * printing a partial chart.
     */
    private static JRMapCollectionDataSource chartDataSource(
            Map<String, Object> spec,
            List<Map<String, Object>> rows,
            Map<String, Object> params) {
        String chartType = String.valueOf(
                spec.getOrDefault("chartType", "COLUMN"));
        if ("GANTT".equals(chartType)) {
            return ganttDataSource(spec, rows, params);
        }
        Map<String, Object> categoryExpr = specOf(spec,
                "categoryExpression");
        Map<String, Object> valueExpr = specOf(spec,
                "valueExpression");
        Map<String, Object> seriesExpr = specOf(spec,
                "seriesExpression");
        boolean hasSeries = !seriesExpr.isEmpty();
        String defaultSeries = spec.get("title") instanceof String t
                && !t.isBlank() ? t : "Giá trị";
        ReportExpressionEvaluator evaluator =
                new ReportExpressionEvaluator();
        // key: category|series (or date|series); scatter raw.
        Map<String, Map<String, Object>> points =
                new java.util.LinkedHashMap<>();
        java.util.List<String> seriesOrder = new java.util.ArrayList<>();
        java.util.List<String> categoryOrder = new java.util.ArrayList<>();
        int scatterCount = 0;
        for (Map<String, Object> row
                : rows == null ? List.<Map<String, Object>>of()
                        : rows) {
            ReportExpressionEvaluator.Context ctx =
                    new ReportExpressionEvaluator.Context(
                            row, params, Map.of());
            Object category = evaluator.evaluate(categoryExpr, ctx);
            Object value = evaluator.evaluate(valueExpr, ctx);
            Object seriesValue = hasSeries
                    ? evaluator.evaluate(seriesExpr, ctx) : null;
            String series = seriesValue == null
                    ? defaultSeries : String.valueOf(seriesValue);
            if (!seriesOrder.contains(series)) {
                seriesOrder.add(series);
            }
            java.math.BigDecimal amount = value instanceof Number n
                    ? new java.math.BigDecimal(n.toString())
                    : java.math.BigDecimal.ZERO;
            if ("SCATTER".equals(chartType)) {
                if (++scatterCount > 2000) {
                    throw new IllegalArgumentException(
                            "REPORT_CHART_POINTS: biểu đồ phân tán"
                                    + " tối đa 2000 điểm");
                }
                Map<String, Object> point = new java.util.LinkedHashMap<>();
                point.put("__category", String.valueOf(category));
                point.put("__series", series);
                point.put("__value", amount);
                point.put("__x", category instanceof Number n
                        ? new java.math.BigDecimal(n.toString())
                        : java.math.BigDecimal.ZERO);
                point.put("__y", amount);
                point.put("__date", null);
                points.put("s" + scatterCount, point);
                continue;
            }
            java.util.Date date = null;
            String label;
            if ("TIME_SERIES".equals(chartType)) {
                date = toChartDate(category);
                if (date == null) {
                    continue;
                }
                label = String.valueOf(date.getTime());
            } else {
                label = category == null
                        ? "(Không có giá trị)"
                        : String.valueOf(category);
            }
            if (!categoryOrder.contains(label)) {
                categoryOrder.add(label);
            }
            // B4: pie/doughnut have no series dimension in the
            // Jasper dataset; aggregating per series produced
            // duplicate pie keys and crashed the fill when a
            // series expression was authored. Sum by category.
            boolean pieLike = "PIE".equals(chartType)
                    || "DOUGHNUT".equals(chartType);
            String key = pieLike ? label
                    : label + "\u0001" + series;
            Map<String, Object> point = points.get(key);
            if (point == null) {
                point = new java.util.LinkedHashMap<>();
                point.put("__category", label);
                point.put("__series", series);
                point.put("__value", java.math.BigDecimal.ZERO);
                point.put("__x", java.math.BigDecimal.ZERO);
                point.put("__y", java.math.BigDecimal.ZERO);
                point.put("__date", date);
                points.put(key, point);
            }
            point.put("__value",
                    ((java.math.BigDecimal) point.get("__value"))
                            .add(amount));
        }
        java.util.List<Map<String, Object>> data =
                new java.util.ArrayList<>(points.values());
        if ("TIME_SERIES".equals(chartType)) {
            data.sort(java.util.Comparator.comparing(
                    p -> (java.util.Date) p.get("__date")));
        }
        if ("STACKED_LINE".equals(chartType)) {
            // Cumulative per category in series order: LINE over
            // these values is the stacked-line reading.
            for (String label : categoryOrder) {
                java.math.BigDecimal running =
                        java.math.BigDecimal.ZERO;
                for (String series : seriesOrder) {
                    Map<String, Object> point =
                            points.get(label + "\u0001" + series);
                    if (point == null) {
                        point = new java.util.LinkedHashMap<>();
                        point.put("__category", label);
                        point.put("__series", series);
                        point.put("__x", java.math.BigDecimal.ZERO);
                        point.put("__y", java.math.BigDecimal.ZERO);
                        point.put("__date", null);
                        data.add(point);
                    }
                    running = running.add(point.get("__value")
                            instanceof java.math.BigDecimal bd
                            ? bd : java.math.BigDecimal.ZERO);
                    point.put("__value", running);
                }
            }
        }
        @SuppressWarnings("unchecked")
        java.util.List<Map<String, ?>> cast =
                (java.util.List<Map<String, ?>>) (java.util.List<?>) data;
        return new JRMapCollectionDataSource(cast);
    }

    /**
     * Gantt rows are tasks, not aggregates: one subdataset row per
     * authorised row, in input order, with the exact start/end
     * dates and progress fraction (0-1) the data carries. A task
     * without a name, a missing/reversed date range or progress
     * outside 0-1 refuses explicitly instead of printing a bar in
     * the wrong place.
     */
    private static JRMapCollectionDataSource ganttDataSource(
            Map<String, Object> spec,
            List<Map<String, Object>> rows,
            Map<String, Object> params) {
        Map<String, Object> taskExpr = specOf(spec, "categoryExpression");
        Map<String, Object> startExpr = specOf(spec, "startExpression");
        Map<String, Object> endExpr = specOf(spec, "endExpression");
        Map<String, Object> progressExpr = specOf(spec,
                "progressExpression");
        Map<String, Object> seriesExpr = specOf(spec, "seriesExpression");
        boolean hasSeries = !seriesExpr.isEmpty();
        String defaultSeries = spec.get("title") instanceof String t
                && !t.isBlank() ? t : "Tiến độ";
        ReportExpressionEvaluator evaluator =
                new ReportExpressionEvaluator();
        java.util.List<Map<String, Object>> data =
                new java.util.ArrayList<>();
        for (Map<String, Object> row
                : rows == null ? List.<Map<String, Object>>of() : rows) {
            if (data.size() >= 500) {
                throw new IllegalArgumentException(
                        "REPORT_CHART_GANTT: biểu đồ Gantt tối đa 500 "
                                + "công việc");
            }
            ReportExpressionEvaluator.Context ctx =
                    new ReportExpressionEvaluator.Context(
                            row, params, Map.of());
            Object task = evaluator.evaluate(taskExpr, ctx);
            String taskName = task == null ? "" : String.valueOf(task).trim();
            java.util.Date start = toChartDate(
                    evaluator.evaluate(startExpr, ctx));
            java.util.Date end = toChartDate(
                    evaluator.evaluate(endExpr, ctx));
            Object progressValue = progressExpr.isEmpty() ? null
                    : evaluator.evaluate(progressExpr, ctx);
            double progress = progressValue instanceof Number n
                    ? n.doubleValue() : 0.0;
            if (taskName.isEmpty() || start == null || end == null
                    || end.before(start)
                    || !Double.isFinite(progress)
                    || progress < 0.0 || progress > 1.0) {
                throw new IllegalArgumentException(
                        "REPORT_CHART_GANTT: công việc Gantt cần tên, "
                                + "ngày bắt đầu <= ngày kết thúc và tiến "
                                + "độ 0-1 (công việc: "
                                + (taskName.isEmpty() ? "(trống)" : taskName)
                                + ")");
            }
            Object seriesValue = hasSeries
                    ? evaluator.evaluate(seriesExpr, ctx) : null;
            Map<String, Object> point = new java.util.LinkedHashMap<>();
            point.put("__category", taskName);
            point.put("__series", seriesValue == null
                    ? defaultSeries : String.valueOf(seriesValue));
            point.put("__value", java.math.BigDecimal.ZERO);
            point.put("__x", java.math.BigDecimal.ZERO);
            point.put("__y", java.math.BigDecimal.ZERO);
            point.put("__date", start);
            point.put("__task", taskName);
            point.put("__start", start);
            point.put("__end", end);
            point.put("__progress", progress);
            data.add(point);
        }
        @SuppressWarnings("unchecked")
        java.util.List<Map<String, ?>> cast =
                (java.util.List<Map<String, ?>>) (java.util.List<?>) data;
        return new JRMapCollectionDataSource(cast);
    }

    private static java.util.Date toChartDate(Object value) {
        if (value instanceof java.util.Date d) {
            return d;
        }
        if (value instanceof java.time.LocalDate d) {
            return java.util.Date.from(d.atStartOfDay(
                    com.example.spike.report.domain.ReportMath.DEFAULT_ZONE)
                    .toInstant());
        }
        if (value instanceof java.time.LocalDateTime d) {
            return java.util.Date.from(d.atZone(
                    com.example.spike.report.domain.ReportMath.DEFAULT_ZONE)
                    .toInstant());
        }
        if (value instanceof String text && !text.isBlank()) {
            try {
                return toChartDate(java.time.LocalDate.parse(
                        text.trim().substring(0, 10)));
            } catch (RuntimeException e) {
                return null;
            }
        }
        return null;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> specOf(
            Map<String, Object> element, String name) {
        return element.get(name) instanceof Map<?, ?> map
                ? (Map<String, Object>) map : Map.of();
    }

    private String safeTitle(Map<String, Object> definition) {
        String name = String.valueOf(
                definition.getOrDefault("name", "Báo cáo"));
        return name.length() > 200 ? name.substring(0, 200) : name;
    }

    /** ByteArrayOutputStream chan vuot cap trong luc ghi. */
    private static final class BoundedOutputStream
            extends OutputStream {
        private final ByteArrayOutputStream delegate =
                new ByteArrayOutputStream();
        private final int cap;
        private boolean exceeded;

        BoundedOutputStream(int cap) {
            this.cap = cap;
        }

        @Override
        public void write(int b) {
            if (delegate.size() + 1 > cap) {
                exceeded = true;
                throw new OutputTooLarge(cap);
            }
            delegate.write(b);
        }

        @Override
        public void write(byte[] b, int off, int len)
                throws IOException {
            if (delegate.size() + len > cap) {
                exceeded = true;
                throw new OutputTooLarge(cap);
            }
            delegate.write(b, off, len);
        }

        byte[] toByteArray() {
            return delegate.toByteArray();
        }
    }

    /** ELE-05 placeholder child: one warning line, no data. */
    static Map<String, Object> placeholderSubreportDefinition() {
        Map<String, Object> mm12 = Map.of("value", 12.0,
                "unit", "mm");
        Map<String, Object> text = new java.util.LinkedHashMap<>();
        text.put("key", "placeholderText");
        text.put("type", "TEXT");
        text.put("x", Map.of("value", 0.0, "unit", "mm"));
        text.put("y", Map.of("value", 2.0, "unit", "mm"));
        text.put("width", Map.of("value", 170.0, "unit", "mm"));
        text.put("height", Map.of("value", 10.0, "unit", "mm"));
        text.put("text", "Báo cáo con chưa chọn — chọn báo cáo "
                + "đã xuất bản trong panel thuộc tính.");
        Map<String, Object> def = new java.util.LinkedHashMap<>();
        def.put("schemaVersion", 1);
        def.put("key", "subreport-placeholder");
        def.put("name", "Báo cáo con chưa chọn");
        def.put("locale", "vi-VN");
        def.put("page", Map.of("size", "A4",
                "orientation", "PORTRAIT",
                "margins", Map.of("top", mm12, "right", mm12,
                        "bottom", mm12, "left", mm12)));
        def.put("dataset", Map.of("sourceType", "RECORD_TYPE",
                "sourceKey", "subreport-placeholder",
                "maxRows", 100,
                "fields", List.of(Map.of("key", "placeholder",
                        "label", "Placeholder",
                        "type", "STRING"))));
        def.put("bands", List.of(
                Map.of("key", "title", "type", "TITLE",
                        "height", Map.of("value", 14.0,
                                "unit", "mm"),
                        "elements", List.of(text)),
                Map.of("key", "detail", "type", "DETAIL",
                        "height", Map.of("value", 8.0,
                                "unit", "mm"),
                        "elements", List.of())));
        return def;
    }
}
