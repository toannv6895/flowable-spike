package com.example.spike.report.application;

import com.example.spike.report.api.ReportValidationError;
import com.example.spike.report.domain.ElementImages;
import com.example.spike.report.domain.JasperDesignCompiler;
import com.example.spike.report.domain.ReportDefinitionValidator;
import net.sf.jasperreports.engine.DefaultJasperReportsContext;
import net.sf.jasperreports.engine.JRException;
import net.sf.jasperreports.engine.JasperCompileManager;
import net.sf.jasperreports.engine.JasperFillManager;
import net.sf.jasperreports.engine.JasperPrint;
import net.sf.jasperreports.engine.JasperReport;
import net.sf.jasperreports.engine.data.JRMapCollectionDataSource;
import net.sf.jasperreports.engine.export.ooxml.JRDocxExporter;
import net.sf.jasperreports.engine.export.ooxml.JRXlsxExporter;
import net.sf.jasperreports.export.SimpleDocxReportConfiguration;
import net.sf.jasperreports.export.SimpleExporterInput;
import net.sf.jasperreports.export.SimpleOutputStreamExporterOutput;
import net.sf.jasperreports.export.SimpleXlsxReportConfiguration;
import net.sf.jasperreports.pdf.JRPdfExporter;
import net.sf.jasperreports.pdf.SimplePdfExporterConfiguration;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.jar.JarFile;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Renders a validated report definition with already-authorised rows.
 * PDF is the canonical preview/print output; XLSX is a data export and
 * DOCX is best-effort layout (not pixel-identical to PDF). Validation is
 * re-run here so no caller can render an unvalidated definition.
 */
public final class JasperReportRenderer {

    public enum Format {
        PDF, XLSX, DOCX
    }

