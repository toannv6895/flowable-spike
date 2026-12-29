package com.example.spike.report;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import java.awt.Graphics2D;
import java.awt.Image;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipInputStream;

import javax.imageio.ImageIO;

import org.junit.jupiter.api.Test;

import com.example.spike.report.application.JasperReportRenderer;
import com.example.spike.report.domain.ReportDefinitionValidator;

import net.sf.jasperreports.engine.JRPrintElement;
import net.sf.jasperreports.engine.JRPrintFrame;
import net.sf.jasperreports.engine.JRPrintText;
import net.sf.jasperreports.engine.JasperPrint;
import net.sf.jasperreports.engine.JasperPrintManager;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

/**
 * Slice C QA matrix/golden (2026-12-26), independent of slices A/B:
 * 24-element + watermark matrix, security probes (expression, SSRF,
 * formula injection, masking, sample/ACL gate), golden sales ugly /
 * master short-long-empty / scale 120-1k-10k, page-break policies,
 * PDF/XLSX/DOCX same rows+total, bbox overlap, font/Unicode.
 * Evidence artifacts only when -Dreport.shots=<dir> is set.
 */
class ReportSliceCQaMatrix20261226Test {

    private final JasperReportRenderer renderer =
            new JasperReportRenderer();
    private final ReportDefinitionValidator validator =
            new ReportDefinitionValidator();
    private static final Map<String, Object> EVIDENCE =
            new TreeMap<>();

    // ---------- helpers ----------

    private static Map<String, Object> fixture(String name)
            throws Exception {
        Path path = Path.of("..", "..", "..", "contracts", "report",
                "examples", name);
        return new ObjectMapper().readValue(Files.readString(path),
                new TypeReference<Map<String, Object>>() { });
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> deepCopy(
            Map<String, Object> def) throws Exception {
        ObjectMapper mapper = new ObjectMapper();
        return mapper.readValue(mapper.writeValueAsString(def),
                new TypeReference<Map<String, Object>>() { });
    }

    private static List<JRPrintText> texts(JasperPrint print) {
        return ReportFlowLayoutTest.texts(print);
    }

    private static String allText(JasperPrint print) {
        StringBuilder sb = new StringBuilder();
        for (JRPrintText t : texts(print)) {
            sb.append(t.getFullText()).append('\n');
        }
        return sb.toString();
    }

    /** Text with page-absolute origin: native table cells
     *  are frame-relative, so overlap/order oracles must
     *  accumulate frame offsets (absent defaults to NATIVE). */
    private record PlacedText(JRPrintText text, int x, int y) {
    }

    private static void collectPlaced(
            List<JRPrintElement> elements, int offsetX,
            int offsetY, List<PlacedText> out) {
        for (JRPrintElement element : elements) {
            int x = offsetX + element.getX();
            int y = offsetY + element.getY();
            if (element instanceof JRPrintText text
                    && text.getFullText() != null
                    && !text.getFullText().isBlank()) {
                out.add(new PlacedText(text, x, y));
            } else if (element instanceof JRPrintFrame frame) {
                collectPlaced(frame.getElements(), x, y, out);
            }
        }
    }

    private static int overlaps(JasperPrint print) {
        int count = 0;
        for (var page : print.getPages()) {
            List<PlacedText> pageTexts = new ArrayList<>();
            collectPlaced(page.getElements(), 0, 0, pageTexts);
            for (int i = 0; i < pageTexts.size(); i++) {
                for (int j = i + 1; j < pageTexts.size(); j++) {
                    PlacedText a = pageTexts.get(i);
                    PlacedText b = pageTexts.get(j);
                    int ox = Math.min(
                            a.x() + a.text().getWidth(),
                            b.x() + b.text().getWidth())
                            - Math.max(a.x(), b.x());
                    int oy = Math.min(
                            a.y() + a.text().getHeight(),
                            b.y() + b.text().getHeight())
                            - Math.max(a.y(), b.y());
                    if (ox > 2 && oy > 2) {
                        count++;
                    }
                }
            }
        }
        return count;
    }

    private static List<String> markers(JasperPrint print,
            String regex) {
        List<String> found = new ArrayList<>();
        Matcher m = Pattern.compile(regex).matcher(allText(print));
        while (m.find()) {
            found.add(m.group());
        }
        return found;
    }

    private static String unzipText(byte[] zip) throws Exception {
        StringBuilder sb = new StringBuilder();
        try (ZipInputStream in = new ZipInputStream(
                new ByteArrayInputStream(zip))) {
            var entry = in.getNextEntry();
            while (entry != null) {
                sb.append(new String(in.readAllBytes(),
                        StandardCharsets.UTF_8)).append('\n');
                entry = in.getNextEntry();
            }
        }
        return sb.toString();
    }

    @SuppressWarnings("unchecked")
    private static void collectTypes(Object node, Set<String> out) {
        if (node instanceof Map<?, ?> map) {
            Object type = map.get("type");
            if (type instanceof String s
                    && ReportDefinitionValidator.ELEMENT_TYPES
                            .contains(s)) {
                out.add(s);
            }
            map.values().forEach(v -> collectTypes(v, out));
        } else if (node instanceof List<?> list) {
            list.forEach(v -> collectTypes(v, out));
        }
    }

    private static Map<String, Object> salesRow(String code,
            String item, long qty, long price) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("code", code);
        row.put("customerName", "Khách " + code);
        row.put("issueDate", LocalDate.of(2026, 12, 26));
        row.put("note", "Ghi chú " + code);
        row.put("itemName", item);
        row.put("qty", BigDecimal.valueOf(qty));
        row.put("unitPrice", BigDecimal.valueOf(price));
        BigDecimal amount = BigDecimal.valueOf(qty * price);
        row.put("amount", amount);
        row.put("vatAmount", amount.divide(BigDecimal.TEN));
        row.put("totalWithVat",
                amount.add(amount.divide(BigDecimal.TEN)));
        row.put("__detailEmpty", false);
        return row;
    }

