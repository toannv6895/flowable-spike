package com.example.spike.secrets.application;

import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.regex.Pattern;

import com.example.spike.secrets.api.BoundSecretPort;
import com.example.spike.secrets.api.SecretLookup;
import com.example.spike.secrets.api.SecretContext;
import com.example.spike.secrets.api.TenantSecrets;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/**
 * JDBC tenant secret store (table {@code tenant_secret}: Flyway
 * V31 under postgres, {@code TenantSecretSchemaInitializer} with
 * the same DDL where Flyway is off, i.e. dev/default). Every
 * statement carries the tenant predicate; a name that
 * exists only under another tenant is indistinguishable from a
 * missing one. Values are stored only as
 * {@link TenantSecretCrypto} envelopes — this class never logs,
 * returns or audits a value, and metadata reads never select the
 * ciphertext column.
 *
 * <p>No value cache: rotation and deletion take effect on the
 * next resolve, unlike the legacy external-store TTL cache.
 */
@Service
public class TenantSecretStoreService implements TenantSecrets {

    static final String TENANT_SCHEME = "secret://tenant/";
    static final int MAX_VALUE_BYTES = 16 * 1024;
    static final int MAX_LIST_ITEMS = 1000;
    private static final Pattern NAME_PATTERN = Pattern.compile(
            "[A-Za-z0-9][A-Za-z0-9._-]{0,127}");
    private static final String METADATA_COLUMNS =
            "name, version, created_by, updated_by, created_at, "
                    + "updated_at";

    private final JdbcTemplate jdbc;
    private final TenantSecretCrypto crypto;
    private final SecretLookup legacy;
    private Clock clock = Clock.systemUTC();

    @Autowired
    public TenantSecretStoreService(JdbcTemplate jdbc,
                                    TenantSecretCrypto crypto,
                                    SecretLookup legacy) {
        this.jdbc = jdbc;
        this.crypto = crypto;
        this.legacy = legacy;
    }

    /** Test constructor with a controllable clock. */
    TenantSecretStoreService(JdbcTemplate jdbc,
                             TenantSecretCrypto crypto,
                             SecretLookup legacy, Clock clock) {
        this(jdbc, crypto, legacy);
        this.clock = clock;
    }

    @Override
    public boolean enabled() {
        return crypto.enabled();
    }

    @Override
    public Listing list(String tenantId) {
        requireEnabled();
        String tenant = requireTenant(tenantId);
        Long total = jdbc.queryForObject(
                "select count(*) from tenant_secret "
                        + "where tenant_id = ?",
                Long.class, tenant);
        List<Metadata> items = jdbc.query(
                "select " + METADATA_COLUMNS + " from tenant_secret "
                        + "where tenant_id = ? order by name limit ?",
                (rs, row) -> metadata(rs), tenant, MAX_LIST_ITEMS);
        return new Listing(items, total == null ? 0 : total);
    }

    @Override
    public Metadata put(String tenantId, String name, String value,
                        String actor) {
        requireEnabled();
        String tenant = requireTenant(tenantId);
        String validName = requireName(name);
        requireValue(value);
        String ciphertext = crypto.encrypt(tenant, validName, value);
        Instant now = clock.instant();
        int updated = jdbc.update(
                "update tenant_secret set ciphertext = ?, kid = ?, "
                        + "version = version + 1, updated_by = ?, "
                        + "updated_at = ? "
                        + "where tenant_id = ? and name = ?",
                ciphertext, crypto.kid(), actor,
                Timestamp.from(now), tenant, validName);
        if (updated == 0) {
            try {
                jdbc.update(
                        "insert into tenant_secret (tenant_id, name, "
                                + "ciphertext, kid, version, "
                                + "created_by, updated_by, "
                                + "created_at, updated_at) "
                                + "values (?, ?, ?, ?, 1, ?, ?, ?, ?)",
                        tenant, validName, ciphertext, crypto.kid(),
                        actor, actor, Timestamp.from(now),
                        Timestamp.from(now));
            } catch (DuplicateKeyException race) {
                // A concurrent first put won the insert; rotate
                // over it instead of failing the caller.
                jdbc.update(
                        "update tenant_secret set ciphertext = ?, "
                                + "kid = ?, version = version + 1, "
                                + "updated_by = ?, updated_at = ? "
                                + "where tenant_id = ? and name = ?",
                        ciphertext, crypto.kid(), actor,
                        Timestamp.from(now), tenant, validName);
            }
        }
        return metadata(tenant, validName);
    }

    @Override
    public void delete(String tenantId, String name) {
        requireEnabled();
        String tenant = requireTenant(tenantId);
        String validName = requireName(name);
        int deleted = jdbc.update(
                "delete from tenant_secret "
                        + "where tenant_id = ? and name = ?",
                tenant, validName);
        if (deleted == 0) {
            throw notFound(validName);
        }
    }

