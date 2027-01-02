package com.example.spike.serviceregistry.execution;

import java.sql.Connection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import javax.sql.DataSource;

import com.example.spike.kernel.context.CurrentUserContext;
import com.example.spike.secrets.api.BoundSecretPort;
import com.example.spike.secrets.api.SecretContext;
import com.example.spike.serviceregistry.api.ErrorCodes;
import com.example.spike.serviceregistry.api.ErrorMapping;
import com.example.spike.serviceregistry.api.JdbcProfile;
import com.example.spike.serviceregistry.api.JdbcProfileService;
import com.example.spike.serviceregistry.api.RegistryDefaults;
import com.example.spike.serviceregistry.api.ServiceDefinition;
import com.example.spike.serviceregistry.api.ServiceRegistryException;
import com.example.spike.serviceregistry.api.ServiceTypes;
import com.example.spike.serviceregistry.application.ExecutionLogger;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import jakarta.annotation.PreDestroy;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * DATABASE operations. Without a JDBC profile: legacy
 * SELECT-only on the internal DataSource. With
 * {@code jdbcProfileKey}: external JDBC through the tenant
 * profile binding — secret resolved via {@link BoundSecretPort}
 * (purpose EXTERNAL_JDBC, exact destination) before any pool
 * or query exists, Hikari pool bounded by the profile,
 * statement timeout + row cap enforced, read-only by default,
 * writes only when the profile explicitly enables them and
 * the actor is authorized; every write is audited without
 * SQL, parameters or secret material.
 */
@Component
public class DatabaseOperationExecutor implements OperationExecutor {

    private static final Set<String> WRITE_GROUPS = Set.of(
            "access-design", "access-modeling-write", "admin");
    private static final int MAX_POOLS = 64;

    private final DataSource dataSource;
    private final JdbcProfileService profiles;
    private final BoundSecretPort secrets;
    private final CurrentUserContext userContext;
    private final ExecutionLogger audit;
    private final ObjectMapper objectMapper = new ObjectMapper();
    private final Map<String, HikariDataSource> pools =
            new ConcurrentHashMap<>();

    public DatabaseOperationExecutor(DataSource dataSource,
            JdbcProfileService profiles, BoundSecretPort secrets,
            CurrentUserContext userContext, ExecutionLogger audit) {
        this.dataSource = dataSource;
        this.profiles = profiles;
        this.secrets = secrets;
        this.userContext = userContext;
        this.audit = audit;
    }

    @Override
    public String serviceType() {
        return ServiceTypes.DATABASE;
    }

    @Override
    public JsonNode execute(ServiceDefinition definition,
            ServiceDefinition.OperationDefinition operation,
            Map<String, Object> inputs,
            List<ErrorMapping> errorMappings) {
        if (operation.sql() == null || operation.sql().isBlank()) {
            throw new ServiceRegistryException(
                    ErrorCodes.DEFINITION_INVALID, 400,
                    "DATABASE operation requires sql");
        }
        String sql = operation.sql().trim();
        SqlGate.Kind kind = SqlGate.classify(sql);
        if (kind == SqlGate.Kind.INVALID) {
            throw new ServiceRegistryException(
                    ErrorCodes.SQL_NOT_ALLOWED, 403,
                    "Only a single SELECT/INSERT/UPDATE/DELETE "
                            + "statement is allowed");
        }
        if (definition.jdbcProfileKey() == null
                || definition.jdbcProfileKey().isBlank()) {
            if (kind != SqlGate.Kind.READ) {
                throw new ServiceRegistryException(
                        ErrorCodes.SQL_NOT_ALLOWED, 403,
                        "Writes require an external JDBC profile "
                                + "with writeEnabled");
            }
            return readResult(new NamedParameterJdbcTemplate(
                    dataSource).queryForList(sql, inputs), false);
        }
        return executeExternal(definition, operation, sql, kind,
                inputs);
    }

