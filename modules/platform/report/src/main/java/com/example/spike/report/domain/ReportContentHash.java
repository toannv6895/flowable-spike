package com.example.spike.report.domain;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Content hash of a report definition: SHA-256 over a canonical
 * JSON rendering (object keys sorted, list order preserved,
 * numbers normalised through {@link BigDecimal}, strings escaped
 * deterministically). The {@code contentHash} member itself is
 * excluded so a definition can carry its own hash. Two definitions
 * that differ only in key order or numeric spelling
 * ({@code 1} vs {@code 1.0}) hash identically; any content change
 * changes the hash. This is the identity audit rows and published
 * versions bind to — a client cannot rename a definition to reuse
 * another report's audit trail or ACL.
 *
 * <p>Adopt-vs-build: RFC 8785 (JCS) canonicalisation libraries
 * exist, but the definition is already a plain map tree at this
 * boundary and the subset above is small, deterministic and
 * covered by tests; adding a dependency for it was not justified.
 * If definitions ever need cross-system hash verification, switch
 * to RFC 8785 and version the hash prefix.
 */
public final class ReportContentHash {

    public static final String PREFIX = "sha256:";

    private ReportContentHash() {
    }

    /** Canonical hash of the whole definition, {@code sha256:<hex>}. */
    public static String of(Map<String, Object> definition) {
        if (definition == null) {
            return PREFIX + sha256Hex("null");
        }
        Map<String, Object> copy = new TreeMap<>();
        for (Map.Entry<String, Object> entry : definition.entrySet()) {
            if (!"contentHash".equals(entry.getKey())) {
                copy.put(entry.getKey(), entry.getValue());
            }
        }
        return PREFIX + sha256Hex(canonical(copy));
    }

    /** True when a declared hash matches the computed one. */
    public static boolean matches(Map<String, Object> definition,
                                  String declared) {
        return declared != null && declared.equals(of(definition));
    }

    /** Short fingerprint of one scalar value, for masked audit. */
    public static String fingerprint(Object value) {
        return sha256Hex(canonical(value)).substring(0, 12);
    }

    static String canonical(Object value) {
        StringBuilder out = new StringBuilder();
        write(value, out);
        return out.toString();
    }

    private static void write(Object value, StringBuilder out) {
        if (value == null) {
            out.append("null");
        } else if (value instanceof Map<?, ?> map) {
            Map<String, Object> sorted = new TreeMap<>();
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                sorted.put(String.valueOf(entry.getKey()),
                        entry.getValue());
            }
            out.append('{');
            boolean first = true;
            for (Map.Entry<String, Object> entry : sorted.entrySet()) {
                if (!first) {
                    out.append(',');
                }
                first = false;
                writeString(entry.getKey(), out);
                out.append(':');
                write(entry.getValue(), out);
            }
            out.append('}');
        } else if (value instanceof List<?> list) {
            out.append('[');
            boolean first = true;
            for (Object item : list) {
                if (!first) {
                    out.append(',');
                }
                first = false;
                write(item, out);
            }
            out.append(']');
        } else if (value instanceof Number number) {
            // Never materialise an absurd exponent as plain digits
            // (1E+200000000 in a definition/parameter fingerprint)
            // and never throw on NaN/Infinity from JSON numbers
            // such as 1e400: the validator refuses those later,
            // the hash runs before it and must stay total. Plain
            // spelling is kept for every reasonable magnitude, so
            // existing definition hashes do not change.
            if (number instanceof Double d
                    && (d.isNaN() || d.isInfinite())
                    || number instanceof Float f
                            && (f.isNaN() || f.isInfinite())) {
                writeString(number.toString(), out);
            } else {
                BigDecimal decimal = new BigDecimal(
                        number.toString()).stripTrailingZeros();
                long plainLength = (long) decimal.precision()
                        + Math.abs((long) decimal.scale()) + 2;
                out.append(plainLength <= 200
                        ? decimal.toPlainString()
                        : decimal.toString());
            }
        } else if (value instanceof Boolean bool) {
            out.append(bool);
        } else {
            writeString(String.valueOf(value), out);
        }
    }

    private static void writeString(String text, StringBuilder out) {
        out.append('"');
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            switch (c) {
                case '"' -> out.append("\\\"");
                case '\\' -> out.append("\\\\");
                case '\n' -> out.append("\\n");
                case '\r' -> out.append("\\r");
                case '\t' -> out.append("\\t");
                case '\b' -> out.append("\\b");
                case '\f' -> out.append("\\f");
                default -> {
                    if (c < 0x20) {
                        out.append(String.format("\\u%04x", (int) c));
                    } else {
                        out.append(c);
                    }
                }
            }
        }
        out.append('"');
    }

    private static String sha256Hex(String text) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(
                    text.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    /** Definition version, defaulting to 1 for legacy definitions. */
    public static int versionOf(Map<String, Object> definition) {
        Object version = definition == null ? null
                : definition.get("version");
        return version instanceof Number number
                ? number.intValue() : 1;
    }

    /** Definition status, defaulting to draft (never published). */
    public static String statusOf(Map<String, Object> definition) {
        Object status = definition == null ? null
                : definition.get("status");
        return "published".equals(status) ? "published" : "draft";
    }

    /** Keys of a definition in canonical order (diagnostics). */
    static List<String> sortedKeys(Map<String, Object> definition) {
        return new ArrayList<>(new TreeMap<>(definition).keySet());
    }
}
