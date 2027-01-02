package com.example.spike.serviceregistry.execution;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Map;

import com.example.spike.serviceregistry.api.ErrorCodes;
import com.example.spike.serviceregistry.api.ServiceDefinition;
import com.example.spike.serviceregistry.api.ServiceRegistryException;

/**
 * Builds a {@code multipart/form-data} body (RFC 7578) for one
 * REST operation (Q4). The transport seam carries the body as a
 * {@link String}; raw part bytes are mapped through ISO-8859-1 so
 * every byte round-trips unchanged to the wire.
 *
 * <p>Part names and filenames are sanitized (no quote, CR, LF or
 * path separators) so input values cannot break out of the part
 * framing. The rendered body is capped: exceeding the configured
 * cap fails before any network call.
 */
public final class MultipartBodyBuilder {

    public static final long DEFAULT_MAX_TOTAL_BYTES = 10L * 1024 * 1024;
    public static final long HARD_MAX_TOTAL_BYTES = 64L * 1024 * 1024;
    public static final String ENCODING_TEXT = "TEXT";
    public static final String ENCODING_BASE64 = "BASE64";

    private static final SecureRandom RANDOM = new SecureRandom();

    private MultipartBodyBuilder() {
    }

    /** A rendered multipart body plus its Content-Type header value. */
    public record Built(String contentType, String body, long byteLength) {
    }

    public static Built build(ServiceDefinition.MultipartSpec spec,
                              TemplateRenderer renderer,
                              Map<String, Object> inputs) {
        long cap = spec.maxTotalBytes() == null
                ? DEFAULT_MAX_TOTAL_BYTES
                : Math.min(spec.maxTotalBytes(), HARD_MAX_TOTAL_BYTES);
        byte[] boundaryBytes = new byte[18];
        RANDOM.nextBytes(boundaryBytes);
        String boundary = "----sr" + HexFormat.of().formatHex(boundaryBytes);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        if (spec.parts() != null) {
            for (ServiceDefinition.MultipartPart part : spec.parts()) {
                writePart(out, boundary, part, renderer, inputs);
                if (out.size() > cap) {
                    throw tooLarge(cap);
                }
            }
        }
        writeAscii(out, "--" + boundary + "--\r\n");
        if (out.size() > cap) {
            throw tooLarge(cap);
        }
        return new Built(
                "multipart/form-data; boundary=" + boundary,
                out.toString(StandardCharsets.ISO_8859_1),
                out.size());
    }

    private static void writePart(ByteArrayOutputStream out, String boundary,
                                  ServiceDefinition.MultipartPart part,
                                  TemplateRenderer renderer,
                                  Map<String, Object> inputs) {
        String name = sanitize(part.name());
        String filename = part.filenameTemplate() == null
                ? null
                : sanitizeFilename(renderer.render(part.filenameTemplate(), inputs));
        String rendered = part.valueTemplate() == null
                ? ""
                : renderer.render(part.valueTemplate(), inputs);
        byte[] content;
        if (ENCODING_BASE64.equalsIgnoreCase(part.contentEncoding())) {
            try {
                content = Base64.getDecoder().decode(
                        rendered == null ? "" : rendered.trim());
            } catch (IllegalArgumentException e) {
                throw new ServiceRegistryException(ErrorCodes.INPUT_TYPE_INVALID,
                        400, "Multipart part '" + name
                        + "' value is not valid base64");
            }
        } else {
            content = (rendered == null ? "" : rendered)
                    .getBytes(StandardCharsets.UTF_8);
        }
        writeAscii(out, "--" + boundary + "\r\n");
        StringBuilder disposition = new StringBuilder(
                "Content-Disposition: form-data; name=\"")
                .append(name).append('"');
        if (filename != null) {
            disposition.append("; filename=\"").append(filename).append('"');
        }
        writeAscii(out, disposition.append("\r\n").toString());
        String contentType = part.contentType();
        if (contentType == null || contentType.isBlank()) {
            contentType = filename != null
                    ? "application/octet-stream"
                    : "text/plain; charset=utf-8";
        }
        writeAscii(out, "Content-Type: " + sanitizeHeaderValue(contentType)
                + "\r\n\r\n");
        out.writeBytes(content);
        writeAscii(out, "\r\n");
    }

    /** Strip framing characters from a part name. */
    static String sanitize(String value) {
        if (value == null) {
            return "";
        }
        return value.replaceAll("[\"\\r\\n]", "").trim();
    }

    /** Basename only, no framing characters; empty stays empty. */
    static String sanitizeFilename(String value) {
        if (value == null) {
            return "";
        }
        String cleaned = sanitize(value).replace('\\', '/');
        int slash = cleaned.lastIndexOf('/');
        return slash >= 0 ? cleaned.substring(slash + 1) : cleaned;
    }

    private static String sanitizeHeaderValue(String value) {
        return value.replaceAll("[\\r\\n]", "").trim();
    }

    private static void writeAscii(ByteArrayOutputStream out, String text) {
        out.writeBytes(text.getBytes(StandardCharsets.ISO_8859_1));
    }

    private static ServiceRegistryException tooLarge(long cap) {
        return new ServiceRegistryException(ErrorCodes.MULTIPART_TOO_LARGE,
                413, "Multipart body exceeds the configured cap of "
                + cap + " bytes");
    }
}
