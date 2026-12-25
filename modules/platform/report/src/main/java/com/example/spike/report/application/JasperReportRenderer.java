package com.example.spike.report.application;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TimeZone;

import com.example.spike.report.api.ReportValidationError;
import com.example.spike.report.domain.JasperDesignCompiler;
import com.example.spike.report.domain.ReportDefinitionValidator;

import net.sf.jasperreports.engine.JRException;
import net.sf.jasperreports.engine.JRParameter;
import net.sf.jasperreports.engine.JasperCompileManager;
import net.sf.jasperreports.engine.JasperFillManager;
import net.sf.jasperreports.engine.JasperPrint;
import net.sf.jasperreports.engine.JasperReport;
import net.sf.jasperreports.engine.data.JRMapCollectionDataSource;
import net.sf.jasperreports.engine.design.JasperDesign;
import net.sf.jasperreports.engine.export.ooxml.JRDocxExporter;
import net.sf.jasperreports.engine.export.ooxml.JRXlsxExporter;
import net.sf.jasperreports.engine.fill.JRSwapFileVirtualizer;
import net.sf.jasperreports.engine.util.JRSwapFile;
import net.sf.jasperreports.export.SimpleDocxReportConfiguration;
import net.sf.jasperreports.export.SimpleExporterInput;
import net.sf.jasperreports.export.SimpleOutputStreamExporterOutput;
import net.sf.jasperreports.export.SimpleXlsxReportConfiguration;
import net.sf.jasperreports.governors.MaxPagesGovernor;
import net.sf.jasperreports.governors.TimeoutGovernor;
import net.sf.jasperreports.pdf.JRPdfExporter;
import net.sf.jasperreports.pdf.SimplePdfExporterConfiguration;

/**
 * Render definition da validate bang rows da phan quyen. PDF la
 * canonical preview/print; XLSX la xuat du lieu; DOCX best-effort.
 * Gioi han cung: governor max-pages + timeout cua JasperReports,
 * virtualizer swap-file khi nhieu dong, output cap byte. Tham so
 * chi nhan khoa da khai trong definition (allowlist o
 * ReportParameters, kiem lai tai day); tham so he thong do
 * renderer tu dat sau cung, client khong de duoc.
 */
public final class JasperReportRenderer {

    public enum Format {
        PDF, XLSX, DOCX
    }

