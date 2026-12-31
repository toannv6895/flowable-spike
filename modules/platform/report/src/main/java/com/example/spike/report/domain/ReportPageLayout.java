package com.example.spike.report.domain;

import java.util.Map;
import java.util.Set;

/**
 * Multi-column page layout (MISSING lane D, 2026-12-29):
 * authored {@code page.columnCount / columnSpacingMm /
 * printOrder / titleNewPage / summaryNewPage} lower to the
 * native JasperReports
 * report attributes of the same names (adopt, not rebuild:
 * JasperDesign.setColumnCount/setColumnSpacing/setPrintOrder/
 * setTitleNewPage/setSummaryNewPage). This class is the one
 * parse/bounds model
 * shared by the validator, the compiler and the designer
 * mirror, so the three can never disagree on what is legal.
 *
 * <p>Semantics (JasperReports): the detail/group bands repeat
 * per column; title/page header/page footer/summary span the
 * full printable width. VERTICAL fills column 1 top-to-bottom
 * then column 2 (newspaper/labels); HORIZONTAL fills left-to-
 * right across columns first. titleNewPage puts the TITLE band
 * on its own first page; summaryNewPage puts the SUMMARY band
 * (authored closing, plus the merged table footer in FLATTEN)
 * on its own last page (paired C6: TOC 1/2/3).
 */
public final class ReportPageLayout {

    public static final int MIN_COLUMNS = 1;
    public static final int MAX_COLUMNS = 8;
    public static final double MAX_SPACING_MM = 20;
    /** A column narrower than this cannot hold readable text. */
    public static final double MIN_COLUMN_WIDTH_MM = 20;
    public static final Set<String> PRINT_ORDERS =
            Set.of("VERTICAL", "HORIZONTAL");

    /** Preset page sizes in millimetres, portrait w x h.
     *  CUSTOM carries authored widthMm/heightMm instead
     *  (receipt/mobile/banner pages no preset matches:
     *  Bold/Active custom paper size). One model shared by
     *  validator, compilers, renderer and designer mirror. */
    public static final java.util.Map<String, double[]> PAGE_MM =
            java.util.Map.of(
                    "A3", new double[]{297, 420},
                    "A4", new double[]{210, 297},
                    "A5", new double[]{148, 210},
                    "LETTER", new double[]{216, 279},
                    "LEGAL", new double[]{216, 356});
    public static final String CUSTOM = "CUSTOM";
    public static final double MIN_CUSTOM_MM = 30;
    public static final double MAX_CUSTOM_MM = 1000;

    /** Authored custom dimension, or NaN when absent/invalid. */
    public static double customMm(Map<String, Object> page,
                                  String key) {
        return page != null
                && page.get(key) instanceof Number n
                && Double.isFinite(n.doubleValue())
                ? n.doubleValue() : Double.NaN;
    }

    public static boolean validCustomMm(double value) {
        return Double.isFinite(value)
                && value >= MIN_CUSTOM_MM
                && value <= MAX_CUSTOM_MM;
    }

    /** Portrait-base size mm; lenient for compilers (validator
     *  already ran): unknown/invalid falls back to A4, never a
     *  silent zero page. Orientation swap stays at callers. */
    public static double[] sizeMm(Map<String, Object> page) {
        if (page != null && CUSTOM.equals(page.get("size"))) {
            double w = customMm(page, "widthMm");
            double h = customMm(page, "heightMm");
            if (validCustomMm(w) && validCustomMm(h)) {
                return new double[]{w, h};
            }
            return PAGE_MM.get("A4");
        }
        double[] size = page == null ? null
                : PAGE_MM.get(String.valueOf(page.get("size")));
        return size != null ? size : PAGE_MM.get("A4");
    }

    public record Layout(int columnCount, double columnSpacingMm,
                         String printOrder, boolean titleNewPage,
                         boolean summaryNewPage) {

        public boolean multiColumn() {
            return columnCount > 1;
        }

        /** Width of one column inside the printable width. */
        public double columnWidthMm(double printableMm) {
            if (!multiColumn()) {
                return printableMm;
            }
            return (printableMm
                    - (columnCount - 1) * columnSpacingMm)
                    / columnCount;
        }
    }

    public static final Layout SINGLE =
            new Layout(1, 0, "VERTICAL", false, false);

    private ReportPageLayout() {
    }

    /** Lenient parse for the compiler (validator already ran):
     *  absent/invalid members fall back to single-column. */
    public static Layout of(Map<String, Object> page) {
        if (page == null) {
            return SINGLE;
        }
        int columns = page.get("columnCount") instanceof Number n
                ? n.intValue() : 1;
        columns = Math.max(MIN_COLUMNS,
                Math.min(MAX_COLUMNS, columns));
        double spacing =
                page.get("columnSpacingMm") instanceof Number n
                        ? n.doubleValue() : 0;
        spacing = Math.max(0, Math.min(MAX_SPACING_MM, spacing));
        String order = page.get("printOrder") instanceof String s
                && PRINT_ORDERS.contains(s) ? s : "VERTICAL";
        boolean titleNewPage =
                Boolean.TRUE.equals(page.get("titleNewPage"));
        boolean summaryNewPage =
                Boolean.TRUE.equals(page.get("summaryNewPage"));
        return new Layout(columns, spacing, order, titleNewPage,
                summaryNewPage);
    }
}
