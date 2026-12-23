package com.example.spike.secrets.application;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.EnumerablePropertySource;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.core.env.PropertySource;
import org.springframework.stereotype.Component;
import com.example.spike.secrets.api.SecretLookup;
import com.example.spike.secrets.infrastructure.SecretVaultProperties;
import com.example.spike.secrets.infrastructure.SecretHttpTransport;

/**
 * Platform secret resolver. Reference schemes (models/config only ever
 * store the reference, never a plain value):
 * <ul>
 *   <li>{@code secret://name} — legacy: config
 *       {@code sr.secrets.<name>} / {@code spike.secrets.values.<name>}
 *       or env {@code SR_SECRET_<NAME>}; when absent and an external
 *       store is enabled, falls through to Vault, then AWS, then Azure
 *       (name = path/secret name).</li>
 *   <li>{@code secret://env/ENV_NAME} — environment variable directly.</li>
 *   <li>{@code secret://vault/<path>[#field]} — HashiCorp Vault KV v2
 *       ({@code GET /v1/<mount>/data/<path>}); field defaults to
 *       {@code value}, else the single/first string field.</li>
 *   <li>{@code secret://aws/<name>[#field]} — AWS Secrets Manager
 *       GetSecretValue (SigV4-signed HTTPS, no SDK dependency);
 *       SecretString JSON field or the raw string.</li>
 *   <li>{@code secret://azure/<name>} — Azure Key Vault
 *       {@code GET /secrets/<name>}; bearer from access-token ref or
 *       client-credentials.</li>
 * </ul>
 * External values are cached for {@code spike.secrets.cache-ttl-seconds}
 * (rotation = TTL expiry or {@link #invalidate}); values are never
 * logged or returned by any API.
 *
 * <p>P0 hardening (design §3.4 + adversarial P0-09), format unchanged:
 * in {@code prod}, legacy secret values ({@code sr.secrets.*},
 * {@code spike.secrets.values.*}, {@code spike.eventregistry.secrets.*},
 * {@code spike.notification.secrets.*}) coming from a properties/yaml
 * <em>file</em> fail startup (env / external store stay legal);
 * {@code secret://env/<name>} refuses platform credential env names
 * unless the operator allowlists them
 * ({@code spike.secrets.env-allowlist}); vault/aws/azure paths refuse
 * {@code ..} traversal and, when the operator sets
 * {@code spike.secrets.store-path-prefixes}, must sit under one of
 * those prefixes; unknown schemes fail closed. Full tenant/purpose/
 * destination scoping needs a {@code SecretLookup} contract change
 * (carry-over, see dev D report).
 */
@Component
public class PlatformSecretResolver implements SecretLookup {

    public static final String PREFIX = "secret://";
    public record Resolved(String value, String source, String version,
                           Instant expiresAt) {
    }

    private record Cached(Resolved resolved) {
    }

    private final Environment environment;
    private final SecretVaultProperties properties;
    private final SecretHttpTransport transport;
    private final ObjectMapper objectMapper = new ObjectMapper();
    private final Map<String, Cached> cache = new ConcurrentHashMap<>();
    private volatile String azureToken;
    private volatile Instant azureTokenExpiry;
    private Clock clock = Clock.systemUTC();

    /** Legacy config prefixes whose values must not live in a file. */
    private static final java.util.List<String> LEGACY_FILE_PREFIXES =
            java.util.List.of("sr.secrets.", "spike.secrets.values.",
                    "spike.eventregistry.secrets.",
                    "spike.notification.secrets.");

    /**
     * Platform credential env names a designer-authored
     * {@code secret://env/...} must never read (P0-09). The operator
     * can still allowlist a name explicitly.
     */
    private static final java.util.Set<String> PLATFORM_ENV_DENYLIST =
            java.util.Set.of("SPRING_DATASOURCE_PASSWORD",
                    "SPRING_DATASOURCE_USERNAME", "AWS_ACCESS_KEY_ID",
                    "AWS_SECRET_ACCESS_KEY", "AWS_SESSION_TOKEN",
                    "VAULT_TOKEN", "SESSION_ENCRYPTION_KEY",
                    "IDENTITY_SESSION_ENCRYPTION_KEY_REF",
                    "AZURE_CLIENT_SECRET", "GOOGLE_APPLICATION_CREDENTIALS");
    private static final java.util.List<String> PLATFORM_ENV_DENY_SUFFIXES =
            java.util.List.of("_PASSWORD", "_SECRET_ACCESS_KEY",
                    "_PRIVATE_KEY", "_CLIENT_SECRET");

