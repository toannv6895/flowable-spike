package com.example.spike.report;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;

import com.example.spike.report.application.JasperReportRenderer;
import com.example.spike.report.domain.ReportDefinitionValidator;
import com.example.spike.report.domain.ReportFlowLayout;

import net.sf.jasperreports.engine.JRPrintElement;
import net.sf.jasperreports.engine.JRPrintFrame;
import net.sf.jasperreports.engine.JRPrintText;
import net.sf.jasperreports.engine.JasperPrint;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

/**
 * Flow-layout IR regression (2026-12-26): the real sales example
 * definition with ugly data must print without overlap, lost rows
 * or clipped notes, and legacy definitions migrate idempotently.
 */
class ReportFlowLayoutTest {

    private final JasperReportRenderer renderer = new JasperReportRenderer();

    private static Map<String, Object> fixture(String name) throws Exception {
        Path path = Path.of("..", "..", "..", "contracts", "report",
                "examples", name);
        return new ObjectMapper().readValue(Files.readString(path),
                new TypeReference<Map<String, Object>>() { });
    }

    private static Map<String, Object> salesRow(String code,
            String customer, String note, String item, long qty,
            long price) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("code", code);
        row.put("customerName", customer);
        row.put("issueDate", LocalDate.of(2026, 12, 26));
        row.put("note", note);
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

