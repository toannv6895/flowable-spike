package com.example.spike.report.application;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Pattern;

import com.example.spike.report.api.ReportValidationError;
import com.example.spike.report.domain.DynamicJasperReportCompiler;
import com.example.spike.report.domain.JasperDesignCompiler;
import com.example.spike.report.domain.ReportContentHash;
import com.example.spike.report.domain.ReportDefinitionValidator;
import com.example.spike.report.domain.ReportFlowLayout;
import com.example.spike.report.domain.ReportTableEngine;

import net.sf.jasperreports.engine.JRException;
import net.sf.jasperreports.engine.JasperCompileManager;
import net.sf.jasperreports.engine.design.JasperDesign;
import net.sf.jasperreports.engine.xml.JRXmlLoader;
import net.sf.jasperreports.engine.xml.JRXmlWriter;

import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

/**
 * Designer JRXML artifact (2026-12-27): the canonical definition/IR
 * stays the designer model; JRXML is the generated JasperReports
 * file for that definition, produced by the same lowering that
 * prints (FLATTEN/NATIVE through {@link JasperDesignCompiler} +
 * {@link JRXmlWriter}, DYNAMICJASPER through DynamicJasper's own
 * generateJRXML). Clean-room lesson from iReport/Jaspersoft Studio:
 * the designer model and the JRXML file are two views of one design,
 * but here the canonical definition additionally travels inside the
 * file as a report property so importing our own JRXML restores the
 * designer definition exactly, while foreign JRXML is inventoried
 * with an explicit loss list instead of being silently approximated.
 *
 * <p>Security fence: exported JRXML never carries a query, scriptlet
 * class, template/import, external resource URL or credential-shaped
 * property; the generated text is scanned and refused fail-closed if
 * any of those surfaces appear. Import never compiles or fills the
 * uploaded design (expressions are Java code): it parses with a
 * DOCTYPE/ENTITY pre-scan, inventories bands/fields/parameters/
 * groups/subdatasets/elements, reports security findings and losses,
 * and only returns a designer definition when the embedded canonical
 * property is present and re-validates.
 */
public final class ReportJrxmlService {

    /** Report property carrying the canonical designer definition. */
    public static final String DEFINITION_PROPERTY =
            "orchestrate.report.definition";
    public static final String ENGINE_PROPERTY =
            "orchestrate.report.tableEngine";
    public static final String HASH_PROPERTY =
            "orchestrate.report.contentHash";

    static final int MAX_JRXML_BYTES = 2 * 1024 * 1024;

    private static final Pattern CREDENTIAL_KEY = Pattern.compile(
            "(?i)(password|passwd|secret|token|credential|api[-_]?key"
                    + "|private[-_]?key|access[-_]?key)");
    private static final List<String> FORBIDDEN_MARKERS = List.of(
            "<query", "<queryString", "<scriptlet", "scriptletClass",
            "<template", "<import", "<!DOCTYPE", "<!ENTITY",
            "java.net.URL", "new java.io.File",
            "System.getenv", "System.getProperty");

    private final ReportDefinitionValidator validator =
            new ReportDefinitionValidator();
    private final ObjectMapper objectMapper = new ObjectMapper();

    /** JRXML refused: invalid definition or security fence. */
    public static final class JrxmlRefused extends RuntimeException {
        private final List<ReportValidationError> errors;

        public JrxmlRefused(String message) {
            this(message, null);
        }

        public JrxmlRefused(String message, Throwable cause) {
            super(message, cause);
            this.errors = List.of(new ReportValidationError(
                    "REPORT_JRXML_REFUSED", "$", message));
        }

        public JrxmlRefused(List<ReportValidationError> errors) {
            super("Định nghĩa báo cáo không hợp lệ: " + errors);
            this.errors = List.copyOf(errors);
        }

        public List<ReportValidationError> errors() {
            return errors;
        }
    }

    public record ExportResult(String jrxml, String engine,
                               String contentHash,
                               List<String> losses) {
    }

    public record ImportResult(Map<String, Object> definition,
                               Map<String, Object> inventory,
                               List<String> losses,
                               List<String> findings) {
    }

