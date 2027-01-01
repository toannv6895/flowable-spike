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

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import com.example.spike.report.api.ReportValidationError;
import com.example.spike.report.domain.DynamicJasperReportCompiler;
import com.example.spike.report.domain.ReportGroupMerge;
import com.example.spike.report.domain.ReportCountIf;
import com.example.spike.report.domain.ReportTableSemantics;
import com.example.spike.report.domain.JasperDesignCompiler;
import com.example.spike.report.domain.ReportContentHash;
import com.example.spike.report.domain.ReportDefinitionValidator;
import com.example.spike.report.domain.ReportFlowLayout;
import com.example.spike.report.domain.ReportTableEngine;

import net.sf.jasperreports.engine.JRException;
import net.sf.jasperreports.engine.JasperCompileManager;
import net.sf.jasperreports.engine.design.JRDesignDataset;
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
    /** Code surfaces forbidden inside expression elements only;
     *  the same words as a static text label are inert literal
     *  text and must not trip the fence (QA5-03). Structural
     *  surfaces (query/scriptlet/template/import elements,
     *  scriptletClass attribute) are matched by element/attribute
     *  name in {@link #structuralFindings(String)}. */
    private static final List<String> FORBIDDEN_EXPRESSION_MARKERS =
            List.of("java.net.URL", "new java.io.File",
                    "System.getenv", "System.getProperty",
                    "Runtime.getRuntime", "ProcessBuilder");
    // Robert-3 F3: denylist alone leaks reflection/socket/
    // System.exit/external-image expressions. Allowlist: an
    // expression (quoted literals stripped) may only reference
    // $F/$P/$V/$R, numbers, operators and a small pure-function
    // set our own compiler emits. Anything else is a finding:
    // "contains expressions not vetted for external execution".
    private static final java.util.regex.Pattern ALLOWED_EXPRESSION =
            java.util.regex.Pattern.compile(
                    "^[\\s\\d.,\"'+\\-*/%()?:<>=!&|\\[\\]]*$"
                    + "|^(?:[\\s\\d.,\"'+\\-*/%()?:<>=!&|\\[\\]]"
                    + "|\\$[FPVR]\\{[^}]+\\}"
                    + "|(?:Math\\.(?:round|abs|min|max|floor|ceil)"
                    + "|String\\.valueOf|Boolean\\.TRUE"
                    + "|Boolean\\.FALSE|Boolean\\.valueOf"
                    + "|java\\.lang\\.Boolean\\.(?:TRUE|FALSE)"
                    + "|new java\\.math\\.BigDecimal"
                    + "|new java\\.lang\\.(?:Integer|Long|Double"
                    + "|Boolean|String)"
                    + "|java\\.math\\.RoundingMode\\.[A-Z_]+"
                    + "|\\.(?:compareTo|equals|toString|intValue"
                    + "|longValue|doubleValue|length|isEmpty"
                    + "|trim|isBlank|toUpperCase|toLowerCase|substring"
                    + "|contains|startsWith|endsWith|replace"
                    + "|concat|abs|negate|add|subtract|multiply"
                    + "|divide|setScale|stripTrailingZeros"
                    + "|signum|scale|precision|movePointLeft"
                    + "|movePointRight|getTime|getYear|getMonth"
                    + "|getDate|getHours|getMinutes|getSeconds)"
                    + "|null|true|false|instanceof"
                    + "|java\\.lang\\.(?:String|Number|Boolean"
                    + "|Integer|Long|Double|Object)"
                    + "|java\\.math\\.BigDecimal(?:\\.(?:ZERO|ONE|TEN))?"
                    + "|java\\.util\\.Date"
                    + "|java\\.sql\\.(?:Date|Timestamp)"
                    + "|new java\\.util\\.Date"
                    + "|new java\\.text\\.SimpleDateFormat"
                    + "|\\.(?:format|parse)"
                    + "|com\\.example\\.spike\\.report\\.domain\\.ReportMath\\.(?:coalesce|truthy|amountWordsVi|formatNumber|formatDateTime|add|subtract|multiply|divide|round|breakToken|checkboxText|ellipsis|toUtilDate|gt|gte|lt|lte|eq|abs|patternScale)"
                    + "|com\\.example\\.spike\\.report\\.domain\\.ReportExpressionFunctions\\.(?:concat|mod)"
                    + "|com\\.example\\.spike\\.report\\.domain\\.ReportImageSource\\.toRenderable"
                    + "|com\\.example\\.spike\\.report\\.domain\\.ReportBarcodeRenderer\\.render"
                    + "|com\\.example\\.spike\\.report\\.domain\\.ReportRotatedText\\.(?:renderText|boundsWidthPt|boundsHeightPt)"
                    + "|new net\\.sf\\.jasperreports\\.engine\\.data\\.JRMapCollectionDataSource"
                    + "|ar\\.com\\.fdvs\\.dj\\.domain\\.CustomExpression"
                    + "|ar\\.com\\.fdvs\\.dj\\.core\\.DJDefaultScriptlet"
                    + "|java\\.text\\.Format|Number"
                    + "|\\.(?:get|evaluate|getPreviousValue|getCurrentValue|getFirstValue|getPreviousFields|getCurrentVariables|getCurrentParams|getPreviousValues|getOldValue|getPrevious)"
                    + "))+$");
    private static final Set<String> FORBIDDEN_ELEMENTS = Set.of(
            "query", "queryString", "scriptlet", "template",
            "import");
    private static final List<String> ORCHESTRATE_PROPERTIES = List.of(
            DEFINITION_PROPERTY, ENGINE_PROPERTY, HASH_PROPERTY);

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
            super("Định nghĩa báo cáo không hợp lệ: "
                    + (errors.isEmpty() ? "kiểm tra lại thiết kế"
                            : errors.get(0).message()));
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
        return exportJrxml(definition, null);
    }

    /**
     * Tenant-aware export (lane D): shared styles materialise
     * inline into the JRXML and tenant font references lower to
     * the internal family name (declared as a loss: the font
     * file itself is not embedded in JRXML). The embedded
     * canonical definition keeps the authored references.
     */
    public ExportResult exportJrxml(Map<String, Object> definition,
                                    String tenant) {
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
        // SPI elements lower through expansion; the embedded
        // canonical definition keeps the SPI reference so import
        // round-trips it (loss note added below).
        Map<String, Object> expanded;
        ReportTenantFontRegistry.Prepared preparedFonts;
        try {
            expanded = ReportSpiRegistry.current()
                    .expand(definition, null);
            expanded = ReportSharedStyleRegistry.current()
                    .expand(expanded, tenant);
            preparedFonts = ReportTenantFontRegistry.current()
                    .prepare(expanded, tenant);
        } catch (IllegalArgumentException spiRefused) {
            throw new JrxmlRefused(spiRefused.getMessage());
        }
        List<ReportValidationError> errors =
                validator.validate(expanded);
        if (!errors.isEmpty()) {
            throw new JrxmlRefused(errors);
        }
        ReportTableEngine engine = engineOf(definition);
        String jrxml;
        try {
            if (engine == ReportTableEngine.DYNAMICJASPER) {
                jrxml = new DynamicJasperReportCompiler()
                        .compileJrxmlWithParameters(expanded,
                                Set.of(), Map.of(), -1)
                        .jrxml();
                // Normalise through JasperDesign so the canonical
                // property and the security fence apply identically
                // to all three engines.
                JasperDesign design = parse(jrxml);
                jrxml = write(sanitise(design, definition, engine));
            } else {
                // PARITY28-B mixed lowering: foreign tables ride
                // a synthetic subreport parameter in the design
                // file, exactly as render lowers them; the
                // embedded definition stays canonical.
                // Integrator composition: foreign-table
                // lowering (PARITY28-B) runs on the SPI-expanded
                // definition (PARITY28-D), so a report carrying
                // both an SPI element and an own-dataset table
                // lowers both; the embedded canonical
                // definition below stays unexpanded.
                java.util.List<Map<String, Object>> foreign =
                        ReportTableSemantics.foreignTables(
                                expanded, engine);
                Map<String, Object> lowered = foreign.isEmpty()
                        ? preparedFonts.definition()
                        : ReportTableSemantics.parentWithForeign(
                                preparedFonts.definition(), foreign);
                JasperDesign design = new JasperDesignCompiler()
                        .compile(lowered, Set.of(), false, Map.of());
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
        String jrxmlFinal = jrxml;
        try {
            ReportJasperContext.withFontFamilies(
                    preparedFonts.fontFamilies(),
                    preparedFonts.repository(), () -> {
                        JasperCompileManager.getInstance(
                                ReportJasperContext.create())
                                .compile(parse(jrxmlFinal));
                        return null;
                    });
        } catch (Exception e) {
            throw new JrxmlRefused(
                    "Tệp JRXML tạo ra không biên dịch được", e);
        }
        List<String> losses = new ArrayList<>(
                exportLosses(definition, engine));
        if (!preparedFonts.fontFamilies().isEmpty()) {
            losses.add("Phông chữ tải lên của đơn vị chỉ được "
                    + "tham chiếu theo tên nội bộ trong JRXML; "
                    + "tệp phông không nhúng trong tệp thiết kế");
        }
        if (String.valueOf(definition).contains("sharedRef")) {
            losses.add("Kiểu dùng chung đã được vật chất hoá "
                    + "thành thuộc tính inline trong JRXML; "
                    + "định nghĩa nhúng vẫn giữ tham chiếu "
                    + "khoá/phiên bản");
        }
        // S12: an engine override is a stated loss of the
        // export, never silent.
        for (ReportValidationError finding : ReportTableEngine
                .resolveReportEngine(definition).findings()) {
            losses.add(finding.message());
        }
        return new ExportResult(jrxml, engine.name(),
                ReportContentHash.of(cleanedDefinition(definition)),
                List.copyOf(losses));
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
        Map<String, Object> embedded = embeddedDefinition(design);
        Map<String, Object> definition = null;
        if (embedded == null) {
            losses.add("JRXML không chứa định nghĩa designer gốc: "
                    + "chỉ kiểm kê được cấu trúc, không khôi phục "
                    + "được định nghĩa canonical (nguồn dữ liệu, "
                    + "quyền, Pageless, width solver, merge semantics "
                    + "không có trong JRXML)");
        } else {
            // Permissions/ACL never travel in a design file: strip
            // before hash/validate/return so a crafted embedded
            // definition cannot grant groups when the admin later
            // saves (save syncs definition.permissions to the ACL
            // store). The report's current ACL stays untouched.
            boolean strippedPermissions =
                    embedded.containsKey("permissions");
            Map<String, Object> cleaned = cleanedDefinition(embedded);
            if (strippedPermissions) {
                losses.add("Quyền (permissions) nhúng trong JRXML đã "
                        + "bị loại bỏ; quyền hiện tại của báo cáo "
                        + "được giữ nguyên, không đồng bộ từ tệp");
            }
            // Hash + engine are claims about the embedded
            // definition; both must verify or nothing is applied.
            // Export hashes the cleaned canonical definition, so a
            // legitimate file verifies even though the authored
            // definition carried permissions/sample rows.
            String declaredHash = design.getProperty(HASH_PROPERTY);
            if (declaredHash == null || declaredHash.isBlank()) {
                findings.add("Thiếu contentHash của định nghĩa nhúng");
            } else if (!ReportContentHash.matches(cleaned,
                    declaredHash.trim())) {
                findings.add("contentHash không khớp định nghĩa "
                        + "nhúng: tệp đã bị sửa ngoài hệ thống");
            }
            Map<String, Object> migrated =
                    ReportFlowLayout.migrate(cleaned);
            String declaredEngine =
                    design.getProperty(ENGINE_PROPERTY);
            if (declaredEngine == null || declaredEngine.isBlank()) {
                findings.add("Thiếu tableEngine của định nghĩa nhúng");
            } else if (!engineOf(migrated).name()
                    .equals(declaredEngine.trim())) {
                findings.add("tableEngine không khớp định nghĩa "
                        + "nhúng: " + declaredEngine.trim());
            }
            List<ReportValidationError> errors =
                    validator.validate(migrated);
            for (ReportValidationError error : errors) {
                findings.add("Định nghĩa nhúng không hợp lệ: "
                        + error.message());
            }
            if (findings.isEmpty()) {
                definition = migrated;
                losses.add("Định nghĩa designer được khôi phục từ "
                        + "thuộc tính nhúng trong JRXML; sửa JRXML "
                        + "bằng công cụ ngoài (Studio/iReport) không "
                        + "tự phản ánh vào định nghĩa này");
            }
        }
        if (!findings.isEmpty()) {
            // Any security/integrity finding blocks the definition:
            // preview shows inventory/loss/findings only, apply is
            // impossible from this result.
            definition = null;
            losses.add("JRXML có phát hiện bảo mật/toàn vẹn: chỉ "
                    + "kiểm kê, không khôi phục định nghĩa, không "
                    + "biên dịch/chạy");
        }
        return new ImportResult(definition, inventory,
                List.copyOf(losses), List.copyOf(findings));
    }

    // ---------------------------------------------------------------
    // Export internals
    // ---------------------------------------------------------------

    /** S12: the exported file, its engine property and the
     *  import check all read the one resolved lowering, the
     *  same decision the renderer compiles with — never a
     *  per-table {@code uses()} chain that disagrees with it
     *  (MERGE_ROWS + DYNAMICJASPER exports FLATTEN). */
    private ReportTableEngine engineOf(Map<String, Object> definition) {
        return ReportTableEngine.resolveReportEngine(definition)
                .engine();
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
        for (var dataset : design.getDatasetsList()) {
            if (dataset instanceof JRDesignDataset designDataset) {
                designDataset.setQuery(null);
                designDataset.setScriptletClass(null);
            }
        }
        for (String name : design.getPropertiesMap()
                .getOwnPropertyNames()) {
            if (CREDENTIAL_KEY.matcher(name).find()
                    || name.contains("compiler.temp")
                    || name.contains("governor")) {
                design.getPropertiesMap().removeProperty(name);
            }
        }
        design.setProperty(ENGINE_PROPERTY, engine.name());
        // Hash the cleaned canonical definition that actually
        // travels in the file, so import can verify it exactly.
        design.setProperty(HASH_PROPERTY, ReportContentHash.of(
                cleanedDefinition(definition)));
        design.setProperty(DEFINITION_PROPERTY,
                Base64.getUrlEncoder().withoutPadding().encodeToString(
                        canonicalJson(definition)
                                .getBytes(StandardCharsets.UTF_8)));
        return design;
    }

    /** Definition without ACL/sample/credential keys (root). */
    @SuppressWarnings("unchecked")
    private Map<String, Object> cleanedDefinition(
            Map<String, Object> definition) {
        return (Map<String, Object>) clean(definition, true);
    }

    /** Canonical definition JSON without ACL/sample/credential keys. */
    private String canonicalJson(Map<String, Object> definition) {
        Object cleaned = cleanedDefinition(definition);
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
        // Fenced context: foreign JRXML parse never runs under
        // class-filter OFF (D1); import still never compiles/fills.
        return JRXmlLoader.load(ReportJasperContext.create(),
                new ByteArrayInputStream(
                        jrxml.getBytes(StandardCharsets.UTF_8)));
    }

    private void fence(String jrxml) {
        List<String> findings = structuralFindings(jrxml);
        if (!findings.isEmpty()) {
            throw new JrxmlRefused(
                    "JRXML tạo ra chứa bề mặt bị cấm: " + findings);
        }
        if (jrxml.length() > MAX_JRXML_BYTES) {
            throw new JrxmlRefused("Tệp JRXML vượt giới hạn 2MB");
        }
    }

    /**
     * Structural security scan: forbidden element/attribute names
     * anywhere in the tree (main + subdatasets), forbidden code
     * markers inside expression elements only, credential-shaped
     * property names, and duplicated orchestrate properties
     * (a second definition/engine/hash property would make which
     * definition applies parser-dependent). Static text/CDATA
     * labels are inert and never scanned, so a label mentioning
     * e.g. System.getenv exports fine (QA5-03). The embedded
     * definition property value is base64 and likewise unscanned.
     */
    private List<String> structuralFindings(String jrxml) {
        Document document;
        try {
            DocumentBuilderFactory factory =
                    DocumentBuilderFactory.newInstance();
            factory.setFeature(
                    "http://apache.org/xml/features/disallow-doctype-decl",
                    true);
            factory.setFeature(
                    "http://xml.org/sax/features/external-general-entities",
                    false);
            factory.setFeature(
                    "http://xml.org/sax/features/external-parameter-entities",
                    false);
            factory.setAttribute(
                    XMLConstants.ACCESS_EXTERNAL_DTD, "");
            factory.setAttribute(
                    XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
            factory.setXIncludeAware(false);
            factory.setExpandEntityReferences(false);
            document = factory.newDocumentBuilder().parse(
                    new ByteArrayInputStream(
                            jrxml.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            return List.of("Không quét được cấu trúc JRXML");
        }
        List<String> findings = new ArrayList<>();
        Map<String, Integer> propertyCounts = new LinkedHashMap<>();
        scanElement(document.getDocumentElement(), findings,
                propertyCounts);
        for (String property : ORCHESTRATE_PROPERTIES) {
            if (propertyCounts.getOrDefault(property, 0) > 1) {
                findings.add("Thuộc tính nhúng bị trùng: " + property);
            }
        }
        return findings;
    }

    private void scanElement(Element element, List<String> findings,
                             Map<String, Integer> propertyCounts) {
        String tag = element.getTagName();
        String local = tag.contains(":")
                ? tag.substring(tag.indexOf(':') + 1) : tag;
        if (FORBIDDEN_ELEMENTS.contains(local)) {
            findings.add("Chứa bề mặt bị cấm: <" + local + ">");
        }
        if (element.hasAttribute("scriptletClass")) {
            findings.add("Chứa bề mặt bị cấm: scriptletClass");
        }
        if ("property".equals(local)) {
            String name = element.getAttribute("name");
            if (ORCHESTRATE_PROPERTIES.contains(name)) {
                propertyCounts.merge(name, 1, Integer::sum);
            }
            if (CREDENTIAL_KEY.matcher(name).find()) {
                findings.add("Thuộc tính giống credential: " + name);
            }
        }
        if (local.endsWith("Expression")
                || "expression".equals(local)) {
            String text = element.getTextContent();
            if (text != null) {
                // Quoted literals are inert label text even inside
                // an expression ("System.getenv" + $F{x}).
                text = text.replaceAll(
                        "\"(?:\\\\.|[^\"\\\\])*\"", "\"\"");
                for (String marker : FORBIDDEN_EXPRESSION_MARKERS) {
                    if (text.contains(marker)) {
                        findings.add("Biểu thức chứa bề mặt bị cấm: "
                                + marker);
                    }
                }
                String stripped = text.replaceAll(
                        "\"(?:\\\\.|[^\"\\\\])*\"", "\"\"")
                        .replaceAll("'(?:\\\\.|[^'\\\\])*'",
                                "''");
                if (!stripped.isBlank()
                        && !ALLOWED_EXPRESSION.matcher(
                                stripped.trim()).matches()) {
                    findings.add("Biểu thức chứa mã chưa được"
                            + " kiểm chứng cho thực thi ngoài hệ"
                            + " thống: " + local + " [" + stripped.trim().substring(0, Math.min(500, stripped.trim().length())) + "]");
                }
            }
        }
        NodeList children = element.getChildNodes();
        for (int i = 0; i < children.getLength(); i++) {
            Node child = children.item(i);
            if (child instanceof Element childElement) {
                scanElement(childElement, findings, propertyCounts);
            }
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
        // PARITY28-B explicit stamps, never silent.
        if (ReportGroupMerge.hasNestedGroup(definition)) {
            losses.add("Bảng tổng + chi tiết lồng nhau"
                    + " (NESTED_SUMMARY) dựng bằng Dự phòng"
                    + " (FLATTEN) có đóng dấu tường minh: dòng tổng"
                    + " nhóm, đầu chi tiết thụt lề và tổng cộng là"
                    + " dải Jasper thật trong tệp, không phải bảng gốc");
        }
        if (ReportTableSemantics.hasAnyMergeGroup(definition)) {
            losses.add("Gộp dòng (MERGE_ROWS) dựng bằng Dự phòng "
                    + "(FLATTEN) có đóng dấu tường minh, không phải "
                    + "bảng gốc: ô gộp dọc và nhãn (tiếp) qua trang "
                    + "do hệ thống dựng khi fill");
        }
        if (ReportCountIf.containsCountIf(definition)) {
            losses.add("Điều kiện hiện COUNTIF trên toàn bộ dữ liệu "
                    + "được hệ thống tính trước và cấp qua tham số ẩn "
                    + "__countif_* khi fill; chạy JRXML ngoài hệ "
                    + "thống phải tự cấp giá trị đếm đó");
        }
        if (ReportTableSemantics.tables(definition).size() > 1) {
            losses.add("Nhiều bảng: mỗi bảng có subDataset/nhóm/"
                    + "tổng riêng; dòng của từng bảng do máy chủ "
                    + "cấp qua tham số khi fill");
        }
        boolean carry = ReportTableSemantics.tables(definition)
                .stream().anyMatch(
                        ReportTableSemantics::carryEnabled);
        if (carry) {
            losses.add("Cộng chuyển trang (Cộng cuối trang/Mang "
                    + "sang) tính theo phân trang khi fill; "
                    + "Pageless hiện tổng toàn bộ");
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
        List<String> findings =
                new ArrayList<>(structuralFindings(jrxml));
        if (design.getQuery() != null
                && findings.stream().noneMatch(
                        f -> f.contains("<query"))) {
            findings.add("Có query trong JRXML");
        }
        if (design.getScriptletClass() != null
                && findings.stream().noneMatch(
                        f -> f.contains("scriptletClass"))) {
            findings.add("Có scriptletClass trong JRXML");
        }
        for (String name : design.getPropertiesMap()
                .getOwnPropertyNames()) {
            if (CREDENTIAL_KEY.matcher(name).find()
                    && findings.stream().noneMatch(
                            f -> f.contains(name))) {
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
