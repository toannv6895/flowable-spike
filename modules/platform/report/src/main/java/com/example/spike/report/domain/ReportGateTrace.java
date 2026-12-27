package com.example.spike.report.domain;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import net.sf.jasperreports.engine.JRLineBox;
import net.sf.jasperreports.engine.JRPen;
import net.sf.jasperreports.engine.JRPrintElement;
import net.sf.jasperreports.engine.JRPrintFrame;
import net.sf.jasperreports.engine.JRPrintLine;
import net.sf.jasperreports.engine.JRPrintRectangle;
import net.sf.jasperreports.engine.JRPrintPage;
import net.sf.jasperreports.engine.JRPrintText;
import net.sf.jasperreports.engine.JasperPrint;

/**
 * Report Gate trace adapter: JasperPrint -> normalized trace map
 * consumed by tools/report-gate/report_gate.py. One contract for
 * FLATTEN / NATIVE / DYNAMICJASPER so the deterministic gate
 * (header/footer one height, Cộng -> Tổng cộng -> Ghi chú order,
 * money never ellipsis, no lost rows) runs identically per engine.
 *
 * <p>Roles are classified from band origin plus the canonical
 * Vietnamese total/note labels the designer emits; row clusters
 * group cells sharing a y so RG-GEO-001 can compare heights inside
 * one logical row. Oracle rows/totals are supplied by the caller
 * (frozen fixture), never derived from the render itself.
 */
public final class ReportGateTrace {

    private static final Set<String> HEADER_LABELS = Set.of(
            "Tên hàng", "Mã hàng", "Số lượng", "Thành tiền",
            "Ghi chú dòng", "Đơn giá", "Đơn vị tính", "STT",
            "Thuế GTGT", "Tiền thuế GTGT", "Thuế suất",
            "Tổng dòng");

    private ReportGateTrace() {
    }

    private record Placed(String text, int x, int y, int width,
            int height, String bandType, List<String> lines,
            Map<String, Object> borders) {
        boolean hasBorder() {
            return borders.values().stream().anyMatch(
                    v -> Boolean.TRUE.equals(
                            ((Map<?, ?>) v).get("present")));
        }
    }

    public static Map<String, Object> fromPrint(JasperPrint print,
            String engine, List<String> expectedRowIds,
            String oracleGrandTotal) {
        return fromPrint(print, engine, expectedRowIds,
                oracleGrandTotal, "GRID", "REPEAT");
    }

    public static Map<String, Object> fromPrint(JasperPrint print,
            String engine, List<String> expectedRowIds,
            String oracleGrandTotal, String headerMode) {
        return fromPrint(print, engine, expectedRowIds,
                oracleGrandTotal, "GRID", headerMode);
    }