    /**
     * Generate the JRXML file for a designer definition. No rows are
     * involved: geometry is the authored/solved design geometry, so
     * the file is the design artifact, not a data export.
     */
    public ExportResult exportJrxml(Map<String, Object> definition) {
        // Migrate first, like save/render: an absent table engine
        // stamps NATIVE inside the capability gate or explicit
        // FLATTEN outside it, so the exported file, its embedded
        // canonical definition, hash and engine property all say
        // the same engine that lowered it. An explicit NATIVE
        // outside the gate is never rewritten and the validator
        // refuses it below with REPORT_TABLE_ENGINE.
        if (definition != null) {
            definition = ReportFlowLayout.migrate(definition);
        }
        List<ReportValidationError> errors =
                validator.validate(definition);
        if (!errors.isEmpty()) {
            throw new JrxmlRefused(errors);
        }
        ReportTableEngine engine = engineOf(definition);
        String jrxml;
        try {
            if (engine == ReportTableEngine.DYNAMICJASPER) {
                jrxml = new DynamicJasperReportCompiler()
                        .compileJrxmlWithParameters(definition,
                                Set.of(), Map.of(), -1)
                        .jrxml();
                // Normalise through JasperDesign so the canonical
                // property and the security fence apply identically
                // to all three engines.
                JasperDesign design = parse(jrxml);
                jrxml = write(sanitise(design, definition, engine));
            } else {
                JasperDesign design = new JasperDesignCompiler()
                        .compile(definition, Set.of(), false, Map.of());
                jrxml = write(sanitise(design, definition, engine));
            }
        } catch (JasperDesignCompiler.MaskedDependency masked) {
            throw new JrxmlRefused(
                    "Dữ liệu bị che quyền đang nuôi tổng hợp/nhóm: "
                            + masked.nodeIds());
        } catch (IllegalArgumentException
                | IllegalStateException unsupported) {
            // Compiler fail-closed surface (e.g. a native-table
            // shape the component cannot express): a refused
            // design file with a friendly message, not a raw
            // compiler code or a 500.
            throw new JrxmlRefused(
                    "Định nghĩa dùng tính năng chưa hỗ trợ xuất"
                            + " JRXML; hãy điều chỉnh thiết kế hoặc"
                            + " xuất PDF/Excel/Word",
                    unsupported);
        } catch (JRException e) {
            throw new JrxmlRefused(
                    "Không tạo được tệp JRXML từ định nghĩa báo cáo");
        }
        fence(jrxml);
        // Parse-back + compile differential: the file we hand out
        // must load and compile as a JasperDesign on this engine.
        try {
            JasperCompileManager.compileReport(parse(jrxml));
        } catch (JRException e) {
            throw new JrxmlRefused(
                    "Tệp JRXML tạo ra không biên dịch được", e);
        }
        return new ExportResult(jrxml, engine.name(),
                ReportContentHash.of(definition),
                exportLosses(definition, engine));
    }

    /**
     * Admin JRXML import preview: inventory + loss + findings, and
     * the embedded canonical definition when present. Never compiles
     * or fills foreign JRXML.
     */
    public ImportResult importJrxml(String jrxml) {
        if (jrxml == null || jrxml.isBlank()) {
            throw new JrxmlRefused("Thiếu nội dung JRXML");
        }
        byte[] bytes = jrxml.getBytes(StandardCharsets.UTF_8);
        if (bytes.length > MAX_JRXML_BYTES) {
            throw new JrxmlRefused("Tệp JRXML vượt giới hạn 2MB");
        }
        String upper = jrxml.toUpperCase(Locale.ROOT);
        if (upper.contains("<!DOCTYPE") || upper.contains("<!ENTITY")) {
            throw new JrxmlRefused(
                    "JRXML chứa DOCTYPE/ENTITY bị từ chối");
        }
        JasperDesign design;
        try {
            design = parse(jrxml);
        } catch (JRException | RuntimeException e) {
            throw new JrxmlRefused(
                    "Không đọc được JRXML: tệp không đúng định dạng "
                            + "JasperReports");
        }
        List<String> findings = securityFindings(jrxml, design);
        Map<String, Object> inventory = inventory(design);
        List<String> losses = new ArrayList<>();
        Map<String, Object> definition = embeddedDefinition(design);
        if (definition == null) {
            losses.add("JRXML không chứa định nghĩa designer gốc: "
                    + "chỉ kiểm kê được cấu trúc, không khôi phục "
                    + "được định nghĩa canonical (nguồn dữ liệu, "
                    + "quyền, Pageless, width solver, merge semantics "
                    + "không có trong JRXML)");
        } else {
            List<ReportValidationError> errors =
                    validator.validate(definition);
            if (!errors.isEmpty()) {
                throw new JrxmlRefused(errors);
            }
            losses.add("Định nghĩa designer được khôi phục từ thuộc "
                    + "tính nhúng trong JRXML; sửa JRXML bằng công cụ "
                    + "ngoài (Studio/iReport) không tự phản ánh vào "
                    + "định nghĩa này");
        }
        if (!findings.isEmpty()) {
            losses.add("JRXML chứa bề mặt bị cấm trong hệ thống "
                    + "(query/scriptlet/template/URL): chỉ kiểm kê, "
                    + "không biên dịch/chạy");
        }
        return new ImportResult(definition, inventory,
                List.copyOf(losses), List.copyOf(findings));
    }

