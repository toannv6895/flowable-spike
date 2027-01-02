package com.example.spike.secrets.api;

import java.net.IDN;
import java.net.URI;
import java.util.Locale;
import java.util.Objects;

/**
 * Mandatory scope for every secret resolution (P0 residual, secret
 * scope): who authored the reference, for which purpose, and — for
 * anything sent outbound — to which exact destination the resolved
 * value will go. There is deliberately no context-free resolve
 * overload: a reference is not a capability, and the same
 * {@code secret://<name>} in a definition only resolves when the
 * operator registered a binding for exactly this
 * (tenant, purpose, destination).
 *
 * <p>Origin is decided by who wrote the reference, not by which
 * module resolves it: a reference stored in a tenant-editable
 * definition/policy/DB config is {@link Origin#TENANT_AUTHORED} even
 * when a platform module resolves it on the tenant's behalf. Only
 * references coming from operator properties/environment are
 * {@link Origin#OPERATOR_CONFIG}; platform-internal bootstrap
 * material is {@link Origin#PLATFORM_INTERNAL}.
 */
public record SecretContext(String tenantId, Purpose purpose,
                            Destination destination, Origin origin) {

    public enum Purpose {
        SERVICE_AUTH, SERVICE_OAUTH2, EXTERNAL_JDBC, CHANNEL_INBOUND,
        CHANNEL_OUTBOUND, CHANNEL_EXTERNAL, IDENTITY_OIDC,
        IDENTITY_DIRECTORY,
        GOVERNANCE_GIT, GOVERNANCE_PROMOTION,
        GOVERNANCE_PROMOTION_INBOUND, OPERATOR, PLATFORM
    }

    /**
     * Inbound-verify purposes: the value never leaves this
     * machine, so no destination may (or must) be declared.
     * Every other tenant purpose is outbound and requires the
     * exact destination.
     */
    public static boolean isInboundPurpose(Purpose purpose) {
        return purpose == Purpose.CHANNEL_INBOUND
                || purpose == Purpose.GOVERNANCE_PROMOTION_INBOUND;
    }

    public enum Origin {
        TENANT_AUTHORED, OPERATOR_CONFIG, PLATFORM_INTERNAL
    }

    /**
     * Exact outbound destination a secret is bound to: scheme + host
     * + effective port, normalised (lowercase, trailing dot stripped,
     * IDN to punycode, IPv6 brackets stripped) so spelling variants
     * of the same host compare equal and different hosts never do.
     * No wildcards exist anywhere in this contract.
     */
    public record Destination(String scheme, String host, int port) {

        public Destination {
            scheme = scheme == null ? null
                    : scheme.trim().toLowerCase(Locale.ROOT);
            host = normalizeHost(host);
            if (port <= 0) {
                port = defaultPort(scheme);
            }
        }

        public static Destination of(String scheme, String host, int port) {
            if (scheme == null || scheme.isBlank()
                    || host == null || host.isBlank()) {
                return null;
            }
            Destination destination = new Destination(scheme, host, port);
            return destination.host() == null
                    || destination.host().isBlank()
                    || destination.port() <= 0 ? null : destination;
        }

        /**
         * Destination of a URL the secret will be sent to, or null
         * when the URL has no parseable host (callers must then fail
         * closed — never substitute a wildcard). Handles plain
         * {@code scheme://host[:port]/...} and JDBC URLs
         * ({@code jdbc:<sub>://host[:port]/...}, scheme = subprotocol).
         */
        public static Destination fromUrl(String url) {
            if (url == null || url.isBlank()) {
                return null;
            }
            String value = url.trim();
            if (value.toLowerCase(Locale.ROOT).startsWith("jdbc:")) {
                value = value.substring("jdbc:".length());
            }
            try {
                URI uri = URI.create(value);
                if (uri.getScheme() == null || uri.getHost() == null) {
                    return null;
                }
                return of(uri.getScheme(), uri.getHost(), uri.getPort());
            } catch (IllegalArgumentException e) {
                return null;
            }
        }

        static String normalizeHost(String host) {
            if (host == null) {
                return null;
            }
            String value = host.trim().toLowerCase(Locale.ROOT);
            if (value.startsWith("[") && value.endsWith("]")) {
                value = value.substring(1, value.length() - 1);
            }
            while (value.endsWith(".")) {
                value = value.substring(0, value.length() - 1);
            }
            if (value.isBlank() || value.contains(" ")
                    || value.contains("/") || value.contains("@")
                    || value.contains("%")) {
                return null;
            }
            try {
                return IDN.toASCII(value, IDN.ALLOW_UNASSIGNED)
                        .toLowerCase(Locale.ROOT);
            } catch (IllegalArgumentException e) {
                return null;
            }
        }

        static int defaultPort(String scheme) {
            if (scheme == null) {
                return -1;
            }
            return switch (scheme) {
                case "https", "wss" -> 443;
                case "http", "ws" -> 80;
                case "smtp" -> 25;
                case "smtps" -> 465;
                case "imap" -> 143;
                case "imaps" -> 993;
                case "postgresql", "postgres" -> 5432;
                case "mysql", "mariadb" -> 3306;
                case "sqlserver" -> 1433;
                case "oracle" -> 1521;
                case "kafka" -> 9092;
                case "amqp" -> 5672;
                case "amqps" -> 5671;
                case "ldap" -> 389;
                case "ldaps" -> 636;
                case "ssh", "git-ssh" -> 22;
                case "git" -> 9418;
                default -> -1;
            };
        }

        @Override
        public String toString() {
            return scheme + "://" + host + ":" + port;
        }
    }

    public SecretContext {
        Objects.requireNonNull(purpose, "purpose");
        Objects.requireNonNull(origin, "origin");
        tenantId = tenantId == null || tenantId.isBlank()
                ? null : tenantId.trim();
    }

    /** Tenant-authored reference; destination null only for inbound. */
    public static SecretContext tenant(String tenantId, Purpose purpose,
                                       Destination destination) {
        return new SecretContext(tenantId, purpose, destination,
                Origin.TENANT_AUTHORED);
    }

    /** Operator-configured reference (properties/environment). */
    public static SecretContext operator(Purpose purpose) {
        return new SecretContext(null, purpose, null,
                Origin.OPERATOR_CONFIG);
    }

    /** Operator-configured reference with a known destination. */
    public static SecretContext operator(Purpose purpose,
                                         Destination destination) {
        return new SecretContext(null, purpose, destination,
                Origin.OPERATOR_CONFIG);
    }

    /** Platform-internal material (session key, bootstrap, ...). */
    public static SecretContext platform(Purpose purpose) {
        return new SecretContext(null, purpose, null,
                Origin.PLATFORM_INTERNAL);
    }

    public boolean isTenantAuthored() {
        return origin == Origin.TENANT_AUTHORED;
    }

    /** Inbound-verify purpose: destination must be absent. */
    public boolean isInbound() {
        return isInboundPurpose(purpose);
    }
}
