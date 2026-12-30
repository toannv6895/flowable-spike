package com.example.spike.report.domain;

import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.AffineTransform;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Base64;
import java.util.Locale;
import java.util.Set;

import javax.imageio.ImageIO;

import net.sf.jasperreports.engine.DefaultJasperReportsContext;
import net.sf.jasperreports.engine.fonts.FontUtil;

/**
 * Arbitrary-angle element rotation rasteriser (MISSING lane D,
 * 2026-12-29). JasperReports native text/image rotation is the
 * closed RotationEnum {NONE, LEFT, RIGHT, UPSIDE_DOWN}
 * (0/270/90/180 degrees, clockwise-positive in our authored
 * model), so 90/270 lower natively in JasperDesignCompiler and
 * only -45 degrees needs this supplement: the authored frame is
 * rasterised at 3x with the text/image rotated about the frame
 * centre, exactly like the canvas/Pageless CSS transform.
 *
 * <p>Called only from compiler-generated expressions (never from
 * authored input): the class is on the ReportJasperContext
 * whitelist beside ReportMath. It renders values it is handed;
 * masked/tainted elements never reach it (the compiler prints
 * *** first). Text is drawn, never interpreted as markup/code.
 */
public final class ReportRotatedText {

    /** Authored rotation values (degrees, clockwise positive). */
    public static final Set<Integer> ALLOWED_DEGREES =
            Set.of(0, 90, 270, -45);

    /** Element types that may carry rotationDeg. */
    public static final Set<String> ROTATABLE_TYPES = Set.of(
            "TEXT", "FIELD", "RICH_TEXT", "DATE_TIME", "HYPERLINK",
            "SIGNATURE", "IMAGE", "SHAPE", "LINE", "CHECKBOX",
            "PAGE_NUMBER");

    private static final int SCALE = 3;
    private static final int MAX_FRAME_PT = 2000;

    private ReportRotatedText() {
    }

    public static boolean isAllowed(Object value) {
        return value instanceof Number n
                && n.doubleValue() == n.intValue()
                && ALLOWED_DEGREES.contains(n.intValue());
    }

    public static int degreesOf(Object value) {
        return value instanceof Number n ? n.intValue() : 0;
    }

    /**
     * Width (pt) of the axis-aligned bounding box of a
     * {@code widthPt x heightPt} frame rotated by
     * {@code degrees} about its centre. The raster canvas and
     * the emitted image element both use this box: rasterising
     * into the unrotated frame clipped whatever the rotation
     * carried outside it (QA đội D F-ROT45-CLIP: left-anchored
     * -45 text printed as only its tail), while the designer
     * canvas rotates the box with visible overflow.
     */
    public static int boundsWidthPt(int widthPt, int heightPt,
            int degrees) {
        double rad = Math.toRadians(degrees);
        return Math.max(1, (int) Math.ceil(
                Math.abs(clampFrame(widthPt) * Math.cos(rad))
                        + Math.abs(clampFrame(heightPt)
                                * Math.sin(rad))));
    }

    /** Height (pt) of the rotated bounding box; see above. */
    public static int boundsHeightPt(int widthPt, int heightPt,
            int degrees) {
        double rad = Math.toRadians(degrees);
        return Math.max(1, (int) Math.ceil(
                Math.abs(clampFrame(widthPt) * Math.sin(rad))
                        + Math.abs(clampFrame(heightPt)
                                * Math.cos(rad))));
    }

    /**
     * Graphics for one rotated raster: canvas is the rotated
     * bounding box, origin translated so callers draw in
     * unrotated frame coordinates and rotate about the frame
     * centre exactly like the canvas CSS transform.
     */
    private static Graphics2D rotatedGraphics(
            BufferedImage image, int widthPt, int heightPt,
            int degrees) {
        Graphics2D g = image.createGraphics();
        int w = clampFrame(widthPt) * SCALE;
        int h = clampFrame(heightPt) * SCALE;
        g.translate((image.getWidth() - w) / 2.0,
                (image.getHeight() - h) / 2.0);
        g.rotate(Math.toRadians(degrees), w / 2.0, h / 2.0);
        return g;
    }