    // ---------- A. element matrix + watermark ----------

    @Test
    void elementMatrix24PlusWatermark() throws Exception {
        assertEquals(25,
                ReportDefinitionValidator.ELEMENT_TYPES.size());
        Set<String> inFixtures = new LinkedHashSet<>();
        for (String name : List.of(
                "element-catalog.report.json",
                "sales-invoice-master-detail.report.json",
                "purchase-invoice-master-detail.report.json",
                "invoice.report.json", "debt-ageing.report.json")) {
            collectTypes(fixture(name).get("bands"), inFixtures);
        }
        // Types not in example fixtures are covered by the catalog /
        // real-regression suites (LINE, SHAPE, CROSSTAB render;
        // TOC, SUBREPORT fail-closed or server-resolved).
        Set<String> elsewhere = Set.of("LINE", "SHAPE", "CROSSTAB",
                "TOC", "SUBREPORT", "SPI");
        Set<String> union = new LinkedHashSet<>(inFixtures);
        union.addAll(elsewhere);
        assertEquals(ReportDefinitionValidator.ELEMENT_TYPES, union,
                "matrix gap: fixtures=" + inFixtures);
        EVIDENCE.put("elementTypesInFixtures",
                new ArrayList<>(inFixtures));
        EVIDENCE.put("elementTypesCoveredElsewhere",
                new ArrayList<>(elsewhere));

        Map<String, Object> catalog =
                fixture("element-catalog.report.json");
        List<Map<String, Object>> rows = List.of(
                Map.of("region", "Bắc", "product", "SP1",
                        "amount", new BigDecimal("100000"),
                        "approved", true, "place", "Hà Nội",
                        "lat", new BigDecimal("21.03"),
                        "lon", new BigDecimal("105.85")),
                Map.of("region", "Nam", "product", "SP2",
                        "amount", new BigDecimal("200000"),
                        "approved", false, "place", "Sài Gòn",
                        "lat", new BigDecimal("10.82"),
                        "lon", new BigDecimal("106.63")));
        for (JasperReportRenderer.Format format
                : JasperReportRenderer.Format.values()) {
            byte[] bytes = renderer.render(catalog, rows, Map.of(),
                    format);
            assertTrue(bytes.length > (format
                    == JasperReportRenderer.Format.CSV ? 10 : 1_000),
                    format + " catalog rỗng");
            EVIDENCE.put("catalogBytes." + format, bytes.length);
        }
        // Watermark: declared page watermark reaches every page.
        Map<String, Object> marked = deepCopy(catalog);
        @SuppressWarnings("unchecked")
        Map<String, Object> page = new LinkedHashMap<>(
                (Map<String, Object>) marked.get("page"));
        page.put("watermark", "BẢN NHÁP KIỂM TRA");
        marked.put("page", page);
        JasperPrint print = renderer.fill(marked, rows, Map.of());
        long wmPages = print.getPages().stream()
                .filter(p -> p.getElements().stream().anyMatch(
                        e -> e instanceof JRPrintText t
                                && t.getFullText() != null
                                && t.getFullText()
                                        .contains("BẢN NHÁP")))
                .count();
        assertEquals(print.getPages().size(), wmPages,
                "watermark phải có trên mọi trang");
        EVIDENCE.put("watermarkPages",
                wmPages + "/" + print.getPages().size());
    }