    // ---------------------------------------------------------------
    // Export internals
    // ---------------------------------------------------------------

    private ReportTableEngine engineOf(Map<String, Object> definition) {
        if (ReportTableEngine.uses(definition,
                ReportTableEngine.DYNAMICJASPER)) {
            return ReportTableEngine.DYNAMICJASPER;
        }
        if (ReportTableEngine.uses(definition,
                ReportTableEngine.NATIVE)) {
            return ReportTableEngine.NATIVE;
        }
        return ReportTableEngine.FLATTEN;
    }

    /**
     * Strip anything that must not leave the system in a design file
     * and stamp the canonical definition property. Query/scriptlet
     * are removed rather than exported; credential-shaped properties
     * are dropped; the fence afterwards verifies nothing survived.
     */
    private JasperDesign sanitise(JasperDesign design,
                                  Map<String, Object> definition,
                                  ReportTableEngine engine) {
        design.setQuery(null);
        design.setScriptletClass(null);
        design.getMainDesignDataset().setQuery(null);
        design.getMainDesignDataset().setScriptletClass(null);
        for (String name : design.getPropertiesMap()
                .getOwnPropertyNames()) {
            if (CREDENTIAL_KEY.matcher(name).find()
                    || name.contains("compiler.temp")
                    || name.contains("governor")) {
                design.getPropertiesMap().removeProperty(name);
            }
        }
        design.setProperty(ENGINE_PROPERTY, engine.name());
        design.setProperty(HASH_PROPERTY,
                ReportContentHash.of(definition));
        design.setProperty(DEFINITION_PROPERTY,
                Base64.getUrlEncoder().withoutPadding().encodeToString(
                        canonicalJson(definition)
                                .getBytes(StandardCharsets.UTF_8)));
        return design;
    }

    /** Canonical definition JSON without ACL/sample/credential keys. */
    private String canonicalJson(Map<String, Object> definition) {
        Object cleaned = clean(definition, true);
        try {
            return objectMapper.writeValueAsString(cleaned);
        } catch (RuntimeException e) {
            throw new JrxmlRefused(
                    "Không đóng gói được định nghĩa vào JRXML");
        }
    }