    static List<Map<String, Object>> uglySalesRows() {
        List<Map<String, Object>> rows = new ArrayList<>();
        String longCustomer = "Công ty Cổ phần Thương mại Dịch vụ "
                + "Xuất nhập khẩu Vật liệu xây dựng và Nội thất "
                + "Sài Gòn — Chi nhánh Hà Nội, Khu công nghiệp "
                + "Thăng Long, Đông Anh";
        String longNote = "Ghi chú giao hàng: giao trong giờ hành "
                + "chính, liên hệ kho trước 30 phút, xuất hoá đơn "
                + "điện tử theo địa chỉ email kế toán, thanh toán "
                + "chuyển khoản sau 30 ngày kể từ ngày nhận đủ hàng "
                + "và chứng từ kèm theo theo biên bản bàn giao.";
        rows.add(salesRow("HD-001", longCustomer, longNote,
                "Gạch ốp lát 60x60 men bóng chống trơn trượt cao cấp "
                        + "màu ghi sáng vân đá tự nhiên hộp 4 viên",
                1250, 285000));
        for (int i = 1; i <= 37; i++) {
            String item = i % 6 == 0
                    ? "ROW-" + i + " Thiết bị điện công nghiệp dài "
                            + "nhiều dòng kiểm tra wrap trong ô bảng "
                            + "không tràn sang cột bên cạnh"
                    : "ROW-" + i + " Hàng hoá";
            if (i == 7) {
                item = "ROW-7 TokenKhongKhoangTrang" + "X".repeat(90);
            }
            if (i == 8) {
                item = "ROW-8 Emoji 😀 RTL مرحبا dấu ệ ộ ữ";
            }
            rows.add(salesRow("HD-002", "Khách lẻ Nguyễn Văn A",
                    "Ngắn", item, i, 1000000L * i));
        }
        Map<String, Object> empty = salesRow("HD-003",
                "Khách chưa có dòng", null, null, 0, 0);
        empty.put("__detailEmpty", true);
        empty.put("amount", null);
        empty.put("vatAmount", null);
        empty.put("totalWithVat", null);
        empty.put("qty", null);
        empty.put("unitPrice", null);
        rows.add(empty);
        for (int i = 1; i <= 120; i++) {
            rows.add(salesRow("HD-004", longCustomer, longNote,
                    "R120-" + i + (i % 5 == 0
                            ? " tên hàng dài wrap nhiều dòng để kiểm "
                                    + "tra pagination và overlap"
                            : " hàng"),
                    999999, 987654321L));
        }
        return rows;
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

    static List<JRPrintText> texts(JasperPrint print) {
        List<JRPrintText> out = new ArrayList<>();
        for (var page : print.getPages()) {
            List<PlacedText> placed = new ArrayList<>();
            collectPlaced(page.getElements(), 0, 0, placed);
            placed.forEach(pl -> out.add(pl.text()));
        }
        return out;
    }

    @Test
    void uglySalesExamplePrintsWithoutOverlapOrLostRows()
            throws Exception {
        Map<String, Object> def =
                fixture("sales-invoice-master-detail.report.json");
        assertTrue(new ReportDefinitionValidator().validate(def)
                .isEmpty());
        JasperPrint print = renderer.fill(def, uglySalesRows(),
                Map.of());
        // Row ids complete, in order.
        List<String> found = new ArrayList<>();
        for (JRPrintText t : texts(print)) {
            Matcher m = Pattern.compile("(ROW|R120)-(\\d+)")
                    .matcher(t.getFullText());
            while (m.find()) {
                found.add(m.group());
            }
        }
        assertEquals(157, found.size(), found.toString());
        assertEquals("ROW-1", found.get(0));
        assertEquals("R120-120", found.get(found.size() - 1));
        // Zero text overlap per page.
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
                    assertFalse(ox > 2 && oy > 2,
                            "overlap p: " + a.text().getFullText()
                                    + " x "
                                    + b.text().getFullText());
                }
            }
        }
        // Group footer + long note survive for every master.
        String all = String.join("\n", texts(print).stream()
                .map(JRPrintText::getFullText).toList());
        for (String code : List.of("HD-001", "HD-002", "HD-003",
                "HD-004")) {
            assertTrue(all.contains("Cộng chứng từ " + code), code);
        }
        assertTrue(all.contains("biên bản bàn giao"),
                "long note tail must not clip");
        // Extreme money tail intact (scale font, never truncate).
        assertTrue(all.contains("987.653.333.345.679"), "money tail");
    }

    @Test
    void validatorBlocksOverlapAndAllowsThreeGroups() throws Exception {
        Map<String, Object> def =
                fixture("sales-invoice-master-detail.report.json");
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> bands =
                (List<Map<String, Object>>) def.get("bands");
        for (Map<String, Object> band : bands) {
            if ("GROUP_HEADER".equals(band.get("type"))) {
                @SuppressWarnings("unchecked")
                List<Map<String, Object>> els =
                        (List<Map<String, Object>>) band.get("elements");
                els.get(1).put("x", Map.of("value", 0, "unit", "mm"));
            }
        }
        assertTrue(new ReportDefinitionValidator().validate(def)
                .stream().anyMatch(e -> e.code()
                        .equals("REPORT_ELEMENT_OVERLAP")));

        Map<String, Object> debt = fixture("debt-ageing.report.json");
        assertTrue(new ReportDefinitionValidator().validate(debt)
                .isEmpty());
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> groups =
                new ArrayList<>((List<Map<String, Object>>) debt
                        .get("groups"));
        groups.add(new LinkedHashMap<>(Map.of("key", "byDoc",
                "field", "docNo", "repeatHeader", true)));
        debt.put("groups", groups);
        // No group-limit error at 3; only sort order may complain.
        assertFalse(new ReportDefinitionValidator().validate(debt)
                .stream().anyMatch(e -> e.code()
                        .equals("REPORT_GROUP_LIMIT")));
    }

    @Test
    void emptySeededClosingBandsPrintZeroHeight() {
        for (String type : List.of("SUMMARY", "GROUP_FOOTER")) {
            Map<String, Object> band = new LinkedHashMap<>(Map.of(
                    "key", "b", "type", type,
                    "height", Map.of("value", 12, "unit", "mm"),
                    "elements", List.of()));
            assertEquals(0.0,
                    ReportFlowLayout.bandFlow(band).heightMm(),
                    type);
        }
        Map<String, Object> authored = new LinkedHashMap<>(Map.of(
                "key", "b", "type", "SUMMARY",
                "height", Map.of("value", 12, "unit", "mm"),
                "elements", List.of(Map.of(
                        "key", "a", "type", "TEXT",
                        "x", Map.of("value", 0, "unit", "mm"),
                        "y", Map.of("value", 0, "unit", "mm"),
                        "width", Map.of("value", 80, "unit", "mm"),
                        "height", Map.of("value", 6, "unit", "mm"),
                        "text", "Ghi chú"))));
        assertEquals(12.0,
                ReportFlowLayout.bandFlow(authored).heightMm());
    }

    @Test
    void migrationIsIdempotentAndKeepsExpressions() throws Exception {
        Map<String, Object> def =
                fixture("sales-invoice-master-detail.report.json");
        Map<String, Object> once = ReportFlowLayout.migrate(def);
        Map<String, Object> twice = ReportFlowLayout.migrate(once);
        assertEquals(new ObjectMapper().writeValueAsString(once),
                new ObjectMapper().writeValueAsString(twice));
        @SuppressWarnings("unchecked")
        Map<String, Object> layout =
                (Map<String, Object>) once.get("layout");
        assertEquals(2, layout.get("version"));
        assertEquals("FLOW", layout.get("mode"));
        String json = new ObjectMapper().writeValueAsString(once);
        assertTrue(json.contains("groupFooterExpression")
                || json.contains("AGGREGATE")
                || json.contains("amount"), "bindings kept");
        assertTrue(new ReportDefinitionValidator().validate(once)
                .isEmpty());
    }
}