    private JsonNode executeExternal(ServiceDefinition definition,
            ServiceDefinition.OperationDefinition operation,
            String sql, SqlGate.Kind kind,
            Map<String, Object> inputs) {
        String tenant = tenant(definition);
        JdbcProfile profile = profiles.getRequired(tenant,
                definition.jdbcProfileKey().trim());
        boolean write = kind == SqlGate.Kind.WRITE;
        if (write && !profile.effectiveWriteEnabled()) {
            throw new ServiceRegistryException(
                    ErrorCodes.JDBC_WRITE_FORBIDDEN, 403,
                    "JDBC profile is read-only");
        }
        if (write) {
            requireWriteActor(definition);
        }
        SecretContext.Destination destination =
                SecretContext.Destination.fromUrl(profile.jdbcUrl());
        if (destination == null) {
            throw new ServiceRegistryException(
                    ErrorCodes.JDBC_PROFILE_INVALID, 400,
                    "JDBC profile destination is invalid");
        }
        BoundSecretPort.ResolvedSecret secret;
        try {
            secret = secrets.resolveBound(SecretContext.tenant(
                    tenant, SecretContext.Purpose.EXTERNAL_JDBC,
                    destination), profile.secretRef());
        } catch (BoundSecretPort.SecretNotFoundException e) {
            // Fail closed before any pool/query: no oracle.
            throw new ServiceRegistryException(
                    ErrorCodes.SECRET_NOT_FOUND, 403,
                    "Secret not found for the requested scope");
        }
        long start = System.currentTimeMillis();
        HikariDataSource pool = pool(tenant, profile, secret);
        try (Connection connection = pool.getConnection()) {
            connection.setReadOnly(!write);
            if (write) {
                connection.setAutoCommit(false);
            }
            JdbcTemplate jdbc = new JdbcTemplate(
                    new SingleConnectionDataSource(connection, true));
            jdbc.setQueryTimeout(Math.max(1,
                    (profile.effectiveTimeoutMs() + 999) / 1000));
            NamedParameterJdbcTemplate named =
                    new NamedParameterJdbcTemplate(jdbc);
            if (!write) {
                jdbc.setMaxRows(profile.effectiveRowCap() + 1);
                List<Map<String, Object>> rows =
                        named.queryForList(sql, inputs);
                boolean truncated =
                        rows.size() > profile.effectiveRowCap();
                if (truncated) {
                    rows = rows.subList(0,
                            profile.effectiveRowCap());
                }
                return readResult(rows, truncated);
            }
            int affected = named.update(sql, inputs);
            if (affected > profile.effectiveRowCap()) {
                connection.rollback();
                throw new ServiceRegistryException(
                        ErrorCodes.JDBC_ROW_CAP_EXCEEDED, 400,
                        "Write exceeds the profile row cap; "
                                + "rolled back");
            }
            connection.commit();
            audit.log(tenant, definition, operation.key(),
                    "SUCCESS", null, start,
                    "JDBC_WRITE profile=" + profile.key()
                            + " verb=" + SqlGate.verb(sql)
                            + " affected=" + affected
                            + " actor=" + actor());
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("affected", affected);
            result.put("verb", SqlGate.verb(sql));
            result.put("rows", List.of());
            result.put("count", 0);
            return objectMapper.valueToTree(result);
        } catch (ServiceRegistryException e) {
            throw e;
        } catch (Exception e) {
            if (write) {
                audit.log(tenant, definition, operation.key(),
                        "ERROR", ErrorCodes.SERVICE_CALL_FAILED,
                        start, "JDBC_WRITE profile="
                                + profile.key() + " verb="
                                + SqlGate.verb(sql)
                                + " actor=" + actor());
            }
            throw new ServiceRegistryException(
                    ErrorCodes.SERVICE_CALL_FAILED, 502,
                    "External database call failed");
        }
    }

