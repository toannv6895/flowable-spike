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
import com.example.spike.secrets.api.SecretContext;
import com.example.spike.secrets.api.SecretLookup;
import com.example.spike.secrets.api.SecretRefs;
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
 *
 * <p>P0 residual (secret scope): every resolution carries a
 * {@link SecretContext}. A tenant-authored {@code secret://<name>}
 * resolves only through an operator binding
 * ({@code spike.secrets.bindings.<tenant>.<purpose>.<name>}) whose
 * exact destinations contain the context destination; no binding,
 * wrong tenant/purpose/destination and unknown name are
 * indistinguishable failures (no oracle, raw reference never echoed
 * in messages). Legacy config/env/store fallbacks remain only for
 * operator/platform origins — and, in dev only
 * ({@code spike.secrets.tenant-scope.enforce} unset/false), for
 * tenant references without a binding, with a one-time warning.
 * Explicit {@code enforce=false} outside dev fails startup.
 */
@Component
public class PlatformSecretResolver implements SecretLookup {

    public static final String PREFIX = "secret://";
    public record Resolved(String value, String source, String version,
                           Instant expiresAt) {
    }

    private record Cached(Resolved resolved) {
    }

    // JDK logger: the secrets module deliberately has no logging
    // dependency in its generated pom.
    private static final System.Logger LOG =
            System.getLogger(PlatformSecretResolver.class.getName());

    /** Indistinguishable tenant-scope failure (no oracle). */
    static final String GENERIC_FAILURE =
            "Secret not found for the requested scope";
    private static final int MAX_CACHE_ENTRIES = 1024;
    private static final long MAX_CACHE_TTL_SECONDS = 3600;
    private static final java.util.Set<String> METADATA_HOSTS =
            java.util.Set.of("169.254.169.254", "fd00:ec2::254",
                    "metadata.google.internal", "metadata",
                    "instance-data");

    private record BindingKey(String tenantId,
                              SecretContext.Purpose purpose, String name) {
    }

    private record ParsedBinding(String backendRef,
                                 java.util.Set<SecretContext.Destination>
                                         destinations) {
    }

    private final Environment environment;
    private final SecretVaultProperties properties;
    private final SecretHttpTransport transport;
    private final ObjectMapper objectMapper = new ObjectMapper();
    private final Map<String, Cached> cache = new ConcurrentHashMap<>();
    private final Object cacheMissLock = new Object();
    private final java.util.Set<String> warnedUnbound =
            ConcurrentHashMap.newKeySet();
    private final boolean tenantScopeEnforced;
    private final Map<BindingKey, ParsedBinding> bindings;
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
                    "TENANT_SECRET_ENCRYPTION_KEY",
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
        this.tenantScopeEnforced = resolveEnforce(environment, properties);
        this.bindings = parseBindings(properties);
    }

    /**
     * Enforce resolution: explicit
     * {@code spike.secrets.tenant-scope.enforce} wins; unset means
     * dev off / everywhere else on. Explicit false outside dev is a
     * startup failure (same pattern as the sample gate) so a prod
     * deployment cannot silently reopen the global secret namespace.
     */
    static boolean resolveEnforce(Environment environment,
                                  SecretVaultProperties properties) {
        boolean dev = environment.acceptsProfiles(Profiles.of("dev"))
                || environment.getActiveProfiles().length == 0;
        String configured = environment.getProperty(
                "spike.secrets.tenant-scope.enforce");
        Boolean explicit;
        if (configured != null && !configured.isBlank()) {
            explicit = Boolean.parseBoolean(configured.trim());
        } else {
            explicit = properties.getTenantScope().getEnforce();
        }
        if (explicit == null) {
            return !dev;
        }
        if (!explicit && !dev) {
            throw new IllegalStateException(
                    "spike.secrets.tenant-scope.enforce=false is not "
                            + "allowed outside the dev profile; tenant "
                            + "secret scope must stay enforced");
        }
        return explicit;
    }

    /**
     * Parse + validate operator bindings at startup. Any malformed
     * binding fails startup naming the binding key (tenant/purpose/
     * name) only — never a backend path or value.
     */
    static Map<BindingKey, ParsedBinding> parseBindings(
            SecretVaultProperties properties) {
        Map<BindingKey, ParsedBinding> parsed = new LinkedHashMap<>();
        var byTenant = properties.getBindings();
        if (byTenant == null) {
            return Map.of();
        }
        byTenant.forEach((tenant, byPurpose) -> {
            if (tenant == null || tenant.isBlank()
                    || tenant.contains(".") || tenant.contains("/")
                    || tenant.contains(" ")) {
                throw new IllegalStateException(
                        "Invalid secret binding tenant '" + tenant
                                + "': tenant id must be one property "
                                + "segment");
            }
            if (byPurpose == null) {
                return;
            }
            byPurpose.forEach((purposeToken, byName) -> {
                SecretContext.Purpose purpose;
                try {
                    purpose = SecretContext.Purpose.valueOf(
                            purposeToken.trim().toUpperCase(
                                    java.util.Locale.ROOT)
                                    .replace('-', '_'));
                } catch (Exception e) {
                    throw new IllegalStateException(
                            "Invalid secret binding purpose '"
                                    + purposeToken + "' for tenant "
                                    + tenant);
                }
                if (purpose == SecretContext.Purpose.OPERATOR
                        || purpose == SecretContext.Purpose.PLATFORM) {
                    throw new IllegalStateException(
                            "Secret binding purpose " + purpose
                                    + " is not a tenant purpose (tenant "
                                    + tenant + ")");
                }
                if (byName == null) {
                    return;
                }
                byName.forEach((name, binding) -> {
                    String label = "spike.secrets.bindings." + tenant
                            + "." + purposeToken + "." + name;
                    if (SecretRefs.tenantName(
                            SecretRefs.PREFIX + name) == null) {
                        throw new IllegalStateException(
                                "Invalid secret binding name in "
                                        + label);
                    }
                    String backendRef = binding == null
                            || binding.getRef() == null ? null
                            : binding.getRef().trim();
                    SecretRefs.BackendRef backend =
                            SecretRefs.parseBackend(backendRef);
                    if (backend == null) {
                        throw new IllegalStateException(
                                "Invalid secret binding backend ref in "
                                        + label);
                    }
                    if ("env".equals(backend.scheme())
                            && isPlatformEnvDenied(backend.path())) {
                        throw new IllegalStateException(
                                "Secret binding " + label
                                        + " points at a platform "
                                        + "credential env name");
                    }
                    java.util.Set<SecretContext.Destination> destinations =
                            parseDestinations(label, purpose,
                                    binding.getDestinations());
                    BindingKey key = new BindingKey(tenant.trim(),
                            purpose, name);
                    if (parsed.put(key, new ParsedBinding(backendRef,
                            destinations)) != null) {
                        throw new IllegalStateException(
                                "Duplicate secret binding " + label);
                    }
                });
            });
        });
        return Map.copyOf(parsed);
    }

    private static java.util.Set<SecretContext.Destination>
            parseDestinations(String label,
                              SecretContext.Purpose purpose,
                              String destinations) {
        java.util.Set<SecretContext.Destination> parsed =
                new java.util.HashSet<>();
        if (destinations != null && !destinations.isBlank()) {
            for (String part : destinations.split(",")) {
                String value = part.trim();
                if (value.contains("*")) {
                    throw new IllegalStateException(
                            "Secret binding " + label
                                    + " destination must be exact, "
                                    + "wildcards are not allowed");
                }
                java.net.URI uri;
                try {
                    uri = java.net.URI.create(value);
                } catch (IllegalArgumentException e) {
                    uri = null;
                }
                SecretContext.Destination destination =
                        SecretContext.Destination.fromUrl(value);
                if (destination == null || uri == null
                        || uri.getUserInfo() != null
                        || uri.getQuery() != null
                        || uri.getFragment() != null) {
                    throw new IllegalStateException(
                            "Invalid secret binding destination in "
                                    + label);
                }
                if (METADATA_HOSTS.contains(destination.host())) {
                    throw new IllegalStateException(
                            "Secret binding " + label
                                    + " destination is a metadata host");
                }
                parsed.add(destination);
            }
        }
        boolean inbound = purpose
                == SecretContext.Purpose.CHANNEL_INBOUND;
        if (inbound && !parsed.isEmpty()) {
            throw new IllegalStateException(
                    "Secret binding " + label
                            + " is channel-inbound and must not declare "
                            + "destinations");
        }
        if (!inbound && parsed.isEmpty()) {
            throw new IllegalStateException(
                    "Secret binding " + label
                            + " must declare exact destinations");
        }
        return java.util.Set.copyOf(parsed);
    }

    private static boolean isPlatformEnvDenied(String name) {
        String upper = name.toUpperCase(java.util.Locale.ROOT);
        return PLATFORM_ENV_DENYLIST.contains(upper)
                || PLATFORM_ENV_DENY_SUFFIXES.stream()
                        .anyMatch(upper::endsWith);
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
        return SecretRefs.isReference(value);
    }

    @Override
    public boolean isTenantScopeEnforced() {
        return tenantScopeEnforced;
    }

    @Override
    public boolean hasTenantBinding(SecretContext context,
                                    String secretRef) {
        if (context == null || !context.isTenantAuthored()
                || context.tenantId() == null) {
            return false;
        }
        String name = SecretRefs.tenantName(secretRef);
        if (name == null || !destinationShapeOk(context)) {
            return false;
        }
        ParsedBinding binding = bindings.get(new BindingKey(
                context.tenantId(), context.purpose(), name));
        return binding != null && (context.purpose()
                == SecretContext.Purpose.CHANNEL_INBOUND
                || binding.destinations().contains(context.destination()));
    }

    private static boolean destinationShapeOk(SecretContext context) {
        return context.purpose()
                == SecretContext.Purpose.CHANNEL_INBOUND
                ? context.destination() == null
                : context.destination() != null;
    }

    /** Resolved value, or null when blank/not found/out of scope. */
    @Override
    public String resolveOrNull(SecretContext context, String secretRef) {
        try {
            Resolved resolved = resolve(context, secretRef);
            return resolved == null ? null : resolved.value();
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** Resolved value + source/version metadata; null for blank refs. */
    public Resolved resolve(SecretContext context, String secretRef) {
        if (secretRef == null || secretRef.isBlank()) {
            return null;
        }
        if (context == null) {
            throw new SecretResolutionException(GENERIC_FAILURE);
        }
        if (context.isTenantAuthored()) {
            return resolveTenant(context, secretRef);
        }
        String ref = secretRef.trim();
        SecretRefs.BackendRef backend = SecretRefs.parseBackend(ref);
        if (backend == null) {
            throw new SecretResolutionException(
                    "Secret must be a secret:// reference, not a plain value");
        }
        return resolveBackend(context, ref, backend, false);
    }

    private Resolved resolveTenant(SecretContext context, String secretRef) {
        String name = SecretRefs.tenantName(secretRef);
        if (name == null || context.tenantId() == null
                || context.purpose() == SecretContext.Purpose.OPERATOR
                || context.purpose() == SecretContext.Purpose.PLATFORM
                || !destinationShapeOk(context)) {
            return tenantFallbackOrFail(context, secretRef, name,
                    "INVALID_SCOPE");
        }
        ParsedBinding binding = bindings.get(new BindingKey(
                context.tenantId(), context.purpose(), name));
        if (binding == null) {
            return tenantFallbackOrFail(context, secretRef, name,
                    "NO_BINDING");
        }
        if (context.purpose()
                != SecretContext.Purpose.CHANNEL_INBOUND
                && !binding.destinations()
                        .contains(context.destination())) {
            // A binding exists: enforce it even in dev, so a wrong
            // destination never falls back to the legacy namespace.
            auditTenantDeny(context, name, "DESTINATION_MISMATCH");
            throw new SecretResolutionException(GENERIC_FAILURE);
        }
        try {
            return resolveBackend(context, binding.backendRef(),
                    SecretRefs.parseBackend(binding.backendRef()), true);
        } catch (SecretResolutionException e) {
            // Backend existence/shape must not become an oracle.
            auditTenantDeny(context, name, "BACKEND_UNAVAILABLE");
            throw new SecretResolutionException(GENERIC_FAILURE);
        }
    }

    private Resolved tenantFallbackOrFail(SecretContext context,
                                          String secretRef, String name,
                                          String reason) {
        if (tenantScopeEnforced) {
            auditTenantDeny(context, name, reason);
            throw new SecretResolutionException(GENERIC_FAILURE);
        }
        // Dev only: legacy namespace, warned once per scope+name.
        String warnKey = context.tenantId() + "|" + context.purpose()
                + "|" + secretRef.trim();
        if (warnedUnbound.add(warnKey)) {
            LOG.log(System.Logger.Level.WARNING,
                    "Tenant secret scope not enforced (dev): tenant={0} "
                            + "purpose={1} ref-name={2} reason={3}; "
                            + "register spike.secrets.bindings before prod",
                    context.tenantId(), context.purpose(),
                    name == null ? "<non-canonical>" : name, reason);
        }
        String ref = secretRef.trim();
        SecretRefs.BackendRef backend = SecretRefs.parseBackend(ref);
        if (backend == null) {
            throw new SecretResolutionException(GENERIC_FAILURE);
        }
        return resolveBackend(context, ref, backend, false);
    }

    private void auditTenantDeny(SecretContext context, String name,
                                 String reason) {
        LOG.log(System.Logger.Level.WARNING,
                "Tenant secret resolve denied: tenant={0} purpose={1} "
                        + "destination={2} name={3} reason={4}",
                context.tenantId(), context.purpose(),
                context.destination() == null ? "-"
                        : context.destination().host(),
                name == null ? "<non-canonical>" : name, reason);
    }

    /**
     * Resolve a backend reference with the scoped cache. The scope
     * check has already happened before this point, so a cache hit
     * can never bypass tenant/purpose/destination authorization;
     * the cache key additionally carries the full context so two
     * scopes never share an entry.
     */
    private Resolved resolveBackend(SecretContext context, String ref,
                                    SecretRefs.BackendRef backend,
                                    boolean fromBinding) {
        String cacheKey = context.origin() + "|" + context.tenantId()
                + "|" + context.purpose() + "|" + context.destination()
                + "|" + ref;
        Instant now = clock.instant();
        Cached cached = cache.get(cacheKey);
        if (cached != null && cached.resolved().expiresAt() != null
                && now.isBefore(cached.resolved().expiresAt())) {
            return cached.resolved();
        }
        if (cached != null) {
            cache.remove(cacheKey, cached);
        }
        // Serialize cache misses: no stampede into the store when a
        // popular secret expires; hits stay lock-free above.
        synchronized (cacheMissLock) {
            cached = cache.get(cacheKey);
            now = clock.instant();
            if (cached != null && cached.resolved().expiresAt() != null
                    && now.isBefore(cached.resolved().expiresAt())) {
                return cached.resolved();
            }
            Resolved resolved = resolveUncached(backend, fromBinding);
            if (resolved != null && !"env".equals(resolved.source())
                    && !"config".equals(resolved.source())) {
                long ttl = Math.min(MAX_CACHE_TTL_SECONDS,
                        Math.max(0, properties.getCacheTtlSeconds()));
                Resolved withExpiry = new Resolved(resolved.value(),
                        resolved.source(), resolved.version(),
                        ttl == 0 ? now : now.plusSeconds(ttl));
                if (ttl > 0) {
                    evictCache(now);
                    cache.put(cacheKey, new Cached(withExpiry));
                }
                return withExpiry;
            }
            return resolved;
        }
    }

    private void evictCache(Instant now) {
        cache.entrySet().removeIf(entry -> entry.getValue().resolved()
                .expiresAt() == null
                || !now.isBefore(entry.getValue().resolved().expiresAt()));
        while (cache.size() >= MAX_CACHE_ENTRIES) {
            var iterator = cache.keySet().iterator();
            if (!iterator.hasNext()) {
                return;
            }
            iterator.next();
            iterator.remove();
        }
    }

    /**
     * Drops cached values for one scope+reference (rotation/revoke);
     * next resolve re-reads the store. Binding changes themselves
     * are operator config and apply on restart, after which the
     * cache starts empty.
     */
    public void invalidate(SecretContext context, String secretRef) {
        if (context == null || secretRef == null) {
            return;
        }
        String prefix = context.origin() + "|" + context.tenantId()
                + "|" + context.purpose() + "|" + context.destination()
                + "|";
        cache.keySet().removeIf(key -> key.startsWith(prefix));
    }

    public void invalidateAll() {
        cache.clear();
        azureToken = null;
        azureTokenExpiry = null;
    }

    private Resolved resolveUncached(SecretRefs.BackendRef backend,
                                     boolean fromBinding) {
        String field = backend.field();
        if ("env".equals(backend.scheme())) {
            requireEnvAllowed(backend.path(), fromBinding);
            String value = env(backend.path());
            return value == null ? null
                    : new Resolved(value, "env", null, null);
        }
        if ("vault".equals(backend.scheme())) {
            requireStorePathAllowed(backend.path());
            return fromVault(backend.path(), field);
        }
        if ("aws".equals(backend.scheme())) {
            requireStorePathAllowed(backend.path());
            return fromAws(backend.path(), field);
        }
        if ("azure".equals(backend.scheme())) {
            requireStorePathAllowed(backend.path());
            return fromAzure(backend.path());
        }
        // Legacy name: config/env first, external stores as fallback.
        String rest = backend.path();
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
            requireStorePathAllowed(rest);
            return fromVault(rest, field);
        }
        if (properties.getAws().isEnabled()) {
            requireStorePathAllowed(rest);
            return fromAws(rest, field);
        }
        if (properties.getAzure().isEnabled()) {
            requireStorePathAllowed(rest);
            return fromAzure(rest);
        }
        return null;
    }

    // ------------------------------------------------------------ Vault KV
    private Resolved fromVault(String path, String field) {
        var vault = properties.getVault();
        require(vault.isEnabled() && notBlank(vault.getAddress()),
                "Vault secret store is not enabled/configured");
        String token = bootstrap(vault.getTokenRef(), "VAULT_TOKEN");
        require(notBlank(token), "Vault token not configured");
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
        JsonNode body = getJson(url, headers);
        JsonNode data = body.path("data").path("data");
        String value = pickField(data, field);
        require(value != null, "Vault secret has no value");
        JsonNode metadata = body.path("data").path("metadata");
        String version = metadata.hasNonNull("version")
                ? metadata.get("version").asText() : null;
        return new Resolved(value, "vault", version, null);
    }

    // ------------------------------------------------- AWS Secrets Manager
    private Resolved fromAws(String name, String field) {
        var aws = properties.getAws();
        require(aws.isEnabled() && notBlank(aws.getRegion()),
                "AWS Secrets Manager is not enabled/configured");
        String accessKey = bootstrap(aws.getAccessKeyRef(),
                "AWS_ACCESS_KEY_ID");
        String secretKey = bootstrap(aws.getSecretKeyRef(),
                "AWS_SECRET_ACCESS_KEY");
        String sessionToken = bootstrap(aws.getSessionTokenRef(),
                "AWS_SESSION_TOKEN");
        require(notBlank(accessKey) && notBlank(secretKey),
                "AWS credentials not configured");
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
        JsonNode body = postJson(endpoint + "/", headers, payload);
        String secretString = text(body, "SecretString");
        require(secretString != null,
                "AWS secret has no SecretString");
        String value = secretString;
        if (field != null || secretString.trim().startsWith("{")) {
            try {
                JsonNode parsed = objectMapper.readTree(secretString);
                String picked = pickField(parsed, field);
                if (picked != null) {
                    value = picked;
                } else if (field != null) {
                    throw new SecretResolutionException(
                            "AWS secret field not found");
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
    private Resolved fromAzure(String name) {
        var azure = properties.getAzure();
        require(azure.isEnabled() && notBlank(azure.getVaultUrl()),
                "Azure Key Vault is not enabled/configured");
        String url = stripSlash(azure.getVaultUrl()) + "/secrets/"
                + URLEncoder.encode(name, StandardCharsets.UTF_8)
                .replace("+", "%20") + "?api-version=7.4";
        JsonNode body = getJson(url,
                Map.of("Authorization", "Bearer " + azureBearer()));
        String value = text(body, "value");
        require(value != null, "Azure secret has no value");
        String id = text(body, "id");
        String version = id != null && id.contains("/")
                ? id.substring(id.lastIndexOf('/') + 1) : null;
        return new Resolved(value, "azure", version, null);
    }

    private String azureBearer() {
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
                "Azure tenant/client not configured");
        String clientSecret = bootstrap(azure.getClientSecretRef(), null);
        require(notBlank(clientSecret),
                "Azure client secret not configured");
        String form = "grant_type=client_credentials"
                + "&client_id=" + formEncode(azure.getClientId().trim())
                + "&client_secret=" + formEncode(clientSecret)
                + "&scope=" + formEncode("https://vault.azure.net/.default");
        String url = "https://login.microsoftonline.com/"
                + azure.getTenantId().trim() + "/oauth2/v2.0/token";
        JsonNode body = postJson(url, Map.of("Content-Type",
                "application/x-www-form-urlencoded"), form);
        azureToken = text(body, "access_token");
        require(azureToken != null, "Azure token response has no token");
        long expires = body.hasNonNull("expires_in")
                ? body.get("expires_in").asLong(3600) : 3600;
        azureTokenExpiry = now.plusSeconds(Math.max(60, expires - 60));
        return azureToken;
    }

    // ------------------------------------------------------ scope guards
    /**
     * {@code secret://env/<name>} must not read platform
     * credentials. A binding backend pointing at a denylisted name
     * already failed startup and is refused here too — the operator
     * allowlist ({@code spike.secrets.env-allowlist}) is an escape
     * hatch only for direct operator/platform references (session
     * key), never for a tenant binding, and when set it restricts
     * direct env references to the listed names.
     */
    private void requireEnvAllowed(String name, boolean fromBinding) {
        if (fromBinding) {
            require(!isPlatformEnvDenied(name),
                    "Env secret is a platform credential");
            return;
        }
        java.util.Set<String> allowlist = csvProperty(
                "spike.secrets.env-allowlist");
        if (!allowlist.isEmpty()) {
            require(allowlist.contains(name),
                    "Env secret is not in spike.secrets.env-allowlist");
            return;
        }
        require(!isPlatformEnvDenied(name),
                "Env secret is a platform credential and cannot be "
                        + "referenced directly; operator may allowlist "
                        + "it via spike.secrets.env-allowlist");
    }

    /**
     * External-store paths refuse traversal spellings (canonical
     * parser); when the operator sets
     * {@code spike.secrets.store-path-prefixes}, every path must sit
     * under one prefix at a segment boundary — prefix
     * {@code tenant-a} does not match {@code tenant-a-evil/...}.
     */
    private void requireStorePathAllowed(String path) {
        require(SecretRefs.isStorePath(path),
                "Invalid secret store path");
        java.util.Set<String> prefixes = csvProperty(
                "spike.secrets.store-path-prefixes");
        if (!prefixes.isEmpty()) {
            require(prefixes.stream().anyMatch(prefix -> {
                String normalized = prefix.replaceAll("^/+|/+$", "");
                return path.equals(normalized)
                        || path.startsWith(normalized + "/");
            }), "Secret store path is outside "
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
            SecretRefs.BackendRef backend = SecretRefs.parseBackend(value);
            if (backend != null && "env".equals(backend.scheme())) {
                return env(backend.path());
            }
            if (backend != null && backend.isLegacy()) {
                String name = backend.path();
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

    private JsonNode getJson(String url, Map<String, String> headers) {
        return sendJson("GET", url, headers, null);
    }

    private JsonNode postJson(String url, Map<String, String> headers,
                              String body) {
        return sendJson("POST", url, headers, body);
    }

    private JsonNode sendJson(String method, String url,
                              Map<String, String> headers, String body) {
        try {
            var response = transport.send(method, url, headers, body);
            if (response.status() < 200 || response.status() >= 300) {
                throw new SecretResolutionException(
                        "Secret store returned HTTP "
                                + response.status());
            }
            return objectMapper.readTree(response.body());
        } catch (SecretResolutionException e) {
            throw e;
        } catch (Exception e) {
            throw new SecretResolutionException(
                    "Secret store call failed: "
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
        StringBuilder out = new StringBuilder("\"");
        for (char c : value.toCharArray()) {
            switch (c) {
                case '"' -> out.append("\\\"");
                case '\\' -> out.append("\\\\");
                default -> {
                    if (c < 0x20) {
                        out.append(String.format("\\u%04x", (int) c));
                    } else {
                        out.append(c);
                    }
                }
            }
        }
        return out.append('"').toString();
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
