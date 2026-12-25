package com.example.spike.report.application;

import com.example.spike.report.api.ReportValidationError;
import com.example.spike.report.domain.JasperDesignCompiler;
import com.example.spike.report.domain.ReportDefinitionValidator;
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

    public JasperPrint fill(Map<String, Object> definition,
                            List<Map<String, Object>> rows,
                            Map<String, Object> parameters) throws JRException {
        List<ReportValidationError> errors = validator.validate(definition);
        if (!errors.isEmpty()) {
            throw new InvalidDefinition(errors);
        }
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
