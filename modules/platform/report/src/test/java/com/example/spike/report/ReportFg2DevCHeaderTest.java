package com.example.spike.report;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.example.spike.report.domain.ReportColumnLayout;
import com.example.spike.report.domain.ReportContentProfile;
import com.example.spike.report.domain.ReportIntrinsicSizing;
import com.example.spike.report.domain.ReportTableLayout;

/** DEV-C 2026-12-30: G2 case07 header wrap (SL theo chung tu
 *  22mm authored, cell font 10pt) must fund a one-line header
 *  from donor columns instead of wrapping mid-token in print. */
class ReportFg2DevCHeaderTest {

    private static Map<String, Object> mm(double v) {
        return Map.of("value", v, "unit", "mm");
    }

    private static Map<String, Object> def(String[][] spec) {
        List<Map<String, Object>> fields = new ArrayList<>();
        List<Map<String, Object>> columns = new ArrayList<>();
        for (String[] s : spec) {
            fields.add(Map.of("key", s[0], "label", s[1], "type", s[3]));
            Map<String, Object> col = new LinkedHashMap<>();
            col.put("key", s[0]);
            col.put("label", s[1]);
            col.put("width", mm(Double.parseDouble(s[2])));
            col.put("expression", Map.of("kind", "FIELD", "ref", s[0]));
            columns.add(col);
        }
        Map<String, Object> table = new LinkedHashMap<>();
        table.put("repeatHeader", true);
        table.put("columns", columns);
        table.put("style", Map.of("fontSizePt", 10,
                "cellPaddingPt", 2));
        Map<String, Object> element = new LinkedHashMap<>();
        element.put("key", "t");
        element.put("type", "TABLE");
        element.put("x", mm(0));
        element.put("y", mm(0));
        element.put("width", mm(186));
        element.put("height", mm(60));
        element.put("table", table);
        Map<String, Object> def = new LinkedHashMap<>();
        def.put("key", "fg2devc07");
        def.put("dataset", Map.of("fields", fields));
        def.put("bands", List.of(Map.of("type", "DETAIL",
                "elements", List.of(element))));
        return def;
    }