    /** Border/provenance contract (RG-BRD-001/RG-DES-001): the
     *  trace declares the table preset + header mode, every cell
     *  carries borders per edge, free-standing lines/frames are
     *  divider segments, and a JasperPrint oracle trace is
     *  labelled ORACLE_ONLY — never designer proof. */
    public static Map<String, Object> fromPrint(JasperPrint print,
            String engine, List<String> expectedRowIds,
            String oracleGrandTotal, String borderPreset,
            String headerMode) {
        Map<String, Object> trace = new LinkedHashMap<>();
        trace.put("engine", engine);
        trace.put("headerMode", headerMode == null
                ? "REPEAT" : headerMode);
        trace.put("format", "PDF");
        Map<String, Object> table = new LinkedHashMap<>();
        table.put("borderPreset",
                borderPreset == null ? "GRID" : borderPreset);
        if (headerMode != null) {
            table.put("headerMode", headerMode);
        }
        trace.put("table", table);
        Map<String, Object> proof = new LinkedHashMap<>();
        proof.put("claimsDesignerProof", false);
        proof.put("provenance", "ORACLE_FIXTURE");
        proof.put("label", "ORACLE_ONLY");
        trace.put("proof", proof);
        trace.put("expectedRowIds", expectedRowIds);
        trace.put("oracleGrandTotal", oracleGrandTotal);
        List<String> rendered = new ArrayList<>();
        List<Map<String, Object>> pages = new ArrayList<>();
        List<JRPrintPage> printPages = print == null
                ? List.of() : print.getPages();
        for (int p = 0; p < printPages.size(); p++) {
            List<Placed> placed = new ArrayList<>();
            List<Map<String, Object>> dividers = new ArrayList<>();
            collect(printPages.get(p).getElements(), 0, 0, placed,
                    dividers);
            // Blank cells stay when they carry borders: an empty
            // leaf cell is still a logical cell (RG-BRD-001).
            placed.removeIf(t -> (t.text() == null
                    || t.text().isBlank()) && !t.hasBorder());
            for (Placed t : placed) {
                for (String id : expectedRowIds) {
                    if (t.text() != null && t.text().contains(id)
                            && !rendered.contains(id)) {
                        rendered.add(id);
                    }
                }
            }
            // renderedRowIds must reflect render order, not oracle
            // order: rebuild from placed sequence per page.
            pages.add(pageMap(print, p, placed, dividers));
        }
        List<String> ordered = new ArrayList<>();
        for (int p = 0; p < printPages.size(); p++) {
            List<Placed> placed = new ArrayList<>();
            collect(printPages.get(p).getElements(), 0, 0, placed,
                    new ArrayList<>());
            List<Placed> sorted = new ArrayList<>(placed);
            sorted.sort((a, b) -> a.y() != b.y()
                    ? Integer.compare(a.y(), b.y())
                    : Integer.compare(a.x(), b.x()));
            for (Placed t : sorted) {
                if (t.text() == null) {
                    continue;
                }
                for (String id : expectedRowIds) {
                    if (t.text() != null && t.text().contains(id)
                            && !ordered.contains(id)) {
                        ordered.add(id);
                    }
                }
            }
        }
        trace.put("renderedRowIds", ordered);
        trace.put("pages", pages);
        return trace;
    }

    private static Map<String, Object> pageMap(JasperPrint print,
            int pageIndex, List<Placed> placed,
            List<Map<String, Object>> dividers) {
        // Cluster into logical rows by y proximity (<=3pt): cells of
        // one Cộng/header/detail row share a rowId even when a
        // lowering emits unequal heights — that is the defect
        // RG-GEO-001 exists to catch.
        List<Placed> sorted = new ArrayList<>(placed);
        sorted.sort((a, b) -> a.y() != b.y()
                ? Integer.compare(a.y(), b.y())
                : Integer.compare(a.x(), b.x()));
        Map<Placed, String> rowIds = new LinkedHashMap<>();
        int row = 0;
        int anchorY = Integer.MIN_VALUE;
        for (Placed t : sorted) {
            if (Math.abs(t.y() - anchorY) > 3) {
                row++;
                anchorY = t.y();
            }
            rowIds.put(t, "p" + (pageIndex + 1) + "-r" + row);
        }
        Map<String, List<Placed>> byRow = new LinkedHashMap<>();
        sorted.forEach(t -> byRow
                .computeIfAbsent(rowIds.get(t), k -> new ArrayList<>())
                .add(t));
        List<Map<String, Object>> elements = new ArrayList<>();
        int seq = 0;
        for (Placed t : sorted) {
            Map<String, Object> el = new LinkedHashMap<>();
            el.put("id", "e" + (++seq));
            el.put("role", role(t, byRow.get(rowIds.get(t))));
            el.put("rowId", rowIds.get(t));
            el.put("x", t.x());
            el.put("y", t.y());
            el.put("width", t.width());
            el.put("height", t.height());
            el.put("text", t.text() == null ? "" : t.text());
            el.put("logicalRowId", rowIds.get(t));
            el.put("borders", t.borders());
            String role = (String) el.get("role");
            boolean blank = t.text() == null || t.text().isBlank();
            el.put("tableCell", Set.of("COLUMN_HEADER", "DETAIL",
                    "GROUP_TOTAL", "GRAND_TOTAL", "SUMMARY")
                    .contains(role) && (!blank
                    || Set.of("DETAIL", "COLUMN_HEADER",
                            "GROUP_FOOTER", "SUMMARY")
                            .contains(String.valueOf(t.bandType()))));
            el.put("sourceText", t.text() == null ? "" : t.text());
            el.put("lines", t.lines());
            if (isMoneyText(t.text())) {
                el.put("valueType", "MONEY");
            }
            elements.add(el);
        }
        Map<String, Object> page = new LinkedHashMap<>();
        page.put("number", pageIndex + 1);
        page.put("heightPt", print.getPageHeight());
        page.put("elements", elements);
        page.put("dividers", dividers);
        return page;
    }

