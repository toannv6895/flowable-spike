package com.example.spike.form.application;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import tools.jackson.databind.JsonNode;
import com.example.spike.form.domain.AttachmentFields;

/**
 * Parsed DOC-06 attachment configuration of one {@code file} component.
 * Parsing is defensive: a stored definition deployed before this schema
 * (or with malformed values that deploy validation now rejects) falls
 * back to the safe defaults documented on {@link AttachmentFields}
 * instead of failing the submit.
 *
 * @param maxFiles effective cap; {@code null} means unlimited (only
 *                 possible for a {@code multiple} field)
 * @param validExtensions lower-case extensions without the dot; empty
 *                 means any extension the upload allowlist accepts
 * @param maxSize per-file byte cap; {@code null} means the global cap
 * @param allowedContentModels document definition keys; empty means
 *                 any content type (or none) is allowed
 */
public record AttachmentConfig(
        boolean multiple,
        int minFiles,
        Integer maxFiles,
        Set<String> validExtensions,
        Long maxSize,
        String previewType,
        boolean autoupload,
        String allowDelete,
        boolean hasContentModel,
        boolean requireContentModel,
        List<String> allowedContentModels) {

    public static AttachmentConfig parse(JsonNode component) {
        boolean multiple = bool(component, AttachmentFields.MULTIPLE, false);
        int minFiles = Math.max(0, integer(component, AttachmentFields.MIN_FILES, 0));
        Integer maxFiles = integerOrNull(component, AttachmentFields.MAX_FILES);
        if (maxFiles == null && !multiple) {
            maxFiles = 1;
        }
        if (maxFiles != null && maxFiles <= 0) {
            maxFiles = multiple ? null : 1;
        }
        Set<String> extensions = extensions(component);
        Long maxSize = longOrNull(component, AttachmentFields.MAX_SIZE);
        if (maxSize != null && maxSize <= 0) {
            maxSize = null;
        }
        String previewType = text(component, AttachmentFields.PREVIEW_TYPE);
        if (previewType == null
                || !AttachmentFields.PREVIEW_TYPES.contains(previewType)) {
            previewType = AttachmentFields.DEFAULT_PREVIEW_TYPE;
        }
        boolean require = bool(component,
                AttachmentFields.REQUIRE_CONTENT_MODEL, false);
        boolean has = bool(component, AttachmentFields.HAS_CONTENT_MODEL, false)
                || require;
        List<String> allowed = strings(component,
                AttachmentFields.ALLOWED_CONTENT_MODELS);
        if (!allowed.isEmpty()) {
            has = true;
        }
        return new AttachmentConfig(multiple, minFiles, maxFiles, extensions,
                maxSize, previewType,
                bool(component, AttachmentFields.AUTOUPLOAD, true),
                deletePolicy(component), has, require, allowed);
    }

    /** Effective minimum, honouring the component's {@code required}. */
    public int effectiveMinFiles(boolean required) {
        return Math.max(minFiles, required ? 1 : 0);
    }

    /**
     * Delete policy: {@code newOnly|all|none}; the boolean form seen on
     * the demo ({@code allow-delete:true}) maps true to {@code all} and
     * false to {@code none}.
     */
    public static String deletePolicy(JsonNode component) {
        JsonNode node = component == null ? null
                : component.get(AttachmentFields.ALLOW_DELETE);
        if (node == null || node.isNull()) {
            return AttachmentFields.DEFAULT_DELETE_POLICY;
        }
        if (node.isBoolean()) {
            return node.asBoolean() ? AttachmentFields.DELETE_ALL
                    : AttachmentFields.DELETE_NONE;
        }
        String value = node.isString() ? node.asString() : null;
        return value != null && AttachmentFields.DELETE_POLICIES.contains(value)
                ? value : AttachmentFields.DEFAULT_DELETE_POLICY;
    }

    /**
     * Valid extensions from {@code validExtensions[]} (entries may carry
     * a leading dot), else derived from the legacy {@code accept} string
     * (dot-tokens and well-known mime types).
     */
    private static Set<String> extensions(JsonNode component) {
        Set<String> result = new LinkedHashSet<>();
        for (String entry : strings(component,
                AttachmentFields.VALID_EXTENSIONS)) {
            String ext = normalizeExtension(entry);
            if (ext != null) {
                result.add(ext);
            }
        }
        if (!result.isEmpty()) {
            return result;
        }
        String accept = text(component, AttachmentFields.ACCEPT);
        if (accept == null) {
            return result;
        }
        for (String token : accept.split(",")) {
            String ext = extensionFromAcceptToken(token.trim());
            if (ext != null) {
                result.add(ext);
            }
        }
        return result;
    }

    /** "pdf" / ".pdf" -> "pdf"; anything else -> null. */
    public static String normalizeExtension(String entry) {
        if (entry == null) {
            return null;
        }
        String value = entry.trim().toLowerCase(Locale.ROOT);
        if (value.startsWith(".")) {
            value = value.substring(1);
        }
        return value.matches("[a-z0-9]{1,16}") ? value : null;
    }

    private static String extensionFromAcceptToken(String token) {
        if (token.isEmpty() || token.endsWith("/*") || "*".equals(token)) {
            return null;
        }
        if (token.startsWith(".")) {
            return normalizeExtension(token);
        }
        return switch (token.toLowerCase(Locale.ROOT)) {
            case "application/pdf" -> "pdf";
            case "image/png" -> "png";
            case "image/jpeg" -> "jpeg";
            case "image/gif" -> "gif";
            case "text/plain" -> "txt";
            case "text/csv" -> "csv";
            default -> null;
        };
    }

    /** Extension of a stored file name, lower-case without dot, or null. */
    public static String extensionOf(String fileName) {
        if (fileName == null) {
            return null;
        }
        int dot = fileName.lastIndexOf('.');
        if (dot <= 0 || dot == fileName.length() - 1) {
            return null;
        }
        return normalizeExtension(fileName.substring(dot + 1));
    }

    private static boolean bool(JsonNode component, String field,
                                boolean fallback) {
        JsonNode node = component == null ? null : component.get(field);
        return node != null && node.isBoolean() ? node.asBoolean() : fallback;
    }

    private static int integer(JsonNode component, String field, int fallback) {
        Integer value = integerOrNull(component, field);
        return value == null ? fallback : value;
    }

    private static Integer integerOrNull(JsonNode component, String field) {
        JsonNode node = component == null ? null : component.get(field);
        return node != null && node.isIntegralNumber()
                ? (int) Math.min(Integer.MAX_VALUE, node.asLong()) : null;
    }

    private static Long longOrNull(JsonNode component, String field) {
        JsonNode node = component == null ? null : component.get(field);
        return node != null && node.isNumber() ? node.asLong() : null;
    }

    private static String text(JsonNode component, String field) {
        JsonNode node = component == null ? null : component.get(field);
        return node != null && node.isString() && !node.asString().isBlank()
                ? node.asString().trim() : null;
    }

    private static List<String> strings(JsonNode component, String field) {
        List<String> result = new ArrayList<>();
        JsonNode node = component == null ? null : component.get(field);
        if (node != null && node.isArray()) {
            for (JsonNode entry : node) {
                if (entry != null && entry.isString()
                        && !entry.asString().isBlank()) {
                    result.add(entry.asString().trim());
                }
            }
        }
        return result;
    }
}
