package com.example.spike.report.domain;

import java.util.ArrayList;
import java.util.List;

/**
 * Intrinsic content sizing for table columns: the narrowest width
 * a value can take without breaking an unbreakable run
 * (min-content) and the width it takes on one line (max-content).
 *
 * <p>Clean-room concept adoption (slice E, 2026-12-26): the
 * vocabulary follows the CSS intrinsic-sizing model that print
 * engines such as WeasyPrint apply internally to automatic table
 * layout, and the measure-then-fit contract mirrors the
 * wrap/split negotiation of flowable layout engines such as
 * ReportLab Platypus. No code or text is taken from either
 * project; segmentation, caps and the numeric guard below are
 * original to this codebase and exist because the previous
 * profile split values on whitespace only:
 *
 * <ul>
 *   <li>a SKU such as {@code HD-2026/001-A} was one unbreakable
 *       token, so its column floor was the whole code even though
 *       print breaks after {@code -} and {@code /};</li>
 *   <li>a formatted amount such as {@code 987.654.321.000} must
 *       never gain a break opportunity at its thousand separators,
 *       so numeric/date values are never segmented;</li>
 *   <li>header labels contribute their own min-content, so a
 *       long single-word header cannot be shrunk below the word
 *       it has to print.</li>
 * </ul>
 *
 * <p>Widths include cell padding, matching
 * {@link ReportContentProfile.ColumnContent}, so the integrator
 * can feed {@link ColumnIntrinsic#floorMm()} and
 * {@link ColumnIntrinsic#desiredMm()} into the existing solver
 * without unit conversion.
 */
public final class ReportIntrinsicSizing {

    /** Absolute floor for a wrapping column, mm. */
    public static final double MIN_FLOOR_MM = 5.0;
    /** Cap so one pathological token cannot starve the table. */
    public static final double MAX_FLOOR_MM = 28.0;
    /** Cap for a header's desired width before it wraps. */
    public static final double MAX_HEADER_DESIRED_MM = 45.0;
    /** Scale-font floor ratio for one-line numeric values. */
    public static final double NUMERIC_FLOOR_RATIO = 0.45;
    /** Absolute floor for a numeric column, mm. */
    public static final double MIN_NUMERIC_FLOOR_MM = 10.0;
    /** Border pens + pt rounding Jasper subtracts from a cell. */
    public static final double HEADER_SAFETY_MM = 0.8;

    /** Safety margin grows with header font size: at 14.4pt
     *  (G2 case06 fit-to-page) the flat 0.8mm under-measured
     *  printed headers by 5-10% and funded widths still wrapped
     *  in the PDF. 0.3mm per pt above the 9pt baseline gives
     *  2.42mm at 14.4pt; FE mirror headerSafetyMm. */
    public static double headerSafetyMm(double headerFontPt) {
        return HEADER_SAFETY_MM
                + Math.max(0, headerFontPt - 9) * 0.3;
    }

    /** Characters after which print may break a text run. The
     *  separator stays with the segment before it, matching how
     *  a hyphenated code wraps. */
    private static final String BREAK_AFTER = "-/_\\:;,";
    /** Characters before which print may break a text run. */
    private static final String BREAK_BEFORE = "([{";

    private ReportIntrinsicSizing() {
    }

    /** Intrinsic widths of one formatted value, mm, padding in. */
    public record Intrinsic(double minContentMm,
                            double maxContentMm,
                            String longestSegment) {
    }

    /** Intrinsic profile of one column over its values. */
    public record ColumnIntrinsic(double minContentMm,
                                  double maxContentMm,
                                  double p95Mm,
                                  double floorMm,
                                  double desiredMm,
                                  boolean oneLine,
                                  double headerMm,
                                  double headerFloorMm,
                                  double headerFitMm) {
        public ColumnIntrinsic(double minContentMm,
                               double maxContentMm, double p95Mm,
                               double floorMm, double desiredMm,
                               boolean oneLine,
                               double headerMm,
                               double headerFloorMm) {
            this(minContentMm, maxContentMm, p95Mm, floorMm,
                    desiredMm, oneLine, headerMm, headerFloorMm, 0);
        }
        public ColumnIntrinsic(double minContentMm,
                               double maxContentMm, double p95Mm,
                               double floorMm, double desiredMm,
                               boolean oneLine) {
            this(minContentMm, maxContentMm, p95Mm, floorMm,
                    desiredMm, oneLine, 0, 0);
        }
    }

