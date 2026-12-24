package com.example.spike.secrets.application;

import java.net.URI;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

import com.example.spike.secrets.api.OAuthClientAdmin;
import com.example.spike.secrets.api.OAuthClientRuntime;
import com.example.spike.secrets.api.OAuthTokenRevocationPort;
import com.example.spike.secrets.api.SecretRefs;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/**
 * JDBC OAuth2 client registry (table {@code oauth_client}:
 * Flyway V43 under postgres, {@code OAuthClientSchemaInitializer}
 * with the same DDL where Flyway is off, i.e. dev/default).
 * Every statement carries the tenant predicate; a key that
 * exists only under another tenant is indistinguishable from a
 * missing one.
 *
 * <p>The row stores the client secret <em>reference</em> only —
 * {@code secret://tenant/<name>} or {@code secret://<name>} —
 * so this table, its API views and its audit rows can never
 * hold or echo a secret value. Token URLs are validated
 * syntactically here (https, host present, no userinfo or
 * fragment; no DNS resolution at save time, so saving is not a
 * network oracle); the egress decision stays at token-fetch
 * time in the Service Registry OPERATOR guard, which checks
 * the endpoint before the secret is resolved and pins the
 * checked addresses into the transport.
 *
 * <p>Revocation trigger: disabling an ACTIVE client,
 * rotating a credential-bearing field or deleting the client
 * denylists still-valid minted tokens and attempts RFC 7009
 * revocation through {@link OAuthTokenRevocationService}
 * (see {@link OAuthTokenRevocationPort}). The client row is
 * updated first, so runtime resolution stops immediately
 * even if the provider call fails or is still pending; the
 * outcome is visible via {@link #revocationSummary}. Each
 * incarnation of a key carries a {@code registration_id}
 * (assigned on create, kept across edits, new after
 * delete/recreate; rows predating V48 stay null until their
 * first edit) so a mint racing a delete/recreate cannot
 * pass as current.
 */
