package com.example.spike.report.domain;

import java.awt.Color;
import java.util.Map;
import java.util.Set;
import net.sf.jasperreports.engine.design.JRDesignBand;
import net.sf.jasperreports.engine.design.JRDesignEllipse;
import net.sf.jasperreports.engine.design.JRDesignRectangle;
import net.sf.jasperreports.engine.type.ModeEnum;

/**
 * Page background pattern (G2-D case15): e-invoice / receipt forms
 * print a guilloche security pattern + frame border behind the
 * content on every page. Before this the page schema only carried
 * a watermark text, so a form whose reference is a patterned
 * invoice could never match: the pattern is ~10% of the page ink.
 * The pattern is generated vector geometry (frame + woven
 * ellipses) in the Jasper background band, so PDF, print and
 * JRXML export all carry it and no image asset is needed.
 */
public final class ReportPageBackground {

    public static final Set<String> PATTERNS = Set.of("NONE", "GUILLOCHE");
    public static final String DEFAULT_COLOR = "#7fb3d9";

    private ReportPageBackground() {
    }

    public static boolean isGuilloche(Map<String, Object> page) {
        return page != null
                && "GUILLOCHE".equals(String.valueOf(
                        page.get("backgroundPattern")));
    }

    /** Valid #rrggbb or null (validator rejects anything else). */
    public static Color color(Map<String, Object> page) {
        Object raw = page == null ? null
                : page.get("backgroundPatternColor");
        if (raw instanceof String text
                && text.matches("#[0-9a-fA-F]{6}")) {
            return Color.decode(text);
        }
        return Color.decode(DEFAULT_COLOR);
    }

    public static boolean validColor(Object raw) {
        return raw == null || (raw instanceof String text
                && text.matches("#[0-9a-fA-F]{6}"));
    }

    private static Color blend(Color c, double towardWhite) {
        int r = (int) Math.round(c.getRed()
                + (255 - c.getRed()) * towardWhite);
        int g = (int) Math.round(c.getGreen()
                + (255 - c.getGreen()) * towardWhite);
        int b = (int) Math.round(c.getBlue()
                + (255 - c.getBlue()) * towardWhite);
        return new Color(r, g, b);
    }

    private static void pen(net.sf.jasperreports.engine.design
            .JRDesignGraphicElement el, Color color, float width) {
        el.setMode(ModeEnum.TRANSPARENT);
        el.getLinePen().setLineColor(color);
        el.getLinePen().setLineWidth(width);
    }

    /**
     * Add frame + guilloche rosette to the background band.
     * Coordinates are relative to the printable area (band width =
     * column width, height = page height minus vertical margins).
     * Jasper validation requires the background band plus margins
     * to fit the page and every element bottom inside the band,
     * so the frame sits just inside the printable area; authors
     * who want the printed-form gap between frame and text set a
     * wider page margin and narrower content.
     */
    public static void addGuilloche(JRDesignBand band, int width,
            int height, Color base) {
        Color frame = blend(base, 0.05);
        Color weave = blend(base, 0.62);
        Color faint = blend(base, 0.80);
        // Double frame border.
        for (int[] spec : new int[][] { { 2, 2 }, { 8, 1 } }) {
            JRDesignRectangle rect = new JRDesignRectangle();
            rect.setX(spec[0]);
            rect.setY(spec[0]);
            rect.setWidth(width - 2 * spec[0]);
            rect.setHeight(height - 2 * spec[0]);
            pen(rect, frame, spec[1] == 2 ? 1.4f : 0.6f);
            band.addElement(rect);
        }
        int cx = width / 2;
        int cy = height / 2;
        int radius = Math.min(width, height) / 2;
        // Woven petals: ellipses whose centres sit on a ring, each
        // reaching past the centre — the classic guilloche rosette.
        int petals = 24;
        for (int i = 0; i < petals; i++) {
            double angle = 2 * Math.PI * i / petals;
            int px = cx + (int) Math.round(
                    Math.cos(angle) * radius * 0.42);
            int py = cy + (int) Math.round(
                    Math.sin(angle) * radius * 0.42);
            int pr = (int) Math.round(radius * 0.58);
            JRDesignEllipse petal = new JRDesignEllipse(null);
            petal.setX(px - pr);
            petal.setY(py - pr);
            petal.setWidth(pr * 2);
            petal.setHeight(pr * 2);
            pen(petal, weave, 0.45f);
            band.addElement(petal);
        }
        // Concentric rings over the weave, centre medallion out to
        // the frame, denser near the centre like the reference.
        for (int r = 18; r <= radius; r += 14) {
            JRDesignEllipse ring = new JRDesignEllipse(null);
            ring.setX(cx - r);
            ring.setY(cy - r);
            ring.setWidth(r * 2);
            ring.setHeight(r * 2);
            pen(ring, r % 42 == 18 ? weave : faint, 0.4f);
            band.addElement(ring);
        }
        // Corner arcs echoing the frame pattern.
        int corner = Math.min(width, height) / 4;
        int[][] corners = { { 0, 0 }, { width - corner * 2, 0 },
                { 0, height - corner * 2 },
                { width - corner * 2, height - corner * 2 } };
        for (int[] c : corners) {
            for (int k = 1; k <= 3; k++) {
                int d = corner * k / 3;
                JRDesignEllipse arc = new JRDesignEllipse(null);
                arc.setX(c[0] + corner - d);
                arc.setY(c[1] + corner - d);
                arc.setWidth(d * 2);
                arc.setHeight(d * 2);
                pen(arc, faint, 0.4f);
                band.addElement(arc);
            }
        }
    }
}