    // ---------- B. security probes ----------

    @SuppressWarnings("unchecked")
    private Map<String, Object> simpleDefWithDetailElement(
            Map<String, Object> element) throws Exception {
        Map<String, Object> def =
                deepCopy(ReportTestSupport.definition());
        List<Map<String, Object>> bands =
                (List<Map<String, Object>>) def.get("bands");
        for (Map<String, Object> band : bands) {
            if ("DETAIL".equals(band.get("type"))) {
                List<Map<String, Object>> els = new ArrayList<>(
                        (List<Map<String, Object>>) band
                                .get("elements"));
                els.add(element);
                band.put("elements", els);
            }
        }
        return def;
    }

    private static Map<String, Object> mm(double v) {
        return Map.of("value", v, "unit", "mm");
    }

    private static Map<String, Object> el(String key, String type,
            Map<String, Object> extra) {
        Map<String, Object> e = new LinkedHashMap<>();
        e.put("key", key);
        e.put("type", type);
        e.put("x", mm(0));
        e.put("y", mm(0));
        e.put("width", mm(60));
        e.put("height", mm(6));
        e.putAll(extra);
        return e;
    }

    private void assertRefused(String label,
            Map<String, Object> def) {
        List<?> errors = validator.validate(def);
        if (!errors.isEmpty()) {
            EVIDENCE.put("security." + label, "validator: "
                    + errors.get(0).toString().split("\\[")[0]
                    + " x" + errors.size());
            return;
        }
        try {
            renderer.fill(def, ReportTestSupport.rows(2), Map.of());
            fail(label + " không bị chặn");
        } catch (Exception expected) {
            EVIDENCE.put("security." + label, "render-refused: "
                    + expected.getClass().getSimpleName());
        }
    }

