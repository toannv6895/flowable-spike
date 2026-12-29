package com.example.spike.report.domain;

import java.awt.Image;
import java.io.InputStream;
import java.util.Base64;
import java.util.Locale;

/**
 * Image element data gate. A report image may only come from dataset
 * bytes or an inline {@code data:image/...;base64} value supplied by
 * the record/parameter. URL or file-path strings are refused with a
 * coded error and never fetched, so a template or a data row cannot
 * turn the renderer into an SSRF/file-read oracle (JasperReports
 * would happily load a String expression as URL/path).
 */
public final class ReportImageSource {

    public static final int MAX_IMAGE_BYTES = 5 * 1024 * 1024;
    /** Header-declared dimensions cap: a 875KB PNG can declare
     * 30000x30000 (900M pixels) and OOM the decoder (QA 2026-12-25). */
    public static final int MAX_IMAGE_DIMENSION = 12_000;
    public static final long MAX_IMAGE_PIXELS = 40_000_000L;

    private ReportImageSource() {
    }

    public static Object toRenderable(Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof byte[] bytes) {
            return checked(bytes, null);
        }
        if (value instanceof Image || value instanceof InputStream) {
            return value;
        }
        if (value instanceof String text) {
            String trimmed = text.trim();
            if (trimmed.isEmpty()) {
                return null;
            }
            String lower = trimmed.toLowerCase(Locale.ROOT);
            String declared = null;
            for (String mime : new String[]{"image/png", "image/jpeg", "image/gif"}) {
                if (lower.startsWith("data:" + mime + ";base64,")) {
                    declared = mime;
                    break;
                }
            }
            if (declared == null) {
                throw new IllegalArgumentException(
                        "REPORT_IMAGE_SOURCE: ảnh phải là dữ liệu nhúng "
                                + "data:image/png|jpeg|gif;base64, không nhận URL/đường dẫn");
            }
            String payload = trimmed.substring(trimmed.indexOf(',') + 1)
                    .replaceAll("\\s", "");
            byte[] bytes;
            try {
                bytes = Base64.getDecoder().decode(payload);
            } catch (IllegalArgumentException e) {
                throw new IllegalArgumentException(
                        "REPORT_IMAGE_SOURCE: dữ liệu ảnh base64 không hợp lệ", e);
            }
            return checked(bytes, declared);
        }
        throw new IllegalArgumentException(
                "REPORT_IMAGE_SOURCE: kiểu dữ liệu ảnh không hỗ trợ: "
                        + value.getClass().getSimpleName());
    }

    /**
     * FIT sizing (paired C5 F-C5-1): cover the frame keeping the
     * ratio, cropping overflow at the authored alignment. Jasper
     * has no cover scale mode, so the crop happens here on the
     * gated bytes and the compiler fills the frame with the
     * result; the crop window has exactly the frame aspect, so
     * filling it cannot distort. Same data gate as toRenderable:
     * URL/path values are refused, never fetched.
     */
    public static Object coverCropped(Object value, int frameWidth,
                                      int frameHeight, String alignH,
                                      String alignV) {
        Object renderable = toRenderable(value);
        if (renderable == null || frameWidth <= 0 || frameHeight <= 0) {
            return renderable;
        }
        if (!(renderable instanceof byte[] bytes)) {
            // Image/InputStream supplied by the platform itself:
            // no crop without decoding an unbounded stream.
            return renderable;
        }
        java.awt.image.BufferedImage image;
        try {
            image = javax.imageio.ImageIO.read(
                    new java.io.ByteArrayInputStream(bytes));
        } catch (java.io.IOException e) {
            throw new IllegalArgumentException(
                    "REPORT_IMAGE_FORMAT: không đọc được dữ liệu ảnh", e);
        }
        if (image == null) {
            throw new IllegalArgumentException(
                    "REPORT_IMAGE_FORMAT: không đọc được dữ liệu ảnh");
        }
        int w = image.getWidth();
        int h = image.getHeight();
        double frameAspect = (double) frameWidth / frameHeight;
        int cropW = w;
        int cropH = (int) Math.round(w / frameAspect);
        if (cropH > h) {
            cropH = h;
            cropW = (int) Math.round(h * frameAspect);
        }
        cropW = Math.max(1, Math.min(w, cropW));
        cropH = Math.max(1, Math.min(h, cropH));
        int x = switch (alignH == null ? "CENTER" : alignH) {
            case "LEFT" -> 0;
            case "RIGHT" -> w - cropW;
            default -> (w - cropW) / 2;
        };
        int y = switch (alignV == null ? "MIDDLE" : alignV) {
            case "TOP" -> 0;
            case "BOTTOM" -> h - cropH;
            default -> (h - cropH) / 2;
        };
        if (cropW == w && cropH == h) {
            return bytes;
        }
        java.awt.image.BufferedImage cropped =
                image.getSubimage(x, y, cropW, cropH);
        var out = new java.io.ByteArrayOutputStream();
        try {
            javax.imageio.ImageIO.write(cropped, "png", out);
        } catch (java.io.IOException e) {
            throw new IllegalArgumentException(
                    "REPORT_IMAGE_FORMAT: không cắt được ảnh theo khung", e);
        }
        return out.toByteArray();
    }

    private static byte[] checked(byte[] bytes, String declaredMime) {
        if (bytes.length == 0 || bytes.length > MAX_IMAGE_BYTES) {
            throw new IllegalArgumentException(
                    "REPORT_IMAGE_SIZE: ảnh trống hoặc vượt quá "
                            + (MAX_IMAGE_BYTES / (1024 * 1024)) + " MB");
        }
        String actual = sniff(bytes);
        if (actual == null || (declaredMime != null && !declaredMime.equals(actual))) {
            throw new IllegalArgumentException(
                    "REPORT_IMAGE_FORMAT: chỉ nhận ảnh PNG/JPEG/GIF đúng định dạng khai báo");
        }
        assertDimensions(bytes, actual);
        return bytes.clone();
    }

    /** Reads only the image header; never decodes pixel data. */
    private static void assertDimensions(byte[] bytes, String mime) {
        var readers = javax.imageio.ImageIO
                .getImageReadersByMIMEType(mime);
        if (!readers.hasNext()) {
            throw new IllegalArgumentException(
                    "REPORT_IMAGE_FORMAT: không đọc được đầu ảnh");
        }
        var reader = readers.next();
        try (var input = new javax.imageio.stream
                .MemoryCacheImageInputStream(
                        new java.io.ByteArrayInputStream(bytes))) {
            reader.setInput(input);
            int width = reader.getWidth(0);
            int height = reader.getHeight(0);
            if (width <= 0 || height <= 0
                    || width > MAX_IMAGE_DIMENSION
                    || height > MAX_IMAGE_DIMENSION
                    || (long) width * height > MAX_IMAGE_PIXELS) {
                throw new IllegalArgumentException(
                        "REPORT_IMAGE_SIZE: kích thước ảnh vượt giới hạn "
                                + MAX_IMAGE_DIMENSION + "px / "
                                + (MAX_IMAGE_PIXELS / 1_000_000)
                                + " megapixel");
            }
        } catch (java.io.IOException e) {
            throw new IllegalArgumentException(
                    "REPORT_IMAGE_FORMAT: đầu ảnh không hợp lệ", e);
        } finally {
            reader.dispose();
        }
    }

    private static String sniff(byte[] b) {
        if (b.length >= 8
                && (b[0] & 0xFF) == 0x89 && b[1] == 'P' && b[2] == 'N' && b[3] == 'G') {
            return "image/png";
        }
        if (b.length >= 3
                && (b[0] & 0xFF) == 0xFF && (b[1] & 0xFF) == 0xD8 && (b[2] & 0xFF) == 0xFF) {
            return "image/jpeg";
        }
        if (b.length >= 6 && b[0] == 'G' && b[1] == 'I' && b[2] == 'F') {
            return "image/gif";
        }
        return null;
    }
}