    /**
     * Splits text into runs that print keeps together. Break
     * opportunities sit at whitespace, after {@code - / _ \ : ; ,}
     * and before {@code ( [ {}. A separator between two digits is
     * not a break opportunity: {@code 1.234,56} and
     * {@code 12/31/2026} stay whole even in a text column.
     */
    public static List<String> segments(String text) {
        List<String> out = new ArrayList<>();
        if (text == null || text.isEmpty()) {
            return out;
        }
        StringBuilder current = new StringBuilder();
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (Character.isWhitespace(c)) {
                flush(out, current);
                continue;
            }
            if (BREAK_BEFORE.indexOf(c) >= 0
                    && current.length() > 0) {
                flush(out, current);
            }
            current.append(c);
            if (BREAK_AFTER.indexOf(c) >= 0
                    && i + 1 < text.length()
                    && !Character.isWhitespace(text.charAt(i + 1))
                    && !betweenDigits(text, i)) {
                flush(out, current);
            }
        }
        flush(out, current);
        return out;
    }

    private static boolean betweenDigits(String text, int index) {
        return index > 0
                && Character.isDigit(text.charAt(index - 1))
                && index + 1 < text.length()
                && Character.isDigit(text.charAt(index + 1));
    }

    private static void flush(List<String> out,
                              StringBuilder current) {
        if (current.length() > 0) {
            out.add(current.toString());
            current.setLength(0);
        }
    }

    /** Measures one formatted value. One-line kinds (numeric,
     *  date, clip/ellipsis/scale-font) report min = max: the
     *  value promises a single line and must not be segmented. */
    public static Intrinsic measure(String text, boolean bold,
                                    double fontPt, double paddingMm,
                                    boolean oneLine) {
        if (text == null || text.isBlank()) {
            return new Intrinsic(paddingMm, paddingMm, "");
        }
        double max = ReportTextMetrics.widthMm(text, bold, fontPt)
                + paddingMm;
        if (oneLine) {
            return new Intrinsic(max, max, text);
        }
        double min = paddingMm;
        String longest = "";
        for (String segment : segments(text)) {
            double width = ReportTextMetrics.widthMm(
                    segment, bold, fontPt) + paddingMm;
            if (width > min) {
                min = width;
                longest = segment;
            }
        }
        return new Intrinsic(min, max, longest);
    }

    /**
     * Profiles a column from its formatted values plus its header
     * label. Wrapping text desires the p95 max-content (one long
     * note wraps instead of starving siblings) and floors at the
     * largest min-content, header included, capped. One-line
     * values desire their maximum and floor at the scale-font
     * ratio, so a digit tail scales instead of clipping.
     */
    public static ColumnIntrinsic profileColumn(
            List<String> formattedValues, String headerLabel,
            boolean boldHeader, double fontPt, double paddingMm,
            boolean oneLine) {
        return profileColumn(formattedValues, headerLabel,
                boldHeader, fontPt, fontPt, paddingMm, oneLine);
    }

    /** DEV-C: header may print larger than body cells (table
     *  style fontSizePt/headerFontSizePt); measuring the header
     *  at the 9pt default while print uses 10-11pt funded a
     *  one-line header that wrapped mid-token in the PDF. */
    public static ColumnIntrinsic profileColumn(
            List<String> formattedValues, String headerLabel,
            boolean boldHeader, double fontPt, double headerFontPt,
            double paddingMm, boolean oneLine) {
        Intrinsic header = measure(headerLabel, boldHeader,
                headerFontPt, paddingMm, false);
        List<Double> maxWidths = new ArrayList<>();
        double minContent = header.minContentMm();
        double maxContent = header.maxContentMm();
        if (formattedValues != null) {
            for (String value : formattedValues) {
                if (value == null || value.isBlank()) {
                    continue;
                }
                Intrinsic intrinsic = measure(value, false, fontPt,
                        paddingMm, oneLine);
                maxWidths.add(intrinsic.maxContentMm());
                minContent = Math.max(minContent,
                        intrinsic.minContentMm());
                maxContent = Math.max(maxContent,
                        intrinsic.maxContentMm());
            }
        }
        maxWidths.sort(Double::compareTo);
        double p95 = maxWidths.isEmpty()
                ? Math.min(header.maxContentMm(),
                        MAX_HEADER_DESIRED_MM)
                : maxWidths.get(Math.min(maxWidths.size() - 1,
                        (int) Math.ceil(maxWidths.size() * 0.95)
                                - 1));
        // Exact-fit headers wrap in Jasper once border pens and
        // pt rounding are subtracted ("Số lượng" solved at its
        // measured width, printed as "Số" under CUT_TEXT). Carry
        // a small safety margin so a funded one-line header
        // really prints on one line.
        double headerDesired = Math.min(header.maxContentMm()
                + headerSafetyMm(headerFontPt),
                MAX_HEADER_DESIRED_MM);
        double desired = oneLine
                ? Math.max(maxContent, headerDesired)
                : Math.max(p95, headerDesired);
        // Header min-content is a hard floor even for numeric
        // columns: the scale-font ratio may shrink a long amount,
        // but it must never crush "Số lượng" below its longest
        // word. Header max-content is carried separately so the
        // solver can fund a one-line header before funding an
        // extreme numeric tail.
        double floor = oneLine
                ? Math.max(Math.max(MIN_NUMERIC_FLOOR_MM,
                        desired * NUMERIC_FLOOR_RATIO),
                        header.minContentMm())
                : Math.max(MIN_FLOOR_MM,
                        Math.min(MAX_FLOOR_MM,
                                Math.min(minContent, desired)));
        // DEV-C: header widths ceil to 0.1mm: rounding down
        // funded an exact-fit header 0.04mm short and print
        // wrapped it (Thanh tien 23.5mm, headerLines=2).
        // One-line header width at the 7.5pt shrink floor:
        // donor keep-bound so content redistribution cannot
        // starve a text column below a printable one-line
        // header (G2 case02). 0 when even the shrunk header
        // exceeds the 45mm feasible cap (wrap by design).
        double headerFull = header.maxContentMm()
                + headerSafetyMm(headerFontPt);
        double fitPt = Math.min(headerFontPt, 7.5);
        double headerFit = headerFull <= MAX_HEADER_DESIRED_MM
                ? measure(headerLabel, boldHeader, fitPt,
                        paddingMm, false).maxContentMm()
                        + headerSafetyMm(fitPt)
                : 0;
        return new ColumnIntrinsic(round1(minContent),
                round1(maxContent), round1(p95), round1(floor),
                ceil1(desired), oneLine,
                ceil1(headerDesired),
                ceil1(header.minContentMm()
                        + headerSafetyMm(headerFontPt)),
                ceil1(headerFit));
    }

    /** Sum of column floors: when this exceeds the usable width
     *  the table cannot print without scaling, wrapping headers
     *  or a landscape/split policy — the solver diagnostic the
     *  designer should show before render, not after. */
    public static double totalFloorMm(
            List<ColumnIntrinsic> columns) {
        double total = 0;
        if (columns != null) {
            for (ColumnIntrinsic column : columns) {
                total += column.floorMm();
            }
        }
        return round1(total);
    }

    private static double ceil1(double value) {
        return Math.ceil(value * 10.0) / 10.0;
    }

    private static double round1(double value) {
        return Math.round(value * 10.0) / 10.0;
    }
}