    /** Gioi han render; mac dinh cho duong dong bo. */
    public record Limits(int maxPages, long timeoutMillis,
                         int maxOutputBytes,
                         int virtualizerThresholdRows) {
        public static Limits defaults() {
            return new Limits(200, 30_000L, 20 * 1024 * 1024, 1_000);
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

    /** Output vuot cap byte. */
    public static final class OutputTooLarge extends RuntimeException {
        public OutputTooLarge(int cap) {
            super("Báo cáo vượt giới hạn kích thước " + cap + " byte");
        }
    }

    private final ReportDefinitionValidator validator =
            new ReportDefinitionValidator();
    private final JasperDesignCompiler compiler =
            new JasperDesignCompiler();
    private final Limits limits;

    public JasperReportRenderer() {
        this(Limits.defaults());
    }

    public JasperReportRenderer(Limits limits) {
        this.limits = limits;
    }

    public Limits limits() {
        return limits;
    }

    public JasperPrint fill(Map<String, Object> definition,
                            List<Map<String, Object>> rows,
                            Map<String, Object> parameters)
            throws JRException {
        return fillInternal(definition, rows, parameters).print();
    }

    private record Filled(JasperPrint print,
                          JRSwapFileVirtualizer virtualizer) {
    }

    private Filled fillInternal(Map<String, Object> definition,
                                List<Map<String, Object>> rows,
                                Map<String, Object> parameters)
            throws JRException {
        List<ReportValidationError> errors =
                validator.validate(definition);
        if (!errors.isEmpty()) {
            throw new InvalidDefinition(errors);
        }
        JasperDesign design = compiler.compile(definition);
        applyGovernors(design);
        JasperReport report =
                JasperCompileManager.compileReport(design);
        report.getPropertiesMap().setProperty(
                MaxPagesGovernor.PROPERTY_MAX_PAGES_ENABLED, "true");
        report.getPropertiesMap().setProperty(
                MaxPagesGovernor.PROPERTY_MAX_PAGES,
                String.valueOf(limits.maxPages()));
        report.getPropertiesMap().setProperty(
                TimeoutGovernor.PROPERTY_TIMEOUT_ENABLED, "true");
        report.getPropertiesMap().setProperty(
                TimeoutGovernor.PROPERTY_TIMEOUT,
                String.valueOf(limits.timeoutMillis()));
        Map<String, Object> bound = ReportParameters.bind(
                definition, parameters);
        Map<String, Object> params = new HashMap<>(bound);
        String locale = String.valueOf(
                definition.getOrDefault("locale", "vi-VN"));
        params.put(JRParameter.REPORT_LOCALE,
                Locale.forLanguageTag(locale));
        params.put(JRParameter.REPORT_TIME_ZONE,
                TimeZone.getTimeZone("Asia/Ho_Chi_Minh"));
        JRSwapFileVirtualizer virtualizer = null;
        if (rows != null
                && rows.size() > limits.virtualizerThresholdRows()) {
            String dir = System.getProperty("java.io.tmpdir");
            virtualizer = new JRSwapFileVirtualizer(10,
                    new JRSwapFile(dir, 4096, 100), true);
            params.put(JRParameter.REPORT_VIRTUALIZER, virtualizer);
        }
        @SuppressWarnings("unchecked")
        Collection<Map<String, ?>> data =
                (Collection<Map<String, ?>>) (Collection<?>) rows;
        try {
            JasperPrint print = JasperFillManager.fillReport(
                    report, params,
                    new JRMapCollectionDataSource(data));
            if (print.getPages().size() > limits.maxPages()) {
                throw new JRException("Báo cáo vượt giới hạn "
                        + limits.maxPages() + " trang");
            }
            return new Filled(print, virtualizer);
        } catch (JRException | RuntimeException e) {
            if (virtualizer != null) {
                virtualizer.cleanup();
            }
            throw e;
        }
    }

    private void applyGovernors(JasperDesign design) {
        design.getPropertiesMap().setProperty(
                MaxPagesGovernor.PROPERTY_MAX_PAGES_ENABLED, "true");
        design.getPropertiesMap().setProperty(
                MaxPagesGovernor.PROPERTY_MAX_PAGES,
                String.valueOf(limits.maxPages()));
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
        Filled filled = fillInternal(definition, rows, parameters);
        BoundedOutputStream out = new BoundedOutputStream(
                limits.maxOutputBytes());
        try {
            JasperPrint print = filled.print();
            switch (format) {
                case PDF -> {
                    JRPdfExporter exporter = new JRPdfExporter();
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
                    JRXlsxExporter exporter = new JRXlsxExporter();
                    exporter.setExporterInput(
                            new SimpleExporterInput(print));
                    exporter.setExporterOutput(
                            new SimpleOutputStreamExporterOutput(out));
                    SimpleXlsxReportConfiguration config =
                            new SimpleXlsxReportConfiguration();
                    config.setOnePagePerSheet(false);
                    // detectCellType=true bien text bat dau bang
                    // =/+/-/@ thanh cong thuc Excel (formula
                    // injection tu du lieu); tat de giu text.
                    config.setDetectCellType(false);
                    config.setWhitePageBackground(false);
                    exporter.setConfiguration(config);
                    exporter.exportReport();
                }
                case DOCX -> {
                    JRDocxExporter exporter = new JRDocxExporter();
                    exporter.setExporterInput(
                            new SimpleExporterInput(print));
                    exporter.setExporterOutput(
                            new SimpleOutputStreamExporterOutput(out));
                    exporter.setConfiguration(
                            new SimpleDocxReportConfiguration());
                    exporter.exportReport();
                }
            }
            return out.toByteArray();
        } catch (OutputTooLarge tooLarge) {
            throw tooLarge;
        } catch (JRException | RuntimeException e) {
            // Exporter co the boc OutputTooLarge vao exception
            // rieng (ExceptionConverter) lam mat cause chain.
            if (out.exceeded) {
                throw new OutputTooLarge(limits.maxOutputBytes());
            }
            throw e;
        } finally {
            if (filled.virtualizer() != null) {
                filled.virtualizer().cleanup();
            }
        }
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
}
