package com.example.spike.audit.application;

import com.example.spike.audit.domain.AuditChainHash;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import tools.jackson.databind.ObjectMapper;

/**
 * Masked field-diff builder: turns a caller's before/after pairs
 * into the stored {@code diff_json} + {@code diff_hash}. Rules:
 *
 * <ul>
 *   <li>Secret-class fields (password/token/secret/key/credential/
 *       session/cookie/authorization/...): value never stored,
 *       not even masked-length; only {@code changed} and — when an
 *       HMAC key is configured — an HMAC-SHA256 of the value so
 *       "did it change to the same value as before" is answerable
 *       without a dictionary-attackable plain hash. Without a key
 *       the hash is omitted for secret fields (honest absence,
 *       never a guessable SHA-256 of a low-entropy secret).</li>
 *   <li>Sensitive fields (email/phone/name/address/birth/identity
 *       numbers/salary/...): masked preview (first char + ***,
 *       email keeps domain) + hash (HMAC when keyed, else
 *       SHA-256 with field-name domain separation).</li>
 *   <li>Plain fields: value stored as-is (truncated), still
 *       hashed so the diff is covered by the entry hash.</li>
 *   <li>Unchanged fields are dropped; a diff with no changes is
 *       null. Nested maps/lists are stringified, then treated by
 *       the same field-name rules (no deep raw copy).</li>
 * </ul>
 */
public final class AuditMasking {

    private static final Pattern SECRET_FIELD = Pattern.compile(
            "(?i).*(password|passwd|pwd|secret|token|api[-_]?key"
                    + "|private[-_]?key|access[-_]?key|authorization"
                    + "|credential|session|cookie|bearer|jwt|otp|pin"
                    + "|signature).*");
    private static final Pattern SENSITIVE_FIELD = Pattern.compile(
            "(?i).*(email|phone|mobile|full[-_]?name|address|birth"
                    + "|dob|identity|passport|tax|salary|bank|account"
                    + "|iban|card|cccd|cmnd).*");
    static final int MAX_VALUE = 200;
    static final int MAX_FIELDS = 50;

    private final ObjectMapper mapper = new ObjectMapper();
    private final String hmacKey;

    public AuditMasking(String hmacKey) {
        this.hmacKey = hmacKey == null || hmacKey.isBlank()
                ? null : hmacKey;
    }

    public record MaskedDiff(String json, String hash) {
    }

    /**
     * @param diff field name to [before, after] (either may be
     *             null; a 1-element list means [null, value])
     * @return masked diff or null when nothing changed / no diff
     */
    public MaskedDiff mask(Map<String, List<Object>> diff) {
        if (diff == null || diff.isEmpty()) {
            return null;
        }
        List<Map<String, Object>> entries = new ArrayList<>();
        List<String> fieldNames = new ArrayList<>(diff.keySet());
        fieldNames.sort(String::compareTo);
        for (String field : fieldNames) {
            if (entries.size() >= MAX_FIELDS) {
                break;
            }
            List<Object> pair = diff.get(field);
            Object before = pair == null || pair.isEmpty()
                    ? null : pair.get(0);
            Object after = pair == null || pair.size() < 2
                    ? null : pair.get(1);
            String beforeText = text(before);
            String afterText = text(after);
            if (java.util.Objects.equals(beforeText, afterText)) {
                continue;
            }
            Map<String, Object> entry = new LinkedHashMap<>();
            entry.put("field", field);
            entry.put("before", side(field, beforeText));
            entry.put("after", side(field, afterText));
            entries.add(entry);
        }
        if (entries.isEmpty()) {
            return null;
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("fields", entries);
        if (diff.size() > MAX_FIELDS) {
            body.put("truncated", true);
        }
        String json = mapper.writeValueAsString(body);
        return new MaskedDiff(json, AuditChainHash.sha256(json));
    }

    private Map<String, Object> side(String field, String value) {
        Map<String, Object> side = new LinkedHashMap<>();
        if (value == null) {
            side.put("present", false);
            return side;
        }
        side.put("present", true);
        if (SECRET_FIELD.matcher(field).matches()) {
            side.put("masked", "[redacted]");
            String hash = hmac(field, value);
            if (hash != null) {
                side.put("hash", hash);
            }
            return side;
        }
        if (SENSITIVE_FIELD.matcher(field).matches()) {
            side.put("masked", maskValue(value));
            side.put("hash", hash(field, value));
            return side;
        }
        side.put("value", value.length() <= MAX_VALUE ? value
                : value.substring(0, MAX_VALUE) + "…");
        side.put("hash", hash(field, value));
        return side;
    }

    /** a***@example.com / a*** / ***1234-style preview. */
    static String maskValue(String value) {
        int at = value.indexOf('@');
        if (at > 0) {
            return value.charAt(0) + "***" + value.substring(at);
        }
        if (value.length() <= 2) {
            return "***";
        }
        return value.charAt(0) + "***"
                + value.charAt(value.length() - 1);
    }

    private String hash(String field, String value) {
        String keyed = hmac(field, value);
        return keyed != null ? keyed
                : AuditChainHash.sha256(
                        "audit-diff-v1:" + field + ":" + value);
    }

    private String hmac(String field, String value) {
        if (hmacKey == null) {
            return null;
        }
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(
                    hmacKey.getBytes(StandardCharsets.UTF_8),
                    "HmacSHA256"));
            return java.util.HexFormat.of().formatHex(mac.doFinal(
                    ("audit-diff-v1:" + field + ":" + value)
                            .getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException("HMAC unavailable", e);
        }
    }

    private String text(Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof String s) {
            return s;
        }
        if (value instanceof Number || value instanceof Boolean) {
            return String.valueOf(value);
        }
        // Maps/lists/other: JSON text, then field-name rules apply
        // to the whole blob (never a deep raw copy into the trail).
        return mapper.writeValueAsString(value);
    }
}
