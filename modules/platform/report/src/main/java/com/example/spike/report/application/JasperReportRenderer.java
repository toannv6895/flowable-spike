package com.example.spike.report.application;

import com.example.spike.report.api.ReportValidationError;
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
        @SuppressWarnings("unchecked")
        Collection<Map<String, ?>> data =
                (Collection<Map<String, ?>>) (Collection<?>) rows;
        return JasperFillManager.fillReport(report, params,
                new JRMapCollectionDataSource(data));
    }

    /**
     * Spreadsheet formula injection guard for XLSX cells (OWASP
     * CSV injection): a cell whose first meaningful character is
     * =, +, -, @ (or a full-width variant), possibly after leading
     * tab/CR/LF/space, is neutralised with a leading apostrophe.
     * Plain numbers spelled as text stay untouched so sums keep
     * working; typed numeric cells never reach here as strings.
     */
    static Object sanitizeCell(Object value) {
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
        boolean trigger = "=+-@\uFF1D\uFF0B\uFF0D\uFF20"
                .indexOf(first) >= 0;
        if (!trigger || isPlainNumber(text.trim())) {
            return value;
        }
        return "'" + text;
    }

    private static boolean isPlainNumber(String text) {
        try {
            new java.math.BigDecimal(text);
            return true;
        } catch (NumberFormatException e) {
            return false;
        }
    }

    public byte[] render(Map<String, Object> definition,
                         List<Map<String, Object>> rows,
                         Map<String, Object> parameters,
                         Format format) throws JRException {
        List<Map<String, Object>> safeRows = rows;
        Map<String, Object> safeParameters = parameters;
        if (format == Format.XLSX) {
            safeRows = rows.stream().map(row -> {
                Map<String, Object> copy = new HashMap<>();
                row.forEach((k, v) -> copy.put(k, sanitizeCell(v)));
                return copy;
            }).toList();
            // Parameter values land in cells too: same guard.
            if (parameters != null) {
                safeParameters = new HashMap<>();
                for (Map.Entry<String, Object> entry
                        : parameters.entrySet()) {
                    safeParameters.put(entry.getKey(),
                            sanitizeCell(entry.getValue()));
                }
            }
        }
        JasperPrint print = fill(definition, safeRows,
                safeParameters);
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
