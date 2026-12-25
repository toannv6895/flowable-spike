package com.example.spike.report.application;

import com.example.spike.report.api.ReportValidationError;
import com.example.spike.report.domain.JasperDesignCompiler;
import com.example.spike.report.domain.ReportDefinitionValidator;
import net.sf.jasperreports.engine.DefaultJasperReportsContext;
import net.sf.jasperreports.engine.JRException;
import net.sf.jasperreports.engine.JRPropertiesUtil;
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
import java.io.IOException;
import java.io.InputStream;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.CodeSource;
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

    private static final org.slf4j.Logger LOG =
            org.slf4j.LoggerFactory.getLogger(
                    JasperReportRenderer.class);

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

    private static volatile boolean compilerClasspathReady;

    /**
     * JasperReports biên dịch lớp biểu thức bằng javac với
     * classpath lấy từ thuộc tính
     * {@code net.sf.jasperreports.compiler.classpath} (mặc định
     * {@code java.class.path}). Trong fat jar của Spring Boot,
     * jasperreports nằm ở jar lồng BOOT-INF/lib nên javac không
     * thấy JREvaluator và mọi render lỗi 422 (phát hiện khi chạy
     * HTTP thật 2026-12-25; test surefire classpath phẳng không
     * lộ). Trích jar engine ra file tạm một lần rồi trỏ compiler
     * vào đó; classpath phẳng (dev/test) dùng thẳng file jar.
     */
    private static void ensureCompilerClasspath() throws JRException {
        if (compilerClasspathReady) {
            return;
        }
        synchronized (JasperReportRenderer.class) {
            if (compilerClasspathReady) {
                return;
            }
            try {
                CodeSource source = JasperCompileManager.class
                        .getProtectionDomain().getCodeSource();
                URL location = source == null ? null
                        : source.getLocation();
                String classpath = null;
                if (location != null
                        && "file".equals(location.getProtocol())) {
                    classpath = Path.of(location.toURI()).toString();
                } else if (location != null) {
                    // Boot fat jar: jar:nested:/app.jar/!BOOT-INF/lib/
                    // jasperreports.jar!/ (hoac jar:file:/app.jar!/...).
                    String spec = location.toString();
                    if (spec.startsWith("jar:nested:")) {
                        spec = spec.substring("jar:nested:".length());
                    } else if (spec.startsWith("jar:")) {
                        spec = spec.substring("jar:".length());
                    }
                    int bang = spec.indexOf("/!");
                    String outer = bang > 0
                            ? spec.substring(0, bang) : null;
                    String inner = bang > 0
                            ? spec.substring(bang + 2) : null;
                    if (inner != null && inner.endsWith("!/")) {
                        inner = inner.substring(0,
                                inner.length() - 2);
                    }
                    if (outer != null
                            && !outer.startsWith("file:")) {
                        outer = "file:" + outer;
                    }
                    if (outer != null && inner != null
                            && inner.endsWith(".jar")) {
                        Path extracted = Files.createTempFile(
                                "jasperreports-engine-", ".jar");
                        extracted.toFile().deleteOnExit();
                        try (java.util.jar.JarFile jar =
                                new java.util.jar.JarFile(
                                        Path.of(java.net.URI.create(
                                                outer)).toFile());
                             InputStream in = jar.getInputStream(
                                     jar.getEntry(inner))) {
                            Files.copy(in, extracted,
                                    StandardCopyOption
                                            .REPLACE_EXISTING);
                        }
                        classpath = extracted.toString();
                    }
                }
                LOG.info("Report compiler classpath location={} "
                        + "resolved={}", location, classpath);
                if (classpath != null) {
                    JRPropertiesUtil.getInstance(
                            DefaultJasperReportsContext.getInstance())
                            .setProperty("net.sf.jasperreports"
                                    + ".compiler.classpath",
                                    classpath);
                }
                compilerClasspathReady = true;
            } catch (IOException | java.net.URISyntaxException e) {
                throw new JRException(
                        "Không chuẩn bị được classpath biên dịch"
                                + " báo cáo", e);
            }
        }
    }

    private final ReportDefinitionValidator validator = new ReportDefinitionValidator();
    private final JasperDesignCompiler compiler = new JasperDesignCompiler();

    public JasperPrint fill(Map<String, Object> definition,
                            List<Map<String, Object>> rows,
                            Map<String, Object> parameters) throws JRException {
        List<ReportValidationError> errors = validator.validate(definition);
        if (!errors.isEmpty()) {
            throw new InvalidDefinition(errors);
        }
        ensureCompilerClasspath();
        JasperReport report = JasperCompileManager.compileReport(
                compiler.compile(definition));
        Map<String, Object> params = new HashMap<>();
        if (parameters != null) {
            params.putAll(parameters);
        }
        params.putIfAbsent(net.sf.jasperreports.engine.JRParameter.REPORT_LOCALE,
                Locale.forLanguageTag("vi-VN"));
        @SuppressWarnings("unchecked")
        Collection<Map<String, ?>> data =
                (Collection<Map<String, ?>>) (Collection<?>) rows;
        return JasperFillManager.fillReport(report, params,
                new JRMapCollectionDataSource(data));
    }

    public byte[] render(Map<String, Object> definition,
                         List<Map<String, Object>> rows,
                         Map<String, Object> parameters,
                         Format format) throws JRException {
        JasperPrint print = fill(definition, rows, parameters);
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
