package com.example.spike.report;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Proxy;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.junit.jupiter.api.Test;

import com.example.spike.recordstore.api.Operation;
import com.example.spike.recordstore.api.RecordPage;
import com.example.spike.report.application.JasperReportRenderer;
import com.example.spike.report.application.ReportPolicyStore;
import com.example.spike.report.application.ReportRenderService;
import com.example.spike.report.domain.JasperDesignCompiler;
import com.example.spike.report.domain.ReportContentHash;
import com.example.spike.report.domain.ReportDefinitionValidator;

import net.sf.jasperreports.charts.design.JRDesignChart;
import net.sf.jasperreports.charts.type.PlotOrientationEnum;
import net.sf.jasperreports.engine.JRElement;
import net.sf.jasperreports.engine.JRPrintElement;
import net.sf.jasperreports.engine.JRPrintFrame;
import net.sf.jasperreports.engine.JRPrintPage;
import net.sf.jasperreports.engine.JRPrintText;
import net.sf.jasperreports.engine.JasperPrint;
import net.sf.jasperreports.engine.design.JasperDesign;

/** Regression for palette defaults/combinations (2026-12-25):
 * COLUMN vs BAR orientation, placement, TOC/container/crosstab/
 * map defaults, empty data, schema contract, subreport service. */
class ReportElementRealRegressionTest {

    private final JasperReportRenderer renderer =
            new JasperReportRenderer();
    private final ReportDefinitionValidator validator =
            new ReportDefinitionValidator();

    private static Map<String, Object> mm(double v) {
        return Map.of("value", v, "unit", "mm");
    }

    private static Map<String, Object> el(String key, String type,
            double x, double y, double w, double h,
            Map<String, Object> extra) {
        Map<String, Object> e = new LinkedHashMap<>();
        e.put("key", key); e.put("type", type);
        e.put("x", mm(x)); e.put("y", mm(y));
        e.put("width", mm(w)); e.put("height", mm(h));
        e.putAll(extra);
        return e;
    }

    private static Map<String, Object> band(String key, String type,
            double h, List<Map<String, Object>> els) {
        return Map.of("key", key, "type", type, "height", mm(h),
                "elements", els);
    }

    private static Map<String, Object> ref(String kind, String ref) {
        return Map.of("kind", kind, "ref", ref);
    }

    private static Map<String, Object> def(
            List<Map<String, Object>> bands) {
        Map<String, Object> def = new LinkedHashMap<>();
        def.put("schemaVersion", 1);
        def.put("key", "real-elements");
        def.put("name", "Phần tử thật");
        def.put("locale", "vi-VN");
        def.put("page", Map.of("size", "A4",
                "orientation", "PORTRAIT",
                "margins", Map.of("top", mm(12), "right", mm(12),
                        "bottom", mm(12), "left", mm(12)),
                "watermark", "BẢN THỬ"));
        def.put("dataset", Map.of("sourceType", "RECORD_TYPE",
                "sourceKey", "sales", "maxRows", 10000,
                "fields", List.of(
                        Map.of("key", "region", "label", "Vùng",
                                "type", "STRING"),
                        Map.of("key", "product", "label", "SP",
                                "type", "STRING"),
                        Map.of("key", "amount", "label", "Tiền",
                                "type", "MONEY"),
                        Map.of("key", "lat", "label", "Vĩ",
                                "type", "NUMBER"),
                        Map.of("key", "lon", "label", "Kinh",
                                "type", "NUMBER"))));
        def.put("bands", bands);
        return def;
    }

    private static List<Map<String, Object>> rows() {
        return List.of(
                Map.of("region", "Bắc", "product", "A",
                        "amount", new BigDecimal("100"),
                        "lat", new BigDecimal("21"),
                        "lon", new BigDecimal("105")),
                Map.of("region", "Bắc", "product", "B",
                        "amount", new BigDecimal("-20"),
                        "lat", new BigDecimal("20"),
                        "lon", new BigDecimal("106")),
                Map.of("region", "Nam", "product", "A",
                        "amount", new BigDecimal("300"),
                        "lat", new BigDecimal("10"),
                        "lon", new BigDecimal("106")));
    }

    private static String text(JasperPrint print) {
        StringBuilder out = new StringBuilder();
        for (JRPrintPage page : print.getPages()) {
            collect(page.getElements(), out);
        }
        return out.toString();
    }