    /** Rendered lines from Jasper line-break offsets, so
     *  RG-TXT-003 can prove word-boundary wrapping. */
    private static List<String> lines(JRPrintText text) {
        String full = text.getFullText() == null
                ? "" : text.getFullText();
        short[] offsets = text.getLineBreakOffsets();
        if (offsets == null || offsets.length == 0) {
            return full.isBlank() ? List.of() : List.of(full);
        }
        List<String> out = new ArrayList<>();
        int start = 0;
        for (short offset : offsets) {
            int end = Math.min(full.length(), (int) offset);
            if (end > start) {
                out.add(full.substring(start, end).strip());
            }
            start = end;
        }
        if (start < full.length()) {
            out.add(full.substring(start).strip());
        }
        return out;
    }

    private static String role(Placed t, List<Placed> rowCells) {
        String text = t.text() == null ? "" : t.text().strip();
        boolean rowGrand = rowCells.stream().anyMatch(
                c -> c.text().contains("TỔNG CỘNG"));
        boolean rowGroupTotal = rowCells.stream().anyMatch(
                c -> c.text().strip().startsWith("Cộng"));
        if (rowGrand) {
            return "GRAND_TOTAL";
        }
        if (rowGroupTotal) {
            return "GROUP_TOTAL";
        }
        // Authored SUMMARY closing (Tổng thanh toán /
        // amount-words / Ghi chú / chữ ký) traces as SUMMARY,
        // after the Cộng/Tổng cộng footer row above it
        // (RG-ORD-001). Classifying it DETAIL/GROUP_NOTE hid
        // the invoice-C order defect from the gate. Footer-row
        // cells merged into the summary band already returned
        // a total role above.
        if ("SUMMARY".equals(t.bandType())) {
            return "SUMMARY";
        }
        if (text.startsWith("Ghi chú:")) {
            return "GROUP_NOTE";
        }
        if (text.startsWith("Khách hàng")) {
            return "MASTER_BLOCK";
        }
        if (text.startsWith("CÔNG TY") || text.startsWith("BẢNG KÊ")) {
            return "TITLE";
        }
        if ("PAGE_FOOTER".equals(t.bandType())
                || "LAST_PAGE_FOOTER".equals(t.bandType())) {
            return "PAGE_FOOTER";
        }
        // Column header lives in page-header (REPEAT flat),
        // title (FIRST) or group-header bands: label wins.
        if (HEADER_LABELS.contains(text)) {
            return "COLUMN_HEADER";
        }
        if ("PAGE_HEADER".equals(t.bandType())) {
            return "PAGE_HEADER";
        }
        if ("TITLE".equals(t.bandType())) {
            return "TITLE";
        }
        if ("COLUMN_HEADER".equals(t.bandType())) {
            return "COLUMN_HEADER";
        }
        if (HEADER_LABELS.contains(text)) {
            return "COLUMN_HEADER";
        }
        return "DETAIL";
    }

    private static boolean isMoneyText(String text) {
        return text != null
                && text.strip().matches("-?[0-9][0-9.]*([.,][0-9]+)?");
    }

