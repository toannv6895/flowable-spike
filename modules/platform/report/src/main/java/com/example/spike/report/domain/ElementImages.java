package com.example.spike.report.domain;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Rasterisers for catalog elements JasperReports has no native element
 * for (gauge, sparkline, tile map). Own code on {@link Graphics2D}:
 * no extra dependency, no network, no external tiles/fonts. Values
 * reaching here already passed tenant/RBAC/field masking upstream.
 *
 * <p>Map is a tile-grid choropleth (one tile per region value, colour
 * by aggregated measure), not a geographic boundary map: the report
 * dataset carries region names, not geometry, and fetching map tiles
 * at render time would be an SSRF/licensing surface.
 */
public final class ElementImages {

    private static final Color TEAL = new Color(0x0E, 0x74, 0x90);
    private static final Color TRACK = new Color(0xE2, 0xE8, 0xF0);
    private static final Color INK = new Color(0x1E, 0x29, 0x3B);

    private ElementImages() {
    }

    /** Semicircle gauge; value clamped to [min, max], null renders empty track. */
    public static BufferedImage gauge(Object value, double min, double max,
                                      String label) {
        int w = 360;
        int h = 210;
        BufferedImage image = canvas(w, h);
        Graphics2D g = graphics(image);
        int cx = w / 2;
        int cy = 160;
        int r = 130;
        g.setStroke(new BasicStroke(26, BasicStroke.CAP_ROUND,
                BasicStroke.JOIN_ROUND));
        g.setColor(TRACK);
        g.drawArc(cx - r, cy - r, 2 * r, 2 * r, 0, 180);
        BigDecimal number = ReportExpressionEvaluator.decimal(value);
        double fraction = 0;
        if (number != null && max > min) {
            fraction = (number.doubleValue() - min) / (max - min);
            fraction = Math.max(0, Math.min(1, fraction));
        }
        if (fraction > 0) {
            g.setColor(TEAL);
            g.drawArc(cx - r, cy - r, 2 * r, 2 * r, 180,
                    -(int) Math.round(180 * fraction));
        }
        double angle = Math.PI * (1 - fraction);
        g.setStroke(new BasicStroke(5, BasicStroke.CAP_ROUND,
                BasicStroke.JOIN_ROUND));
        g.setColor(INK);
        g.drawLine(cx, cy, cx + (int) ((r - 34) * Math.cos(angle)),
                cy - (int) ((r - 34) * Math.sin(angle)));
        g.fillOval(cx - 9, cy - 9, 18, 18);
        g.setFont(new Font("DejaVu Sans", Font.BOLD, 30));
        String text = number == null ? "—"
                : ReportMath.formatNumber(number, "#,##0.##");
        drawCentered(g, text, cx, cy + 42);
        if (label != null && !label.isBlank()) {
            g.setFont(new Font("DejaVu Sans", Font.PLAIN, 20));
            drawCentered(g, label, cx, 24);
        }
        g.dispose();
        return image;
    }

    /** Line sparkline over the row series, in row order; nulls break the line. */
    public static BufferedImage sparkline(List<BigDecimal> series) {
        int w = 480;
        int h = 120;
        BufferedImage image = canvas(w, h);
        Graphics2D g = graphics(image);
        List<BigDecimal> values = series == null ? List.of() : series;
        BigDecimal min = null;
        BigDecimal max = null;
        for (BigDecimal value : values) {
            if (value != null) {
                min = min == null || value.compareTo(min) < 0 ? value : min;
                max = max == null || value.compareTo(max) > 0 ? value : max;
            }
        }
        if (min == null || values.size() < 2) {
            g.setColor(TRACK);
            g.drawLine(8, h / 2, w - 8, h / 2);
            g.dispose();
            return image;
        }
        double lo = min.doubleValue();
        double span = Math.max(1e-9, max.doubleValue() - lo);
        g.setStroke(new BasicStroke(4, BasicStroke.CAP_ROUND,
                BasicStroke.JOIN_ROUND));
        g.setColor(TEAL);
        int prevX = -1;
        int prevY = -1;
        for (int i = 0; i < values.size(); i++) {
            BigDecimal value = values.get(i);
            if (value == null) {
                prevX = -1;
                continue;
            }
            int x = 10 + (int) ((w - 20.0) * i / (values.size() - 1));
            int y = h - 12 - (int) ((h - 24) * (value.doubleValue() - lo) / span);
            if (prevX >= 0) {
                g.drawLine(prevX, prevY, x, y);
            }
            g.fillOval(x - 4, y - 4, 8, 8);
            prevX = x;
            prevY = y;
        }
        g.dispose();
        return image;
    }