    /** Rendering refused because the definition failed validation. */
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
                                 List<Map<String, Object>> rows) {
    }

    public static final String SAMPLE_WATERMARK = "DỮ LIỆU MẪU";
    private static final int MAX_SUBREPORT_DEPTH = 2;

    private final ReportDefinitionValidator validator = new ReportDefinitionValidator();
    private final JasperDesignCompiler compiler = new JasperDesignCompiler();
    // Compiled-report cache keyed by definition hash: preview clicks
    // must not re-run javac every time (CPU DoS surface).
    private static final java.util.concurrent.ConcurrentHashMap<String, JasperReport>
            COMPILE_CACHE = new java.util.concurrent.ConcurrentHashMap<>();

    static {
        ensureCompilerClasspath();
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
                String entry = location.substring(boot)
                        .replaceAll("!/?$", "");
                Path extracted = Files.createTempFile(
                        "jasperreports-compiler-", ".jar");
                try (JarFile jar = new JarFile(new File(outer));
                     InputStream in = jar.getInputStream(
                             jar.getEntry(entry))) {
                    Files.copy(in, extracted,
                            StandardCopyOption.REPLACE_EXISTING);
                }
                extracted.toFile().deleteOnExit();
                classpath = extracted.toString();
            } else if (location.startsWith("file:")
                    && location.endsWith(".jar")) {
                classpath = Path.of(source.getLocation().toURI())
                        .toString();
            }
            if (classpath != null) {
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

    public JasperPrint fill(Map<String, Object> definition,
                            List<Map<String, Object>> rows,
                            Map<String, Object> parameters) throws JRException {
        return fill(definition, rows, parameters, Map.of(), false, 0,
                new java.util.HashSet<>());
    }

    public JasperPrint fill(Map<String, Object> definition,
                            List<Map<String, Object>> rows,
                            Map<String, Object> parameters,
                            Map<String, SubreportInput> subreports)
            throws JRException {
        return fill(definition, rows, parameters,
                subreports == null ? Map.of() : subreports, false, 0,
                new java.util.HashSet<>());
    }

    private JasperPrint fill(Map<String, Object> definition,
                             List<Map<String, Object>> rows,
                             Map<String, Object> parameters,
                             Map<String, SubreportInput> subreports,
                             boolean sample, int depth,
                             java.util.Set<String> chain)
            throws JRException {
        String sourceType = definition.get("dataset") instanceof Map<?, ?> ds
                ? String.valueOf(ds.get("sourceType")) : "";
        if (sample != "SAMPLE".equals(sourceType)) {
            // Hard separation: sample data never renders through the
            // real path and real sources never render as sample.
            throw new InvalidDefinition(List.of(
                    new ReportValidationError("REPORT_SAMPLE_SOURCE",
                            "$.dataset.sourceType",
                            sample ? "Xem mẫu chỉ nhận nguồn dữ liệu mẫu"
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
        List<ReportValidationError> errors = validator.validate(definition);
        if (!errors.isEmpty()) {
            throw new InvalidDefinition(errors);
        }
        String cacheKey = Integer.toHexString(
                definition.toString().hashCode())
                + ":" + definition.toString().length();
        JasperReport report = COMPILE_CACHE.get(cacheKey);
        if (report == null) {
            report = JasperCompileManager.compileReport(
                    compiler.compile(definition));
            if (COMPILE_CACHE.size() > 64) {
                COMPILE_CACHE.clear();
            }
            COMPILE_CACHE.put(cacheKey, report);
        }
        // Parameter allowlist: only parameters the definition declares
        // may be supplied; callers cannot override Jasper system
        // parameters (REPORT_LOCALE, data source, class loader...).
        Map<String, Object> params = new HashMap<>();
        if (parameters != null
                && definition.get("parameters") instanceof List<?> declared) {
            for (Object item : declared) {
                if (item instanceof Map<?, ?> parameter) {
                    String key = String.valueOf(parameter.get("key"));
                    if (parameters.containsKey(key)) {
                        params.put(key, parameters.get(key));
                    }
                }
            }
        }
        params.putIfAbsent(net.sf.jasperreports.engine.JRParameter.REPORT_LOCALE,
                Locale.forLanguageTag("vi-VN"));
        addCatalogParameters(params, definition, rows, subreports, sample,
                depth, chain);
        @SuppressWarnings("unchecked")
        Collection<Map<String, ?>> data =
                (Collection<Map<String, ?>>) (Collection<?>) rows;
        return JasperFillManager.fillReport(report, params,
                new JRMapCollectionDataSource(data));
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
            Map<String, SubreportInput> subreports, boolean sample,
            int depth, java.util.Set<String> chain) throws JRException {
        for (Map<String, Object> element
                : JasperDesignCompiler.allElements(definition)) {
            String type = String.valueOf(element.get("type"));
            String key = String.valueOf(element.get("key"));
            switch (type) {
                case "SPARKLINE" -> {
                    Map<String, Object> spec = specOf(element, "sparkline");
                    String field = String.valueOf(spec.get("valueField"));
                    List<java.math.BigDecimal> series = rows.stream()
                            .map(row -> row.get(field)
                                    instanceof java.math.BigDecimal bd
                                    ? bd : row.get(field) instanceof Number n
                                            ? new java.math.BigDecimal(
                                                    n.toString()) : null)
                            .toList();
                    params.put("__spark_" + key,
                            ElementImages.sparkline(series));
                }
                case "MAP" -> {
                    Map<String, Object> spec = specOf(element, "map");
                    params.put("__map_" + key, ElementImages.tileMap(
                            ElementImages.aggregateByRegion(rows,
                                    String.valueOf(spec.get("regionField")),
                                    String.valueOf(spec.get("valueField")),
                                    String.valueOf(spec.get("aggregation")))));
                }
                case "SUBREPORT" -> {
                    Map<String, Object> spec = specOf(element, "subreport");
                    String reportKey = String.valueOf(spec.get("reportKey"));
                    SubreportInput input = subreports.get(reportKey);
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
                    JasperPrint nestedCheck = fill(input.definition(),
                            input.rows(), Map.of(), subreports, sample,
                            depth + 1, new java.util.HashSet<>(chain));
                    if (nestedCheck == null) {
                        throw new IllegalStateException("subreport");
                    }
                    String cacheKey = Integer.toHexString(
                            input.definition().toString().hashCode())
                            + ":" + input.definition().toString().length();
                    JasperReport compiled = COMPILE_CACHE.get(cacheKey);
                    if (compiled == null) {
                        compiled = JasperCompileManager.compileReport(
                                compiler.compile(input.definition()));
                        COMPILE_CACHE.put(cacheKey, compiled);
                    }
                    params.put("__sub_" + key, compiled);
                    @SuppressWarnings("unchecked")
                    Collection<Map<String, ?>> data =
                            (Collection<Map<String, ?>>)
                                    (Collection<?>) input.rows();
                    params.put("__subdata_" + key,
                            new JRMapCollectionDataSource(data));
                }
                default -> {
                }
            }
        }
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> specOf(Map<String, Object> element,
                                              String name) {
        return element.get(name) instanceof Map<?, ?> map
                ? (Map<String, Object>) map : Map.of();
    }

    /** Spreadsheet formula injection guard for XLSX cells. */
    static Object sanitizeCell(Object value) {
        if (value instanceof String text && !text.isEmpty()
                && "=+-@\t\r".indexOf(text.charAt(0)) >= 0) {
            return "'" + text;
        }
        return value;
    }

    public byte[] render(Map<String, Object> definition,
                         List<Map<String, Object>> rows,
                         Map<String, Object> parameters,
                         Format format) throws JRException {
        return render(definition, rows, parameters, format, Map.of(),
                false);
    }

    public byte[] render(Map<String, Object> definition,
                         List<Map<String, Object>> rows,
                         Map<String, Object> parameters,
                         Format format,
                         Map<String, SubreportInput> subreports)
            throws JRException {
        return render(definition, rows, parameters, format,
                subreports == null ? Map.of() : subreports, false);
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
        Map<String, Object> page = definition.get("page")
                instanceof Map<?, ?> raw
                ? new HashMap<>((Map<String, Object>) raw) : new HashMap<>();
        page.put("watermark", SAMPLE_WATERMARK);
        marked.put("page", page);
        return render(marked, rows, parameters, format, Map.of(), true);
    }

    private byte[] render(Map<String, Object> definition,
                          List<Map<String, Object>> rows,
                          Map<String, Object> parameters,
                          Format format,
                          Map<String, SubreportInput> subreports,
                          boolean sample) throws JRException {
        List<Map<String, Object>> safeRows = rows;
        if (format == Format.XLSX) {
            // Formula injection guard applies to sample exports too.
            safeRows = rows.stream().map(row -> {
                Map<String, Object> copy = new HashMap<>();
                row.forEach((k, v) -> copy.put(k, sanitizeCell(v)));
                return copy;
            }).toList();
        }
        JasperPrint print = fill(definition, safeRows, parameters,
                subreports, sample, 0, new java.util.HashSet<>());
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        switch (format) {
            case PDF -> {
                JRPdfExporter exporter = new JRPdfExporter();
                exporter.setExporterInput(new SimpleExporterInput(print));
                exporter.setExporterOutput(new SimpleOutputStreamExporterOutput(out));
                SimplePdfExporterConfiguration config = new SimplePdfExporterConfiguration();
                config.setMetadataTitle(String.valueOf(definition.get("name")));
                exporter.setConfiguration(config);
                exporter.exportReport();
            }
            case XLSX -> {
                JRXlsxExporter exporter = new JRXlsxExporter();
                exporter.setExporterInput(new SimpleExporterInput(print));
                exporter.setExporterOutput(new SimpleOutputStreamExporterOutput(out));
                SimpleXlsxReportConfiguration config = new SimpleXlsxReportConfiguration();
                config.setOnePagePerSheet(false);
                config.setDetectCellType(true);
                config.setWhitePageBackground(false);
                exporter.setConfiguration(config);
                exporter.exportReport();
            }
            case DOCX -> {
                JRDocxExporter exporter = new JRDocxExporter();
                exporter.setExporterInput(new SimpleExporterInput(print));
                exporter.setExporterOutput(new SimpleOutputStreamExporterOutput(out));
                exporter.setConfiguration(new SimpleDocxReportConfiguration());
                exporter.exportReport();
            }
        }
        return out.toByteArray();
    }
}