    private static BufferedImage boundsImage(int widthPt,
            int heightPt, int degrees) {
        return new BufferedImage(
                boundsWidthPt(widthPt, heightPt, degrees) * SCALE,
                boundsHeightPt(widthPt, heightPt, degrees) * SCALE,
                BufferedImage.TYPE_INT_ARGB);
    }

    /**
     * Rasterise one text value rotated by {@code degrees} inside
     * a {@code widthPt x heightPt} frame. Returns PNG bytes, or
     * null for a blank value (blankWhenNull semantics).
     */
    public static byte[] renderText(Object value, String format,
            int degrees, int widthPt, int heightPt,
            String fontFamily, float fontSizePt, boolean bold,
            boolean italic, String colorHex, String align) {
        String text = formatValue(value, format);
        if (text == null || text.isBlank()) {
            return null;
        }
        int w = clampFrame(widthPt) * SCALE;
        int h = clampFrame(heightPt) * SCALE;
        BufferedImage image = boundsImage(widthPt, heightPt,
                degrees);
        Graphics2D g = rotatedGraphics(image, widthPt, heightPt,
                degrees);
        try {
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING,
                    RenderingHints.VALUE_ANTIALIAS_ON);
            g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING,
                    RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            Font font = awtFont(fontFamily, bold, italic,
                    Math.max(6f, fontSizePt) * SCALE);
            g.setFont(font);
            g.setColor(parseColor(colorHex));
            AffineTransform original = g.getTransform();
            var metrics = g.getFontMetrics();
            String[] lines = text.split("\n", -1);
            int lineHeight = metrics.getHeight();
            int blockHeight = lineHeight * lines.length;
            int y = (h - blockHeight) / 2 + metrics.getAscent();
            for (String line : lines) {
                int textWidth = metrics.stringWidth(line);
                int x = switch (align == null ? "LEFT" : align) {
                    case "CENTER" -> (w - textWidth) / 2;
                    case "RIGHT" -> w - textWidth;
                    default -> 0;
                };
                g.drawString(line, x, y);
                y += lineHeight;
            }
            g.setTransform(original);
        } finally {
            g.dispose();
        }
        return png(image);
    }

    /**
     * Rotate an image value (byte[] or data URI, the two shapes
     * ReportImageSource admits) by {@code degrees} inside the
     * authored frame. Undecodable input yields null, matching
     * the image on-error blank path instead of failing the fill.
     */
    public static byte[] rotateImage(Object value, int degrees,
            int widthPt, int heightPt) {
        BufferedImage source = decode(value);
        if (source == null) {
            return null;
        }
        int w = clampFrame(widthPt) * SCALE;
        int h = clampFrame(heightPt) * SCALE;
        BufferedImage image = boundsImage(widthPt, heightPt,
                degrees);
        Graphics2D g = rotatedGraphics(image, widthPt, heightPt,
                degrees);
        try {
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION,
                    RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            // Fit-proportional inside the unrotated frame, then
            // the rotation carries it about the centre.
            double scale = Math.min(
                    (double) w / source.getWidth(),
                    (double) h / source.getHeight());
            int dw = Math.max(1, (int) Math.round(
                    source.getWidth() * scale));
            int dh = Math.max(1, (int) Math.round(
                    source.getHeight() * scale));
            g.drawImage(source, (w - dw) / 2, (h - dh) / 2,
                    dw, dh, null);
        } finally {
            g.dispose();
        }
        return png(image);
    }

    /** Rasterise a shape/line frame rotated by {@code degrees}
     *  (graphic elements have no native JasperReports rotation). */
    public static byte[] renderShape(String kind, int degrees,
            int widthPt, int heightPt, String colorHex) {
        int w = clampFrame(widthPt) * SCALE;
        int h = clampFrame(heightPt) * SCALE;
        BufferedImage image = boundsImage(widthPt, heightPt,
                degrees);
        Graphics2D g = rotatedGraphics(image, widthPt, heightPt,
                degrees);
        try {
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING,
                    RenderingHints.VALUE_ANTIALIAS_ON);
            g.setColor(parseColor(colorHex));
            switch (kind == null ? "RECTANGLE" : kind) {
                case "ELLIPSE" -> g.fillOval(0, 0, w, h);
                case "LINE" -> {
                    g.setStroke(new java.awt.BasicStroke(SCALE));
                    g.drawLine(0, h / 2, w, h / 2);
                }
                case "ROUNDED_RECTANGLE" -> g.fillRoundRect(
                        0, 0, w, h, 6 * SCALE, 6 * SCALE);
                default -> g.fillRect(0, 0, w, h);
            }
        } finally {
            g.dispose();
        }
        return png(image);
    }

    /** Format like the text field would (number/date patterns
     *  from the validator allowlist); anything else is plain. */
    static String formatValue(Object value, String format) {
        if (value == null) {
            return null;
        }
        if (format != null && !format.isBlank()) {
            try {
                if (value instanceof Number number) {
                    DecimalFormatSymbols symbols =
                            new DecimalFormatSymbols(
                                    Locale.forLanguageTag("vi-VN"));
                    DecimalFormat decimalFormat =
                            new DecimalFormat(format, symbols);
                    decimalFormat.setRoundingMode(
                            java.math.RoundingMode.HALF_UP);
                    return decimalFormat.format(
                            number instanceof BigDecimal bd
                                    ? bd : number.doubleValue());
                }
                if (value instanceof LocalDate date) {
                    return date.format(
                            DateTimeFormatter.ofPattern(format));
                }
                if (value instanceof LocalDateTime dateTime) {
                    return dateTime.format(
                            DateTimeFormatter.ofPattern(format));
                }
            } catch (IllegalArgumentException badPattern) {
                // Validator allowlists patterns; a bad one here
                // degrades to plain text, never a fill failure.
            }
        }
        return String.valueOf(value);
    }

    private static Font awtFont(String family, boolean bold,
            boolean italic, float size) {
        int style = (bold ? Font.BOLD : 0)
                | (italic ? Font.ITALIC : 0);
        try {
            Font font = FontUtil.getInstance(
                    DefaultJasperReportsContext.getInstance())
                    .getAwtFontFromBundles(
                            ReportFonts.exportFamily(family), style,
                            size, Locale.ROOT, true);
            if (font != null) {
                return font;
            }
        } catch (RuntimeException ignored) {
            // Tenant families register per-render context; the
            // raster path falls back to the bundled family with
            // full Vietnamese coverage instead of tofu.
        }
        return new Font(Font.SANS_SERIF, style, Math.round(size));
    }

    private static Color parseColor(String hex) {
        if (hex != null && hex.matches("#[0-9A-Fa-f]{6}")) {
            return Color.decode(hex);
        }
        return Color.BLACK;
    }

    private static BufferedImage decode(Object value) {
        try {
            byte[] bytes = null;
            if (value instanceof byte[] raw) {
                bytes = raw;
            } else if (value instanceof String text
                    && text.startsWith("data:")) {
                int comma = text.indexOf(',');
                if (comma > 0) {
                    bytes = Base64.getDecoder().decode(
                            text.substring(comma + 1));
                }
            }
            if (bytes == null || bytes.length == 0
                    || bytes.length > 8 * 1024 * 1024) {
                return null;
            }
            return ImageIO.read(new ByteArrayInputStream(bytes));
        } catch (Exception undecodable) {
            return null;
        }
    }

    private static int clampFrame(int pt) {
        return Math.max(1, Math.min(MAX_FRAME_PT, pt));
    }

    private static byte[] png(BufferedImage image) {
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            ImageIO.write(image, "png", out);
            return out.toByteArray();
        } catch (Exception e) {
            return null;
        }
    }
}
