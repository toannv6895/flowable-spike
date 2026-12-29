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
import java.util.Locale;
import java.util.Map;

/**
 * Barcode/QR rendering adopted from ZXing core 3.5.3 (Apache-2.0):
 * one maintained library covers CODE128, CODE39, EAN13, EAN8,
 * UPC-A, UPC-E, ITF (Interleaved 2 of 5), DataMatrix and QR, so no
 * hand-rolled symbology encoding lives in this module.
 * Adopt-vs-build (2026-12-29): Barcode4J 2.1 (Apache-2.0, via the
 * jasperreports-barcode4j component) covers the same symbologies
 * but the encoder has been dormant since 2012 and would add a
 * second barcode stack beside the ZXing already pinned for QR;
 * ZXing encodes AND decodes, which the decode oracle test uses.
 * Only check-digit completion/verification and integer module
 * scaling are local adapter code. Called from generated Jasper
 * expressions; the value comes from the dataset, never from
 * template Java code.
 */
public final class ReportBarcodeRenderer {

    public static final int MAX_VALUE_LENGTH = 2000;

    /** CODE39 alphabet (start/stop '*' is added by the encoder). */
    private static final String CODE39_CHARS =
            "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ-. $/+%";

    private ReportBarcodeRenderer() {
    }

    /**
     * Renders {@code value} as a barcode image, or {@code null} for a
     * null/blank value (blank cell, same convention as other fields).
     * Invalid data for the symbology fails explicitly with a coded
     * message instead of printing a wrong code. Digit symbologies
     * accept the payload without the check digit (computed here) or
     * with it (verified); the printed label always shows the full
     * code a scanner will read back.
     */
    public static BufferedImage render(Object value, String symbology,
                                       boolean showText) {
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
        return switch (kind) {
            case "CODE128" -> encode(text, BarcodeFormat.CODE_128, 800, 220, showText, text);
            case "CODE39" -> {
                // CODE39 has no lowercase: ZXing would encode it as
                // extended (+A) pairs a scanner reads back verbatim,
                // so normalise up front and label what will scan.
                String code = text.toUpperCase(Locale.ROOT);
                if (code.length() > 80 || code.chars()
                        .anyMatch(c -> CODE39_CHARS.indexOf(c) < 0)) {
                    throw new IllegalArgumentException(
                            "REPORT_BARCODE_CODE39: CODE39 chỉ gồm chữ hoa, "
                                    + "số và - . $ / + % (tối đa 80 ký tự)");
                }
                yield encode(code, BarcodeFormat.CODE_39, 800, 220, showText, code);
            }
            case "EAN13" -> {
                String ean = normaliseEan13(text);
                yield encode(ean, BarcodeFormat.EAN_13, 660, 240, showText, ean);
            }
            case "EAN8" -> {
                String ean = normaliseDigits(text, "EAN8", 7, 3);
                yield encode(ean, BarcodeFormat.EAN_8, 520, 240, showText, ean);
            }
            case "UPCA" -> {
                String upc = normaliseDigits(text, "UPCA", 11, 3);
                yield encode(upc, BarcodeFormat.UPC_A, 660, 240, showText, upc);
            }
            case "UPCE" -> {
                String upc = normaliseUpcE(text);
                yield encode(upc, BarcodeFormat.UPC_E, 520, 240, showText, upc);
            }
            case "ITF" -> {
                if (!text.matches("\\d{2,80}") || text.length() % 2 != 0) {
                    throw new IllegalArgumentException(
                            "REPORT_BARCODE_ITF: ITF phải gồm số chữ số chẵn "
                                    + "(2-80), ví dụ ITF-14 gồm 14 chữ số");
                }
                yield encode(text, BarcodeFormat.ITF, 800, 220, showText, text);
            }
            case "DATAMATRIX" -> {
                // ZXing DataMatrix is ISO-8859-1 only (no ECI/UTF-8):
                // Vietnamese text must use QR, fail closed here
                // instead of printing a code that scans as mojibake.
                if (text.chars().anyMatch(c -> c > 0xFF)) {
                    throw new IllegalArgumentException(
                            "REPORT_BARCODE_DATAMATRIX: DataMatrix chỉ mã hoá "
                                    + "ký tự Latin-1; chữ tiếng Việt dùng QR");
                }
                yield encode(text, BarcodeFormat.DATA_MATRIX, 640, 640, showText, text);
            }
            case "QR" -> encode(text, BarcodeFormat.QR_CODE, 640, 640, showText, text);
            default -> throw new IllegalArgumentException(
                    "REPORT_BARCODE_SYMBOLOGY: loại mã không hỗ trợ: " + kind);
        };
    }

    /** Accepts 12 digits (check digit computed) or 13 (verified). */
    static String normaliseEan13(String text) {
        return normaliseDigits(text, "EAN13", 12, 1);
    }

