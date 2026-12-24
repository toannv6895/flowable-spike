package com.example.spike.secrets.api;

import java.util.regex.Pattern;

/**
 * The one canonical parser for secret references (P0 residual).
 * Every module used to trim/case/split references differently, which
 * let the same authored string mean different secrets in different
 * purposes (differential parsing / shadowing). The rules are now:
 *
 * <ul>
 *   <li>A tenant-authored reference is exactly
 *       {@code secret://<name>} where name is
 *       {@code [A-Za-z0-9][A-Za-z0-9_-]*} — no scheme segment
 *       ({@code env/}, {@code vault/}, {@code aws/}, {@code azure/}),
 *       no path, no {@code #field}, no percent-encoding, no
 *       whitespace, no uppercase scheme. Anything else is not a
 *       tenant reference and fails closed; the backend store path is
 *       chosen by the operator binding, never by the definition.</li>
 *   <li>Backend references (operator binding target, operator
 *       config) may use {@code env/}, {@code vault/}, {@code aws/},
 *       {@code azure/} or a legacy name, with strict segment rules:
 *       no {@code ..}/{@code .}/empty segments, no backslash, no
 *       percent-encoding, no whitespace or control characters, and a
 *       {@code #field} of {@code [A-Za-z0-9][A-Za-z0-9._-]*}
 *       at most once.</li>
 * </ul>
 */
public final class SecretRefs {

    public static final String PREFIX = "secret://";
    public static final String TENANT_STORE_PREFIX =
            "secret://tenant/";

    private static final Pattern TENANT_NAME =
            Pattern.compile("[A-Za-z0-9][A-Za-z0-9_-]{0,127}");
    private static final Pattern TENANT_STORE_NAME =
            Pattern.compile("[A-Za-z0-9][A-Za-z0-9._-]{0,127}");
    private static final Pattern LEGACY_NAME =
            Pattern.compile("[A-Za-z0-9][A-Za-z0-9._-]{0,255}");
    private static final Pattern ENV_NAME =
            Pattern.compile("[A-Za-z_][A-Za-z0-9_]*");
    private static final Pattern FIELD =
            Pattern.compile("[A-Za-z0-9][A-Za-z0-9._-]{0,127}");
    private static final Pattern STORE_SEGMENT =
            Pattern.compile("[A-Za-z0-9][A-Za-z0-9._~+@=-]*");

    private SecretRefs() {
    }

    /** True for a syntactically present {@code secret://...} value. */
    public static boolean isReference(String value) {
        return value != null && value.equals(value.trim())
                && value.startsWith(PREFIX)
                && value.length() > PREFIX.length();
    }

    /**
     * Tenant-authored name of {@code secret://<name>}, or null when
     * the reference is not in canonical tenant form. No trimming:
     * surrounding whitespace makes the reference invalid instead of
     * silently meaning something else in another module.
     */
    public static String tenantName(String reference) {
        if (!isReference(reference)) {
            return null;
        }
        String name = reference.substring(PREFIX.length());
        return TENANT_NAME.matcher(name).matches() ? name : null;
    }

    public static boolean isTenantReference(String reference) {
        return tenantName(reference) != null;
    }

    /**
     * Tenant-store name of {@code secret://tenant/<name>}, or
     * null when the reference is not in that exact form. No
     * trimming, no extra path segment, no {@code ..}, no
     * percent-encoding: the name is a store key inside the
     * caller's tenant, never a path. This is the one grammar
     * every module validates against (design 2026-12-24 D4).
     */
    public static String tenantStoreName(String reference) {
        if (reference == null
                || !reference.startsWith(TENANT_STORE_PREFIX)) {
            return null;
        }
        String name = reference.substring(
                TENANT_STORE_PREFIX.length());
        return TENANT_STORE_NAME.matcher(name).matches()
                && !name.contains("..") ? name : null;
    }

    public static boolean isTenantStoreReference(String reference) {
        return tenantStoreName(reference) != null;
    }

    /** Parsed backend reference; {@code scheme} null means legacy. */
    public record BackendRef(String scheme, String path, String field) {
        public boolean isLegacy() {
            return scheme == null;
        }
    }

    /**
     * Parse an operator/backend reference, or null when invalid.
     * The caller decides trimming policy for operator config; this
     * parser itself never trims and rejects embedded whitespace.
     */
    public static BackendRef parseBackend(String reference) {
        if (!isReference(reference)) {
            return null;
        }
        String rest = reference.substring(PREFIX.length());
        String field = null;
        int hash = rest.indexOf('#');
        if (hash >= 0) {
            field = rest.substring(hash + 1);
            rest = rest.substring(0, hash);
            if (!FIELD.matcher(field).matches()) {
                return null;
            }
        }
        if (rest.isBlank() || rest.contains("%")
                || rest.contains("\\") || rest.contains(" ")
                || rest.chars().anyMatch(Character::isISOControl)) {
            return null;
        }
        for (String scheme : new String[] {"env", "vault", "aws", "azure"}) {
            if (rest.startsWith(scheme + "/")) {
                String path = rest.substring(scheme.length() + 1);
                if ("env".equals(scheme)) {
                    return field == null
                            && ENV_NAME.matcher(path).matches()
                            ? new BackendRef(scheme, path, null) : null;
                }
                return isStorePath(path)
                        ? new BackendRef(scheme, path, field) : null;
            }
        }
        if (rest.contains("/") || rest.contains("..")
                || !LEGACY_NAME.matcher(rest).matches()) {
            return null;
        }
        return new BackendRef(null, rest, field);
    }

    /** Strict store path: clean segments, no traversal spellings. */
    public static boolean isStorePath(String path) {
        if (path == null || path.isBlank() || path.startsWith("/")
                || path.endsWith("/") || path.contains("//")
                || path.contains("%") || path.contains("\\")) {
            return false;
        }
        for (String segment : path.split("/")) {
            if (segment.equals(".") || segment.equals("..")
                    || !STORE_SEGMENT.matcher(segment).matches()) {
                return false;
            }
        }
        return true;
    }
}
