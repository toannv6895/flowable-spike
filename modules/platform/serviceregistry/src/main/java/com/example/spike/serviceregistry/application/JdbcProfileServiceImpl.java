package com.example.spike.serviceregistry.application;

import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import com.example.spike.serviceregistry.api.ErrorCodes;
import com.example.spike.serviceregistry.api.JdbcProfile;
import com.example.spike.serviceregistry.api.JdbcProfileService;
import com.example.spike.serviceregistry.api.RegistryDefaults;
import com.example.spike.serviceregistry.api.ServiceRegistryException;
import com.example.spike.serviceregistry.infrastructure.persistence.JdbcProfileEntity;
import com.example.spike.serviceregistry.infrastructure.persistence.JdbcProfileRepository;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Validates and stores external JDBC profiles. The profile is
 * the binding record: it fixes the destination and carries
 * only a {@code secret://tenant/<name>} or operator-bound
 * {@code secret://<name>} reference. Raw passwords, credential
 * query parameters and cloud-metadata destinations are refused.
 */
@Component
public class JdbcProfileServiceImpl implements JdbcProfileService {

    private static final Set<String> SCHEMES =
            Set.of("postgresql", "mysql", "mariadb");
    private static final Set<String> BLOCKED_HOSTS = Set.of(
            "169.254.169.254", "metadata.google.internal",
            "metadata", "0.0.0.0", "::");
    // Allowlist, not denylist: driver properties such as
    // host/port/service/passfile/sslcert/sslkey/loggerFile can
    // override the validated destination or read local files
    // (PostgreSQL host/port properties win over the URL host),
    // so any parameter not listed for the scheme is refused.
    // Names are matched lower-cased.
    private static final Set<String> POSTGRESQL_PARAMS = Set.of(
            "sslmode", "applicationname", "connecttimeout",
            "sockettimeout", "tcpkeepalive", "currentschema",
            "readonly", "defaultrowfetchsize", "preparethreshold");
    private static final Set<String> MYSQL_PARAMS = Set.of(
            "sslmode", "usessl", "allowpublickeyretrieval",
            "connecttimeout", "sockettimeout", "tcpkeepalive",
            "characterencoding", "connectioncollation",
            "servertimezone", "defaultfetchsize", "usecursorfetch");

    private final JdbcProfileRepository repository;

    public JdbcProfileServiceImpl(
            JdbcProfileRepository repository) {
        this.repository = repository;
    }

    @Override
    public List<JdbcProfile> list(String tenantId) {
        return repository
                .findByTenantIdOrderByProfileKeyAsc(tenant(tenantId))
                .stream().map(JdbcProfileServiceImpl::toProfile)
                .toList();
    }

    @Override
    public JdbcProfile getRequired(String tenantId, String key) {
        return repository.findByTenantIdAndProfileKey(
                        tenant(tenantId), key)
                .map(JdbcProfileServiceImpl::toProfile)
                .orElseThrow(() -> new ServiceRegistryException(
                        ErrorCodes.JDBC_PROFILE_NOT_FOUND, 404,
                        "No JDBC profile " + key
                                + " for this tenant"));
    }

    @Override
    @Transactional
    public JdbcProfile put(String tenantId, String key,
                           JdbcProfile draft, String actor) {
        JdbcProfile valid = validate(key, draft);
        String tenant = tenant(tenantId);
        JdbcProfileEntity entity = repository
                .findByTenantIdAndProfileKey(tenant, key)
                .orElseGet(JdbcProfileEntity::new);
        entity.setTenantId(tenant);
        entity.setProfileKey(key);
        entity.setJdbcUrl(valid.jdbcUrl());
        entity.setUsername(valid.username());
        entity.setSecretRef(valid.secretRef());
        entity.setPoolSize(valid.effectivePoolSize());
        entity.setTimeoutMs(valid.effectiveTimeoutMs());
        entity.setRowCap(valid.effectiveRowCap());
        entity.setWriteEnabled(valid.effectiveWriteEnabled());
        entity.setVersion(entity.getVersion() + 1);
        entity.setUpdatedBy(actor);
        entity.setUpdatedAt(Instant.now());
        return toProfile(repository.save(entity));
    }

    @Override
    @Transactional
    public void delete(String tenantId, String key) {
        getRequired(tenantId, key);
        repository.deleteByTenantIdAndProfileKey(
                tenant(tenantId), key);
    }

    /** Validation shared with tests; returns normalized draft. */
    static JdbcProfile validate(String key, JdbcProfile draft) {
        if (key == null
                || !key.matches("[A-Za-z0-9][A-Za-z0-9_-]{0,63}")) {
            throw invalid("JDBC profile key is invalid");
        }
        if (draft == null || draft.jdbcUrl() == null
                || draft.username() == null
                || draft.username().isBlank()) {
            throw invalid("jdbcUrl and username are required");
        }
        String url = draft.jdbcUrl().trim();
        String lower = url.toLowerCase(Locale.ROOT);
        String scheme = null;
        for (String candidate : SCHEMES) {
            if (lower.startsWith("jdbc:" + candidate + "://")) {
                scheme = candidate;
            }
        }
        if (scheme == null) {
            throw invalid("jdbcUrl must be jdbc:postgresql://, "
                    + "jdbc:mysql:// or jdbc:mariadb://");
        }
        String host = hostOf(url);
        if (host == null) {
            throw invalid("jdbcUrl host/port is invalid");
        }
        if (BLOCKED_HOSTS.contains(host)) {
            throw invalid("jdbcUrl destination is not allowed");
        }
        String authority = url.substring(
                url.indexOf("://") + 3);
        int slash = authority.indexOf("/");
        String hostPart = slash < 0 ? authority
                : authority.substring(0, slash);
        if (hostPart.contains("@")) {
            throw invalid("jdbcUrl must not embed credentials; "
                    + "use secretRef");
        }
        if (url.contains("#")) {
            throw invalid("jdbcUrl must not carry a fragment");
        }
        Set<String> allowedParams = "postgresql".equals(scheme)
                ? POSTGRESQL_PARAMS : MYSQL_PARAMS;
        String query = lower.contains("?")
                ? lower.substring(lower.indexOf("?") + 1) : "";
        if (!query.isEmpty()) {
            for (String param : query.split("&", -1)) {
                String name = param.split("=", 2)[0].trim();
                if (!allowedParams.contains(name)) {
                    throw invalid("jdbcUrl parameter is not "
                            + "allowed for " + scheme + ": "
                            + name);
                }
            }
        }
        String ref = draft.secretRef();
        if (!DefinitionValidator.isJdbcSecretRef(ref)) {
            throw invalid("secretRef must be "
                    + "secret://tenant/<name> or secret://<name>; "
                    + "raw secrets are never accepted");
        }
        if (draft.effectivePoolSize() < 1
                || draft.effectivePoolSize()
                        > JdbcProfile.MAX_POOL_SIZE
                || draft.effectiveTimeoutMs() < 100
                || draft.effectiveTimeoutMs()
                        > JdbcProfile.MAX_TIMEOUT_MS
                || draft.effectiveRowCap() < 1
                || draft.effectiveRowCap()
                        > JdbcProfile.MAX_ROW_CAP) {
            throw invalid("poolSize/timeoutMs/rowCap out of bounds");
        }
        return new JdbcProfile(key, url, draft.username().trim(),
                ref, draft.effectivePoolSize(),
                draft.effectiveTimeoutMs(), draft.effectiveRowCap(),
                draft.effectiveWriteEnabled(), draft.version());
    }

    private static String hostOf(String jdbcUrl) {
        try {
            java.net.URI uri = java.net.URI.create(
                    jdbcUrl.substring("jdbc:".length()));
            return uri.getHost() == null ? null
                    : uri.getHost().toLowerCase(Locale.ROOT);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static String tenant(String tenantId) {
        return RegistryDefaults.tenantOrDefault(tenantId);
    }

    private static JdbcProfile toProfile(JdbcProfileEntity e) {
        return new JdbcProfile(e.getProfileKey(), e.getJdbcUrl(),
                e.getUsername(), e.getSecretRef(), e.getPoolSize(),
                e.getTimeoutMs(), e.getRowCap(),
                e.isWriteEnabled(), e.getVersion());
    }

    private static ServiceRegistryException invalid(String msg) {
        return new ServiceRegistryException(
                ErrorCodes.JDBC_PROFILE_INVALID, 400, msg);
    }
}
