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
import java.util.ArrayList;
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
        return fileName.startsWith("jasperreports")
                || fileName.startsWith("jfreechart")
                // ZXing core artifact name is plain "core-<version>.jar".
                || fileName.matches("core-3\\..*\\.jar");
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
        List<Map<String, Object>> safeRows = rows;
        if (format == Format.XLSX) {
            safeRows = rows.stream().map(row -> {
                Map<String, Object> copy = new HashMap<>();
                row.forEach((k, v) -> copy.put(k, sanitizeCell(v)));
                return copy;
            }).toList();
        }
        JasperPrint print = fill(definition, safeRows, parameters);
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