@Service
public class OAuthClientStoreService
        implements OAuthClientAdmin, OAuthClientRuntime {

    static final int MAX_LIST_ITEMS = 1000;
    private static final Pattern KEY_PATTERN = Pattern.compile(
            "[A-Za-z0-9][A-Za-z0-9_-]{0,63}");
    private static final Set<String> AUTH_METHODS = Set.of(
            AUTH_METHOD_POST, AUTH_METHOD_BASIC);
    private static final Set<String> STATUSES = Set.of(
            STATUS_ACTIVE, STATUS_DISABLED);
    private static final Set<String> MODES = Set.of(
            "NONE", "ON_BEHALF_OF", "TOKEN_EXCHANGE");
    private static final String COLUMNS =
            "client_key, display_name, token_url, "
                    + "token_exchange_url, client_id, "
                    + "client_secret_ref, auth_method, scope, "
                    + "audience, allowed_propagation_modes, "
                    + "status, version, created_by, updated_by, "
                    + "created_at, updated_at, revocation_url, "
                    + "registration_id";

    private final JdbcTemplate jdbc;
    private final OAuthTokenRevocationService revocation;
    private Clock clock = Clock.systemUTC();

    @Autowired
    public OAuthClientStoreService(JdbcTemplate jdbc,
            OAuthTokenRevocationService revocation) {
        this.jdbc = jdbc;
        this.revocation = revocation;
    }

    /** Hash-only ledger; provider revocation stays pending. */
    public OAuthClientStoreService(JdbcTemplate jdbc) {
        this(jdbc, new OAuthTokenRevocationService(jdbc));
    }

    /** Test constructor with a controllable clock. */
    OAuthClientStoreService(JdbcTemplate jdbc, Clock clock) {
        this(jdbc);
        this.clock = clock;
    }

    @Override
    public Listing list(String tenantId) {
        String tenant = requireTenant(tenantId);
        Long total = jdbc.queryForObject(
                "select count(*) from oauth_client "
                        + "where tenant_id = ?",
                Long.class, tenant);
        List<Client> items = jdbc.query(
                "select " + COLUMNS + " from oauth_client "
                        + "where tenant_id = ? "
                        + "order by client_key limit ?",
                (rs, row) -> client(rs), tenant, MAX_LIST_ITEMS);
        return new Listing(items, total == null ? 0 : total);
    }

    @Override
    public Client get(String tenantId, String clientKey) {
        String tenant = requireTenant(tenantId);
        String key = requireKey(clientKey);
        List<Client> rows = jdbc.query(
                "select " + COLUMNS + " from oauth_client "
                        + "where tenant_id = ? and client_key = ?",
                (rs, row) -> client(rs), tenant, key);
        if (rows.isEmpty()) {
            throw notFound(key);
        }
        return rows.get(0);
    }

    @Override
    public Client put(String tenantId, String clientKey,
                      ClientDraft draft, String actor,
                      Long expectedVersion) {
        String tenant = requireTenant(tenantId);
        String key = requireKey(clientKey);
        ClientDraft valid = requireDraft(draft);
        Instant now = clock.instant();
        if (expectedVersion == null) {
            // Create-only: an existing key is a conflict, never
            // a silent overwrite of another operator's edit.
            try {
                insert(tenant, key, valid, actor, now);
            } catch (DuplicateKeyException exists) {
                throw conflict(key);
            }
            return get(tenant, key);
        }
        Client before = existingOrNull(tenant, key);
        int updated = jdbc.update(
                "update oauth_client set display_name = ?, "
                        + "token_url = ?, token_exchange_url = ?, "
                        + "client_id = ?, client_secret_ref = ?, "
                        + "auth_method = ?, scope = ?, "
                        + "audience = ?, "
                        + "allowed_propagation_modes = ?, "
                        + "status = ?, version = version + 1, "
                        + "revocation_url = ?, "
                        + "registration_id = coalesce("
                        + "registration_id, ?), "
                        + "updated_by = ?, updated_at = ? "
                        + "where tenant_id = ? and client_key = ? "
                        + "and version = ?",
                valid.displayName(), valid.tokenUrl(),
                valid.tokenExchangeUrl(), valid.clientId(),
                valid.clientSecretRef(), valid.authMethod(),
                valid.scope(), valid.audience(),
                String.join(",", valid.allowedPropagationModes()),
                valid.status(), valid.revocationUrl(),
                java.util.UUID.randomUUID().toString(), actor,
                Timestamp.from(now),
                tenant, key, expectedVersion);
        if (updated == 0) {
            // Stale version vs missing/other-tenant: the row's
            // existence inside this tenant decides, and only
            // that is revealed.
            Long count = jdbc.queryForObject(
                    "select count(*) from oauth_client "
                            + "where tenant_id = ? "
                            + "and client_key = ?",
                    Long.class, tenant, key);
            if (count != null && count > 0) {
                throw conflict(key);
            }
            throw notFound(key);
        }
        Client saved = get(tenant, key);
        revokeOnCutover(tenant, key, before, valid, saved);
        return saved;
    }

    /**
     * Disable/rotate cutover: only an ACTIVE registration can
     * have live minted tokens, and only a status drop to
     * DISABLED or a credential-bearing change revokes them.
     * Runs after the row update, so a provider failure can
     * never resurrect the old registration.
     */
    private void revokeOnCutover(String tenant, String key,
                                 Client before,
                                 ClientDraft valid,
                                 Client saved) {
        if (before == null
                || !STATUS_ACTIVE.equals(before.status())) {
            return;
        }
        boolean disabled = STATUS_DISABLED.equals(valid.status());
        boolean rotated = !eq(before.tokenUrl(), valid.tokenUrl())
                || !eq(before.tokenExchangeUrl(),
                        valid.tokenExchangeUrl())
                || !eq(before.clientId(), valid.clientId())
                || !eq(before.clientSecretRef(),
                        valid.clientSecretRef())
                || !eq(before.authMethod(), valid.authMethod())
                || !eq(before.revocationUrl(),
                        valid.revocationUrl());
        if (!disabled && !rotated) {
            return;
        }
        revocation.cutover(tenant, key, registrationId(tenant, key),
                before.version(),
                disabled
                        ? OAuthTokenRevocationService
                                .REASON_DISABLED
                        : OAuthTokenRevocationService
                                .REASON_ROTATED,
                valid.revocationUrl() != null
                        ? valid.revocationUrl()
                        : before.revocationUrl());
    }

    private Client existingOrNull(String tenant, String key) {
        List<Client> rows = jdbc.query(
                "select " + COLUMNS + " from oauth_client "
                        + "where tenant_id = ? and client_key = ?",
                (rs, row) -> client(rs), tenant, key);
        return rows.isEmpty() ? null : rows.get(0);
    }

    private String registrationId(String tenant, String key) {
        List<String> ids = jdbc.queryForList(
                "select registration_id from oauth_client "
                        + "where tenant_id = ? and client_key = ?",
                String.class, tenant, key);
        return ids.isEmpty() ? null : ids.get(0);
    }

    private static boolean eq(String a, String b) {
        return java.util.Objects.equals(
                a == null || a.isBlank() ? null : a.trim(),
                b == null || b.isBlank() ? null : b.trim());
    }

    @Override
    public void delete(String tenantId, String clientKey) {
        String tenant = requireTenant(tenantId);
        String key = requireKey(clientKey);
        Client before = existingOrNull(tenant, key);
        String registrationId = before == null ? null
                : registrationId(tenant, key);
        int deleted = jdbc.update(
                "delete from oauth_client where tenant_id = ? "
                        + "and client_key = ? and status = ?",
                tenant, key, STATUS_DISABLED);
        if (deleted == 0) {
            List<String> statuses = jdbc.queryForList(
                    "select status from oauth_client "
                            + "where tenant_id = ? "
                            + "and client_key = ?",
                    String.class, tenant, key);
            if (statuses.isEmpty()) {
                throw notFound(key);
            }
            throw new OAuthClientException(
                    OAuthClientException.Kind.ACTIVE,
                    "OAuth client '" + key + "' is ACTIVE; "
                            + "disable it before deleting");
        }
        // Tokens minted before the disable were cut over
        // then; this catches any that raced it. Ledger rows
        // survive the delete: a recreated key must not
        // resurrect a revoked token hash.
        revocation.cutover(tenant, key, registrationId,
                before == null ? Long.MAX_VALUE
                        : before.version(),
                OAuthTokenRevocationService.REASON_DELETED,
                before == null ? null : before.revocationUrl());
    }

    @Override
    public RevocationSummary revocationSummary(String tenantId,
                                               String clientKey) {
        String tenant = requireTenant(tenantId);
        String key = requireKey(clientKey);
        get(tenant, key);
        return revocation.summary(tenant, key);
    }

    /** Ledger delegate for slice tests; the port bean is
     * {@link OAuthTokenRevocationService}. */
    public boolean recordMinted(
            OAuthTokenRevocationPort.Minted minted) {
        return revocation.recordMinted(minted);
    }

    public boolean isTokenRevoked(String tenantId,
                                  String clientKey,
                                  String tokenValue) {
        return revocation.isTokenRevoked(tenantId, clientKey,
                tokenValue);
    }

    @Override
    public Optional<ClientConfig> resolveClient(String tenantId,
                                                String clientKey) {
        if (tenantId == null || tenantId.isBlank()
                || clientKey == null
                || !KEY_PATTERN.matcher(clientKey).matches()) {
            return Optional.empty();
        }
        List<ClientConfig> rows = jdbc.query(
                "select " + COLUMNS + " from oauth_client "
                        + "where tenant_id = ? and client_key = ? "
                        + "and status = ?",
                (rs, row) -> {
                    Client client = client(rs);
                    return new ClientConfig(client.clientKey(),
                            client.tokenUrl(),
                            client.tokenExchangeUrl(),
                            client.clientId(),
                            client.clientSecretRef(),
                            client.authMethod(), client.scope(),
                            client.audience(),
                            client.allowedPropagationModes(),
                            client.version(),
                            client.revocationUrl(),
                            rs.getString("registration_id"));
                }, tenantId, clientKey, STATUS_ACTIVE);
        return rows.stream().findFirst();
    }

    private void insert(String tenant, String key,
                        ClientDraft valid, String actor,
                        Instant now) {
        jdbc.update(
                "insert into oauth_client (tenant_id, client_key, "
                        + "display_name, token_url, "
                        + "token_exchange_url, client_id, "
                        + "client_secret_ref, auth_method, scope, "
                        + "audience, allowed_propagation_modes, "
                        + "status, version, created_by, "
                        + "updated_by, created_at, updated_at, "
                        + "revocation_url, registration_id) "
                        + "values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, "
                        + "?, ?, 1, ?, ?, ?, ?, ?, ?)",
                tenant, key, valid.displayName(), valid.tokenUrl(),
                valid.tokenExchangeUrl(), valid.clientId(),
                valid.clientSecretRef(), valid.authMethod(),
                valid.scope(), valid.audience(),
                String.join(",", valid.allowedPropagationModes()),
                valid.status(), actor, actor,
                Timestamp.from(now), Timestamp.from(now),
                valid.revocationUrl(),
                java.util.UUID.randomUUID().toString());
    }

    private static Client client(java.sql.ResultSet rs)
            throws java.sql.SQLException {
        String modes = rs.getString("allowed_propagation_modes");
        return new Client(rs.getString("client_key"),
                rs.getString("display_name"),
                rs.getString("token_url"),
                rs.getString("token_exchange_url"),
                rs.getString("client_id"),
                rs.getString("client_secret_ref"),
                rs.getString("auth_method"), rs.getString("scope"),
                rs.getString("audience"),
                modes == null || modes.isBlank() ? List.of()
                        : Arrays.asList(modes.split(",")),
                rs.getString("status"), rs.getLong("version"),
                rs.getString("created_by"),
                rs.getString("updated_by"),
                instant(rs.getTimestamp("created_at")),
                instant(rs.getTimestamp("updated_at")),
                rs.getString("revocation_url"));
    }

    private static Instant instant(Timestamp value) {
        return value == null ? null : value.toInstant();
    }

    private static String requireTenant(String tenantId) {
        if (tenantId == null || tenantId.isBlank()
                || tenantId.length() > 255
                || tenantId.indexOf('|') >= 0
                || tenantId.chars().anyMatch(Character::isISOControl)) {
            throw invalid("A tenant is required for OAuth clients");
        }
        return tenantId;
    }

    static String requireKey(String clientKey) {
        if (clientKey == null
                || !KEY_PATTERN.matcher(clientKey).matches()) {
            throw invalid("OAuth client key must match "
                    + "[A-Za-z0-9][A-Za-z0-9_-]{0,63}");
        }
        return clientKey;
    }

    private static ClientDraft requireDraft(ClientDraft draft) {
        if (draft == null) {
            throw invalid("OAuth client payload is required");
        }
        String displayName = optionalText(draft.displayName(),
                "displayName", 255);
        String tokenUrl = requireHttpsUrl(draft.tokenUrl(),
                "tokenUrl");
        String tokenExchangeUrl = draft.tokenExchangeUrl() == null
                || draft.tokenExchangeUrl().isBlank() ? null
                : requireHttpsUrl(draft.tokenExchangeUrl(),
                        "tokenExchangeUrl");
        String revocationUrl = draft.revocationUrl() == null
                || draft.revocationUrl().isBlank() ? null
                : requireHttpsUrl(draft.revocationUrl(),
                        "revocationUrl");
        String clientId = requireText(draft.clientId(),
                "clientId", 512);
        if (clientId.chars().anyMatch(Character::isWhitespace)
                || clientId.chars()
                        .anyMatch(Character::isISOControl)) {
            throw invalid("clientId must not contain whitespace");
        }
        String secretRef = draft.clientSecretRef();
        if (SecretRefs.tenantStoreName(secretRef) == null
                && SecretRefs.tenantName(secretRef) == null) {
            // Never echo the submitted value: it may be a plain
            // secret pasted into the wrong field.
            throw invalid("clientSecretRef must be "
                    + "secret://tenant/<name> or secret://<name> "
                    + "(the client secret itself is never "
                    + "accepted or stored here)");
        }
        String authMethod = draft.authMethod() == null
                || draft.authMethod().isBlank()
                ? AUTH_METHOD_POST
                : draft.authMethod().trim().toUpperCase(Locale.ROOT);
        if (!AUTH_METHODS.contains(authMethod)) {
            throw invalid("authMethod must be "
                    + "CLIENT_SECRET_POST or CLIENT_SECRET_BASIC");
        }
        String scope = optionalText(draft.scope(), "scope", 1024);
        String audience = optionalText(draft.audience(),
                "audience", 512);
        List<String> modes = requireModes(
                draft.allowedPropagationModes());
        String status = draft.status() == null
                || draft.status().isBlank() ? STATUS_ACTIVE
                : draft.status().trim().toUpperCase(Locale.ROOT);
        if (!STATUSES.contains(status)) {
            throw invalid("status must be ACTIVE or DISABLED");
        }
        return new ClientDraft(displayName, tokenUrl,
                tokenExchangeUrl, clientId, secretRef, authMethod,
                scope, audience, modes, status, revocationUrl);
    }

    private static List<String> requireModes(List<String> modes) {
        if (modes == null || modes.isEmpty()) {
            return List.of("NONE");
        }
        Set<String> valid = new LinkedHashSet<>();
        for (String mode : modes) {
            String normalized = mode == null ? ""
                    : mode.trim().toUpperCase(Locale.ROOT);
            if (!MODES.contains(normalized)) {
                throw invalid("allowedPropagationModes must be a "
                        + "subset of NONE, ON_BEHALF_OF, "
                        + "TOKEN_EXCHANGE");
            }
            valid.add(normalized);
        }
        return List.copyOf(valid);
    }

    private static String requireHttpsUrl(String value,
                                          String field) {
        String url = requireText(value, field, 2048);
        if (url.chars().anyMatch(Character::isWhitespace)
                || url.chars().anyMatch(Character::isISOControl)) {
            throw invalid(field + " must be an https URL");
        }
        URI uri;
        try {
            uri = URI.create(url);
        } catch (IllegalArgumentException e) {
            throw invalid(field + " must be an https URL");
        }
        if (!"https".equalsIgnoreCase(uri.getScheme())
                || uri.getHost() == null
                || uri.getUserInfo() != null
                || uri.getFragment() != null) {
            throw invalid(field + " must be an https URL with "
                    + "a host and no userinfo or fragment");
        }
        return url;
    }

    private static String requireText(String value, String field,
                                      int maxLength) {
        if (value == null || value.isBlank()
                || value.length() > maxLength) {
            throw invalid(field + " is required and must be at "
                    + "most " + maxLength + " characters");
        }
        return value.trim();
    }

    private static String optionalText(String value, String field,
                                       int maxLength) {
        if (value == null || value.isBlank()) {
            return null;
        }
        if (value.length() > maxLength
                || value.chars()
                        .anyMatch(Character::isISOControl)) {
            throw invalid(field + " must be at most " + maxLength
                    + " characters");
        }
        return value.trim();
    }

    private static OAuthClientException invalid(String message) {
        return new OAuthClientException(
                OAuthClientException.Kind.INVALID, message);
    }

    private static OAuthClientException notFound(String key) {
        return new OAuthClientException(
                OAuthClientException.Kind.NOT_FOUND,
                "OAuth client '" + key + "' not found");
    }

    private static OAuthClientException conflict(String key) {
        return new OAuthClientException(
                OAuthClientException.Kind.CONFLICT,
                "OAuth client '" + key + "' already exists or "
                        + "was modified; reload and retry");
    }
}