    @Autowired
    public PlatformSecretResolver(Environment environment,
                                  SecretVaultProperties properties,
                                  SecretHttpTransport transport) {
        this.environment = environment;
        this.properties = properties;
        this.transport = transport;
        validateNoLegacyFileSecrets(environment);
    }

    /**
     * Prod startup guard: legacy secret values in a properties/yaml
     * file are plaintext at rest in the artifact/repo — fail, naming
     * the property only (never the value). Env/system/command-line
     * sources and {@code ${...}} placeholder references pass.
     */
    static void validateNoLegacyFileSecrets(Environment environment) {
        if (!environment.acceptsProfiles(Profiles.of("prod"))
                || !(environment instanceof ConfigurableEnvironment config)) {
            return;
        }
        for (PropertySource<?> source : config.getPropertySources()) {
            if (!isFileSource(source)
                    || !(source instanceof EnumerablePropertySource<?> enumerable)) {
                continue;
            }
            for (String name : enumerable.getPropertyNames()) {
                if (LEGACY_FILE_PREFIXES.stream().noneMatch(name::startsWith)) {
                    continue;
                }
                Object raw = enumerable.getProperty(name);
                String value = raw == null ? null : raw.toString();
                if (value == null || value.isBlank()
                        || value.trim().startsWith("${")) {
                    continue;
                }
                throw new IllegalStateException(
                        "Legacy secret property '" + name + "' is set in a "
                                + "config file; in prod legacy secrets must "
                                + "come from env or an external secret store");
            }
        }
    }

    private static boolean isFileSource(PropertySource<?> source) {
        String name = source.getName();
        String type = source.getClass().getName();
        return name.contains("applicationConfig")
                || type.contains("OriginTracked")
                || name.matches(".*\\.(properties|ya?ml)(\\].*)?");
    }

    /** Test constructor with a controllable clock. */
    PlatformSecretResolver(Environment environment,
                           SecretVaultProperties properties,
                           SecretHttpTransport transport, Clock clock) {
        this(environment, properties, transport);
        this.clock = clock;
    }

    @Override
    public boolean isReference(String value) {
        return isSecretReference(value);
    }

    private static boolean isSecretReference(String value) {
        return value != null && value.trim().startsWith(PREFIX)
                && value.trim().length() > PREFIX.length();
    }

