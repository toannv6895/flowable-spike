package com.example.spike.report.domain;

import java.awt.image.BufferedImage;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.MultiFormatWriter;
import com.google.zxing.common.BitMatrix;

/**
 * Barcode/QR rasteriser adopted from ZXing (Apache-2.0) instead of a
 * hand-written encoder. Called from Jasper image expressions with a
 * value that already passed dataset tenant/RBAC/field masking.
 */
public final class BarcodeImages {

    private BarcodeImages() {
    }

    public static BufferedImage render(Object value, String kind) {
        if (value == null || String.valueOf(value).isBlank()) {
            return null;
        }
        BarcodeFormat format = "QR".equals(kind)
                ? BarcodeFormat.QR_CODE : BarcodeFormat.CODE_128;
        int width = format == BarcodeFormat.QR_CODE ? 240 : 360;
        int height = format == BarcodeFormat.QR_CODE ? 240 : 90;
        try {
            BitMatrix matrix = new MultiFormatWriter().encode(
                    String.valueOf(value), format, width, height);
            BufferedImage image = new BufferedImage(
                    width, height, BufferedImage.TYPE_INT_RGB);
            for (int y = 0; y < height; y++) {
                for (int x = 0; x < width; x++) {
                    image.setRGB(x, y,
                            matrix.get(x, y) ? 0x000000 : 0xFFFFFF);
                }
            }
            return image;
        } catch (Exception e) {
            return null;
        }
    }
}
