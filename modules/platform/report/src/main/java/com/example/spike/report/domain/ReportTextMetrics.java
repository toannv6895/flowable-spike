package com.example.spike.report.domain;

import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Real text measurement for the print font. The Jasper compiler
 * embeds DejaVu Sans (jasperreports-fonts); measuring with AWT
 * FontMetrics of that same family replaces the flat mm-per-character
 * estimate that misjudged wrapped headers ("Số lượng" at 18mm was
 * estimated one line, printed two, and overflowed its band).
 *
 * <p>Measurement happens at 100pt and scales linearly, so results
 * are deterministic for a given font and independent of screen DPI.
 * If DejaVu Sans is unavailable on the host, AWT substitutes a
 * sans-serif face; a small safety factor then keeps estimates on
 * the wide side (wrap earlier, never overflow the band).
 */
public final class ReportTextMetrics {

    public static final String FONT_FAMILY = "DejaVu Sans";
    private static final double PT_MM = 25.4 / 72.0;
    private static final int MEASURE_PT = 100;
    private static final Map<String, Double> CACHE =
            new ConcurrentHashMap<>();
    private static final FontMetrics BOLD = metrics(Font.BOLD);
    private static final FontMetrics PLAIN = metrics(Font.PLAIN);
    private static final boolean REAL_FONT =
            BOLD.getFont().getFamily().contains("DejaVu");

    private ReportTextMetrics() {
    }

    private static FontMetrics metrics(int style) {
        BufferedImage image = new BufferedImage(1, 1,
                BufferedImage.TYPE_INT_ARGB);
        Graphics2D graphics = image.createGraphics();
        try {
            return graphics.getFontMetrics(
                    new Font(FONT_FAMILY, style, MEASURE_PT));
        } finally {
            graphics.dispose();
        }
    }

    /** Width of {@code text} in mm at {@code sizePt}. */
    public static double widthMm(String text, boolean bold,
                                 double sizePt) {
        if (text == null || text.isEmpty()) {
            return 0;
        }
        String key = (bold ? "b" : "r") + sizePt + ":" + text;
        return CACHE.computeIfAbsent(key, ignored -> {
            FontMetrics metrics = bold ? BOLD : PLAIN;
            double widthPt = metrics.stringWidth(text)
                    * sizePt / MEASURE_PT;
            double mm = widthPt * PT_MM;
            return REAL_FONT ? mm : mm * 1.05;
        });
    }

    public static boolean realFontAvailable() {
        return REAL_FONT;
    }
}
