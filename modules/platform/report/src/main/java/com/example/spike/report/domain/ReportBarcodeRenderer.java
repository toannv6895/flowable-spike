package com.example.spike.report.domain;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.EncodeHintType;
import com.google.zxing.MultiFormatWriter;
import com.google.zxing.WriterException;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel;

import java.awt.Color;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.math.BigDecimal;
import java.util.EnumMap;
import java.util.Map;

/**
 * Barcode/QR rendering adopted from ZXing core 3.5.3 (Apache-2.0):
 * one maintained library covers CODE128, EAN13 and QR, so no
 * hand-rolled symbology encoding lives in this module. Called from
 * generated Jasper expressions; the value comes from the dataset,
 * never from template Java code.
 */
public final class ReportBarcodeRenderer {

    public static final int MAX_VALUE_LENGTH = 2000;

    private ReportBarcodeRenderer() {
    }

    /**
     * Renders {@code value} as a barcode image, or {@code null} for a
     * null/blank value (blank cell, same convention as other fields).
     * Invalid data for the symbology fails explicitly with a coded
     * message instead of printing a wrong code.
     */
    public static BufferedImage render(Object value, String symbology,
                                       boolean showText) {
        return render(value, symbology, showText, "M",
                showText ? "BELOW" : "NONE");
    }

    /** J-01/J-05b round9: QR error-correction level (ZXing
     *  ErrorCorrectionLevel L/M/Q/H) and caption position
     *  (BELOW/ABOVE/NONE); unknown values fail closed. */
    public static BufferedImage render(Object value, String symbology,
                                       boolean showText,
                                       String errorLevel,
                                       String captionPosition) {
        if (value == null) {
            return null;
        }
        // Check magnitude before toPlainString: 1E+200000000 would
        // materialise the digits only to fail the length cap.
        if (value instanceof BigDecimal decimal
                && (decimal.precision() > MAX_VALUE_LENGTH
                        || Math.abs((long) decimal.scale())
                                > MAX_VALUE_LENGTH)) {
            throw new IllegalArgumentException(
                    "REPORT_BARCODE_VALUE: giá trị mã vạch quá dài");
        }
        String text = value instanceof BigDecimal decimal
                ? decimal.stripTrailingZeros().toPlainString()
                : String.valueOf(value).trim();
        if (text.isEmpty()) {
            return null;
        }
        if (text.length() > MAX_VALUE_LENGTH) {
            throw new IllegalArgumentException(
                    "REPORT_BARCODE_VALUE: giá trị mã vạch quá dài");
        }
        String kind = symbology == null ? "CODE128" : symbology;
        String caption = captionPosition == null
                ? (showText ? "BELOW" : "NONE") : captionPosition;
        if (!caption.equals("BELOW") && !caption.equals("ABOVE")
                && !caption.equals("NONE")) {
            throw new IllegalArgumentException(
                    "REPORT_BARCODE_CAPTION: vị trí chữ kèm mã không hỗ trợ: "
                            + caption);
        }
        ErrorCorrectionLevel level = switch (
                errorLevel == null ? "M" : errorLevel) {
            case "L" -> ErrorCorrectionLevel.L;
            case "M" -> ErrorCorrectionLevel.M;
            case "Q" -> ErrorCorrectionLevel.Q;
            case "H" -> ErrorCorrectionLevel.H;
            default -> throw new IllegalArgumentException(
                    "REPORT_BARCODE_ERROR_LEVEL: mức sửa lỗi QR không hỗ trợ: "
                            + errorLevel);
        };
        return switch (kind) {
            case "CODE128" -> encode(text, BarcodeFormat.CODE_128, 800, 220, caption, level, text);
            case "EAN13" -> {
                String ean = normaliseEan13(text);
                yield encode(ean, BarcodeFormat.EAN_13, 660, 240, caption, level, ean);
            }
            case "QR" -> encode(text, BarcodeFormat.QR_CODE, 640, 640, caption, level, text);
            default -> throw new IllegalArgumentException(
                    "REPORT_BARCODE_SYMBOLOGY: loại mã không hỗ trợ: " + kind);
        };
    }

    /** Accepts 12 digits (check digit computed) or 13 (verified). */
    static String normaliseEan13(String text) {
        if (!text.matches("\\d{12,13}")) {
            throw new IllegalArgumentException(
                    "REPORT_BARCODE_EAN13: EAN13 phải gồm 12 hoặc 13 chữ số");
        }
        int sum = 0;
        for (int i = 0; i < 12; i++) {
            int digit = text.charAt(i) - '0';
            sum += (i % 2 == 0) ? digit : digit * 3;
        }
        int check = (10 - (sum % 10)) % 10;
        if (text.length() == 13 && text.charAt(12) - '0' != check) {
            throw new IllegalArgumentException(
                    "REPORT_BARCODE_EAN13: số kiểm tra EAN13 không đúng");
        }
        return text.substring(0, 12) + check;
    }

    private static BufferedImage encode(String text, BarcodeFormat format,
                                        int width, int height,
                                        String caption,
                                        ErrorCorrectionLevel level,
                                        String label) {
        Map<EncodeHintType, Object> hints = new EnumMap<>(EncodeHintType.class);
        hints.put(EncodeHintType.CHARACTER_SET, "UTF-8");
        hints.put(EncodeHintType.MARGIN, format == BarcodeFormat.QR_CODE ? 2 : 10);
        if (format == BarcodeFormat.QR_CODE) {
            hints.put(EncodeHintType.ERROR_CORRECTION, level);
        }
        boolean showText = !"NONE".equals(caption);
        int labelHeight = showText ? 44 : 0;
        int matrixTop = "ABOVE".equals(caption) ? labelHeight : 0;
        BitMatrix matrix;
        try {
            matrix = new MultiFormatWriter().encode(
                    text, format, width, height - labelHeight, hints);
        } catch (WriterException | IllegalArgumentException e) {
            throw new IllegalArgumentException(
                    "REPORT_BARCODE_VALUE: không mã hoá được giá trị cho "
                            + format + ": " + e.getMessage(), e);
        }
        BufferedImage image = new BufferedImage(
                width, height, BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = image.createGraphics();
        try {
            graphics.setColor(Color.WHITE);
            graphics.fillRect(0, 0, width, height);
            graphics.setColor(Color.BLACK);
            for (int y = 0; y < matrix.getHeight(); y++) {
                for (int x = 0; x < matrix.getWidth(); x++) {
                    if (matrix.get(x, y)) {
                        graphics.fillRect(x, y + matrixTop, 1, 1);
                    }
                }
            }
            if (showText) {
                graphics.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING,
                        RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
                graphics.setFont(new Font("DejaVu Sans", Font.PLAIN, 30));
                FontMetrics metrics = graphics.getFontMetrics();
                String shown = label.length() > 48
                        ? label.substring(0, 48) + "…" : label;
                int labelWidth = metrics.stringWidth(shown);
                graphics.drawString(shown, Math.max(0, (width - labelWidth) / 2),
                        "ABOVE".equals(caption) ? 34 : height - 10);
            }
        } finally {
            graphics.dispose();
        }
        return image;
    }
}