    /**
     * Tile-grid map: one labelled tile per region, shade by share of the
     * largest aggregated value. Region order is first-seen row order.
     */
    public static BufferedImage tileMap(Map<String, BigDecimal> byRegion) {
        Map<String, BigDecimal> regions = byRegion == null
                ? Map.of() : byRegion;
        int count = Math.max(1, regions.size());
        int cols = (int) Math.ceil(Math.sqrt(count * 1.6));
        int rows = (int) Math.ceil((double) count / cols);
        int tileW = 150;
        int tileH = 92;
        BufferedImage image = canvas(cols * tileW + 16, rows * tileH + 16);
        Graphics2D g = graphics(image);
        BigDecimal max = regions.values().stream()
                .filter(v -> v != null)
                .max(BigDecimal::compareTo).orElse(BigDecimal.ZERO);
        List<Map.Entry<String, BigDecimal>> entries =
                new ArrayList<>(regions.entrySet());
        for (int i = 0; i < entries.size(); i++) {
            int x = 8 + (i % cols) * tileW;
            int y = 8 + (i / cols) * tileH;
            BigDecimal value = entries.get(i).getValue();
            double share = value == null || max.signum() == 0 ? 0
                    : Math.max(0, value.doubleValue() / max.doubleValue());
            g.setColor(blend(TRACK, TEAL, 0.15 + 0.85 * share));
            g.fillRoundRect(x + 3, y + 3, tileW - 6, tileH - 6, 14, 14);
            g.setColor(share > 0.55 ? Color.WHITE : INK);
            g.setFont(new Font("DejaVu Sans", Font.BOLD, 19));
            drawCentered(g, truncate(entries.get(i).getKey(), 16),
                    x + tileW / 2, y + 38);
            g.setFont(new Font("DejaVu Sans", Font.PLAIN, 18));
            drawCentered(g, value == null ? "—"
                            : ReportMath.formatNumber(value, "#,##0"),
                    x + tileW / 2, y + 66);
        }
        if (entries.isEmpty()) {
            g.setColor(INK);
            g.setFont(new Font("DejaVu Sans", Font.PLAIN, 20));
            drawCentered(g, "Chưa có dữ liệu vùng",
                    image.getWidth() / 2, image.getHeight() / 2);
        }
        g.dispose();
        return image;
    }

    /** Aggregates rows by region key for the tile map (SUM or COUNT). */
    public static Map<String, BigDecimal> aggregateByRegion(
            List<Map<String, Object>> rows, String regionField,
            String valueField, String aggregation) {
        Map<String, BigDecimal> out = new LinkedHashMap<>();
        for (Map<String, Object> row : rows == null ? List.<Map<String, Object>>of() : rows) {
            Object region = row.get(regionField);
            if (region == null) {
                continue;
            }
            String key = String.valueOf(region);
            BigDecimal add = "COUNT".equals(aggregation)
                    ? BigDecimal.ONE
                    : ReportExpressionEvaluator.decimal(row.get(valueField));
            out.merge(key, add == null ? BigDecimal.ZERO : add,
                    BigDecimal::add);
        }
        return out;
    }

    private static BufferedImage canvas(int w, int h) {
        BufferedImage image = new BufferedImage(w, h,
                BufferedImage.TYPE_INT_RGB);
        Graphics2D g = image.createGraphics();
        g.setColor(Color.WHITE);
        g.fillRect(0, 0, w, h);
        g.dispose();
        return image;
    }

    private static Graphics2D graphics(BufferedImage image) {
        Graphics2D g = image.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING,
                RenderingHints.VALUE_ANTIALIAS_ON);
        g.setColor(INK);
        return g;
    }

    private static void drawCentered(Graphics2D g, String text, int cx, int y) {
        int width = g.getFontMetrics().stringWidth(text);
        g.drawString(text, cx - width / 2, y);
    }

    private static String truncate(String text, int max) {
        if (text == null) {
            return "";
        }
        return text.length() <= max ? text : text.substring(0, max - 1) + "…";
    }

    private static Color blend(Color a, Color b, double t) {
        double k = Math.max(0, Math.min(1, t));
        return new Color(
                (int) (a.getRed() + (b.getRed() - a.getRed()) * k),
                (int) (a.getGreen() + (b.getGreen() - a.getGreen()) * k),
                (int) (a.getBlue() + (b.getBlue() - a.getBlue()) * k));
    }
}