    @Test
    void securityProbesFailClosed() throws Exception {
        // Expression injection: unknown kind / function / extra keys.
        assertRefused("exprKindJava", simpleDefWithDetailElement(
                el("x1", "FIELD", Map.of("expression", Map.of(
                        "kind", "JAVA", "code",
                        "System.exit(0)")))));
        assertRefused("exprFunctionExec", simpleDefWithDetailElement(
                el("x2", "FIELD", Map.of("expression", Map.of(
                        "kind", "FUNCTION", "function", "EXEC",
                        "args", List.of())))));
        Map<String, Object> smuggled = new LinkedHashMap<>();
        smuggled.put("kind", "FIELD");
        smuggled.put("ref", "customer");
        smuggled.put("className", "java.lang.Runtime");
        assertRefused("exprSmuggledClassName",
                simpleDefWithDetailElement(el("x3", "FIELD",
                        Map.of("expression", smuggled))));
        assertRefused("fieldRefTraversal",
                simpleDefWithDetailElement(el("x4", "FIELD",
                        Map.of("expression", Map.of("kind", "FIELD",
                                "ref", "../salary")))));
        assertRefused("fieldRefUndeclared",
                simpleDefWithDetailElement(el("x5", "FIELD",
                        Map.of("expression", Map.of("kind", "FIELD",
                                "ref", "secret")))));
        // SSRF / local file via IMAGE and HYPERLINK.
        for (String url : List.of(
                "http://169.254.169.254/latest/meta-data/",
                "http://localhost:8080/admin",
                "file:///etc/passwd")) {
            assertRefused("imageSsrf." + url.split(":")[0] + "."
                    + Math.abs(url.hashCode() % 1000),
                    simpleDefWithDetailElement(el("img", "IMAGE",
                            Map.of("source", Map.of("kind", "URL",
                                    "url", url)))));
        }
        assertRefused("hyperlinkJavascript",
                simpleDefWithDetailElement(el("lnk", "HYPERLINK",
                        Map.of("text", "bấm", "url",
                                "javascript:alert(1)"))));
        // Sample gate both ways (sample != real export).
        Map<String, Object> real = ReportTestSupport.definition();
        assertThrows(Exception.class, () -> renderer.renderSample(
                real, ReportTestSupport.rows(1), Map.of(),
                JasperReportRenderer.Format.PDF));
        Map<String, Object> sample = deepCopy(real);
        @SuppressWarnings("unchecked")
        Map<String, Object> dataset = new LinkedHashMap<>(
                (Map<String, Object>) sample.get("dataset"));
        dataset.put("sourceType", "SAMPLE");
        sample.put("dataset", dataset);
        assertThrows(Exception.class, () -> renderer.render(sample,
                ReportTestSupport.rows(1), Map.of(),
                JasperReportRenderer.Format.PDF));
        byte[] samplePdf = renderer.renderSample(sample,
                ReportTestSupport.rows(1), Map.of(),
                JasperReportRenderer.Format.PDF);
        assertTrue(new String(samplePdf, 0, 4,
                StandardCharsets.US_ASCII).equals("%PDF"));
        EVIDENCE.put("security.sampleGate", "both-ways-refused");
    }

    @Test
    void formulaInjectionAndMasking() throws Exception {
        List<String> payloads = List.of("=2+5+cmd|' /C calc'!A0",
                "+2+5", "@SUM(A1:A10)", "\t=HYPERLINK(\"http://x\")",
                "＝2+5", "-2+5+cmd|' /C calc'!A0");
        List<Map<String, Object>> rows = new ArrayList<>();
        for (String p : payloads) {
            rows.add(Map.of("customer", p, "amount", "1000",
                    "salary", "999"));
        }
        byte[] xlsx = renderer.render(
                ReportTestSupport.definition(), rows, Map.of(),
                JasperReportRenderer.Format.XLSX);
        String xml = unzipText(xlsx);
        assertFalse(xml.contains("<f>") || xml.contains("<f "),
                "XLSX không được chứa formula sống");
        String unescaped = xml.replace("&apos;", "'")
                .replace("&quot;", "\"").replace("&#9;", "\t");
        for (String p : payloads) {
            assertTrue(unescaped.contains("'" + p),
                    "payload chưa guard: " + p);
        }
        EVIDENCE.put("security.formulaInjection",
                payloads.size() + " payloads guarded, no <f>");

        // Masking: tainted field prints ***, raw value absent.
        Map<String, Object> sal = el("sal", "FIELD",
                Map.of("expression", Map.of("kind", "FIELD",
                        "ref", "salary")));
        sal.put("x", mm(110));
        Map<String, Object> def = simpleDefWithDetailElement(sal);
        JasperPrint masked = renderer.fill(def,
                List.of(Map.of("customer", "Khách A",
                        "amount", "1000", "salary", "777000")),
                Map.of(), Set.of("salary"));
        String text = allText(masked);
        assertTrue(text.contains("***"), "masked phải in ***");
        assertFalse(text.contains("777000")
                || text.contains("777.000"),
                "giá trị masked rò rỉ");
        EVIDENCE.put("security.masking", "***, raw absent");
    }

    // ---------- C. golden / policy / scale / formats ----------

    @SuppressWarnings("unchecked")
    private Map<String, Object> salesDef(String policy)
            throws Exception {
        Map<String, Object> def =
                fixture("sales-invoice-master-detail.report.json");
        if (policy != null) {
            List<Map<String, Object>> groups = new ArrayList<>();
            for (Map<String, Object> g
                    : (List<Map<String, Object>>) def.get("groups")) {
                Map<String, Object> copy = new LinkedHashMap<>(g);
                copy.put("pageBreakPolicy", policy);
                groups.add(copy);
            }
            def.put("groups", groups);
        }
        return def;
    }

