package com.example.spike.report.domain;

import java.util.ArrayList;
import java.util.List;

/**
 * Deterministic fragmentation planner for master-detail tables:
 * given measured block heights it decides which rows land on
 * which page before Jasper renders, so keep/widow/orphan and
 * repeating-header behaviour can be asserted as an oracle
 * instead of eyeballed from a PDF.
 *
 * <p>Clean-room concept adoption (slice E, 2026-12-26): the
 * constraint vocabulary — keep a heading with the rows after it,
 * never strand a footer alone, repeat the column header on
 * continuation pages, an avoid rule yields when the block is
 * taller than a page — follows the CSS fragmentation model that
 * WeasyPrint implements for paged media; the greedy
 * measure/split negotiation follows the flowable contract that
 * ReportLab Platypus documents (a flowable reports the size it
 * needs, the frame asks it to split, a long table repeats its
 * leading rows). No code or text is taken from either project;
 * the planner, its diagnostics and its fallback order are
 * original.
 *
 * <p>Why it exists: the compiler approximates orphan control
 * with authored band heights ({@code minHeightToStartNewPage}),
 * but a wrapped detail row is taller than its authored height,
 * so the guarantee silently weakens on ugly data. Planning from
 * measured row heights makes the same rules exact and testable,
 * and gives the designer a page-count estimate that matches the
 * renderer's own decisions.
 */
public final class ReportFragmentationPlanner {

    private static final double EPS = 0.01;

    private ReportFragmentationPlanner() {
    }

    /** Page-break policy of one group, mirroring the IR enum. */
    public enum Policy {
        CONTINUOUS, NEW_PAGE_PER_GROUP, KEEP_TOGETHER
    }

    /** One master group: header block, detail rows, footer. */
    public record GroupBlock(String key, double headerMm,
                             List<Double> rowHeightsMm,
                             double footerMm) {
        public GroupBlock {
            rowHeightsMm = rowHeightsMm == null
                    ? List.of() : List.copyOf(rowHeightsMm);
        }

        double totalMm() {
            double total = headerMm + footerMm;
            for (double row : rowHeightsMm) {
                total += row;
            }
            return total;
        }
    }

    /** Rows of one group placed on one page. {@code fromRow} is
     *  inclusive, {@code toRow} exclusive; a header-only or
     *  footer-only placement has {@code fromRow == toRow}. */
    public record Placement(String groupKey, int fromRow, int toRow,
                            boolean groupHeader, boolean groupFooter,
                            boolean repeatColumnHeader) {
    }

    public record Page(List<Placement> placements, double usedMm) {
    }

    public record Diagnostic(String code, String groupKey,
                             String message) {
    }

    public record Plan(List<Page> pages,
                       List<Diagnostic> diagnostics) {
        public int pageCount() {
            return pages.size();
        }

        /** Pages carrying the repeated column header. */
        public int repeatHeaderPages() {
            int count = 0;
            for (Page page : pages) {
                for (Placement placement : page.placements()) {
                    if (placement.repeatColumnHeader()) {
                        count++;
                        break;
                    }
                }
            }
            return count;
        }
    }

    /**
     * Plans pagination.
     *
     * @param capacityMm printable height of one page
     * @param repeatHeaderMm column-header height repeated at the
     *        top of every page that carries detail rows of a
     *        group already started (0 when headerMode is not
     *        REPEAT); the first page of a group carries it under
     *        the group header instead, so it is charged there too
     * @param orphanRows minimum detail rows that must accompany a
     *        group header at a page bottom
     * @param widowRows minimum detail rows that must accompany
     *        the group footer at a page top
     */
    public static Plan plan(List<GroupBlock> groups,
                            double capacityMm,
                            double repeatHeaderMm,
                            int orphanRows, int widowRows,
                            Policy policy) {
        List<Page> pages = new ArrayList<>();
        List<Diagnostic> diagnostics = new ArrayList<>();
        if (groups == null || groups.isEmpty()
                || capacityMm <= 0) {
            return new Plan(pages, diagnostics);
        }
        int orphan = Math.max(0, orphanRows);
        int widow = Math.max(0, widowRows);
        PageBuilder page = new PageBuilder(capacityMm);
        for (GroupBlock group : groups) {
            if (policy == Policy.NEW_PAGE_PER_GROUP
                    && !page.isEmpty()) {
                pages.add(page.build());
                page = new PageBuilder(capacityMm);
            }
            if (policy == Policy.KEEP_TOGETHER
                    && group.totalMm() + repeatHeaderMm
                            <= capacityMm + EPS
                    && group.totalMm() + repeatHeaderMm
                            > page.remaining() + EPS
                    && !page.isEmpty()) {
                pages.add(page.build());
                page = new PageBuilder(capacityMm);
            }
            page = placeGroup(group, page, pages, diagnostics,
                    capacityMm, repeatHeaderMm, orphan, widow,
                    policy);
        }
        if (!page.isEmpty()) {
            pages.add(page.build());
        }
        return new Plan(pages, diagnostics);
    }

