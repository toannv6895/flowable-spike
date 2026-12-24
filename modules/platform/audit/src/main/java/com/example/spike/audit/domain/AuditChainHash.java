package com.example.spike.audit.domain;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HexFormat;

/**
 * Pure hash-chain math (sha256-v1): genesis anchor, canonical row
 * hash, session reference and IP truncation. No state, no I/O —
 * the same functions run at write time and at verify time, so a
 * tampered row (any covered field) recomputes to a different hash.
 *
 * <p>Canonical form: every field is length-prefixed
 * ({@code <len>:<value>}, null = {@code -1:}) so field boundaries
 * can never be smuggled by crafted values. {@code createdAt} is
 * truncated to microseconds before hashing because PostgreSQL
 * {@code timestamp(6)} stores exactly that precision — hashing
 * nanoseconds would make every re-read row fail verification.
 */
public final class AuditChainHash {

    private AuditChainHash() {
    }

    /** Prev-hash of seq 1: binds the chain to its tenant. */
    public static String genesis(String tenantId) {
        return sha256("audit-chain-genesis-v1:" + tenantId);
    }

    /** Fields covered by the entry hash, in canonical order. */
    public record Row(String tenantId, long seq, String prevHash,
                      Instant createdAt, String category, String action,
                      String actorType, String actor,
                      String resourceType, String resourceId,
                      String outcome, String detail, String scopeType,
                      String scopeId, String subScopeId,
                      String scopeDefinitionId, String auditType,
                      String subType, String payloadJson,
                      String correlationId, String sourceModule,
                      String screen, String sessionRef, String ipPrefix,
                      String diffHash, boolean sensitive) {
    }

    public static String entryHash(Row row) {
        StringBuilder canonical = new StringBuilder("sha256-v1");
        field(canonical, row.tenantId());
        field(canonical, Long.toString(row.seq()));
        field(canonical, row.prevHash());
        field(canonical, row.createdAt() == null ? null
                : row.createdAt().truncatedTo(ChronoUnit.MICROS)
                        .toString());
        field(canonical, row.category());
        field(canonical, row.action());
        field(canonical, row.actorType());
        field(canonical, row.actor());
        field(canonical, row.resourceType());
        field(canonical, row.resourceId());
        field(canonical, row.outcome());
        field(canonical, row.detail());
        field(canonical, row.scopeType());
        field(canonical, row.scopeId());
        field(canonical, row.subScopeId());
        field(canonical, row.scopeDefinitionId());
        field(canonical, row.auditType());
        field(canonical, row.subType());
        field(canonical, row.payloadJson());
        field(canonical, row.correlationId());
        field(canonical, row.sourceModule());
        field(canonical, row.screen());
        field(canonical, row.sessionRef());
        field(canonical, row.ipPrefix());
        field(canonical, row.diffHash());
        field(canonical, row.sensitive() ? "1" : "0");
        return sha256(canonical.toString());
    }

    private static void field(StringBuilder out, String value) {
        if (value == null) {
            out.append("|-1:");
        } else {
            out.append('|').append(value.length()).append(':')
                    .append(value);
        }
    }

    public static String sha256(String value) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(
                    value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    /**
     * Stored session reference: first 16 hex chars of
     * SHA-256(session id). Correlates rows of one session without
     * storing anything replayable.
     */
    public static String sessionRef(String sessionId) {
        if (sessionId == null || sessionId.isBlank()) {
            return null;
        }
        return sha256("audit-session-v1:" + sessionId.trim())
                .substring(0, 16);
    }

    /**
     * Truncated IP prefix: IPv4 {@code a.b.c.0/24}, IPv6 first
     * three groups {@code a:b:c::/48}. Anything unparseable is
     * dropped (null) rather than stored raw.
     */
    public static String ipPrefix(String ip) {
        if (ip == null || ip.isBlank()) {
            return null;
        }
        String value = ip.trim();
        // Strip zone id / port-ish suffixes defensively.
        int zone = value.indexOf('%');
        if (zone > 0) {
            value = value.substring(0, zone);
        }
        if (value.contains(".")) {
            String[] parts = value.split("\\.", -1);
            if (parts.length != 4) {
                return null;
            }
            for (int i = 0; i < 4; i++) {
                if (!isOctet(parts[i])) {
                    return null;
                }
            }
            return parts[0] + "." + parts[1] + "." + parts[2] + ".0/24";
        }
        if (value.contains(":")) {
            // Expand :: so the /48 prefix is well-defined.
            String[] halves = value.split("::", -1);
            if (halves.length > 2) {
                return null;
            }
            java.util.List<String> groups = new java.util.ArrayList<>();
            String[] left = halves[0].isEmpty() ? new String[0]
                    : halves[0].split(":", -1);
            String[] right = halves.length == 2
                    ? (halves[1].isEmpty() ? new String[0]
                            : halves[1].split(":", -1))
                    : new String[0];
            for (String g : left) {
                groups.add(g);
            }
            int missing = 8 - left.length - right.length;
            if (halves.length == 1 && missing != 0) {
                return null;
            }
            if (missing < 0) {
                return null;
            }
            for (int i = 0; i < missing; i++) {
                groups.add("0");
            }
            for (String g : right) {
                groups.add(g);
            }
            if (groups.size() != 8) {
                return null;
            }
            for (String g : groups) {
                if (!isHexGroup(g)) {
                    return null;
                }
            }
            return normalizeGroup(groups.get(0)) + ":"
                    + normalizeGroup(groups.get(1)) + ":"
                    + normalizeGroup(groups.get(2)) + "::/48";
        }
        return null;
    }

    private static boolean isOctet(String part) {
        if (part.isEmpty() || part.length() > 3) {
            return false;
        }
        for (int i = 0; i < part.length(); i++) {
            if (!Character.isDigit(part.charAt(i))) {
                return false;
            }
        }
        return Integer.parseInt(part) <= 255;
    }

    private static boolean isHexGroup(String group) {
        if (group.isEmpty() || group.length() > 4) {
            return false;
        }
        for (int i = 0; i < group.length(); i++) {
            if (Character.digit(group.charAt(i), 16) < 0) {
                return false;
            }
        }
        return true;
    }

    private static String normalizeGroup(String group) {
        return Integer.toHexString(Integer.parseInt(group, 16));
    }
}
