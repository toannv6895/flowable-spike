package com.example.spike.auditmirror;

import java.util.ArrayList;
import java.util.List;

import com.example.spike.platform.audit.AuditDefaults;

/**
 * Shared vocabulary for mirroring silo audit rows (event registry, SLA,
 * data object) into the unified audit trail, which is what feeds the
 * Quickwit projection via the transactional outbox.
 *
 * <p>Every mirrored row carries, at the head of its detail text:
 * <pre>source=&lt;silo&gt;#&lt;siloRowId&gt;; correlation=&lt;id&gt;; ...</pre>
 * The {@code source=...#id;} marker is the idempotency key for the
 * backfill (a row already mirrored live is skipped), and
 * {@code correlation=<id>} is the normalised correlation token.
 *
 * <p>The writers pass {@link #correlationValue(String)} to the
 * unified {@code correlation_id} column (batch A) and also embed
 * {@link #correlationToken} in the detail so the correlation stays
 * visible in plain-text search/export. Categories below reuse the
 * existing
 * {@link AuditDefaults} set because unknown categories are normalised
 * to CONFIG by the unified writer; if batch A adds dedicated
 * EVENT/SLA/DATA categories, change the three constants here only.
 */
public final class AuditMirror {

    /** Silo source names used in the {@code source=<silo>#<id>;} marker. */
    public static final String SOURCE_EVENT = "event-audit";
    public static final String SOURCE_SLA = "sla-audit";
    public static final String SOURCE_DATA_OBJECT = "dataobject-audit";

    /** Unified categories (existing AuditDefaults set, see class doc). */
    public static final String CATEGORY_EVENT = AuditDefaults.SYNC;
    public static final String CATEGORY_SLA = AuditDefaults.CONFIG;
    public static final String CATEGORY_DATA_OBJECT = AuditDefaults.CONTENT;

    private static final int MAX_CORRELATION_LENGTH = 200;

    private AuditMirror() {
    }

    /** Idempotency marker, e.g. {@code source=event-audit#42;}. */
    public static String sourceMarker(String source, Long siloRowId) {
        return "source=" + source + "#" + siloRowId + ";";
    }

    /**
     * Normalised correlation value: whitespace and the detail
     * separators ({@code ;}) stripped so the token stays parseable,
     * truncated. Returns null for blank input.
     */
    public static String correlationValue(String raw) {
        if (raw == null) {
            return null;
        }
        String value = raw.trim().replaceAll("[\\s;]+", "_");
        if (value.isBlank()) {
            return null;
        }
        return value.length() <= MAX_CORRELATION_LENGTH ? value
                : value.substring(0, MAX_CORRELATION_LENGTH);
    }

    /** {@code correlation=<id>;} token, or null when there is none. */
    public static String correlationToken(String raw) {
        String value = correlationValue(raw);
        return value == null ? null : "correlation=" + value + ";";
    }

    /**
     * Joins detail fragments with single spaces, skipping null/blank
     * ones. The source marker and correlation token must be passed
     * first so unified-detail truncation (2000 chars) can never cut
     * them off.
     */
    public static String detail(String... fragments) {
        List<String> parts = new ArrayList<>();
        for (String fragment : fragments) {
            if (fragment != null && !fragment.isBlank()) {
                parts.add(fragment.trim());
            }
        }
        return String.join(" ", parts);
    }

    /** {@code key=value} fragment, or null when the value is blank. */
    public static String kv(String key, Object value) {
        if (value == null) {
            return null;
        }
        String text = String.valueOf(value).trim();
        return text.isBlank() ? null : key + "=" + text;
    }

    public static String truncate(String value, int max) {
        if (value == null) {
            return null;
        }
        String text = value.replaceAll("\\s+", " ").trim();
        return text.length() <= max ? text : text.substring(0, max);
    }
}