    @Test
    void case07HeaderFundsOneLine() {
        Map<String, Object> def = def(new String[][] {
            {"stt", "STT", "18", "NUMBER"},
            {"ten", "Tên, nhãn hiệu, quy cách, phẩm chất vật tư, dụng cụ sản phẩm, hàng hóa", "52", "STRING"},
            {"maso", "Mã số", "16", "STRING"},
            {"dvt", "ĐVT", "14", "STRING"},
            {"theo", "SL theo chứng từ", "22", "NUMBER"},
            {"thuc", "SL thực nhập", "22", "NUMBER"},
            {"dongia", "Đơn giá", "20", "MONEY"},
            {"thanhtien", "Thành tiền", "22", "MONEY"}});
        List<Map<String, Object>> rows = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("stt", i + 1);
            row.put("ten", "Vật tư mẫu số " + (i + 1));
            row.put("maso", "VT-00" + i);
            row.put("dvt", "cái");
            row.put("theo", 100);
            row.put("thuc", 98);
            row.put("dongia", 150000);
            row.put("thanhtien", 14700000);
            rows.add(row);
        }
        Map<String, ReportContentProfile.ColumnContent> profile =
                ReportContentProfile.profile(def, rows, java.util.Set.of())
                        .getOrDefault("t", Map.of());
        profile.forEach((k, v) -> System.out.println("PROFILE " + k
                + " desired=" + v.desiredMm() + " floor=" + v.floorMm()
                + " header=" + v.headerMm()
                + " headerFloor=" + v.headerFloorMm()
                + " numeric=" + v.numeric()));
        @SuppressWarnings("unchecked")
        Map<String, Object> element = (Map<String, Object>) ((List<?>)
                ((Map<?, ?>) ((List<?>) def.get("bands")).get(0))
                        .get("elements")).get(0);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> fields = (List<Map<String, Object>>)
                ((Map<String, Object>) def.get("dataset")).get("fields");
        ReportTableLayout.Parsed parsed = ReportTableLayout.parse(
                element, fields, 273, 0, 0, profile);
        parsed.result().leaves().forEach(leaf -> System.out.println(
                "LEAF " + leaf.key() + " w=" + leaf.widthMm()
                + " headerLines=" + leaf.headerLines()));
        System.out.println("DIAG " + parsed.result().diagnostics());
        var theo = parsed.result().leaves().stream()
                .filter(l -> l.key().equals("theo")).findFirst()
                .orElseThrow();
        assertEquals(1, theo.headerLines(),
                "SL theo chung tu one line, w=" + theo.widthMm());
        for (String key : List.of("thuc", "dongia", "thanhtien")) {
            var leaf = parsed.result().leaves().stream()
                    .filter(l -> l.key().equals(key)).findFirst()
                    .orElseThrow();
            assertEquals(1, leaf.headerLines(),
                    key + " header one line, w=" + leaf.widthMm());
        }
    }

    @Test
    void case06TextHeadersFundOneLine() {
        Map<String, Object> def = def(new String[][] {
            {"thoigian", "Thời gian", "34", "DATETIME"},
            {"mahd", "Mã hóa đơn", "28", "STRING"},
            {"khach", "Khách hàng", "34", "STRING"},
            {"doanhthu", "Doanh thu", "32", "MONEY"},
            {"giatritra", "Giá trị trả", "26", "MONEY"},
            {"thuan", "Doanh thu thuần", "32", "MONEY"}});
        List<Map<String, Object>> rows = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("thoigian", "05/10/2025 22:33");
            row.put("mahd", "HD-20251005-00" + i);
            row.put("khach", "Khách hàng mẫu " + i);
            row.put("doanhthu", 1605000);
            row.put("giatritra", 100000);
            row.put("thuan", 1505000);
            rows.add(row);
        }
        Map<String, ReportContentProfile.ColumnContent> profile =
                ReportContentProfile.profile(def, rows, java.util.Set.of())
                        .getOrDefault("t", Map.of());
        profile.forEach((k, v) -> System.out.println("C06 PROFILE "
                + k + " desired=" + v.desiredMm()
                + " header=" + v.headerMm()));
        @SuppressWarnings("unchecked")
        Map<String, Object> element = (Map<String, Object>) ((List<?>)
                ((Map<?, ?>) ((List<?>) def.get("bands")).get(0))
                        .get("elements")).get(0);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> fields = (List<Map<String, Object>>)
                ((Map<String, Object>) def.get("dataset")).get("fields");
        ReportTableLayout.Parsed parsed = ReportTableLayout.parse(
                element, fields, 273, 0, 0, profile);
        parsed.result().leaves().forEach(leaf -> System.out.println(
                "C06 LEAF " + leaf.key() + " w=" + leaf.widthMm()
                + " headerLines=" + leaf.headerLines()));
        for (var leaf : parsed.result().leaves()) {
            assertEquals(1, leaf.headerLines(),
                    leaf.key() + " header one line w="
                            + leaf.widthMm());
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    void case02TextHeaderNotStarvedByContentProfile() {
        Map<String, Object> def = def(new String[][] {
            {"stt", "STT", "10", "STRING"},
            {"tenhang", "Tên hàng hóa, dịch vụ", "38", "STRING"},
            {"dvt", "Đơn vị tính", "16", "STRING"},
            {"soluong", "Số lượng", "14", "NUMBER"},
            {"dongia", "Đơn giá", "20", "MONEY"},
            {"thuesuat", "Thuế suất", "14", "STRING"},
            {"chua", "Thành tiền chưa có thuế GTGT", "34", "MONEY"},
            {"thue", "Tiền thuế GTGT", "18", "MONEY"},
            {"co", "Thành tiền có thuế GTGT", "22", "MONEY"}});
        Map<String, Object> element = (Map<String, Object>) ((List<?>)
                ((Map<?, ?>) ((List<?>) def.get("bands")).get(0))
                        .get("elements")).get(0);
        ((Map<String, Object>) element.get("table")).put("style",
                Map.of("fontSizePt", 9, "cellPaddingPt", 2));
        List<Map<String, Object>> rows = List.of(
                Map.of("stt", "1", "tenhang", "Hàng hóa A",
                        "dvt", "Cái", "soluong", 2,
                        "dongia", 1000000, "thuesuat", "10%",
                        "chua", 2000000, "thue", 200000,
                        "co", 2200000),
                Map.of("stt", "2", "tenhang", "Hàng hóa B",
                        "dvt", "Cái", "soluong", 1,
                        "dongia", 500000, "thuesuat", "10%",
                        "chua", 500000, "thue", 50000,
                        "co", 550000));
        Map<String, ReportContentProfile.ColumnContent> profile =
                ReportContentProfile.profile(def, rows, java.util.Set.of())
                        .getOrDefault("t", Map.of());
        profile.forEach((k, v) -> System.out.println("C02 PROFILE "
                + k + " desired=" + v.desiredMm()
                + " floor=" + v.floorMm()
                + " header=" + v.headerMm()
                + " headerFloor=" + v.headerFloorMm()
                + " numeric=" + v.numeric()));
        List<Map<String, Object>> fields = (List<Map<String, Object>>)
                ((Map<String, Object>) def.get("dataset"))
                        .get("fields");
        var parsed = ReportTableLayout.parse(
                element, fields, 273, 0, 0, profile);
        parsed.result().leaves().forEach(leaf -> System.out.println(
                "C02 LEAF " + leaf.key() + " w=" + leaf.widthMm()
                + " headerLines=" + leaf.headerLines()
                + " headerFontPt=" + leaf.headerFontPt()));
        var ten = parsed.result().leaves().stream()
                .filter(l -> l.key().equals("tenhang")).findFirst()
                .orElseThrow();
        assertEquals(1, ten.headerLines(),
                "tenhang one line, w=" + ten.widthMm());
        org.junit.jupiter.api.Assertions.assertTrue(
                ten.widthMm() >= 30, "tenhang w=" + ten.widthMm());
    }

    @Test
    @SuppressWarnings("unchecked")
    void case02And16HeaderOneLine() {
        assertHeaderOneLine(new String[][] {
            {"stt", "STT", "8", "STRING"},
            {"tenhang", "Tên hàng hóa, dịch vụ", "37", "STRING"},
            {"dvt", "Đơn vị tính", "14", "STRING"},
            {"soluong", "Số lượng", "12", "NUMBER"},
            {"dongia", "Đơn giá", "17", "MONEY"},
            {"thuesuat", "Thuế suất", "12", "STRING"},
            {"chua", "Thành tiền chưa có thuế GTGT", "48", "MONEY"},
            {"thue", "Tiền thuế GTGT", "17", "MONEY"},
            {"co", "Thành tiền có thuế GTGT", "22", "MONEY"}},
            Map.of("stt", "1", "tenhang", "Hàng hóa A",
                    "dvt", "Cái", "soluong", 2, "dongia", 1000000,
                    "thuesuat", "10%", "chua", 2000000,
                    "thue", 200000, "co", 2200000),
            "tenhang", "chua");
        assertHeaderOneLine(new String[][] {
            {"stt", "STT (No)", "11", "STRING"},
            {"ten", "Tên hàng hóa (Name of goods)", "51", "STRING"},
            {"dvt", "Đơn vị tính (Unit of measurement)", "16",
                    "STRING"},
            {"sl", "Số lượng (Quantity)", "16", "NUMBER"},
            {"dongia", "Đơn giá (Unit price)", "18", "MONEY"},
            {"thuesuat", "Thuế suất (Tax rate)", "16", "STRING"},
            {"ttchua", "Thành tiền chưa có thuế GTGT "
                    + "(Amount excluding VAT)", "23", "MONEY"},
            {"ttvat", "Tiền thuế GTGT (VAT)", "16", "MONEY"},
            {"ttco", "Thành tiền có thuế GTGT "
                    + "(Amount including VAT)", "19", "MONEY"}},
            Map.of("stt", "1", "ten", "Hàng hóa A", "dvt", "Cái",
                    "sl", 2, "dongia", 1000000, "thuesuat", "10%",
                    "ttchua", 2000000, "ttvat", 200000,
                    "ttco", 2200000),
            "ten");
    }

    @SuppressWarnings("unchecked")
    private void assertHeaderOneLine(String[][] spec,
            Map<String, Object> row, String... keys) {
        Map<String, Object> def = def(spec);
        Map<String, Object> element = (Map<String, Object>) ((List<?>)
                ((Map<?, ?>) ((List<?>) def.get("bands")).get(0))
                        .get("elements")).get(0);
        ((Map<String, Object>) element.get("table")).put("style",
                Map.of("fontSizePt", 9, "cellPaddingPt", 2));
        Map<String, ReportContentProfile.ColumnContent> profile =
                ReportContentProfile.profile(def, List.of(row),
                        java.util.Set.of())
                        .getOrDefault("t", Map.of());
        profile.forEach((k, v) -> System.out.println(
                "CNEXT PROFILE " + k + " desired=" + v.desiredMm()
                + " headerFit=" + v.headerFitMm()));
        List<Map<String, Object>> fields = (List<Map<String, Object>>)
                ((Map<String, Object>) def.get("dataset"))
                        .get("fields");
        var parsed = ReportTableLayout.parse(
                element, fields, 273, 0, 0, profile);
        parsed.result().leaves().forEach(leaf -> System.out.println(
                "CNEXT LEAF " + leaf.key() + " w=" + leaf.widthMm()
                + " headerLines=" + leaf.headerLines()
                + " headerFontPt=" + leaf.headerFontPt()));
        for (String key : keys) {
            var leaf = parsed.result().leaves().stream()
                    .filter(l -> l.key().equals(key)).findFirst()
                    .orElseThrow();
            assertEquals(1, leaf.headerLines(),
                    key + " one line, w=" + leaf.widthMm());
        }
    }

    @Test
    void fitHeaderFontShrinksAboveReadableFloor() {
        double fitted = ReportColumnLayout.fitHeaderFontPt(
                "Mã hóa đơn", 28, 1.41, 14.4);
        org.junit.jupiter.api.Assertions.assertTrue(
                fitted >= 7.5 && fitted < 14.4, "fitted=" + fitted);
        assertEquals(1, ReportColumnLayout.headerLines(
                "Mã hóa đơn", 28, 1.41, fitted));
        assertEquals(14.4, ReportColumnLayout.fitHeaderFontPt(
                "Doanh thu thuần rất dài", 12, 1.41, 14.4), 1e-9);
    }

    @Test
    @SuppressWarnings("unchecked")
    void groupSpanInheritsLeafHeaderSize() {
        Map<String, Object> def = def(new String[][] {
            {"slso", "Số lượng", "15", "NUMBER"},
            {"ttso", "Thành tiền", "24", "MONEY"}});
        Map<String, Object> element = (Map<String, Object>) ((List<?>)
                ((Map<?, ?>) ((List<?>) def.get("bands")).get(0))
                        .get("elements")).get(0);
        Map<String, Object> table =
                (Map<String, Object>) element.get("table");
        table.put("style", Map.of("cellPaddingPt", 2));
        for (Map<String, Object> col :
                (List<Map<String, Object>>) table.get("columns")) {
            col.put("headerCell", Map.of("fontSizePt", 7.5));
        }
        table.put("columnGroups", List.of(Map.of(
                "key", "g1", "label", "Theo sổ kế toán",
                "children", List.of("slso", "ttso"))));
        List<Map<String, Object>> fields =
                (List<Map<String, Object>>)
                        ((Map<String, Object>) def.get("dataset"))
                                .get("fields");
        var parsed = ReportTableLayout.parse(element, fields, 277, 0, 0);
        assertEquals(7.5, parsed.result().spans().get(0)
                .headerFontPt(), 1e-9);
        assertEquals(1, parsed.result().spans().get(0).headerLines());
    }

    @Test
    void headerSafetyScalesWithFont() {
        assertEquals(0.8,
                ReportIntrinsicSizing.headerSafetyMm(9), 1e-9);
        assertEquals(1.1,
                ReportIntrinsicSizing.headerSafetyMm(10), 1e-9);
        assertEquals(2.42,
                ReportIntrinsicSizing.headerSafetyMm(14.4), 1e-9);
        assertEquals(0.8,
                ReportIntrinsicSizing.headerSafetyMm(6), 1e-9);
    }

    @Test
    void headerShedsALineAtShrinkFloor() {
        // Mirror of FE: 17.3mm tax header wraps 3 lines at 9pt,
        // 2 lines at the 7.5pt floor; shrink only as far as the
        // line drop needs. A 2-line header keeps authored size.
        assertEquals(3, ReportColumnLayout.headerLines(
                "Tiền thuế GTGT", 17.3, 1.41, 9));
        double fitted = ReportColumnLayout.fitHeaderFontPt(
                "Tiền thuế GTGT", 17.3, 1.41, 9);
        assertTrue(fitted < 9 && fitted >= 7.5, "fitted=" + fitted);
        assertEquals(2, ReportColumnLayout.headerLines(
                "Tiền thuế GTGT", 17.3, 1.41, fitted));
        assertEquals(9, ReportColumnLayout.fitHeaderFontPt(
                "Đơn vị tính", 14.2, 1.41, 9), 1e-9);
    }

    @Test
    void emptyRowsProfileFundsFeasibleHeader() {
        // S8 mirror: no rows is a header-only profile, so an
        // empty dataset prints "Số lượng" on one line like a
        // populated one; the genuinely long header still wraps.
        String[][] spec = {
            {"ten", "Tên hàng hoá dịch vụ rất dài để kiểm tra xuống dòng tiêu đề và ô", "30", "STRING"},
            {"nhom", "Nhóm", "32", "STRING"},
            {"so_luong", "Số lượng", "16", "NUMBER"},
            {"don_gia", "Đơn giá", "16", "NUMBER"},
            {"so_tien", "Số tiền", "16", "NUMBER"},
            {"ty_le", "Tỷ lệ", "16", "NUMBER"},
            {"ngay", "Ngày", "22", "DATE"},
            {"trang_thai", "Trạng thái", "32", "STRING"}};
        Map<String, Object> def = def(spec);
        @SuppressWarnings("unchecked")
        Map<String, Object> element = (Map<String, Object>) ((List<?>)
                ((Map<?, ?>) ((List<?>) def.get("bands")).get(0))
                        .get("elements")).get(0);
        element.put("width", mm(180));
        @SuppressWarnings("unchecked")
        Map<String, Object> table = (Map<String, Object>)
                element.get("table");
        table.put("widthMode", "CONTENT");
        table.put("overflowPolicy", "SHRINK_PROPORTIONAL");
        table.put("style", Map.of("fontSizePt", 9,
                "cellPaddingPt", 4));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> columns =
                (List<Map<String, Object>>) table.get("columns");
        for (Map<String, Object> col : columns) {
            boolean text = List.of("ten", "nhom", "trang_thai")
                    .contains(col.get("key"));
            col.put("shrinkPriority", text ? 2 : 0);
            if (text) {
                col.put("flexWeight", 1);
            }
            col.put("cell", Map.of("fontSizePt", 9));
            col.put("headerCell", Map.of("fontSizePt", 9));
        }
        Map<String, ReportContentProfile.ColumnContent> profile =
                ReportContentProfile.profile(def, List.of(),
                        java.util.Set.of())
                        .getOrDefault("t", Map.of());
        assertEquals(8, profile.size(), "header-only profile");
        assertTrue(profile.get("so_luong").desiredMm() > 16,
                "desired=" + profile.get("so_luong").desiredMm());
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> fields = (List<Map<String, Object>>)
                ((Map<String, Object>) def.get("dataset")).get("fields");
        ReportTableLayout.Parsed parsed = ReportTableLayout.parse(
                element, fields, 180, 0, 0, profile);
        var leaf = new java.util.HashMap<String,
                ReportColumnLayout.Leaf>();
        parsed.result().leaves().forEach(l -> leaf.put(l.key(), l));
        assertEquals(1, leaf.get("so_luong").headerLines(),
                "w=" + leaf.get("so_luong").widthMm());
        assertEquals(1, leaf.get("don_gia").headerLines(),
                "w=" + leaf.get("don_gia").widthMm());
        assertTrue(leaf.get("ten").headerLines() > 1,
                "long header still wraps");
        assertTrue(leaf.get("ngay").widthMm() > 20,
                "date keeps format-sample width, w="
                        + leaf.get("ngay").widthMm());
    }
}