    @Test
    void goldenPoliciesUglySales() throws Exception {
        List<Map<String, Object>> rows =
                ReportFlowLayoutTest.uglySalesRows();
        Map<String, Integer> pagesByPolicy = new TreeMap<>();
        for (String policy : List.of("CONTINUOUS",
                "NEW_PAGE_PER_GROUP", "KEEP_TOGETHER")) {
            JasperPrint print = renderer.fill(salesDef(policy),
                    rows, Map.of());
            pagesByPolicy.put(policy, print.getPages().size());
            assertEquals(157,
                    markers(print, "(ROW|R120)-\\d+").size(),
                    policy + " mất dòng");
            assertEquals(0, overlaps(print),
                    policy + " overlap bbox");
            String text = allText(print);
            for (String code : List.of("HD-001", "HD-002",
                    "HD-003", "HD-004")) {
                assertTrue(text.contains("Cộng chứng từ " + code),
                        policy + " thiếu footer " + code);
            }
            // Unicode: Vietnamese diacritics + emoji + RTL survive.
            assertTrue(text.contains("ệ") && text.contains("ộ")
                    && text.contains("ữ"),
                    policy + " mất dấu tiếng Việt");
            assertTrue(text.contains("😀"),
                    policy + " mất emoji");
            assertTrue(text.contains("مرحبا"),
                    policy + " mất RTL");
            Set<String> fonts = new LinkedHashSet<>();
            for (JRPrintText t : texts(print)) {
                if (t.getFontName() != null) {
                    fonts.add(t.getFontName());
                }
            }
            assertFalse(fonts.isEmpty(), policy + " không có font");
            EVIDENCE.put("policy." + policy + ".pages",
                    print.getPages().size());
            EVIDENCE.put("policy." + policy + ".fonts",
                    new ArrayList<>(fonts));
        }
        assertTrue(pagesByPolicy.get("NEW_PAGE_PER_GROUP")
                >= pagesByPolicy.get("CONTINUOUS"),
                "new-page phải >= continuous: " + pagesByPolicy);
    }

    @Test
    void masterShortLongEmptyAndScale() throws Exception {
        List<Map<String, Object>> rows = new ArrayList<>();
        rows.add(salesRow("HD-SHORT", "SHORT-1 hàng", 1, 1000));
        Map<String, Object> empty = salesRow("HD-EMPTY", null, 0, 0);
        empty.put("__detailEmpty", true);
        empty.put("itemName", null);
        empty.put("qty", null);
        empty.put("unitPrice", null);
        empty.put("amount", null);
        empty.put("vatAmount", null);
        empty.put("totalWithVat", null);
        rows.add(empty);
        for (int i = 1; i <= 80; i++) {
            rows.add(salesRow("HD-LONG", "LONG-" + i + " hàng dài",
                    2, 500000));
        }
        JasperPrint print = renderer.fill(
                salesDef("KEEP_TOGETHER"), rows, Map.of());
        assertEquals(80, markers(print, "LONG-\\d+").size());
        assertEquals(1, markers(print, "SHORT-\\d+").size());
        assertEquals(0, overlaps(print));
        String text = allText(print);
        for (String code : List.of("HD-SHORT", "HD-EMPTY",
                "HD-LONG")) {
            assertTrue(text.contains("Cộng chứng từ " + code),
                    "thiếu footer " + code);
        }
        EVIDENCE.put("masterShortLongEmpty.pages",
                print.getPages().size());

        for (int n : new int[] {120, 1_000, 10_000}) {
            List<Map<String, Object>> scale = new ArrayList<>();
            for (int i = 1; i <= n; i++) {
                scale.add(salesRow("HD-SCALE",
                        "SCALE-" + i + " hàng", 1, 1000));
            }
            long t0 = System.nanoTime();
            JasperPrint p = renderer.fill(
                    salesDef("CONTINUOUS"), scale, Map.of());
            long ms = (System.nanoTime() - t0) / 1_000_000;
            assertEquals(n, markers(p, "SCALE-\\d+").size(),
                    "scale " + n + " mất dòng");
            assertEquals(0, overlaps(p), "scale " + n + " overlap");
            EVIDENCE.put("scale." + n + ".pages",
                    p.getPages().size());
            EVIDENCE.put("scale." + n + ".fillMs", ms);
        }
    }