    private HikariDataSource pool(String tenant,
            JdbcProfile profile,
            BoundSecretPort.ResolvedSecret secret) {
        String key = tenant + "|" + profile.key() + "|"
                + profile.version() + "|" + secret.fingerprint()
                + "|" + profile.jdbcUrl() + "|"
                + profile.username() + "|"
                + profile.effectivePoolSize() + "|"
                + profile.effectiveTimeoutMs();
        HikariDataSource existing = pools.get(key);
        if (existing != null && !existing.isClosed()) {
            return existing;
        }
        String prefix = tenant + "|" + profile.key() + "|";
        pools.keySet().stream()
                .filter(k -> k.startsWith(prefix)
                        && !k.equals(key))
                .forEach(k -> {
                    HikariDataSource stale = pools.remove(k);
                    if (stale != null) {
                        stale.close();
                    }
                });
        if (pools.size() >= MAX_POOLS) {
            pools.keySet().stream().findFirst().ifPresent(k -> {
                HikariDataSource evicted = pools.remove(k);
                if (evicted != null) {
                    evicted.close();
                }
            });
        }
        HikariConfig config = new HikariConfig();
        config.setJdbcUrl(driverUrl(profile.jdbcUrl()));
        config.setUsername(profile.username());
        config.setPassword(secret.value());
        config.setMaximumPoolSize(profile.effectivePoolSize());
        config.setMinimumIdle(0);
        config.setConnectionTimeout(
                Math.max(250, profile.effectiveTimeoutMs()));
        config.setValidationTimeout(Math.min(5000,
                Math.max(250, profile.effectiveTimeoutMs())));
        config.setIdleTimeout(60000);
        config.setMaxLifetime(300000);
        config.setInitializationFailTimeout(-1);
        config.setPoolName("q3-jdbc-" + profile.key());
        HikariDataSource created = new HikariDataSource(config);
        HikariDataSource raced = pools.putIfAbsent(key, created);
        if (raced != null) {
            created.close();
            return raced;
        }
        return created;
    }

    /** MySQL protocol via MariaDB Connector/J (LGPL). */
    static String driverUrl(String jdbcUrl) {
        return jdbcUrl.startsWith("jdbc:mysql:")
                ? "jdbc:mariadb:" + jdbcUrl.substring(
                        "jdbc:mysql:".length())
                : jdbcUrl;
    }

    private void requireWriteActor(ServiceDefinition definition) {
        CurrentUserContext.Principal principal = userContext.get();
        if (principal == null) {
            return; // engine/internal execution
        }
        Set<String> groups = principal.groups() == null
                ? Set.of() : principal.groups();
        boolean allowed = definition.allowedGroups() != null
                && !definition.allowedGroups().isEmpty()
                ? definition.allowedGroups().stream()
                        .anyMatch(groups::contains)
                : groups.stream().anyMatch(WRITE_GROUPS::contains);
        if (RegistryDefaults.ANONYMOUS_USER.equals(
                principal.userId()) || !allowed) {
            throw new ServiceRegistryException(
                    ErrorCodes.SERVICE_FORBIDDEN, 403,
                    "Write operation requires an authorized group");
        }
    }

    private String tenant(ServiceDefinition definition) {
        CurrentUserContext.Principal principal = userContext.get();
        String tenant = principal != null
                && principal.tenantId() != null
                && !principal.tenantId().isBlank()
                ? principal.tenantId()
                : definition.effectiveTenant();
        if (principal != null && principal.tenantId() != null
                && !principal.tenantId().isBlank()
                && !principal.tenantId().equals(
                        definition.effectiveTenant())) {
            throw new ServiceRegistryException(
                    ErrorCodes.SERVICE_NOT_FOUND, 404,
                    "No service definition for this tenant");
        }
        return tenant;
    }

    private String actor() {
        CurrentUserContext.Principal principal = userContext.get();
        return principal == null ? "system" : principal.userId();
    }

    private JsonNode readResult(List<Map<String, Object>> rows,
                                boolean truncated) {
        List<Map<String, Object>> normalized = rows.stream()
                .map(row -> {
                    Map<String, Object> out =
                            new LinkedHashMap<>();
                    row.forEach((k, v) -> out.put(
                            k.toLowerCase(), v));
                    return out;
                }).toList();
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("rows", normalized);
        result.put("count", normalized.size());
        result.put("truncated", truncated);
        if (!normalized.isEmpty()) {
            result.putAll(normalized.get(0));
        }
        return objectMapper.valueToTree(result);
    }

    @PreDestroy
    void closePools() {
        pools.values().forEach(HikariDataSource::close);
        pools.clear();
    }
}
