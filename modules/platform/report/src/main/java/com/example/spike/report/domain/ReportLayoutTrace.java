package com.example.spike.report.domain;

import net.sf.jasperreports.engine.JRPrintElement;
import net.sf.jasperreports.engine.JRPrintPage;
import net.sf.jasperreports.engine.JasperPrint;

import java.util.ArrayList;
import java.util.List;

/**
 * Layout trace, metadata only: page/band/group/element-key/geometry of a
 * filled report. Element text and data values are never copied into the
 * trace, so a trace cannot leak masked or sensitive field values; it is
 * safe to use for pagination/overlap diagnosis. Capped so a huge report
 * cannot produce an unbounded trace.
 */
public final class ReportLayoutTrace {

    public static final int MAX_ELEMENTS = 5000;

    public record ElementTrace(int page, String bandType, String groupName,
                               String key, String kind,
                               int x, int y, int width, int height) {
    }

    public record Trace(int pageCount, int elementCount, boolean truncated,
                        List<ElementTrace> elements) {
    }

    private ReportLayoutTrace() {
    }

    public static Trace from(JasperPrint print) {
        return from(print, MAX_ELEMENTS);
    }

    public static Trace from(JasperPrint print, int maxElements) {
        List<ElementTrace> elements = new ArrayList<>();
        int total = 0;
        List<JRPrintPage> pages = print == null
                ? List.of() : print.getPages();
        for (int page = 0; page < pages.size(); page++) {
            for (JRPrintElement element : pages.get(page).getElements()) {
                total++;
                if (elements.size() >= maxElements) {
                    continue;
                }
                String kind = element.getClass().getSimpleName()
                        .replaceFirst("^JRPrint", "");
                elements.add(new ElementTrace(page,
                        element.getOrigin() == null
                                || element.getOrigin().getBandType() == null
                                ? null
                                : element.getOrigin().getBandType().name(),
                        element.getOrigin() == null
                                ? null : element.getOrigin().getGroupName(),
                        element.getKey(), kind,
                        element.getX(), element.getY(),
                        element.getWidth(), element.getHeight()));
            }
        }
        return new Trace(pages.size(), total, total > elements.size(),
                List.copyOf(elements));
    }
}