    /**
     * GS1 check digit: {@code payloadDigits} digits without the
     * check digit (computed) or one more with it (verified).
     * {@code firstWeight} is the weight of the first payload digit
     * (EAN13: 1, EAN8/UPC-A: 3), alternating 1/3 after that.
     */
    static String normaliseDigits(String text, String kind,
                                  int payloadDigits, int firstWeight) {
        if (!text.matches("\\d{" + payloadDigits + "," + (payloadDigits + 1) + "}")) {
            throw new IllegalArgumentException(
                    "REPORT_BARCODE_" + kind + ": " + kind + " phải gồm "
                            + payloadDigits + " hoặc " + (payloadDigits + 1)
                            + " chữ số");
        }
        int sum = 0;
        for (int i = 0; i < payloadDigits; i++) {
            int digit = text.charAt(i) - '0';
            int weight = i % 2 == 0 ? firstWeight : 4 - firstWeight;
            sum += digit * weight;
        }
        int check = (10 - (sum % 10)) % 10;
        if (text.length() == payloadDigits + 1
                && text.charAt(payloadDigits) - '0' != check) {
            throw new IllegalArgumentException(
                    "REPORT_BARCODE_" + kind + ": số kiểm tra " + kind
                            + " không đúng");
        }
        return text.substring(0, payloadDigits) + check;
    }

    /**
     * UPC-E: number system (0/1) + 6 digits, check digit computed
     * (7 digits in) or verified (8 digits in) via the UPC-A
     * expansion the symbology is defined by.
     */
    static String normaliseUpcE(String text) {
        if (!text.matches("[01]\\d{6,7}")) {
            throw new IllegalArgumentException(
                    "REPORT_BARCODE_UPCE: UPC-E phải gồm 7 hoặc 8 chữ số, "
                            + "bắt đầu bằng 0 hoặc 1");
        }
        String ns = text.substring(0, 1);
        String body = text.substring(1, 7);
        char last = body.charAt(5);
        String expanded = switch (last) {
            case '0', '1', '2' -> ns + body.substring(0, 2) + last
                    + "0000" + body.substring(2, 5);
            case '3' -> ns + body.substring(0, 3) + "00000"
                    + body.substring(3, 5);
            case '4' -> ns + body.substring(0, 4) + "00000" + body.charAt(4);
            default -> ns + body.substring(0, 5) + "0000" + last;
        };
        String upcA = normaliseDigits(expanded, "UPCE", 11, 3);
        int check = upcA.charAt(11) - '0';
        if (text.length() == 8 && text.charAt(7) - '0' != check) {
            throw new IllegalArgumentException(
                    "REPORT_BARCODE_UPCE: số kiểm tra UPC-E không đúng");
        }
        return text.substring(0, 7) + check;
    }

    private static BufferedImage encode(String text, BarcodeFormat format,
                                        int width, int height,
                                        boolean showText, String label) {
        Map<EncodeHintType, Object> hints = new EnumMap<>(EncodeHintType.class);
        hints.put(EncodeHintType.CHARACTER_SET, "UTF-8");
        // Natural module matrix, scaled by an integer factor below:
        // asking ZXing for the exact pixel size stretches modules
        // non-uniformly and UPC-E/DataMatrix then fail to scan
        // (probe 2026-12-29); integer scaling keeps every module
        // the same size, which is what a scanner expects.
        hints.put(EncodeHintType.MARGIN, 0);
        if (format == BarcodeFormat.QR_CODE) {
            hints.put(EncodeHintType.ERROR_CORRECTION, ErrorCorrectionLevel.M);
        }
        int labelHeight = showText ? 44 : 0;
        BitMatrix matrix;
        try {
            matrix = new MultiFormatWriter().encode(text, format, 0, 0, hints);
        } catch (WriterException | IllegalArgumentException e) {
            throw new IllegalArgumentException(
                    "REPORT_BARCODE_VALUE: không mã hoá được giá trị cho "
                            + format + ": " + e.getMessage(), e);
        }
        boolean square = format == BarcodeFormat.QR_CODE
                || format == BarcodeFormat.DATA_MATRIX;
        int quietModules = square ? 2 : 10;
        int availWidth = width;
        int availHeight = height - labelHeight;
        int scaleX = Math.max(1, availWidth
                / (matrix.getWidth() + quietModules * 2));
        int scale = square
                ? Math.min(scaleX, Math.max(1, availHeight
                        / (matrix.getHeight() + quietModules * 2)))
                : scaleX;
        int drawnWidth = matrix.getWidth() * scale;
        int offsetX = (width - drawnWidth) / 2;
        int drawnHeight = square ? matrix.getHeight() * scale : availHeight;
        int offsetY = square ? (availHeight - drawnHeight) / 2 : 0;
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
                        graphics.fillRect(offsetX + x * scale,
                                square ? offsetY + y * scale : 0,
                                scale, square ? scale : availHeight);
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
                        height - 10);
            }
        } finally {
            graphics.dispose();
        }
        return image;
    }
}
