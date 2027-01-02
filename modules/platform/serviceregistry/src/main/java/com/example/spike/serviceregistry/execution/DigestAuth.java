package com.example.spike.serviceregistry.execution;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * HTTP Digest access authentication, RFC 7616 (Q4): MD5 and
 * SHA-256 (including the {@code -sess} variants), {@code qop=auth}
 * or no qop (RFC 2069 fallback). {@code auth-int}-only challenges
 * and unknown algorithms are refused (fail-closed) instead of
 * guessing. The password is only ever hashed in memory; it never
 * appears in the produced header, logs or exceptions.
 */
public final class DigestAuth {

    private static final SecureRandom RANDOM = new SecureRandom();

    private DigestAuth() {
    }

    /** Parsed {@code WWW-Authenticate: Digest ...} challenge. */
    public record Challenge(String realm, String nonce, String opaque,
                            String algorithm, String qop) {
    }

    /**
     * Parse a Digest challenge header value, or return {@code null}
     * when it is not a usable Digest challenge (missing realm/nonce,
     * unsupported algorithm, auth-int only).
     */
    public static Challenge parseChallenge(String headerValue) {
        if (headerValue == null) {
            return null;
        }
        String value = headerValue.trim();
        if (!value.regionMatches(true, 0, "Digest", 0, 6)) {
            return null;
        }
        Map<String, String> params = parseParams(value.substring(6).trim());
        String realm = params.get("realm");
        String nonce = params.get("nonce");
        if (realm == null || nonce == null || nonce.isBlank()) {
            return null;
        }
        String algorithm = params.getOrDefault("algorithm", "MD5");
        if (hashAlgorithm(algorithm) == null) {
            return null;
        }
        String qop = null;
        String offeredQop = params.get("qop");
        if (offeredQop != null) {
            for (String candidate : offeredQop.split(",")) {
                if ("auth".equals(candidate.trim())) {
                    qop = "auth";
                    break;
                }
            }
            if (qop == null) {
                return null;
            }
        }
        return new Challenge(realm, nonce, params.get("opaque"),
                algorithm, qop);
    }

    /**
     * Build the {@code Authorization: Digest ...} header value for
     * one request. {@code uri} is the request-target (path + query).
     */
    public static String authorizationHeader(Challenge challenge, String username,
                                             String password, String method, String uri) {
        String jcaAlgorithm = hashAlgorithm(challenge.algorithm());
        boolean session = challenge.algorithm().toLowerCase(Locale.ROOT)
                .endsWith("-sess");
        String cnonce = randomHex(16);
        String ha1 = hash(jcaAlgorithm,
                username + ":" + challenge.realm() + ":" + password);
        if (session) {
            ha1 = hash(jcaAlgorithm,
                    ha1 + ":" + challenge.nonce() + ":" + cnonce);
        }
        String ha2 = hash(jcaAlgorithm, method + ":" + uri);
        String response;
        if (challenge.qop() != null) {
            response = hash(jcaAlgorithm, ha1 + ":" + challenge.nonce()
                    + ":00000001:" + cnonce + ":" + challenge.qop()
                    + ":" + ha2);
        } else {
            response = hash(jcaAlgorithm,
                    ha1 + ":" + challenge.nonce() + ":" + ha2);
        }
        StringBuilder out = new StringBuilder("Digest ");
        appendQuoted(out, "username", username).append(", ");
        appendQuoted(out, "realm", challenge.realm()).append(", ");
        appendQuoted(out, "nonce", challenge.nonce()).append(", ");
        appendQuoted(out, "uri", uri).append(", ");
        out.append("algorithm=").append(challenge.algorithm()).append(", ");
        if (challenge.qop() != null) {
            out.append("qop=").append(challenge.qop())
                    .append(", nc=00000001, ");
            appendQuoted(out, "cnonce", cnonce).append(", ");
        }
        appendQuoted(out, "response", response);
        if (challenge.opaque() != null) {
            out.append(", ");
            appendQuoted(out, "opaque", challenge.opaque());
        }
        return out.toString();
    }

    private static StringBuilder appendQuoted(StringBuilder out, String name,
                                              String value) {
        return out.append(name).append("=\"")
                .append(value.replace("\\", "\\\\").replace("\"", "\\\""))
                .append('"');
    }

    private static String hashAlgorithm(String algorithm) {
        return switch (algorithm.toUpperCase(Locale.ROOT)) {
            case "MD5", "MD5-SESS" -> "MD5";
            case "SHA-256", "SHA-256-SESS" -> "SHA-256";
            default -> null;
        };
    }

    private static String hash(String jcaAlgorithm, String input) {
        try {
            return HexFormat.of().formatHex(MessageDigest
                    .getInstance(jcaAlgorithm)
                    .digest(input.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException("Digest algorithm unavailable", e);
        }
    }

    private static String randomHex(int bytes) {
        byte[] buffer = new byte[bytes];
        RANDOM.nextBytes(buffer);
        return HexFormat.of().formatHex(buffer);
    }

    /** Parse {@code key=value} pairs, quoted or token, comma separated. */
    private static Map<String, String> parseParams(String input) {
        Map<String, String> params = new LinkedHashMap<>();
        int i = 0;
        int length = input.length();
        while (i < length) {
            while (i < length && (input.charAt(i) == ','
                    || Character.isWhitespace(input.charAt(i)))) {
                i++;
            }
            if (i >= length) {
                break;
            }
            int equals = input.indexOf('=', i);
            if (equals < 0) {
                break;
            }
            String name = input.substring(i, equals).trim()
                    .toLowerCase(Locale.ROOT);
            i = equals + 1;
            String value;
            if (i < length && input.charAt(i) == '"') {
                StringBuilder quoted = new StringBuilder();
                i++;
                while (i < length && input.charAt(i) != '"') {
                    if (input.charAt(i) == '\\' && i + 1 < length) {
                        i++;
                    }
                    quoted.append(input.charAt(i));
                    i++;
                }
                i++;
                value = quoted.toString();
            } else {
                int comma = input.indexOf(',', i);
                if (comma < 0) {
                    comma = length;
                }
                value = input.substring(i, comma).trim();
                i = comma;
            }
            params.put(name, value);
        }
        return params;
    }
}