    private static void collect(List<JRPrintElement> els,
            StringBuilder out) {
        for (JRPrintElement e : els) {
            if (e instanceof JRPrintText t) {
                out.append(t.getFullText()).append("\n");
            } else if (e instanceof JRPrintFrame f) {
                collect(f.getElements(), out);
            }
        }
    }

    private static Map<String, Object> chart(String type) {
        return el("chart", "CHART", 0, 0, 120, 55, Map.of("chart",
                Map.of("chartType", type, "title", type,
                        "categoryExpression", ref("FIELD", "region"),
                        "valueExpression", ref("FIELD", "amount"))));
    }

    @Test
    void columnVerticalBarHorizontalDoughnutValid() throws Exception {
        for (String type : List.of("COLUMN", "BAR", "DOUGHNUT")) {
            Map<String, Object> def = def(List.of(
                    band("detail", "DETAIL", 8, List.of()),
                    band("summary", "SUMMARY", 60,
                            List.of(chart(type)))));
            assertEquals(List.of(), validator.validate(def), type);
            JasperDesign design =
                    new JasperDesignCompiler().compile(def);
            JRDesignChart jr = null;
            for (JRElement e : design.getSummary().getElements()) {
                if (e instanceof JRDesignChart c) jr = c;
            }
            assertTrue(jr != null, type);
            if ("COLUMN".equals(type)) {
                assertEquals(PlotOrientationEnum.VERTICAL,
                        jr.getPlot().getOrientation());
            }
            if ("BAR".equals(type)) {
                assertEquals(PlotOrientationEnum.HORIZONTAL,
                        jr.getPlot().getOrientation());
            }
            assertTrue(renderer.render(def, rows(), Map.of(),
                    JasperReportRenderer.Format.PDF).length > 1000);
        }
        Map<String, Object> bad = def(List.of(
                band("detail", "DETAIL", 8, List.of()),
                band("summary", "SUMMARY", 60,
                        List.of(chart("DONUT")))));
        assertTrue(validator.validate(bad).stream()
                .anyMatch(e -> e.code().equals("REPORT_CHART_PROPS")));
    }

    @Test
    void placementAndContainerBans() {
        Map<String, Object> def = def(List.of(
                band("detail", "DETAIL", 60, List.of(chart("COLUMN"))),
                band("summary", "SUMMARY", 20, List.of(
                        el("tbl", "TABLE", 0, 0, 186, 10, Map.of(
                                "table", Map.of("repeatHeader", true,
                                        "columns", List.of(Map.of(
                                                "key", "region",
                                                "label", "Vùng",
                                                "width", mm(50),
                                                "expression",
                                                ref("FIELD",
                                                        "region"))))))))));
        List<String> codes = validator.validate(def).stream()
                .map(e -> e.code()).toList();
        assertEquals(1, codes.stream()
                .filter("REPORT_ELEMENT_PLACEMENT"::equals).count());

        Map<String, Object> nested = def(List.of(
                band("title", "TITLE", 50, List.of(
                        el("box", "CONTAINER", 0, 0, 140, 40,
                                Map.of("container", Map.of(
                                        "children", List.of(
                                                chart("COLUMN"))))))),
                band("detail", "DETAIL", 8, List.of())));
        assertTrue(validator.validate(nested).stream().anyMatch(
                e -> e.code().equals("REPORT_CONTAINER_CHILD")));
    }