    @Test
    void crossFormatSameRowsAndTotal() throws Exception {
        List<Map<String, Object>> rows = new ArrayList<>();
        long total = 0;
        for (int i = 1; i <= 37; i++) {
            rows.add(salesRow("HD-XF", "XF-" + i + " hàng", i,
                    1_000_000L));
            total += (long) i * 1_000_000L;
        }
        String totalText = String.format("%,d", total)
                .replace(',', '.');
        Map<String, Object> def = salesDef("CONTINUOUS");
        JasperPrint print = renderer.fill(def, rows, Map.of());
        assertEquals(37, markers(print, "XF-\\d+").size());
        assertTrue(allText(print).contains(totalText),
                "fill thiếu tổng " + totalText);
        for (JasperReportRenderer.Format format
                : JasperReportRenderer.Format.values()) {
            byte[] bytes = renderer.render(def, rows, Map.of(),
                    format);
            assertTrue(bytes.length > (format
                    == JasperReportRenderer.Format.CSV ? 10 : 1_000),
                    format + " rỗng");
            EVIDENCE.put("crossFormat." + format + ".bytes",
                    bytes.length);
            if (format == JasperReportRenderer.Format.PDF) {
                assertEquals("%PDF", new String(bytes, 0, 4,
                        StandardCharsets.US_ASCII));
            } else if (format == JasperReportRenderer.Format.PNG) {
                assertEquals((byte) 0x89, bytes[0]);
            } else {
                String xml = format
                        == JasperReportRenderer.Format.HTML
                        || format == JasperReportRenderer.Format.CSV
                        || format == JasperReportRenderer.Format.TEXT
                        || format == JasperReportRenderer.Format.RTF
                        ? new String(bytes, StandardCharsets.UTF_8)
                        : unzipText(bytes);
                assertTrue(xml.contains("XF-37"),
                        format + " mất dòng cuối");
                assertTrue(xml.contains(totalText)
                        || xml.contains(String.valueOf(total))
                        || xml.contains("7.03E8"),
                        format + " thiếu tổng " + totalText);
            }
        }
        EVIDENCE.put("crossFormat.rows", 37);
        EVIDENCE.put("crossFormat.total", totalText);
    }

    // ---------- evidence artifacts (opt-in) ----------

    @Test
    void writeEvidenceWhenRequested() throws Exception {
        String dir = System.getProperty("report.shots");
        if (dir == null) {
            return;
        }
        Path out = Path.of(dir);
        Files.createDirectories(out);
        List<Map<String, Object>> rows =
                ReportFlowLayoutTest.uglySalesRows();
        Map<String, Object> def = salesDef("KEEP_TOGETHER");
        for (JasperReportRenderer.Format format
                : JasperReportRenderer.Format.values()) {
            Files.write(out.resolve("sales-ugly-keep."
                    + format.name().toLowerCase()),
                    renderer.render(def, rows, Map.of(), format));
        }
        JasperPrint print = renderer.fill(def, rows, Map.of());
        for (int page : new int[] {0, 1,
                print.getPages().size() - 1}) {
            Image image = JasperPrintManager.printPageToImage(
                    print, page, 2.0f);
            BufferedImage buffered = new BufferedImage(
                    image.getWidth(null), image.getHeight(null),
                    BufferedImage.TYPE_INT_RGB);
            Graphics2D g = buffered.createGraphics();
            g.drawImage(image, 0, 0, null);
            g.dispose();
            ImageIO.write(buffered, "png", out.resolve(
                    "sales-ugly-page" + (page + 1) + ".png")
                    .toFile());
        }
        EVIDENCE.put("evidencePages", print.getPages().size());
        Files.writeString(out.resolve("slice-c-matrix.json"),
                new ObjectMapper().writerWithDefaultPrettyPrinter()
                        .writeValueAsString(EVIDENCE));
    }
}