    /** Resolved value, or null when blank/not found. Never throws. */
    public String resolveOrNull(String secretRef) {
        try {
            Resolved resolved = resolve(secretRef);
            return resolved == null ? null : resolved.value();
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** Resolved value + source/version metadata; null for blank refs. */
    public Resolved resolve(String secretRef) {
        if (secretRef == null || secretRef.isBlank()) {
            return null;
        }
        String ref = secretRef.trim();
        if (!isReference(ref)) {
            throw new SecretResolutionException(
                    "Secret must be a secret:// reference, not a plain value");
        }
        Cached cached = cache.get(ref);
        Instant now = clock.instant();
        if (cached != null && cached.resolved().expiresAt() != null
                && now.isBefore(cached.resolved().expiresAt())) {
            return cached.resolved();
        }
        Resolved resolved = resolveUncached(ref);
        if (resolved != null && !"env".equals(resolved.source())
                && !"config".equals(resolved.source())) {
            long ttl = Math.max(0, properties.getCacheTtlSeconds());
            Resolved withExpiry = new Resolved(resolved.value(),
                    resolved.source(), resolved.version(),
                    ttl == 0 ? now : now.plusSeconds(ttl));
            if (ttl > 0) {
                cache.put(ref, new Cached(withExpiry));
            }
            return withExpiry;
        }
        return resolved;
    }

    /** Drops a cached value (rotation); next resolve re-reads the store. */
    public void invalidate(String secretRef) {
        if (secretRef != null) {
            cache.remove(secretRef.trim());
        }
    }

    public void invalidateAll() {
        cache.clear();
        azureToken = null;
        azureTokenExpiry = null;
    }

    private Resolved resolveUncached(String ref) {
        String rest = ref.substring(PREFIX.length());
        String field = null;
        int hash = rest.indexOf('#');
        if (hash >= 0) {
            field = rest.substring(hash + 1);
            rest = rest.substring(0, hash);
        }
        if (rest.startsWith("env/")) {
            String name = rest.substring(4);
            requireEnvAllowed(name, ref);
            String value = env(name);
            return value == null ? null
                    : new Resolved(value, "env", null, null);
        }
        if (rest.startsWith("vault/")) {
            requireStorePathAllowed(rest.substring(6), ref);
            return fromVault(rest.substring(6), field, ref);
        }
        if (rest.startsWith("aws/")) {
            requireStorePathAllowed(rest.substring(4), ref);
            return fromAws(rest.substring(4), field, ref);
        }
        if (rest.startsWith("azure/")) {
            requireStorePathAllowed(rest.substring(6), ref);
            return fromAzure(rest.substring(6), ref);
        }
        if (rest.contains("/") || rest.contains("..")) {
            // Unknown scheme / traversal: fail closed instead of
            // treating it as a legacy config name (P0-09).
            throw new SecretResolutionException(
                    "Unsupported secret reference scheme in " + ref);
        }
        // Legacy name: config/env first, external stores as fallback.
        String value = environment.getProperty("sr.secrets." + rest);
        if (value == null) {
            value = environment.getProperty("spike.secrets.values." + rest);
        }
        if (value != null && !value.isBlank()) {
            return new Resolved(value, "config", null, null);
        }
        value = env("SR_SECRET_" + envName(rest));
        if (value != null) {
            return new Resolved(value, "env", null, null);
        }
        if (properties.getVault().isEnabled()) {
            requireStorePathAllowed(rest, ref);
            return fromVault(rest, field, ref);
        }
        if (properties.getAws().isEnabled()) {
            requireStorePathAllowed(rest, ref);
            return fromAws(rest, field, ref);
        }
        if (properties.getAzure().isEnabled()) {
            requireStorePathAllowed(rest, ref);
            return fromAzure(rest, ref);
        }
        return null;
    }

    // ------------------------------------------------------------ Vault KV
    private Resolved fromVault(String path, String field, String ref) {
        var vault = properties.getVault();
        require(vault.isEnabled() && notBlank(vault.getAddress()),
                "Vault secret store is not enabled/configured for " + ref);
        String token = bootstrap(vault.getTokenRef(), "VAULT_TOKEN");
        require(notBlank(token), "Vault token not configured for " + ref);
        String mount = blank(vault.getMount(), "secret");
        String prefix = vault.getPathPrefix() == null ? ""
                : vault.getPathPrefix().replaceAll("^/+|/+$", "");
        String fullPath = (prefix.isEmpty() ? "" : prefix + "/")
                + path.replaceAll("^/+", "");
        String url = stripSlash(vault.getAddress()) + "/v1/" + mount
                + "/data/" + encodePath(fullPath);
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("X-Vault-Token", token);
        if (notBlank(vault.getNamespace())) {
            headers.put("X-Vault-Namespace", vault.getNamespace().trim());
        }
        JsonNode body = getJson(url, headers, ref);
        JsonNode data = body.path("data").path("data");
        String value = pickField(data, field);
        require(value != null, "Vault secret has no value for " + ref);
        JsonNode metadata = body.path("data").path("metadata");
        String version = metadata.hasNonNull("version")
                ? metadata.get("version").asText() : null;
        return new Resolved(value, "vault", version, null);
    }

    // ------------------------------------------------- AWS Secrets Manager
    private Resolved fromAws(String name, String field, String ref) {
        var aws = properties.getAws();
        require(aws.isEnabled() && notBlank(aws.getRegion()),
                "AWS Secrets Manager is not enabled/configured for " + ref);
        String accessKey = bootstrap(aws.getAccessKeyRef(),
                "AWS_ACCESS_KEY_ID");
        String secretKey = bootstrap(aws.getSecretKeyRef(),
                "AWS_SECRET_ACCESS_KEY");
        String sessionToken = bootstrap(aws.getSessionTokenRef(),
                "AWS_SESSION_TOKEN");
        require(notBlank(accessKey) && notBlank(secretKey),
                "AWS credentials not configured for " + ref);
        String region = aws.getRegion().trim();
        String endpoint = notBlank(aws.getEndpoint())
                ? stripSlash(aws.getEndpoint())
                : "https://secretsmanager." + region + ".amazonaws.com";
        String payload = "{\"SecretId\":" + jsonString(name) + "}";
        Map<String, String> headers = sigV4Headers(endpoint, region,
                accessKey, secretKey, sessionToken, payload);
        headers.put("Content-Type", "application/x-amz-json-1.1");
        headers.put("X-Amz-Target",
                "secretsmanager.GetSecretValue");
        JsonNode body = postJson(endpoint + "/", headers, payload, ref);
        String secretString = text(body, "SecretString");
        require(secretString != null,
                "AWS secret has no SecretString for " + ref);
        String value = secretString;
        if (field != null || secretString.trim().startsWith("{")) {
            try {
                JsonNode parsed = objectMapper.readTree(secretString);
                String picked = pickField(parsed, field);
                if (picked != null) {
                    value = picked;
                } else if (field != null) {
                    throw new SecretResolutionException(
                            "AWS secret field not found for " + ref);
                }
            } catch (SecretResolutionException e) {
                throw e;
            } catch (Exception ignored) {
                // Raw string secret.
            }
        }
        return new Resolved(value, "aws", text(body, "VersionId"), null);
    }

    /** SigV4 headers for the Secrets Manager JSON API (POST /). */
    Map<String, String> sigV4Headers(String endpoint, String region,
                                     String accessKey, String secretKey,
                                     String sessionToken, String payload) {
        try {
            Instant now = clock.instant();
            String amzDate = DateTimeFormatter
                    .ofPattern("yyyyMMdd'T'HHmmss'Z'")
                    .withZone(ZoneOffset.UTC).format(now);
            String date = amzDate.substring(0, 8);
            String host = java.net.URI.create(endpoint).getHost();
            int port = java.net.URI.create(endpoint).getPort();
            if (port > 0) {
                host = host + ":" + port;
            }
            String payloadHash = sha256Hex(payload);
            String canonicalHeaders = "content-type:"
                    + "application/x-amz-json-1.1\n"
                    + "host:" + host + "\n"
                    + "x-amz-date:" + amzDate + "\n"
                    + "x-amz-target:secretsmanager.GetSecretValue\n";
            String signedHeaders =
                    "content-type;host;x-amz-date;x-amz-target";
            String canonicalRequest = "POST\n/\n\n" + canonicalHeaders
                    + "\n" + signedHeaders + "\n" + payloadHash;
            String scope = date + "/" + region + "/secretsmanager/aws4_request";
            String toSign = "AWS4-HMAC-SHA256\n" + amzDate + "\n" + scope
                    + "\n" + sha256Hex(canonicalRequest);
            byte[] key = hmac(("AWS4" + secretKey)
                    .getBytes(StandardCharsets.UTF_8), date);
            key = hmac(key, region);
            key = hmac(key, "secretsmanager");
            key = hmac(key, "aws4_request");
            String signature = HexFormat.of().formatHex(hmac(key, toSign));
            Map<String, String> headers = new LinkedHashMap<>();
            headers.put("X-Amz-Date", amzDate);
            headers.put("Authorization", "AWS4-HMAC-SHA256 Credential="
                    + accessKey + "/" + scope + ", SignedHeaders="
                    + signedHeaders + ", Signature=" + signature);
            if (notBlank(sessionToken)) {
                headers.put("X-Amz-Security-Token", sessionToken);
            }
            return headers;
        } catch (SecretResolutionException e) {
            throw e;
        } catch (Exception e) {
            throw new SecretResolutionException(
                    "AWS SigV4 signing failed: " + e.getMessage());
        }
    }

    // ----------------------------------------------------- Azure Key Vault
    private Resolved fromAzure(String name, String ref) {
        var azure = properties.getAzure();
        require(azure.isEnabled() && notBlank(azure.getVaultUrl()),
                "Azure Key Vault is not enabled/configured for " + ref);
        String url = stripSlash(azure.getVaultUrl()) + "/secrets/"
                + URLEncoder.encode(name, StandardCharsets.UTF_8)
                .replace("+", "%20") + "?api-version=7.4";
        JsonNode body = getJson(url,
                Map.of("Authorization", "Bearer " + azureBearer(ref)), ref);
        String value = text(body, "value");
        require(value != null, "Azure secret has no value for " + ref);
        String id = text(body, "id");
        String version = id != null && id.contains("/")
                ? id.substring(id.lastIndexOf('/') + 1) : null;
        return new Resolved(value, "azure", version, null);
    }

    private String azureBearer(String ref) {
        var azure = properties.getAzure();
        String direct = bootstrap(azure.getAccessTokenRef(), null);
        if (notBlank(direct)) {
            return direct;
        }
        Instant now = clock.instant();
        if (azureToken != null && azureTokenExpiry != null
                && now.isBefore(azureTokenExpiry)) {
            return azureToken;
        }
        require(notBlank(azure.getTenantId())
                        && notBlank(azure.getClientId()),
                "Azure tenant/client not configured for " + ref);
        String clientSecret = bootstrap(azure.getClientSecretRef(), null);
        require(notBlank(clientSecret),
                "Azure client secret not configured for " + ref);
        String form = "grant_type=client_credentials"
                + "&client_id=" + formEncode(azure.getClientId().trim())
                + "&client_secret=" + formEncode(clientSecret)
                + "&scope=" + formEncode("https://vault.azure.net/.default");
        String url = "https://login.microsoftonline.com/"
                + azure.getTenantId().trim() + "/oauth2/v2.0/token";
        JsonNode body = postJson(url, Map.of("Content-Type",
                "application/x-www-form-urlencoded"), form, ref);
        azureToken = text(body, "access_token");
        require(azureToken != null, "Azure token response has no token");
        long expires = body.hasNonNull("expires_in")
                ? body.get("expires_in").asLong(3600) : 3600;
        azureTokenExpiry = now.plusSeconds(Math.max(60, expires - 60));
        return azureToken;
    }

    // ------------------------------------------------------ scope guards
    /**
     * P0-09: {@code secret://env/<name>} from a designer-authored
     * definition must not read platform credentials. Operator
     * allowlist ({@code spike.secrets.env-allowlist}, comma-separated
     * names) is the explicit escape hatch; when it is set, only
     * allowlisted names resolve at all.
     */
    private void requireEnvAllowed(String name, String ref) {
        if (name == null || !name.matches("[A-Za-z_][A-Za-z0-9_]*")) {
            throw new SecretResolutionException(
                    "Invalid env secret name in " + ref);
        }
        java.util.Set<String> allowlist = csvProperty(
                "spike.secrets.env-allowlist");
        if (!allowlist.isEmpty()) {
            require(allowlist.contains(name),
                    "Env secret " + name + " is not in "
                            + "spike.secrets.env-allowlist");
            return;
        }
        String upper = name.toUpperCase(java.util.Locale.ROOT);
        boolean denied = PLATFORM_ENV_DENYLIST.contains(upper)
                || PLATFORM_ENV_DENY_SUFFIXES.stream()
                        .anyMatch(upper::endsWith);
        require(!denied, "Env secret " + name + " is a platform "
                + "credential and cannot be referenced from a definition; "
                + "operator may allowlist it via "
                + "spike.secrets.env-allowlist");
    }

    /**
     * P0-09: external-store paths refuse traversal; when the operator
     * sets {@code spike.secrets.store-path-prefixes} (comma-separated),
     * every vault/aws/azure path must sit under one prefix — the
     * tenant-scoping seam available without a contract change.
     */
    private void requireStorePathAllowed(String path, String ref) {
        require(path != null && !path.isBlank()
                        && !path.contains("..") && !path.contains("\\")
                        && !path.startsWith("/"),
                "Invalid secret store path in " + ref);
        java.util.Set<String> prefixes = csvProperty(
                "spike.secrets.store-path-prefixes");
        if (!prefixes.isEmpty()) {
            require(prefixes.stream().anyMatch(path::startsWith),
                    "Secret store path in " + ref + " is outside "
                            + "spike.secrets.store-path-prefixes");
        }
    }

    private java.util.Set<String> csvProperty(String name) {
        String value = environment.getProperty(name);
        if (value == null || value.isBlank()) {
            return java.util.Set.of();
        }
        java.util.Set<String> result = new java.util.HashSet<>();
        for (String part : value.split(",")) {
            if (!part.isBlank()) {
                result.add(part.trim());
            }
        }
        return result;
    }

    // -------------------------------------------------------------- helpers
    /**
     * Bootstrap credential: a secret://env/NAME or legacy secret://name
     * reference resolved from env/config only (no recursion into external
     * stores), a bare env-var name, or the default env var.
     */
    String bootstrap(String refOrEnvName, String defaultEnv) {
        if (notBlank(refOrEnvName)) {
            String value = refOrEnvName.trim();
            if (value.startsWith(PREFIX + "env/")) {
                return env(value.substring(PREFIX.length() + 4));
            }
            if (value.startsWith(PREFIX)) {
                String name = value.substring(PREFIX.length());
                String fromConfig = environment
                        .getProperty("sr.secrets." + name);
                return fromConfig != null ? fromConfig
                        : env("SR_SECRET_" + envName(name));
            }
            if (value.matches("[A-Z][A-Z0-9_]*")) {
                return env(value);
            }
            throw new SecretResolutionException(
                    "Bootstrap credential must be a secret:// reference "
                            + "or env var name, not a plain value");
        }
        return defaultEnv == null ? null : env(defaultEnv);
    }

    private String env(String name) {
        if (name == null || name.isBlank()) {
            return null;
        }
        String value = environment.getProperty(name.trim());
        if (value == null) {
            value = System.getenv(name.trim());
        }
        return value == null || value.isBlank() ? null : value;
    }

    private JsonNode getJson(String url, Map<String, String> headers,
                             String ref) {
        return sendJson("GET", url, headers, null, ref);
    }

    private JsonNode postJson(String url, Map<String, String> headers,
                              String body, String ref) {
        return sendJson("POST", url, headers, body, ref);
    }

    private JsonNode sendJson(String method, String url,
                              Map<String, String> headers, String body,
                              String ref) {
        try {
            var response = transport.send(method, url, headers, body);
            if (response.status() < 200 || response.status() >= 300) {
                throw new SecretResolutionException(
                        "Secret store returned HTTP " + response.status()
                                + " for " + ref);
            }
            return objectMapper.readTree(response.body());
        } catch (SecretResolutionException e) {
            throw e;
        } catch (Exception e) {
            throw new SecretResolutionException(
                    "Secret store call failed for " + ref + ": "
                            + e.getClass().getSimpleName());
        }
    }

    private String pickField(JsonNode node, String field) {
        if (node == null || !node.isObject()) {
            return null;
        }
        if (field != null && node.hasNonNull(field)) {
            return node.get(field).asText();
        }
        if (field != null) {
            return null;
        }
        if (node.hasNonNull("value")) {
            return node.get("value").asText();
        }
        for (var entry : node.properties()) {
            if (entry.getValue().isString()) {
                return entry.getValue().asText();
            }
        }
        return null;
    }

    private static String text(JsonNode node, String field) {
        return node != null && node.hasNonNull(field)
                ? node.get(field).asText() : null;
    }

    private static void require(boolean condition, String message) {
        if (!condition) {
            throw new SecretResolutionException(message);
        }
    }

    private static boolean notBlank(String value) {
        return value != null && !value.isBlank();
    }

    private static String blank(String value, String fallback) {
        return notBlank(value) ? value.trim() : fallback;
    }

    private static String stripSlash(String value) {
        return value.trim().replaceAll("/+$", "");
    }

    private static String encodePath(String path) {
        StringBuilder encoded = new StringBuilder();
        for (String segment : path.split("/")) {
            if (!encoded.isEmpty()) {
                encoded.append('/');
            }
            encoded.append(URLEncoder.encode(segment,
                    StandardCharsets.UTF_8).replace("+", "%20"));
        }
        return encoded.toString();
    }

    private static String formEncode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }

    private static String envName(String name) {
        return name.toUpperCase().replaceAll("[^A-Z0-9]", "_");
    }

    private static String jsonString(String value) {
        return '"' + value.replace("\\", "\\\\").replace("\"", "\\\"") + '"';
    }

    private static String sha256Hex(String value) throws Exception {
        return HexFormat.of().formatHex(MessageDigest
                .getInstance("SHA-256")
                .digest(value.getBytes(StandardCharsets.UTF_8)));
    }

    private static byte[] hmac(byte[] key, String data) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(key, "HmacSHA256"));
        return mac.doFinal(data.getBytes(StandardCharsets.UTF_8));
    }

    /** Resolution failure; message never contains a secret value. */
    public static class SecretResolutionException extends RuntimeException {
        public SecretResolutionException(String message) {
            super(message);
        }
    }
}