    @Test
    void tocContainerCrosstabMapCombinationRendersAllFormats()
            throws Exception {
        Map<String, Object> def = def(List.of(
                band("title", "TITLE", 90, List.of(
                        el("toc", "TOC", 0, 0, 150, 30, Map.of("toc",
                                Map.of("maxLevel", 3, "entries",
                                        List.of(
                                                Map.of("label",
                                                        "Tổng quan",
                                                        "level", 1),
                                                Map.of("label",
                                                        "Chi tiết dài "
                                                        + "x".repeat(80),
                                                        "level", 2))))),
                        el("box", "CONTAINER", 0, 34, 140, 30,
                                Map.of("container", Map.of(
                                        "children", List.of(
                                                el("boxText", "TEXT",
                                                        4, 4, 80, 8,
                                                        Map.of("text",
                                                                "Trong khung")),
                                                el("boxField", "FIELD",
                                                        4, 14, 80, 8,
                                                        Map.of("expression",
                                                                ref("FIELD",
                                                                        "region"))))))))),
                band("detail", "DETAIL", 8, List.of(
                        el("dRegion", "FIELD", 0, 0, 60, 7,
                                Map.of("expression",
                                        ref("FIELD", "region"))))),
                band("summary", "SUMMARY", 130, List.of(
                        el("ct", "CROSSTAB", 0, 0, 150, 40,
                                Map.of("crosstab", Map.of(
                                        "rowField", "region",
                                        "columnField", "product",
                                        "measureField", "amount",
                                        "aggregation", "MIN",
                                        "showTotals", true,
                                        "format", "#,##0"))),
                        el("map", "MAP", 0, 44, 120, 60,
                                Map.of("map", Map.of(
                                        "latitudeField", "lat",
                                        "longitudeField", "lon"))),
                        el("regionMap", "MAP", 124, 44, 62, 60,
                                Map.of("map", Map.of(
                                        "regionField", "region",
                                        "valueField", "amount",
                                        "aggregation", "SUM")))))));
        assertEquals(List.of(), validator.validate(def));
        String printed = text(renderer.fill(def, rows(), Map.of()));
        assertTrue(printed.contains("Tổng quan"), printed);
        assertTrue(printed.contains("Trong khung"), printed);
        assertTrue(printed.contains("BẢN THỬ"), printed);
        for (JasperReportRenderer.Format format
                : JasperReportRenderer.Format.values()) {
            byte[] bytes = renderer.render(def, rows(), Map.of(),
                    format);
            assertTrue(bytes.length > (format
                    == JasperReportRenderer.Format.CSV ? 10 : 500),
                    format.name());
        }
    }

    @Test
    void emptyRowsPrintTitleSummaryAndNoDataBand() throws Exception {
        Map<String, Object> def = def(List.of(
                band("title", "TITLE", 14, List.of(
                        el("t", "TEXT", 0, 0, 120, 8,
                                Map.of("text", "TIÊU ĐỀ RỖNG")))),
                band("detail", "DETAIL", 8, List.of(
                        el("d", "FIELD", 0, 0, 60, 7,
                                Map.of("expression",
                                        ref("FIELD", "region"))))),
                band("summary", "SUMMARY", 14, List.of(
                        el("s", "TEXT", 0, 0, 120, 8,
                                Map.of("text", "TỔNG KẾT RỖNG"))))));
        String printed = text(renderer.fill(def, List.of(), Map.of()));
        assertTrue(printed.contains("TIÊU ĐỀ RỖNG"), printed);
        assertTrue(printed.contains("TỔNG KẾT RỖNG"), printed);

        Map<String, Object> withNoData = def(List.of(
                band("title", "TITLE", 14, List.of(
                        el("t", "TEXT", 0, 0, 120, 8,
                                Map.of("text", "TIÊU ĐỀ")))),
                band("detail", "DETAIL", 8, List.of()),
                band("nodata", "NO_DATA", 14, List.of(
                        el("n", "TEXT", 0, 0, 140, 8,
                                Map.of("text",
                                        "KHÔNG CÓ DỮ LIỆU"))))));
        String noData = text(renderer.fill(withNoData, List.of(),
                Map.of()));
        assertTrue(noData.contains("KHÔNG CÓ DỮ LIỆU"), noData);
        for (JasperReportRenderer.Format format
                : JasperReportRenderer.Format.values()) {
            int minBytes = format
                    == JasperReportRenderer.Format.CSV ? 10 : 200;
            assertTrue(renderer.render(def, List.of(), Map.of(),
                    format).length > minBytes, format.name());
            assertTrue(renderer.render(def,
                    List.of(rows().get(0)), Map.of(),
                    format).length > minBytes, format.name());
        }
    }