    @Override
    public String resolveForTenant(String tenantId, String secretRef) {
        if (secretRef == null || secretRef.isBlank()) {
            return null;
        }
        String ref = secretRef.trim();
        if (!ref.startsWith(TENANT_SCHEME)) {
            // Legacy reference under P0 secret scope: this API
            // knows the tenant but not the caller's purpose or
            // destination, so it must not mint an operator/platform
            // context (that would bypass operator bindings). A
            // tenant context without purpose/destination fails
            // closed where tenant scope is enforced and only falls
            // back to the legacy namespace in dev, matching the P0
            // migration posture. Runtime callers resolve through
            // BoundSecretPort with purpose/destination fixed
            // from a binding record (design 2026-12-24 D3/D4).
            return legacy.resolveOrNull(
                    SecretContext.tenant(tenantId,
                            SecretContext.Purpose.OPERATOR, null),
                    ref);
        }
        requireEnabled();
        String tenant = requireTenant(tenantId);
        String name = ref.substring(TENANT_SCHEME.length());
        if (!NAME_PATTERN.matcher(name).matches()
                || name.contains("..")) {
            throw new TenantSecretException(
                    TenantSecretException.Kind.INVALID,
                    "Invalid tenant secret reference");
        }
        List<String> rows = jdbc.queryForList(
                "select ciphertext from tenant_secret "
                        + "where tenant_id = ? and name = ?",
                String.class, tenant, name);
        if (rows.isEmpty()) {
            return null;
        }
        return crypto.decrypt(tenant, name, rows.get(0));
    }

    /**
     * Bound tenant-store resolution for
     * {@link BoundSecretResolver}: value plus
     * {@code tenant:<version>} fingerprint, or null for
     * missing/disabled/transplanted alike (no oracle). Scope
     * (tenant/purpose/destination) is checked by the caller
     * port before this lookup.
     */
    BoundSecretPort.ResolvedSecret resolveBoundTenant(
            String tenantId, String name) {
        if (!crypto.enabled() || tenantId == null
                || tenantId.isBlank()) {
            return null;
        }
        List<Object[]> rows = jdbc.query(
                "select ciphertext, version from tenant_secret "
                        + "where tenant_id = ? and name = ?",
                (rs, row) -> new Object[] {
                        rs.getString("ciphertext"),
                        rs.getLong("version")},
                tenantId, name);
        if (rows.isEmpty()) {
            return null;
        }
        try {
            String value = crypto.decrypt(tenantId, name,
                    (String) rows.get(0)[0]);
            return new BoundSecretPort.ResolvedSecret(value,
                    "tenant:" + rows.get(0)[1]);
        } catch (TenantSecretException e) {
            return null;
        }
    }

    private Metadata metadata(String tenant, String name) {
        List<Metadata> rows = jdbc.query(
                "select " + METADATA_COLUMNS + " from tenant_secret "
                        + "where tenant_id = ? and name = ?",
                (rs, row) -> metadata(rs), tenant, name);
        if (rows.isEmpty()) {
            throw notFound(name);
        }
        return rows.get(0);
    }

    private static Metadata metadata(java.sql.ResultSet rs)
            throws java.sql.SQLException {
        return new Metadata(rs.getString("name"),
                rs.getLong("version"), rs.getString("created_by"),
                rs.getString("updated_by"),
                instant(rs.getTimestamp("created_at")),
                instant(rs.getTimestamp("updated_at")));
    }

    private static Instant instant(Timestamp value) {
        return value == null ? null : value.toInstant();
    }

    private void requireEnabled() {
        if (!crypto.enabled()) {
            throw new TenantSecretException(
                    TenantSecretException.Kind.UNAVAILABLE,
                    "Tenant secret store is disabled: no encryption "
                            + "key configured ("
                            + TenantSecretCrypto.KEY_REF_PROPERTY
                            + ")");
        }
    }

    private static String requireTenant(String tenantId) {
        if (tenantId == null || tenantId.isBlank()
                || tenantId.length() > 255
                || tenantId.indexOf('|') >= 0
                || tenantId.chars().anyMatch(Character::isISOControl)) {
            throw new TenantSecretException(
                    TenantSecretException.Kind.INVALID,
                    "A tenant is required for tenant secrets");
        }
        return tenantId;
    }

    static String requireName(String name) {
        if (name == null || !NAME_PATTERN.matcher(name).matches()
                || name.contains("..")) {
            throw new TenantSecretException(
                    TenantSecretException.Kind.INVALID,
                    "Secret name must match "
                            + "[A-Za-z0-9][A-Za-z0-9._-]{0,127}");
        }
        return name;
    }

    private static void requireValue(String value) {
        if (value == null || value.isBlank()) {
            throw new TenantSecretException(
                    TenantSecretException.Kind.INVALID,
                    "Secret value is required");
        }
        if (value.getBytes(StandardCharsets.UTF_8).length
                > MAX_VALUE_BYTES) {
            throw new TenantSecretException(
                    TenantSecretException.Kind.INVALID,
                    "Secret value exceeds 16 KiB");
        }
    }

    private static TenantSecretException notFound(String name) {
        return new TenantSecretException(
                TenantSecretException.Kind.NOT_FOUND,
                "Secret '" + name + "' not found");
    }
}