    @SuppressWarnings("unchecked")
    private Object clean(Object value, boolean root) {
        if (value instanceof Map<?, ?> map) {
            Map<String, Object> out = new TreeMap<>();
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                String key = String.valueOf(entry.getKey());
                if (CREDENTIAL_KEY.matcher(key).find()
                        || (root && ("permissions".equals(key)
                                || "contentHash".equals(key)
                                || "sampleRows".equals(key)
                                || "rows".equals(key)))) {
                    continue;
                }
                out.put(key, clean(entry.getValue(), false));
            }
            return out;
        }
        if (value instanceof List<?> list) {
            return list.stream().map(item -> clean(item, false))
                    .toList();
        }
        return value;
    }

    private String write(JasperDesign design) throws JRException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        JRXmlWriter.writeReport(design, out, "UTF-8");
        return out.toString(StandardCharsets.UTF_8);
    }

    private JasperDesign parse(String jrxml) throws JRException {
        return JRXmlLoader.load(new ByteArrayInputStream(
                jrxml.getBytes(StandardCharsets.UTF_8)));
    }

    private void fence(String jrxml) {
        for (String marker : FORBIDDEN_MARKERS) {
            if (jrxml.contains(marker)) {
                throw new JrxmlRefused(
                        "JRXML tạo ra chứa bề mặt bị cấm: " + marker);
            }
        }
        if (jrxml.length() > MAX_JRXML_BYTES) {
            throw new JrxmlRefused("Tệp JRXML vượt giới hạn 2MB");
        }
    }

    private List<String> exportLosses(Map<String, Object> definition,
                                      ReportTableEngine engine) {
        List<String> losses = new ArrayList<>(List.of(
                "JRXML là tệp thiết kế JasperReports; nguồn dữ liệu, "
                        + "tenant/RBAC/masking/audit, Pageless và "
                        + "governor vẫn do hệ thống giữ, không nằm "
                        + "trong tệp",
                "Hình học cột là hình học thiết kế đã giải; "
                        + "content-aware width theo dữ liệu thật chỉ "
                        + "áp dụng khi render trong hệ thống"));
        if (engine == ReportTableEngine.DYNAMICJASPER) {
            losses.add("Cột tính toán/che quyền DynamicJasper đọc "
                    + "CustomExpression phía máy chủ khi fill; chạy "
                    + "JRXML ngoài hệ thống sẽ thiếu các tham số đó");
        }
        if (engine == ReportTableEngine.NATIVE) {
            losses.add("Bảng native dùng subdataset + tham số dòng "
                    + "(__native_rows_*) và tham số dòng đầu "
                    + "(__first_*) cho trường ở dải tiêu đề/tổng kết "
                    + "do máy chủ cấp khi fill; chạy JRXML ngoài hệ "
                    + "thống cần tự cấp các tham số đó");
        }
        return List.copyOf(losses);
    }

    // ---------------------------------------------------------------
    // Import internals
    // ---------------------------------------------------------------

    private Map<String, Object> embeddedDefinition(
            JasperDesign design) {
        String encoded = design.getProperty(DEFINITION_PROPERTY);
        if (encoded == null || encoded.isBlank()) {
            return null;
        }
        try {
            String json = new String(Base64.getUrlDecoder()
                    .decode(encoded), StandardCharsets.UTF_8);
            return objectMapper.readValue(json,
                    new TypeReference<Map<String, Object>>() { });
        } catch (RuntimeException e) {
            throw new JrxmlRefused(
                    "Thuộc tính định nghĩa nhúng trong JRXML hỏng");
        }
    }

    private List<String> securityFindings(String jrxml,
                                          JasperDesign design) {
        List<String> findings = new ArrayList<>();
        for (String marker : FORBIDDEN_MARKERS) {
            if (jrxml.contains(marker)) {
                findings.add("Chứa bề mặt bị cấm: " + marker);
            }
        }
        if (design.getQuery() != null) {
            findings.add("Có query trong JRXML");
        }
        if (design.getScriptletClass() != null) {
            findings.add("Có scriptletClass trong JRXML");
        }
        for (String name : design.getPropertiesMap()
                .getOwnPropertyNames()) {
            if (CREDENTIAL_KEY.matcher(name).find()) {
                findings.add("Thuộc tính giống credential: " + name);
            }
        }
        return findings;
    }

    private Map<String, Object> inventory(JasperDesign design) {
        Map<String, Object> inventory = new LinkedHashMap<>();
        inventory.put("name", design.getName());
        inventory.put("language", design.getLanguage());
        inventory.put("pageWidth", design.getPageWidth());
        inventory.put("pageHeight", design.getPageHeight());
        inventory.put("fields", design.getFieldsList().stream()
                .map(field -> field.getName()).toList());
        inventory.put("parameters", design.getParametersList()
                .stream().map(parameter -> parameter.getName())
                .toList());
        inventory.put("variables", design.getVariablesList().stream()
                .map(variable -> variable.getName()).toList());
        inventory.put("groups", design.getGroupsList().stream()
                .map(group -> group.getName()).toList());
        inventory.put("subdatasets", design.getDatasetsList().stream()
                .map(dataset -> dataset.getName()).toList());
        Map<String, Integer> bands = new LinkedHashMap<>();
        bands.put("title", design.getTitle() == null ? 0 : 1);
        bands.put("pageHeader",
                design.getPageHeader() == null ? 0 : 1);
        bands.put("columnHeader",
                design.getColumnHeader() == null ? 0 : 1);
        bands.put("detail", design.getDetailSection() == null ? 0
                : design.getDetailSection().getBands().length);
        bands.put("columnFooter",
                design.getColumnFooter() == null ? 0 : 1);
        bands.put("pageFooter",
                design.getPageFooter() == null ? 0 : 1);
        bands.put("summary", design.getSummary() == null ? 0 : 1);
        inventory.put("bands", bands);
        inventory.put("engine", design.getProperty(ENGINE_PROPERTY));
        inventory.put("contentHash",
                design.getProperty(HASH_PROPERTY));
        inventory.put("hasEmbeddedDefinition",
                design.getProperty(DEFINITION_PROPERTY) != null);
        return inventory;
    }
}
