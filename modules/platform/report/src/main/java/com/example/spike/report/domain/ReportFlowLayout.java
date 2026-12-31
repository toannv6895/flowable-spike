package com.example.spike.report.domain;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Canonical flow-layout IR for report definitions (2026-12-26).
 *
 * <p>Why this exists: a definition authored as free absolute
 * x/y/width/height inside bands prints differently from how the
 * canvas shows it. The canvas clips at the authored band height,
 * the Jasper compiler stretches wrapping text and floats elements
 * below it, Pageless re-solves table columns on its own, and a
 * hand-tuned fixture (9pt cells, exact column widths, footer
 * aligned to column edges) looks fine while a designer/example
 * definition (10pt base font, 30mm table viewport, borderless
 * group footer, overlapping free elements) breaks. The fixture was
 * never the product path; this IR is.
 *
 * <p>The IR is the single geometry source every surface consumes:
 * <ul>
 *   <li>sections in canonical order (title, page header, group
 *       headers outer to inner, table header, detail row, table
 *       footer, group footers inner to outer, summary, page
 *       footer), never authored band order;</li>
 *   <li>rows inside a section: authored elements cluster into
 *       rows by vertical overlap, rows stack in authored order
 *       keeping the authored gap, so an element authored
 *       below a wrapping text can never print over it and an
 *       element authored past the band height can never clip;</li>
 *   <li>cells with solved x/width: table cells come from
 *       {@link ReportTableLayout} (the same solver the validator
 *       and compiler already share), free cells keep authored
 *       x/width inside the printable width;</li>
 *   <li>font/row-height solving: table cells default to
 *       {@link #DEFAULT_TABLE_FONT_PT} unless a cell definition
 *       declares a size, and the printed row height derives from
 *       font + vertical padding instead of the canvas viewport
 *       height of the table element;</li>
 *   <li>the effective page-break policy per group, resolved once
 *       here and mirrored by designer/Pageless.</li>
 * </ul>
 *
 * <p>{@link #migrate(Map)} rewrites a legacy definition into the
 * flow form (explicit layout version, effective policies, table
 * style/cell defaults, reflowed y, band heights grown to content)
 * without touching expressions, data bindings or totals. The
 * compiler applies the same reflow at compile time, so an
 * unmigrated published definition still prints in flow; migration
 * makes the stored definition match what prints.
 */
public final class ReportFlowLayout {

    public static final int LAYOUT_VERSION = 2;
    /** Invoice-density default for table cells (visual anchor). */
    public static final double DEFAULT_TABLE_FONT_PT = 9.0;
    public static final String DEFAULT_HEADER_BACKGROUND = "#ffffff";
    public static final String DEFAULT_HEADER_COLOR = "#0f172a";
    public static final String DEFAULT_BORDER_COLOR = "#94a3b8";
    public static final String DEFAULT_FOOTER_BACKGROUND = "#ffffff";
    static final double EPSILON_MM = 0.5;

    private static final Set<String> TEXT_BEARING = Set.of(
            "TEXT", "FIELD", "RICH_TEXT", "SIGNATURE", "HYPERLINK",
            "DATE_TIME", "PAGE_NUMBER", "CHECKBOX");
    private static final Set<String> BACKGROUND = Set.of("LINE", "SHAPE");

    /** Null type is a validator error, never a crash here. */
    private static boolean isBackground(String type) {
        return type != null && BACKGROUND.contains(type);
    }
    /** Elements that print an opaque box: text or another opaque
     *  box authored over one is unreadable, not decoration. */
    private static final Set<String> OPAQUE = Set.of(
            "TABLE", "CHART", "MATRIX", "CROSSTAB", "IMAGE",
            "BARCODE", "QR_CODE", "CONTAINER", "SUBREPORT",
            "MAP", "GAUGE", "SPARKLINE", "TOC");

    public record Diagnostic(String code, String path, String message) {
    }

    public record Cell(String key, String kind, double xMm, double yMm,
                       double widthMm, double heightMm,
                       double fontSizePt) {
    }

    public record Row(String key, double yMm, double heightMm,
                      List<Cell> cells) {
    }

    public record Section(String kind, String bandKey, String groupKey,
                          String pageBreakPolicy, double heightMm,
                          List<Row> rows) {
    }

    public record Layout(double printableWidthMm, List<Section> sections,
                         List<Diagnostic> diagnostics) {
        public Section section(String kind, String groupKey) {
            return sections.stream()
                    .filter(s -> s.kind().equals(kind)
                            && java.util.Objects.equals(
                                    s.groupKey(), groupKey))
                    .findFirst().orElse(null);
        }
    }

    private ReportFlowLayout() {
    }

    // ---------- geometry primitives ----------

    public static double lengthMm(Map<String, Object> length) {
        return ReportTableLayout.lengthMm(length);
    }

    static Map<String, Object> mm(double value) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("value", Math.round(value * 10.0) / 10.0);
        out.put("unit", "mm");
        return out;
    }

    public static double printableWidthMm(Map<String, Object> definition) {
        Map<String, Object> page = map(definition.get("page"));
        double[] size = ReportPageLayout.sizeMm(page);
        boolean landscape = "LANDSCAPE".equals(str(page.get("orientation")));
        double width = landscape ? size[1] : size[0];
        Map<String, Object> margins = map(page.get("margins"));
        return width - lengthMm(map(margins.get("left")))
                - lengthMm(map(margins.get("right")));
    }

    /**
     * Printed height of one table row for a role: font line plus
     * vertical padding, raised to an explicit row-def minimum.
     * The authored table element height is a canvas viewport
     * (wizard default 30mm), never a printed row height; the
     * legacy 6mm row definition stays a floor, not a cap that
     * crushes a declared larger font.
     */
    /** Authored row minimum in pt (0 when absent): a TOTAL row
     *  height, never per wrapped line (G2 case 10/16: 32mm x 5
     *  lines made a 160mm header and export died). */
    public static int rowMinHeightPt(Map<String, Object> tableElement,
                                     String role) {
        Object minHeight = ReportTableLayout.rowDef(
                map(tableElement.get("table")), role).get("minHeightMm");
        return minHeight instanceof Number n
                && Double.isFinite(n.doubleValue())
                ? (int) Math.round(Math.max(3,
                        Math.min(40, n.doubleValue())) * 72.0 / 25.4)
                : 0;
    }

    /** One wrapped line height without the authored minimum. */
    public static int tableRowLineHeightPt(
            Map<String, Object> tableElement, String role) {
        Map<String, Object> table = map(tableElement.get("table"));
        double fontPt = DEFAULT_TABLE_FONT_PT;
        for (Map<String, Object> column : list(table.get("columns"))) {
            Map<String, Object> cell = ReportTableLayout.cellDef(column,
                    switch (role) {
                        case "header", "groupHeader" -> "headerCell";
                        case "footer", "groupFooter" -> "footerCell";
                        default -> "cell";
                    });
            if (cell.get("fontSizePt") instanceof Number n) {
                fontPt = Math.max(fontPt,
                        Math.max(6, Math.min(24, n.doubleValue())));
            }
        }
        Map<String, Object> style = map(table.get("style"));
        int padV = style.get("cellPaddingVerticalPt") instanceof Number n
                ? (int) Math.round(Math.max(0,
                        Math.min(8, n.doubleValue())))
                : 2;
        padV = headerPadV(table, role, padV);
        return Math.max(12,
                (int) Math.ceil(fontPt * 1.35) + 2 * padV);
    }


    /** Dark header band (white-on-dark header): the band needs
     *  one extra point of vertical padding at the default
     *  density. Measured on the C3 invoice: at padV=2 the
     *  printed band is ~5.7mm and full-page OCR segmentation
     *  drops/breaks the header row even with band-coloured
     *  pens; +1pt top/bottom (band +0.7mm) reads the header
     *  at 200/300dpi. Authored padding other than the default
     *  2pt is respected. */
    static boolean darkHeaderBand(Map<String, Object> table) {
        Map<String, Object> style = map(table.get("style"));
        String band = str(style.get("headerBackgroundColor"));
        if (band != null && darkColor(band)) {
            return true;
        }
        List<Map<String, Object>> columns = list(table.get("columns"));
        return !columns.isEmpty() && columns.stream().allMatch(c -> {
            Object bg = ReportTableLayout.cellDef(c, "headerCell")
                    .get("backgroundColor");
            return bg instanceof String hex && darkColor(hex);
        });
    }

    private static boolean darkColor(String hex) {
        if (!hex.matches("#[0-9A-Fa-f]{6}")) {
            return false;
        }
        double luminance = 0;
        double[] weights = {0.2126, 0.7152, 0.0722};
        for (int i = 0; i < 3; i++) {
            double channel = Integer.parseInt(
                    hex.substring(1 + i * 2, 3 + i * 2), 16) / 255.0;
            channel = channel <= 0.03928 ? channel / 12.92
                    : Math.pow((channel + 0.055) / 1.055, 2.4);
            luminance += weights[i] * channel;
        }
        return luminance < 0.35;
    }

    private static int headerPadV(Map<String, Object> table,
                                  String role, int padV) {
        return ("header".equals(role) || "groupHeader".equals(role))
                && padV == 2 && darkHeaderBand(table) ? padV + 1 : padV;
    }

    public static int tableRowHeightPt(Map<String, Object> tableElement,
                                       String role) {
        Map<String, Object> table = map(tableElement.get("table"));
        double fontPt = DEFAULT_TABLE_FONT_PT;
        for (Map<String, Object> column : list(table.get("columns"))) {
            Map<String, Object> cell = ReportTableLayout.cellDef(column,
                    switch (role) {
                        case "header", "groupHeader" -> "headerCell";
                        case "footer", "groupFooter" -> "footerCell";
                        default -> "cell";
                    });
            if (cell.get("fontSizePt") instanceof Number n) {
                fontPt = Math.max(fontPt,
                        Math.max(6, Math.min(24, n.doubleValue())));
            }
        }
        Map<String, Object> style = map(table.get("style"));
        int padV = style.get("cellPaddingVerticalPt") instanceof Number n
                ? (int) Math.round(Math.max(0,
                        Math.min(8, n.doubleValue())))
                : 2;
        padV = headerPadV(table, role, padV);
        int height = (int) Math.ceil(fontPt * 1.35) + 2 * padV;
        Object minHeight = ReportTableLayout.rowDef(table, role)
                .get("minHeightMm");
        if (minHeight instanceof Number n
                && Double.isFinite(n.doubleValue())) {
            height = Math.max(height, (int) Math.round(
                    Math.max(3, Math.min(40, n.doubleValue()))
                            * 72.0 / 25.4));
        }
        return Math.max(12, height);
    }

    /** Effective page-break policy: declared, inner NEW_PAGE
     *  cascade, legacy startNewPage, master-detail default. */
    public static String effectivePolicy(Map<String, Object> definition,
                                         Map<String, Object> group) {
        List<Map<String, Object>> groups = list(definition.get("groups"));
        String declared = str(group.get("pageBreakPolicy"));
        if (declared != null && !"CONTINUOUS".equals(declared)) {
            return declared;
        }
        int index = groups.indexOf(group);
        for (int i = index + 1; i < groups.size(); i++) {
            Map<String, Object> inner = groups.get(i);
            if ("NEW_PAGE_PER_GROUP".equals(str(inner.get("pageBreakPolicy")))
                    || Boolean.TRUE.equals(inner.get("startNewPage"))) {
                return "NEW_PAGE_PER_GROUP";
            }
        }
        if (declared != null) {
            return declared;
        }
        if (ReportGroupMerge.isMergeGroup(group)) {
            // Merged Tên hàng rows flow continuously down the
            // table; the master-detail new-page default would put
            // every merged group on its own page.
            return "CONTINUOUS";
        }
        if (Boolean.TRUE.equals(group.get("startNewPage"))) {
            return "NEW_PAGE_PER_GROUP";
        }
        boolean masterDetail = map(definition.get("dataset"))
                .get("detail") instanceof Map;
        return masterDetail ? "NEW_PAGE_PER_GROUP" : "CONTINUOUS";
    }

    // ---------- flow rows inside one band ----------

    /**
     * Element key to flow y (mm) for one band, plus the flow
     * height. Background line/shape elements are decoration, not
     * flow rows, but their authored y maps through the same
     * authored-to-flow transform as the rows around them: keeping
     * authored y while flow rows reflow (gap clamp) drew a
     * separator line through the note below it (paired C1:
     * note 34 -> flow 26, line stayed 28).
     */
    public record BandFlow(Map<String, Double> yByElementKey,
                           double heightMm, List<Row> rows) {
    }

    public static BandFlow bandFlow(Map<String, Object> band) {
        List<Map<String, Object>> elements = list(band.get("elements"));
        List<Map<String, Object>> flow = elements.stream()
                .filter(e -> !isBackground(str(e.get("type"))))
                .sorted(Comparator
                        .comparingDouble((Map<String, Object> e) ->
                                lengthMm(map(e.get("y"))))
                        .thenComparingDouble(e ->
                                lengthMm(map(e.get("x")))))
                .toList();
        List<List<Map<String, Object>>> clusters = new ArrayList<>();
        for (Map<String, Object> element : flow) {
            double y = lengthMm(map(element.get("y")));
            double bottom = y + elementHeightMm(element);
            List<Map<String, Object>> cluster = clusters.isEmpty()
                    ? null : clusters.get(clusters.size() - 1);
            boolean joins = false;
            if (cluster != null) {
                // Same authored row: vertical range overlaps a
                // cluster element, and the element does not start
                // at/below the bottom of any x-overlapping
                // cluster element. The second clause keeps a
                // next-row element in the left column out of a
                // row whose right column is tall (sparkline
                // 97..122 beside map 97..152, date at 124):
                // the old midpoint rule swallowed it into the
                // row and migration then authored it over the
                // sparkline. An element authored over an
                // x-overlapping element still joins, so the
                // overlap diagnostic sees the real collision.
                double x = lengthMm(map(element.get("x")));
                double right = x + lengthMm(map(element.get("width")));
                boolean verticalOverlap = false;
                boolean belowXOverlap = false;
                for (Map<String, Object> e : cluster) {
                    double eTop = lengthMm(map(e.get("y")));
                    double eBottom = eTop + elementHeightMm(e);
                    if (y < eBottom - EPSILON_MM
                            && eTop < bottom - EPSILON_MM) {
                        verticalOverlap = true;
                    }
                    double eX = lengthMm(map(e.get("x")));
                    double eRight = eX
                            + lengthMm(map(e.get("width")));
                    boolean xOverlap = Math.min(right, eRight)
                            - Math.max(x, eX) > EPSILON_MM;
                    if (xOverlap && y >= eBottom - EPSILON_MM) {
                        belowXOverlap = true;
                    }
                }
                joins = verticalOverlap && !belowXOverlap;
            }
            if (joins) {
                cluster.add(element);
            } else {
                List<Map<String, Object>> next = new ArrayList<>();
                next.add(element);
                clusters.add(next);
            }
        }
        Map<String, Double> yByKey = new LinkedHashMap<>();
        List<Row> rows = new ArrayList<>();
        // authoredTop, authoredBottom, flowTop, flowBottom
        List<double[]> anchors = new ArrayList<>();
        double cursor = 0;
        double previousAuthoredBottom = -1;
        for (int i = 0; i < clusters.size(); i++) {
            List<Map<String, Object>> cluster = clusters.get(i);
            double authoredTop = cluster.stream()
                    .mapToDouble(e -> lengthMm(map(e.get("y"))))
                    .min().orElse(0);
            double rowHeight = cluster.stream()
                    .mapToDouble(ReportFlowLayout::elementHeightMm)
                    .max().orElse(0);
            if (i == 0) {
                cursor = authoredTop;
            } else {
                // F-minor C1: authored gap stands (a 6mm clamp
                // ate an authored note y); max(0) only stops
                // overlap when the row above grew past it.
                double gap = authoredTop - previousAuthoredBottom;
                cursor += Math.max(0, gap);
            }
            List<Cell> cells = new ArrayList<>();
            for (Map<String, Object> element : cluster) {
                yByKey.put(str(element.get("key")), cursor);
                cells.add(new Cell(str(element.get("key")),
                        str(element.get("type")),
                        lengthMm(map(element.get("x"))), cursor,
                        lengthMm(map(element.get("width"))),
                        elementHeightMm(element), 0));
            }
            rows.add(new Row(str(band.get("key")) + "-row-" + i,
                    cursor, rowHeight, List.copyOf(cells)));
            // Authored bottom, not print height (table viewport
            // vs one print row: 4mm authored gap, not 28mm).
            previousAuthoredBottom = cluster.stream()
                    .mapToDouble(e -> lengthMm(map(e.get("y")))
                            + Math.max(0.5,
                                    lengthMm(map(e.get("height")))))
                    .max().orElse(authoredTop + rowHeight);
            anchors.add(new double[]{authoredTop,
                    previousAuthoredBottom, cursor, cursor + rowHeight});
            cursor += rowHeight;
        }
        double authoredBand = lengthMm(map(band.get("height")));
        boolean detailTable = "DETAIL".equals(str(band.get("type")))
                && elements.stream().anyMatch(
                        e -> "TABLE".equals(str(e.get("type"))));
        // A detail band holding a table repeats per row: flow
        // height is the row, not the canvas viewport. Other bands
        // keep authored height as a floor (intentional spacing)
        // and grow to flow content, never clip it.
        // F-remaining C2: the designer seeds an empty SUMMARY
        // (12mm) / GROUP_FOOTER (8mm) band on every report.
        // An empty closing band is not authored spacing: keeping
        // its authored height as a floor printed a blank gap
        // under the grand total and inflated the summary keep
        // block, pushing pagination. Mirror of designerModel
        // bandFlowRows.
        boolean emptyClosing = flow.isEmpty()
                && java.util.Set.of("SUMMARY", "GROUP_FOOTER")
                        .contains(str(band.get("type")));
        double height = detailTable ? cursor
                : emptyClosing ? 0
                : Math.max(authoredBand, cursor);
        for (Map<String, Object> element : elements) {
            if (isBackground(str(element.get("type")))) {
                double mapped = mapBackgroundY(
                        lengthMm(map(element.get("y"))), anchors);
                yByKey.put(str(element.get("key")),
                        Math.max(0, Math.min(mapped,
                                Math.max(0, height
                                        - elementHeightMm(element)))));
            }
        }
        return new BandFlow(Map.copyOf(yByKey), height,
                List.copyOf(rows));
    }

    /** Piecewise-linear authored-to-flow y for background
     *  decoration: inside a row it scales with the row, between
     *  rows it interpolates the gap, outside it keeps the nearest
     *  row delta. Mirror of designerModel bandFlowRows. */
    static double mapBackgroundY(double y, List<double[]> anchors) {
        if (anchors.isEmpty()) {
            return y;
        }
        double[] first = anchors.get(0);
        if (y <= first[0]) {
            return y + (first[2] - first[0]);
        }
        for (int i = 0; i < anchors.size(); i++) {
            double[] a = anchors.get(i);
            if (y <= a[1]) {
                double span = Math.max(0.5, a[1] - a[0]);
                return a[2] + (y - a[0]) * (a[3] - a[2]) / span;
            }
            if (i + 1 < anchors.size()) {
                double[] next = anchors.get(i + 1);
                if (y < next[0]) {
                    double span = Math.max(0.5, next[0] - a[1]);
                    return a[3] + (y - a[1]) * (next[2] - a[3]) / span;
                }
            }
        }
        double[] last = anchors.get(anchors.size() - 1);
        return y + (last[3] - last[1]);
    }

    private static double elementHeightMm(Map<String, Object> element) {
        if ("TABLE".equals(str(element.get("type")))) {
            // Printed detail row height, not the canvas viewport.
            return tableRowHeightPt(element, "detail") * 25.4 / 72.0;
        }
        return Math.max(0.5, lengthMm(map(element.get("height"))));
    }

    // ---------- whole-definition IR ----------

    public static Layout from(Map<String, Object> definition) {
        double printable = printableWidthMm(definition);
        List<Map<String, Object>> bands = list(definition.get("bands"));
        List<Map<String, Object>> groups = list(definition.get("groups"));
        Map<String, String> policyByGroup = new LinkedHashMap<>();
        for (Map<String, Object> group : groups) {
            policyByGroup.put(str(group.get("key")),
                    effectivePolicy(definition, group));
        }
        List<Section> sections = new ArrayList<>();
        addBandSection(sections, bands, "TITLE", null, null);
        addBandSection(sections, bands, "PAGE_HEADER", null, null);
        for (Map<String, Object> group : groups) {
            addBandSection(sections, bands, "GROUP_HEADER",
                    str(group.get("key")),
                    policyByGroup.get(str(group.get("key"))));
        }
        Map<String, Object> table = findTable(bands);
        if (table != null) {
            sections.add(tableSection(definition, table, printable,
                    "TABLE_HEADER", "header"));
        }
        addBandSection(sections, bands, "DETAIL", null, null);
        if (table != null) {
            sections.add(tableSection(definition, table, printable,
                    "TABLE_FOOTER", "footer"));
        }
        for (int i = groups.size() - 1; i >= 0; i--) {
            String key = str(groups.get(i).get("key"));
            addBandSection(sections, bands, "GROUP_FOOTER", key,
                    policyByGroup.get(key));
        }
        addBandSection(sections, bands, "SUMMARY", null, null);
        addBandSection(sections, bands, "PAGE_FOOTER", null, null);
        addBandSection(sections, bands, "NO_DATA", null, null);
        return new Layout(printable, List.copyOf(sections),
                diagnostics(definition));
    }

    private static void addBandSection(List<Section> sections,
                                       List<Map<String, Object>> bands,
                                       String type, String groupKey,
                                       String policy) {
        for (Map<String, Object> band : bands) {
            if (!type.equals(str(band.get("type")))) {
                continue;
            }
            if (groupKey != null
                    && !groupKey.equals(str(band.get("groupKey")))) {
                continue;
            }
            BandFlow flow = bandFlow(band);
            sections.add(new Section(type, str(band.get("key")),
                    groupKey, policy, flow.heightMm(), flow.rows()));
        }
    }

    private static Section tableSection(Map<String, Object> definition,
                                        Map<String, Object> table,
                                        double printable, String kind,
                                        String role) {
        List<Map<String, Object>> fields = new ArrayList<>(
                list(map(definition.get("dataset")).get("fields")));
        fields.addAll(list(map(map(definition.get("dataset"))
                .get("detail")).get("fields")));
        double xMm = lengthMm(map(table.get("x")));
        ReportTableLayout.Parsed parsed = ReportTableLayout.parse(
                table, fields, printable - xMm, 25.4 / 72.0);
        Map<String, Map<String, Object>> byKey = new LinkedHashMap<>();
        for (Map<String, Object> column : parsed.columns()) {
            byKey.put(str(column.get("key")), column);
        }
        double heightMm = tableRowHeightPt(table, role) * 25.4 / 72.0;
        List<Cell> cells = new ArrayList<>();
        if (parsed.rowNumberMm() > 0) {
            cells.add(new Cell("__rowNumber", "TABLE_CELL", xMm, 0,
                    parsed.rowNumberMm(), heightMm,
                    DEFAULT_TABLE_FONT_PT));
        }
        for (ReportColumnLayout.Leaf leaf : parsed.result().leaves()) {
            Map<String, Object> column = byKey.getOrDefault(
                    leaf.key(), Map.of());
            Map<String, Object> cellDef = ReportTableLayout.cellDef(
                    column, "header".equals(role) ? "headerCell"
                            : "footerCell");
            double font = cellDef.get("fontSizePt") instanceof Number n
                    ? n.doubleValue() : DEFAULT_TABLE_FONT_PT;
            cells.add(new Cell(leaf.key(), "TABLE_CELL",
                    xMm + parsed.rowNumberMm() + leaf.xMm(), 0,
                    leaf.widthMm(), heightMm, font));
        }
        return new Section(kind, str(table.get("key")), null, null,
                heightMm,
                List.of(new Row(kind.toLowerCase(), 0, heightMm,
                        List.copyOf(cells))));
    }

    static Map<String, Object> findTable(
            List<Map<String, Object>> bands) {
        for (Map<String, Object> band : bands) {
            for (Map<String, Object> element
                    : list(band.get("elements"))) {
                if ("TABLE".equals(str(element.get("type")))) {
                    return element;
                }
            }
        }
        return null;
    }

    // ---------- diagnostics (validator gate) ----------

    /**
     * Placement diagnostics the absolute-band model never checked:
     * text-bearing elements authored over each other, elements
     * authored past their band (canvas clips, compiler grows:
     * designer and PDF disagree), and a declared font that cannot
     * fit its element height on one line.
     */
    public static List<Diagnostic> diagnostics(
            Map<String, Object> definition) {
        List<Diagnostic> out = new ArrayList<>();
        // Band-overflow / font-height are hard errors only for
        // definitions authored in the flow model: a legacy
        // definition is migrated (band grown, rows reflowed) at
        // the render/save boundary, so rejecting it here would
        // break published reports the flow compiler prints fine.
        // Overlap is never auto-fixable and always blocks.
        boolean flowAuthored = map(definition.get("layout"))
                .get("version") instanceof Number n
                && n.intValue() == LAYOUT_VERSION;
        Map<String, Double> styleFont = new LinkedHashMap<>();
        for (Map<String, Object> style : list(definition.get("styles"))) {
            if (style.get("fontSizePt") instanceof Number n) {
                styleFont.put(str(style.get("key")), n.doubleValue());
            }
        }
        for (Map<String, Object> band : list(definition.get("bands"))) {
            String bandPath = "$.bands." + str(band.get("key"));
            double bandHeight = lengthMm(map(band.get("height")));
            List<Map<String, Object>> elements =
                    list(band.get("elements"));
            for (Map<String, Object> element : elements) {
                String type = str(element.get("type"));
                String path = bandPath + ".elements."
                        + str(element.get("key"));
                double y = lengthMm(map(element.get("y")));
                double height = lengthMm(map(element.get("height")));
                if (flowAuthored && !"TABLE".equals(type)
                        && y + height > bandHeight + EPSILON_MM) {
                    out.add(new Diagnostic(
                            "REPORT_ELEMENT_BAND_OVERFLOW", path,
                            "Phần tử vượt quá chiều cao dải chứa nó"));
                }
                double font = styleFont.getOrDefault(
                        str(element.get("styleKey")), 10.0);
                if (flowAuthored && type != null
                        && TEXT_BEARING.contains(type)
                        && font * 1.2 > height * 72.0 / 25.4 + 1) {
                    out.add(new Diagnostic(
                            "REPORT_ELEMENT_FONT_HEIGHT", path,
                            "Cỡ chữ lớn hơn chiều cao phần tử"));
                }
            }
            for (int i = 0; i < elements.size(); i++) {
                for (int j = i + 1; j < elements.size(); j++) {
                    Map<String, Object> a = elements.get(i);
                    Map<String, Object> b = elements.get(j);
                    if (!overlapPair(str(a.get("type")),
                            str(b.get("type")))) {
                        continue;
                    }
                    // Both conditional may be mutually exclusive
                    // by design; one conditional over an
                    // unconditional element overlaps whenever the
                    // condition holds, so it still blocks.
                    if (a.get("printWhen") != null
                            && b.get("printWhen") != null) {
                        continue;
                    }
                    double ox = Math.min(
                            lengthMm(map(a.get("x")))
                                    + lengthMm(map(a.get("width"))),
                            lengthMm(map(b.get("x")))
                                    + lengthMm(map(b.get("width"))))
                            - Math.max(lengthMm(map(a.get("x"))),
                                    lengthMm(map(b.get("x"))));
                    double oy = Math.min(
                            lengthMm(map(a.get("y")))
                                    + lengthMm(map(a.get("height"))),
                            lengthMm(map(b.get("y")))
                                    + lengthMm(map(b.get("height"))))
                            - Math.max(lengthMm(map(a.get("y"))),
                                    lengthMm(map(b.get("y"))));
                    if (ox > EPSILON_MM && oy > EPSILON_MM) {
                        out.add(new Diagnostic(
                                "REPORT_ELEMENT_OVERLAP",
                                bandPath + ".elements."
                                        + str(b.get("key")),
                                "Phần tử chồng lên phần tử khác "
                                        + "trong cùng dải"));
                    }
                }
            }
        }
        for (Map<String, Object> band : list(definition.get("bands"))) {
            String bandPath = "$.bands." + str(band.get("key"));
            for (Map<String, Object> element
                    : list(band.get("elements"))) {
                if (!"CONTAINER".equals(str(element.get("type")))) {
                    continue;
                }
                Map<String, Object> container =
                        map(element.get("container"));
                List<Map<String, Object>> children = list(
                        container.get("children") != null
                                ? container.get("children")
                                : container.get("elements"));
                String base = bandPath + ".elements."
                        + str(element.get("key")) + ".container";
                for (int i = 0; i < children.size(); i++) {
                    for (int j = i + 1; j < children.size(); j++) {
                        Map<String, Object> a = children.get(i);
                        Map<String, Object> b = children.get(j);
                        if (!overlapPair(str(a.get("type")),
                                str(b.get("type")))
                                || (a.get("printWhen") != null
                                        && b.get("printWhen")
                                                != null)) {
                            continue;
                        }
                        double ox = Math.min(
                                lengthMm(map(a.get("x")))
                                        + lengthMm(map(a.get("width"))),
                                lengthMm(map(b.get("x")))
                                        + lengthMm(map(b.get("width"))))
                                - Math.max(lengthMm(map(a.get("x"))),
                                        lengthMm(map(b.get("x"))));
                        double oy = Math.min(
                                lengthMm(map(a.get("y")))
                                        + lengthMm(map(a.get("height"))),
                                lengthMm(map(b.get("y")))
                                        + lengthMm(map(b.get("height"))))
                                - Math.max(lengthMm(map(a.get("y"))),
                                        lengthMm(map(b.get("y"))));
                        if (ox > EPSILON_MM && oy > EPSILON_MM) {
                            out.add(new Diagnostic(
                                    "REPORT_ELEMENT_OVERLAP",
                                    base + ".elements."
                                            + str(b.get("key")),
                                    "Phần tử con chồng lên phần tử "
                                            + "con khác trong khung chứa"));
                        }
                    }
                }
            }
        }
        return List.copyOf(out);
    }

    private static boolean overlapPair(String a, String b) {
        if (a == null || b == null
                || BACKGROUND.contains(a) || BACKGROUND.contains(b)
                || "PAGE_BREAK".equals(a) || "PAGE_BREAK".equals(b)) {
            return false;
        }
        return (TEXT_BEARING.contains(a) || OPAQUE.contains(a))
                && (TEXT_BEARING.contains(b) || OPAQUE.contains(b));
    }

    // ---------- migration ----------

    /**
     * Legacy definition to flow definition. Deep-copies through
     * plain maps/lists; expressions, bindings, variables and
     * totals are preserved verbatim. Idempotent: migrating a
     * migrated definition returns an equal definition.
     */
    @SuppressWarnings("unchecked")
    public static Map<String, Object> migrate(
            Map<String, Object> definition) {
        Map<String, Object> out = (Map<String, Object>) deepCopy(
                definition);
        Object declaredLayout = out.get("layout");
        if (declaredLayout != null) {
            Map<String, Object> declared = map(declaredLayout);
            boolean supported = !declared.isEmpty()
                    && declared.get("version") instanceof Number n
                    && Double.isFinite(n.doubleValue())
                    && n.doubleValue() == LAYOUT_VERSION
                    && "FLOW".equals(str(declared.get("mode")))
                    && Set.of("version", "mode")
                            .containsAll(declared.keySet());
            if (!supported) {
                // Fail-closed: an unknown/future layout must
                // reach the validator as authored and be
                // rejected there, never silently downgraded
                // to v2 by migration at render/save/publish.
                return out;
            }
        }
        Map<String, Object> layout = new LinkedHashMap<>();
        layout.put("version", LAYOUT_VERSION);
        layout.put("mode", "FLOW");
        out.put("layout", layout);
        // Legacy duplicate spellings collapse to one canonical
        // form at this save/render/import boundary
        // (ReportLegacyNormalizer): container children, table
        // headerMode, style align, checkbox label, image sizing.
        ReportLegacyNormalizer.normalizeInPlace(out);
        // Native capability gate, read once on the authored
        // shape: an absent table engine stamps NATIVE only when
        // the table component can express the definition, else
        // explicit FLATTEN so the stored definition says which
        // fallback prints. S7 re-stamp: a table created NATIVE
        // by default and later mutated into an unsupported
        // shape (MERGE_ROWS, span, placement) re-stamps
        // FLATTEN at save/migrate instead of saving clean and
        // dying at export; FLATTEN/DYNAMICJASPER are authored
        // choices and are never rewritten.
        boolean nativeSupported = ReportTableEngine
                .nativeUnsupportedReasons(out).isEmpty();
        // S12: an absent engine stamps the report's one
        // resolved lowering, not the capability default alone:
        // stamping NATIVE beside an explicit FLATTEN table
        // would manufacture the mixed report resolution then
        // has to override. Resolved on the authored shape,
        // before any stamp below.
        ReportTableEngine resolved = ReportTableEngine
                .resolveReportEngine(out).engine();
        for (Map<String, Object> group : list(out.get("groups"))) {
            group.put("pageBreakPolicy",
                    effectivePolicy(out, group));
            group.remove("startNewPage");
        }
        for (Map<String, Object> band : list(out.get("bands"))) {
            BandFlow flow = bandFlow(band);
            for (Map<String, Object> element
                    : list(band.get("elements"))) {
                Double y = flow.yByElementKey()
                        .get(str(element.get("key")));
                if (y != null && !"TABLE".equals(
                        str(element.get("type")))) {
                    element.put("y", mm(y));
                }
                if ("TABLE".equals(str(element.get("type")))) {
                    migrateTable(element, nativeSupported,
                            resolved);
                }
            }
            // Grow to flow content, never shrink: a detail band
            // holding a table keeps its canvas viewport height.
            band.put("height", mm(Math.max(
                    lengthMm(map(band.get("height"))),
                    flow.heightMm())));
        }
        return out;
    }

    private static void migrateTable(Map<String, Object> element,
                                     boolean nativeSupported,
                                     ReportTableEngine resolved) {
        Map<String, Object> table = map(element.get("table"));
        if (table.isEmpty()) {
            return;
        }
        // Explicit width contract: absent already means CONTENT
        // in the solver; stamping it makes the stored definition
        // say what prints. An authored AUTHORED is preserved.
        // shrinkPriority stays absent when unauthored: the
        // solver derives it from the bound field type, and
        // stamping a derived tier would freeze that derivation.
        // Native Jasper table is the default print path inside
        // its capability gate. Stamp an absent engine with the
        // report's resolved lowering (S12: capability default
        // when nothing explicit, the explicit winner when the
        // report already chose) and re-stamp a default-NATIVE
        // table mutated outside the gate to FLATTEN (S7); the
        // validator still refuses an explicit NATIVE that
        // reaches it without migration.
        if (table.get("engine") == null) {
            // Absent stamps the resolved lowering (S12),
            // except DYNAMICJASPER: a legacy deprecated table
            // must not conscript unauthored tables into the
            // deprecated engine — absent follows the
            // resolution at render and stamps cleanly if the
            // legacy table is ever migrated away.
            if (resolved != ReportTableEngine.DYNAMICJASPER) {
                table.put("engine", resolved.name());
            }
        } else if (!nativeSupported
                && "NATIVE".equals(str(table.get("engine")))) {
            // Re-stamp (S7): default-NATIVE outside the gate
            // becomes explicit FLATTEN at save. FLATTEN and
            // DYNAMICJASPER are authored choices, never
            // rewritten (a MERGE_ROWS + DYNAMICJASPER report
            // keeps its finding and lowers FLATTEN).
            table.put("engine", "FLATTEN");
        }
        table.putIfAbsent("widthMode", "CONTENT");
        // headerMode is canonical (ReportLegacyNormalizer ran
        // above): absent legacy repeatHeader already converted
        // to headerMode=REPEAT, so no repeatHeader stamp here.
        Map<String, Object> style = new LinkedHashMap<>(
                map(table.get("style")));
        style.putIfAbsent("borderPreset", "GRID");
        style.putIfAbsent("borderColor", DEFAULT_BORDER_COLOR);
        style.putIfAbsent("headerBackgroundColor",
                DEFAULT_HEADER_BACKGROUND);
        // Contrast guard (QA đội C 2026-12-26): a light authored
        // header background with no authored header colour must not
        // inherit white text (unreadable invoice header). Derive a
        // dark neutral from background luminance; authored colour wins.
        if (!style.containsKey("headerColor")) {
            style.put("headerColor", headerColorFor(
                    String.valueOf(style.get("headerBackgroundColor"))));
        }
        style.putIfAbsent("footerBackgroundColor",
                DEFAULT_FOOTER_BACKGROUND);
        style.putIfAbsent("footerSpacingMm", 0);
        table.put("style", style);
        // table.style.fontSizePt is the table default cell font
        // (fit-to-page writes it); per-column cell defs override.
        double tableFontPt = style.get("fontSizePt") instanceof Number n
                && Double.isFinite(n.doubleValue())
                ? Math.max(6, Math.min(24, n.doubleValue()))
                : DEFAULT_TABLE_FONT_PT;
        for (Map<String, Object> column : list(table.get("columns"))) {
            for (String role : List.of("cell", "headerCell",
                    "footerCell")) {
                Map<String, Object> cell = new LinkedHashMap<>(
                        map(column.get(role)));
                cell.putIfAbsent("fontSizePt", tableFontPt);
                column.put(role, cell);
            }
        }
    }

    /** White on dark headers, dark teal on light headers (WCAG
     * relative luminance threshold 0.35). */
    static String headerColorFor(String background) {
        if (background == null || !background.matches("#[0-9A-Fa-f]{6}")) {
            return DEFAULT_HEADER_COLOR;
        }
        double luminance = 0;
        double[] weights = {0.2126, 0.7152, 0.0722};
        for (int i = 0; i < 3; i++) {
            double channel = Integer.parseInt(
                    background.substring(1 + i * 2, 3 + i * 2), 16) / 255.0;
            channel = channel <= 0.03928 ? channel / 12.92
                    : Math.pow((channel + 0.055) / 1.055, 2.4);
            luminance += weights[i] * channel;
        }
        return luminance > 0.35 ? "#0f172a" : "#ffffff";
    }

    private static Object deepCopy(Object value) {
        if (value instanceof Map<?, ?> source) {
            Map<String, Object> out = new LinkedHashMap<>();
            for (Map.Entry<?, ?> entry : source.entrySet()) {
                out.put(String.valueOf(entry.getKey()),
                        deepCopy(entry.getValue()));
            }
            return out;
        }
        if (value instanceof List<?> source) {
            List<Object> out = new ArrayList<>();
            for (Object item : source) {
                out.add(deepCopy(item));
            }
            return out;
        }
        return value;
    }

    // ---------- plain-map helpers ----------

    @SuppressWarnings("unchecked")
    static Map<String, Object> map(Object value) {
        return value instanceof Map<?, ?> raw
                ? (Map<String, Object>) raw : Map.of();
    }

    @SuppressWarnings("unchecked")
    static List<Map<String, Object>> list(Object value) {
        if (!(value instanceof List<?> raw)) {
            return List.of();
        }
        List<Map<String, Object>> out = new ArrayList<>();
        for (Object item : raw) {
            if (item instanceof Map<?, ?>) {
                out.add((Map<String, Object>) item);
            }
        }
        return out;
    }

    static String str(Object value) {
        return value instanceof String text ? text : null;
    }
}