    private static Map<String, Object> borders(JRLineBox box) {
        Map<String, Object> out = new LinkedHashMap<>();
        if (box == null) {
            for (String edge : List.of("top", "right", "bottom",
                    "left")) {
                out.put(edge, edge(false, 0));
            }
            return out;
        }
        out.put("top", edge(box.getTopPen()));
        out.put("right", edge(box.getRightPen()));
        out.put("bottom", edge(box.getBottomPen()));
        out.put("left", edge(box.getLeftPen()));
        return out;
    }

    private static float penWidth(JRPen pen) {
        return pen == null || pen.getLineWidth() == null
                ? 0 : pen.getLineWidth();
    }

    private static Map<String, Object> edge(JRPen pen) {
        float width = penWidth(pen);
        return edge(width > 0, width);
    }

    private static Map<String, Object> edge(boolean present,
            float widthPt) {
        Map<String, Object> edge = new LinkedHashMap<>();
        edge.put("present", present);
        edge.put("widthPt", widthPt);
        return edge;
    }

    private static void divider(List<Map<String, Object>> out,
            int x, int y, int width, int height) {
        Map<String, Object> seg = new LinkedHashMap<>();
        seg.put("x", x);
        seg.put("y", y);
        seg.put("width", width);
        seg.put("height", height);
        out.add(seg);
    }

    /** Frame/rectangle borders become divider segments on their
     *  geometry, so a native-table cell whose pens live on the
     *  frame still proves its divider (RG-BRD-001). */
    private static void frameDividers(JRLineBox box, int x, int y,
            int width, int height,
            List<Map<String, Object>> out) {
        if (box == null) {
            return;
        }
        if (penWidth(box.getTopPen()) > 0) {
            divider(out, x, y, width, 0);
        }
        if (penWidth(box.getBottomPen()) > 0) {
            divider(out, x, y + height, width, 0);
        }
        if (penWidth(box.getLeftPen()) > 0) {
            divider(out, x, y, 0, height);
        }
        if (penWidth(box.getRightPen()) > 0) {
            divider(out, x + width, y, 0, height);
        }
    }

    private static void collect(List<JRPrintElement> elements,
            int offsetX, int offsetY, List<Placed> out,
            List<Map<String, Object>> dividers) {
        for (JRPrintElement element : elements) {
            if (element instanceof JRPrintText text) {
                String band = text.getOrigin() == null
                        || text.getOrigin().getBandType() == null
                        ? null
                        : text.getOrigin().getBandType().name();
                out.add(new Placed(text.getFullText(),
                        offsetX + text.getX(), offsetY + text.getY(),
                        text.getWidth(), text.getHeight(), band,
                        lines(text), borders(text.getLineBox())));
            } else if (element instanceof JRPrintFrame frame) {
                frameDividers(frame.getLineBox(),
                        offsetX + frame.getX(),
                        offsetY + frame.getY(), frame.getWidth(),
                        frame.getHeight(), dividers);
                collect(frame.getElements(), offsetX + frame.getX(),
                        offsetY + frame.getY(), out, dividers);
            } else if (element instanceof JRPrintLine line) {
                if (penWidth(line.getLinePen()) > 0) {
                    divider(dividers, offsetX + line.getX(),
                            offsetY + line.getY(), line.getWidth(),
                            line.getHeight());
                }
            } else if (element instanceof JRPrintRectangle rect) {
                if (penWidth(rect.getLinePen()) > 0) {
                    int x = offsetX + rect.getX();
                    int y = offsetY + rect.getY();
                    divider(dividers, x, y, rect.getWidth(), 0);
                    divider(dividers, x, y + rect.getHeight(),
                            rect.getWidth(), 0);
                    divider(dividers, x, y, 0, rect.getHeight());
                    divider(dividers, x + rect.getWidth(), y, 0,
                            rect.getHeight());
                }
            }
        }
    }
}
