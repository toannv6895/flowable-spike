package com.example.spike.report.domain;

import java.util.Map;
import java.util.Set;

/**
 * Multi-column page layout (MISSING lane D, 2026-12-29):
 * authored {@code page.columnCount / columnSpacingMm /
 * printOrder / titleNewPage} lower to the native JasperReports
 * report attributes of the same names (adopt, not rebuild:
 * JasperDesign.setColumnCount/setColumnSpacing/setPrintOrder/
 * setTitleNewPage). This class is the one parse/bounds model
 * shared by the validator, the compiler and the designer
 * mirror, so the three can never disagree on what is legal.
 *
 * <p>Semantics (JasperReports): the detail/group bands repeat
 * per column; title/page header/page footer/summary span the
 * full printable width. VERTICAL fills column 1 top-to-bottom
 * then column 2 (newspaper/labels); HORIZONTAL fills left-to-
 * right across columns first. titleNewPage puts the TITLE band
 * on its own first page.
 */
public final class ReportPageLayout {

    public static final int MIN_COLUMNS = 1;
    public static final int MAX_COLUMNS = 8;
    public static final double MAX_SPACING_MM = 20;
    /** A column narrower than this cannot hold readable text. */
    public static final double MIN_COLUMN_WIDTH_MM = 20;
    public static final Set<String> PRINT_ORDERS =
            Set.of("VERTICAL", "HORIZONTAL");

    public record Layout(int columnCount, double columnSpacingMm,
                         String printOrder, boolean titleNewPage) {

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
            new Layout(1, 0, "VERTICAL", false);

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
        return new Layout(columns, spacing, order, titleNewPage);
    }
}