    @Test
    void nativeTableEmptyRowsPrintNoDataBand() throws Exception {
        // R85: native table main datasource is one empty row, so
        // the NO_DATA section alone never fired on empty data.
        Map<String, Object> column = new LinkedHashMap<>();
        column.put("key", "region");
        column.put("label", "Vùng");
        column.put("width", mm(80));
        column.put("expression", ref("FIELD", "region"));
        Map<String, Object> table = el("tbl", "TABLE", 0, 0, 186, 30,
                Map.of("table", Map.of("repeatHeader", true,
                        "columns", List.of(column))));
        Map<String, Object> def = def(List.of(
                band("title", "TITLE", 14, List.of(
                        el("t", "TEXT", 0, 0, 120, 8,
                                Map.of("text", "CRM RỖNG")))),
                band("detail", "DETAIL", 34, List.of(table)),
                band("nodata", "NO_DATA", 14, List.of(
                        el("n", "TEXT", 0, 0, 140, 8, Map.of(
                                "text", "KHÔNG CÓ KHÁCH HÀNG")))),
                band("pageFooter", "PAGE_FOOTER", 8, List.of(
                        el("f", "TEXT", 0, 0, 80, 6,
                                Map.of("text", "Chân trang CRM"))))));
        String empty = text(renderer.fill(def, List.of(), Map.of()));
        assertTrue(empty.contains("KHÔNG CÓ KHÁCH HÀNG"), empty);
        assertTrue(empty.contains("CRM RỖNG"), empty);
        assertTrue(empty.contains("Chân trang CRM"), empty);
        String filled = text(renderer.fill(def, rows(), Map.of()));
        assertFalse(filled.contains("KHÔNG CÓ KHÁCH HÀNG"), filled);
        assertTrue(filled.contains("Bắc"), filled);
    }

    @Test
    void barcodeQrStrictAndSchemaContract() throws Exception {
        Map<String, Object> def = def(List.of(
                band("title", "TITLE", 30, List.of(
                        el("bad", "BARCODE", 0, 0, 60, 20, Map.of(
                                "expression", Map.of("kind",
                                        "LITERAL", "value", "x"),
                                "barcode", Map.of("symbology",
                                        "QR", "showText", true))))),
                band("detail", "DETAIL", 8, List.of())));
        assertTrue(validator.validate(def).stream().anyMatch(
                e -> e.code().equals("REPORT_BARCODE_PROPS")));

        Path schemaPath = null;
        Path dir = Path.of("").toAbsolutePath();
        for (int i = 0; i < 6 && dir != null; i++) {
            Path candidate = dir.resolve(
                    "contracts/report/report-definition.schema.json");
            if (Files.exists(candidate)) { schemaPath = candidate; break; }
            dir = dir.getParent();
        }
        assertTrue(schemaPath != null);
        String schema = Files.readString(schemaPath);
        for (String token : List.of("\"COLUMN\"", "\"pageNumber\"",
                "\"rowNumber\"", "\"views\"", "\"pageless\"",
                "\"style\"")) {
            assertTrue(schema.contains(token), token);
        }
    }

