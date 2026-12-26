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
 *
 * <p>Slice A (2026-12-26): the print font is a Jasper font set
 * (DejaVu Sans + Noto Emoji). DejaVu has no flag/ZWJ/skin-tone/
 * newer-emoji glyphs, so AWT would measure those clusters as
 * .notdef boxes and misjudge wrap. Emoji grapheme clusters
 * (ZWJ sequences, regional-indicator flag pairs, skin-tone and
 * variation-selector modifiers, keycaps) and any codepoint
 * DejaVu cannot display measure as one em, the advance Noto
 * Emoji prints them at.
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
            double widthPt = clusterWidthPt(text, metrics)
                    * sizePt / MEASURE_PT;
            double mm = widthPt * PT_MM;
            return REAL_FONT ? mm : mm * 1.05;
        });
    }

    /**
     * Width at {@link #MEASURE_PT} summing grapheme clusters:
     * ordinary text measures through AWT as before; an emoji
     * cluster or a codepoint the print font cannot display
     * counts one em instead of a .notdef estimate.
     */
    private static double clusterWidthPt(String text,
                                         FontMetrics metrics) {
        double width = 0;
        int runStart = 0;
        int i = 0;
        while (i < text.length()) {
            int start = i;
            int cp = text.codePointAt(i);
            i += Character.charCount(cp);
            boolean emojiCluster = isRegionalIndicator(cp);
            if (emojiCluster && i < text.length()
                    && isRegionalIndicator(text.codePointAt(i))) {
                i += Character.charCount(text.codePointAt(i));
            }
            // Modifiers and ZWJ-joined bases belong to the same
            // printed glyph: skin tone, variation selectors,
            // keycap enclosing mark, tag characters.
            while (i < text.length()) {
                int next = text.codePointAt(i);
                if (isEmojiModifier(next)) {
                    emojiCluster = true;
                    i += Character.charCount(next);
                } else if (next == 0x200D && i + 1 < text.length()) {
                    emojiCluster = true;
                    i += 1;
                    int joined = text.codePointAt(i);
                    i += Character.charCount(joined);
                } else {
                    break;
                }
            }
            String cluster = text.substring(start, i);
            if (emojiCluster
                    || metrics.getFont().canDisplayUpTo(cluster)
                            != -1) {
                // Flush the ordinary run whole so kerning and
                // Arabic/Hebrew shaping measure as printed, then
                // count the emoji/missing glyph as one em.
                if (start > runStart) {
                    width += metrics.stringWidth(
                            text.substring(runStart, start));
                }
                width += MEASURE_PT;
                runStart = i;
            }
        }
        if (runStart < text.length()) {
            width += metrics.stringWidth(text.substring(runStart));
        }
        return width;
    }

    private static boolean isRegionalIndicator(int cp) {
        return cp >= 0x1F1E6 && cp <= 0x1F1FF;
    }

    private static boolean isEmojiModifier(int cp) {
        return (cp >= 0x1F3FB && cp <= 0x1F3FF)
                || cp == 0xFE0E || cp == 0xFE0F || cp == 0x20E3
                || (cp >= 0xE0020 && cp <= 0xE007F);
    }

    public static boolean realFontAvailable() {
        return REAL_FONT;
    }
}
