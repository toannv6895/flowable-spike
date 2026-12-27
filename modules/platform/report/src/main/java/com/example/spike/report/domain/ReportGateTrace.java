package com.example.spike.report.domain;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import net.sf.jasperreports.engine.JRPrintElement;
import net.sf.jasperreports.engine.JRPrintFrame;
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
            "Ghi chú dòng", "Đơn giá", "Đơn vị tính", "STT");

    private ReportGateTrace() {
    }

    private record Placed(String text, int x, int y, int width,
            int height, String bandType, List<String> lines) {
    }

    public static Map<String, Object> fromPrint(JasperPrint print,
            String engine, List<String> expectedRowIds,
            String oracleGrandTotal) {
        return fromPrint(print, engine, expectedRowIds,
                oracleGrandTotal, "REPEAT");
    }

    public static Map<String, Object> fromPrint(JasperPrint print,
            String engine, List<String> expectedRowIds,
            String oracleGrandTotal, String headerMode) {
        Map<String, Object> trace = new LinkedHashMap<>();
        trace.put("engine", engine);
        trace.put("headerMode", headerMode == null
                ? "REPEAT" : headerMode);
        trace.put("format", "PDF");
        trace.put("expectedRowIds", expectedRowIds);
        trace.put("oracleGrandTotal", oracleGrandTotal);
        List<String> rendered = new ArrayList<>();
        List<Map<String, Object>> pages = new ArrayList<>();
        List<JRPrintPage> printPages = print == null
                ? List.of() : print.getPages();
        for (int p = 0; p < printPages.size(); p++) {
            List<Placed> placed = new ArrayList<>();
            collect(printPages.get(p).getElements(), 0, 0, placed);
            placed.removeIf(t -> t.text() == null
                    || t.text().isBlank());
            for (Placed t : placed) {
                for (String id : expectedRowIds) {
                    if (t.text().contains(id)
                            && !rendered.contains(id)) {
                        rendered.add(id);
                    }
                }
            }
            // renderedRowIds must reflect render order, not oracle
            // order: rebuild from placed sequence per page.
            pages.add(pageMap(print, p, placed));
        }
        List<String> ordered = new ArrayList<>();
        for (int p = 0; p < printPages.size(); p++) {
            List<Placed> placed = new ArrayList<>();
            collect(printPages.get(p).getElements(), 0, 0, placed);
            List<Placed> sorted = new ArrayList<>(placed);
            sorted.sort((a, b) -> a.y() != b.y()
                    ? Integer.compare(a.y(), b.y())
                    : Integer.compare(a.x(), b.x()));
            for (Placed t : sorted) {
                if (t.text() == null) {
                    continue;
                }
                for (String id : expectedRowIds) {
                    if (t.text().contains(id)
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
            int pageIndex, List<Placed> placed) {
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
            el.put("text", t.text());
            el.put("logicalRowId", rowIds.get(t));
            el.put("sourceText", t.text());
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
            int end = Math.min(full.length(), offset);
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
        String text = t.text().strip();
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
        return "DETAIL";
    }

    private static boolean isMoneyText(String text) {
        return text != null
                && text.strip().matches("-?[0-9][0-9.]*([.,][0-9]+)?");
    }

    private static void collect(List<JRPrintElement> elements,
            int offsetX, int offsetY, List<Placed> out) {
        for (JRPrintElement element : elements) {
            if (element instanceof JRPrintText text) {
                String band = text.getOrigin() == null
                        || text.getOrigin().getBandType() == null
                        ? null
                        : text.getOrigin().getBandType().name();
                out.add(new Placed(text.getFullText(),
                        offsetX + text.getX(), offsetY + text.getY(),
                        text.getWidth(), text.getHeight(), band,
                        lines(text)));
            } else if (element instanceof JRPrintFrame frame) {
                collect(frame.getElements(), offsetX + frame.getX(),
                        offsetY + frame.getY(), out);
            }
        }
    }
}