    private static PageBuilder placeGroup(
            GroupBlock group, PageBuilder page, List<Page> pages,
            List<Diagnostic> diagnostics, double capacityMm,
            double repeatHeaderMm, int orphan, int widow,
            Policy policy) {
        List<Double> rows = group.rowHeightsMm();
        int index = 0;
        boolean firstChunk = true;
        while (true) {
            if (firstChunk) {
                double need = group.headerMm() + repeatHeaderMm
                        + rowsHeight(rows, index,
                                Math.min(rows.size(),
                                        index + orphan));
                if (!page.isEmpty()
                        && need > page.remaining() + EPS
                        && need <= capacityMm + EPS) {
                    // Orphan control: the group header never
                    // strands at a page bottom.
                    pages.add(page.build());
                    page = new PageBuilder(capacityMm);
                    continue;
                }
            }
            double available = page.remaining()
                    - (firstChunk ? group.headerMm() : 0)
                    - repeatHeaderMm;
            int take = 0;
            double used = 0;
            while (index + take < rows.size()
                    && used + rows.get(index + take)
                            <= available + EPS) {
                used += rows.get(index + take);
                take++;
            }
            boolean allRows = index + take >= rows.size();
            if (!allRows && widow > 0
                    && rows.size() - (index + take) < widow
                    && take > widow) {
                // Lookahead: the rows left for the next page are
                // fewer than the widow minimum that must accompany
                // the footer, so hold rows back for that page.
                take -= widow - (rows.size() - (index + take));
                used = rowsHeight(rows, index, index + take);
            }
            double footerNeed = allRows ? group.footerMm() : 0;
            if (allRows && used + footerNeed > available + EPS
                    && take > 0) {
                // Footer does not fit with its last rows: pull
                // widow rows forward so the footer never strands
                // alone at the next page top.
                int pull = Math.min(widow, take);
                if (pull == take && !page.isEmpty()
                        && group.headerMm() + repeatHeaderMm + used
                                + footerNeed <= capacityMm + EPS) {
                    pages.add(page.build());
                    page = new PageBuilder(capacityMm);
                    continue;
                }
                take -= pull;
                used = rowsHeight(rows, index, index + take);
                allRows = false;
                footerNeed = 0;
                if (take == 0 && !page.isEmpty()) {
                    pages.add(page.build());
                    page = new PageBuilder(capacityMm);
                    continue;
                }
            }
            if (take == 0 && !allRows) {
                if (!page.isEmpty()) {
                    pages.add(page.build());
                    page = new PageBuilder(capacityMm);
                    continue;
                }
                // One row taller than a page: an avoid rule yields
                // to progress, exactly as a row taller than the
                // frame still splits in flowable layout.
                diagnostics.add(new Diagnostic("OVERSIZE_ROW",
                        group.key(),
                        "detail row taller than page capacity"));
                take = 1;
                used = rows.get(index);
                allRows = index + take >= rows.size();
                footerNeed = allRows ? group.footerMm() : 0;
            }
            double chunkMm = (firstChunk ? group.headerMm() : 0)
                    + repeatHeaderMm + used + footerNeed;
            page.add(new Placement(group.key(), index, index + take,
                    firstChunk, allRows && footerNeed > 0,
                    repeatHeaderMm > 0), chunkMm);
            index += take;
            firstChunk = false;
            if (allRows) {
                if (footerNeed == 0 && group.footerMm() > 0) {
                    // Footer alone could not be pulled with rows
                    // (widow = 0): it starts the next page and the
                    // diagnostic says so instead of hiding it.
                    if (group.footerMm() > page.remaining() + EPS) {
                        pages.add(page.build());
                        page = new PageBuilder(capacityMm);
                    }
                    diagnostics.add(new Diagnostic(
                            "FOOTER_STRANDED", group.key(),
                            "group footer separated from last rows"));
                    page.add(new Placement(group.key(), index, index,
                            false, true, false), group.footerMm());
                }
                return page;
            }
            pages.add(page.build());
            page = new PageBuilder(capacityMm);
        }
    }

    private static double rowsHeight(List<Double> rows, int from,
                                     int to) {
        double total = 0;
        for (int i = from; i < to && i < rows.size(); i++) {
            total += rows.get(i);
        }
        return total;
    }

    private static final class PageBuilder {
        private final double capacityMm;
        private final List<Placement> placements = new ArrayList<>();
        private double usedMm;

        PageBuilder(double capacityMm) {
            this.capacityMm = capacityMm;
        }

        boolean isEmpty() {
            return placements.isEmpty();
        }

        double remaining() {
            return capacityMm - usedMm;
        }

        void add(Placement placement, double heightMm) {
            placements.add(placement);
            usedMm += heightMm;
        }

        Page build() {
            return new Page(List.copyOf(placements),
                    Math.round(usedMm * 10.0) / 10.0);
        }
    }
}