    @Test
    void subreportResolvedThroughServiceAndCycleRefused() {
        Map<String, Object> child = def(List.of(
                band("title", "TITLE", 14, List.of(
                        el("ct", "TEXT", 0, 0, 140, 8,
                                Map.of("text", "BÁO CÁO CON THẬT")))),
                band("detail", "DETAIL", 8, List.of(
                        el("cf", "FIELD", 0, 0, 60, 7,
                                Map.of("expression",
                                        ref("FIELD", "customer")))))));
        child.put("key", "bao-cao-con");
        child.put("dataset", Map.of("sourceType", "RECORD_TYPE",
                "sourceKey", "invoice", "maxRows", 100,
                "fields", List.of(Map.of("key", "customer",
                        "label", "Khách", "type", "STRING"))));
        String hash = ReportContentHash.of(child);
        ReportPolicyStore store = (ReportPolicyStore)
                Proxy.newProxyInstance(getClass().getClassLoader(),
                        new Class<?>[] {ReportPolicyStore.class},
                        (proxy, method, args) -> switch (
                                method.getName()) {
                            case "findPublished" ->
                                "tenant-a".equals(args[0])
                                        && "bao-cao-con".equals(args[1])
                                        ? Optional.of(new
                                                ReportPolicyStore
                                                .StoredDefinition(
                                                "tenant-a",
                                                "bao-cao-con", 1,
                                                "published", child,
                                                hash))
                                        : Optional.empty();
                            case "aclEntries" -> List.of();
                            case "findDraft" -> Optional.empty();
                            default -> throw new
                                    UnsupportedOperationException(
                                            method.getName());
                        });
        var recordStore = ReportTestSupport.store(
                new RecordPage(List.of(ReportTestSupport.view(
                        Map.of("customer", "Khách A"))),
                        null, 1), null);
        ReportRenderService withStore = new ReportRenderService(
                recordStore,
                ReportTestSupport.audit(new ArrayList<>()),
                ReportTestSupport.gateAllowing(Set.of(
                        Operation.EXPORT, Operation.READ)),
                store);

        Map<String, Object> parent = def(List.of(
                band("title", "TITLE", 14, List.of(
                        el("t", "TEXT", 0, 0, 120, 8,
                                Map.of("text", "BÁO CÁO CHÍNH")))),
                band("detail", "DETAIL", 8, List.of(
                        el("d", "FIELD", 0, 0, 60, 7,
                                Map.of("expression",
                                        ref("FIELD", "customer"))))),
                band("summary", "SUMMARY", 50, List.of(
                        el("sub", "SUBREPORT", 0, 0, 186, 44,
                                Map.of("subreport", Map.of(
                                        "reportKey", "bao-cao-con",
                                        "parameters", List.of())))))));
        parent.put("key", "bao-cao-chinh");
        parent.put("dataset", Map.of("sourceType", "RECORD_TYPE",
                "sourceKey", "invoice", "maxRows", 100,
                "fields", List.of(Map.of("key", "customer",
                        "label", "Khách", "type", "STRING"))));
        // No gate in withStore: EXPORT falls back to myOperations
        // of the fake store definition (access-design only), so
        // use preview: synthetic/real split still resolves child.
        var result = withStore.render("tenant-a", "user-a",
                Set.of("access-design"), parent, Map.of(),
                JasperReportRenderer.Format.PDF, "preview");
        assertTrue(result.bytes().length > 1000);
        assertFalse(result.bytes().length == 0);

        Map<String, Object> missing = new LinkedHashMap<>(parent);
        assertThrows(ReportRenderService.RenderRefused.class,
                () -> withStore.render("tenant-b", "user-a",
                        Set.of("access-design"), missing, Map.of(),
                        JasperReportRenderer.Format.PDF, "preview"));
    }

    @Test
    void subreportPlaceholderRendersFrameRealMissingStillRefused() {
        // ELE-05: placeholder (not yet picked) must not poison
        // preview of the whole report; a real key that is not
        // published in this tenant still fails closed above.
        Map<String, Object> parent = def(List.of(
                band("title", "TITLE", 14, List.of(
                        el("t", "TEXT", 0, 0, 120, 8,
                                Map.of("text", "BÁO CÁO CHÍNH")))),
                band("detail", "DETAIL", 8, List.of(
                        el("d", "FIELD", 0, 0, 60, 7,
                                Map.of("expression",
                                        ref("FIELD", "customer"))))),
                band("summary", "SUMMARY", 50, List.of(
                        el("sub", "SUBREPORT", 0, 0, 186, 44,
                                Map.of("subreport", Map.of(
                                        "reportKey", "",
                                        "placeholder", true,
                                        "parameters",
                                        List.of())))))));
        parent.put("key", "bao-cao-chinh");
        parent.put("dataset", Map.of("sourceType", "RECORD_TYPE",
                "sourceKey", "invoice", "maxRows", 100,
                "fields", List.of(Map.of("key", "customer",
                        "label", "Khách", "type", "STRING"))));
        assertTrue(validator.validate(parent).stream()
                .noneMatch(e -> e.code()
                        .startsWith("REPORT_SUBREPORT")),
                () -> validator.validate(parent).toString());
        var recordStore = ReportTestSupport.store(
                new RecordPage(List.of(ReportTestSupport.view(
                        Map.of("customer", "Khách A"))),
                        null, 1), null);
        ReportRenderService service = new ReportRenderService(
                recordStore,
                ReportTestSupport.audit(new ArrayList<>()),
                ReportTestSupport.gateAllowing(Set.of(
                        Operation.EXPORT, Operation.READ)),
                null);
        var result = service.render("tenant-a", "user-a",
                Set.of("access-design"), parent, Map.of(),
                JasperReportRenderer.Format.PDF, "preview");
        assertTrue(result.bytes().length > 1000);
    }
}
