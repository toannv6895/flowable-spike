package com.example.spike.serviceregistry;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import javax.sql.DataSource;

import com.example.spike.datasource.api.DataSourceActor;
import com.example.spike.kernel.context.CurrentUserContext;
import com.example.spike.secrets.api.BoundSecretPort;
import com.example.spike.serviceregistry.api.JdbcProfile;
import com.example.spike.serviceregistry.api.JdbcProfileService;
import com.example.spike.serviceregistry.api.ServiceDefinition;
import com.example.spike.serviceregistry.api.ServiceDefinitionService;
import com.example.spike.serviceregistry.api.ServiceExecutionService;
import com.example.spike.serviceregistry.api.ServiceRegistryException;
import com.example.spike.serviceregistry.application.ExecutionLogger;
import com.example.spike.serviceregistry.application.JdbcProfileServiceImpl;
import com.example.spike.serviceregistry.application.ServiceDataSourceProvider;
import com.example.spike.serviceregistry.execution.DatabaseOperationExecutor;
import com.example.spike.serviceregistry.execution.SqlGate;
import org.junit.jupiter.api.Assumptions;
import org.mariadb.jdbc.Driver;
import org.postgresql.PGProperty;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/** Q3 external JDBC: gate, secret, facade, PG/MySQL probes. */
class ExternalJdbcProfileTest {

    private final AtomicInteger secretCalls = new AtomicInteger();
    private final List<String> audit = new java.util.ArrayList<>();
    private final CurrentUserContext context =
            new CurrentUserContext();

    private JdbcProfile profile(boolean write, String url) {
        return new JdbcProfile("ext", url, "app",
                "secret://tenant/ext-db", 2, 5000, 2, write, 1);
    }

    private DatabaseOperationExecutor executor(
            JdbcProfile profile, String secretValue) {
        JdbcProfileService profiles = new JdbcProfileService() {
            public List<JdbcProfile> list(String t) {
                return List.of(profile);
            }
            public JdbcProfile getRequired(String t, String k) {
                if (!"acme".equals(t)) {
                    throw new ServiceRegistryException(
                            "JDBC_PROFILE_NOT_FOUND", 404, "no");
                }
                return profile;
            }
            public JdbcProfile put(String t, String k,
                    JdbcProfile d, String a) { return d; }
            public void delete(String t, String k) { }
        };
        BoundSecretPort secrets = (ctx, ref) -> {
            secretCalls.incrementAndGet();
            assertEquals("acme", ctx.tenantId());
            if (secretValue == null) {
                throw new BoundSecretPort.SecretNotFoundException();
            }
            return new BoundSecretPort.ResolvedSecret(
                    secretValue, "tenant:1");
        };
        ExecutionLogger logger = new ExecutionLogger(null) {
            @Override
            public void log(String tenant,
                    ServiceDefinition def, String op,
                    String status, String error, long start,
                    String summary) {
                audit.add(status + " " + summary);
            }
        };
        return new DatabaseOperationExecutor(
                mock(DataSource.class), profiles, secrets,
                context, logger);
    }

    private ServiceDefinition definition(String sql) {
        var op = new ServiceDefinition.OperationDefinition(
                "op", "execute", null, null, null, null,
                List.of(), List.of(), List.of(), null, null, sql);
        return new ServiceDefinition("svc", "Svc", "DATABASE",
                "acme", 1, null, null, List.of(),
                Map.of("op", op), "ext");
    }

    private JsonNode run(DatabaseOperationExecutor ex,
                         String sql) {
        ServiceDefinition def = definition(sql);
        return ex.execute(def, def.operations().get("op"),
                Map.of("id", 1, "name", "x"), List.of());
    }

    @Test
    void sqlGateMatrix() {
        assertEquals(SqlGate.Kind.READ,
                SqlGate.classify("select * from t where a=:id"));
        assertEquals(SqlGate.Kind.READ, SqlGate.classify(
                "with x as (select 1) select * from x"));
        assertEquals(SqlGate.Kind.WRITE, SqlGate.classify(
                "insert into t values (:id)"));
        assertEquals(SqlGate.Kind.WRITE, SqlGate.classify(
                "update t set a=1 where id=:id"));
        assertEquals(SqlGate.Kind.INVALID,
                SqlGate.classify("update t set a=1"));
        assertEquals(SqlGate.Kind.INVALID,
                SqlGate.classify("delete from t"));
        assertEquals(SqlGate.Kind.INVALID,
                SqlGate.classify("drop table t"));
        assertEquals(SqlGate.Kind.INVALID, SqlGate.classify(
                "select 1; delete from t where id=1"));
        assertEquals(SqlGate.Kind.INVALID, SqlGate.classify(
                "select * into y from t"));
        assertEquals(SqlGate.Kind.INVALID, SqlGate.classify(
                "with x as (delete from t where id=1 "
                        + "returning *) select * from x"));
        assertEquals(SqlGate.Kind.READ, SqlGate.classify(
                "select * from t where note = 'a;delete'"));
    }

    @Test
    void profileValidationRejectsRawSecretAndUnsafeUrl()
            throws Exception {
        var put = JdbcProfileServiceImpl.class
                .getDeclaredMethod("validate", String.class,
                        JdbcProfile.class);
        put.setAccessible(true);
        JdbcProfile ok = (JdbcProfile) put.invoke(null, "ext",
                new JdbcProfile("ext",
                        "jdbc:mysql://db.example.com:3306/app",
                        "app", "secret://tenant/ext-db",
                        null, null, null, null, 0));
        assertFalse(ok.effectiveWriteEnabled());
        assertEquals(5, ok.effectivePoolSize());
        for (JdbcProfile bad : List.of(
                new JdbcProfile("ext",
                        "jdbc:postgresql://h/db", "app",
                        "plain-password", null, null, null,
                        null, 0),
                new JdbcProfile("ext",
                        "jdbc:postgresql://u:p@h/db", "app",
                        "secret://tenant/x", null, null, null,
                        null, 0),
                new JdbcProfile("ext",
                        "jdbc:postgresql://h/db?password=x",
                        "app", "secret://tenant/x", null, null,
                        null, null, 0),
                new JdbcProfile("ext",
                        "jdbc:postgresql://169.254.169.254/db",
                        "app", "secret://tenant/x", null, null,
                        null, null, 0),
                new JdbcProfile("ext", "jdbc:h2:mem:x", "app",
                        "secret://tenant/x", null, null, null,
                        null, 0),
                new JdbcProfile("ext",
                        "jdbc:postgresql://h/db", "app",
                        "secret://tenant/x", 99, null, null,
                        null, 0),
                new JdbcProfile("ext",
                        "jdbc:mysql://h/db?allowMultiQueries=true",
                        "app", "secret://tenant/x", null, null,
                        null, null, 0),
                new JdbcProfile("ext",
                        "jdbc:postgresql://h/db?socketFactory=x.Y",
                        "app", "secret://tenant/x", null, null,
                        null, null, 0))) {
            assertThrows(Exception.class,
                    () -> put.invoke(null, "ext", bad));
        }
    }

    @Test
    void jdbcUrlParamAllowlistRejectsDestinationOverride()
            throws Exception {
        var validate = JdbcProfileServiceImpl.class
                .getDeclaredMethod("validate", String.class,
                        JdbcProfile.class);
        validate.setAccessible(true);
        // Seeded regression MAJOR-1: destination-override and
        // local-file driver properties, plus any unknown or
        // cross-scheme parameter, must be refused.
        for (String badUrl : List.of(
                "jdbc:postgresql://allowed.example/db"
                        + "?host=169.254.169.254&port=80",
                "jdbc:postgresql://allowed.example/db?port=80",
                "jdbc:postgresql://allowed.example/db"
                        + "?service=evil",
                "jdbc:postgresql://allowed.example/db"
                        + "?passfile=/tmp/pgpass",
                "jdbc:postgresql://allowed.example/db"
                        + "?sslcert=/tmp/cert.pem",
                "jdbc:postgresql://allowed.example/db"
                        + "?sslkey=/tmp/key.pem",
                "jdbc:postgresql://allowed.example/db"
                        + "?loggerFile=/tmp/driver.log",
                "jdbc:postgresql://allowed.example/db"
                        + "?allowPublicKeyRetrieval=true",
                "jdbc:mysql://allowed.example/db"
                        + "?host=169.254.169.254",
                "jdbc:mariadb://allowed.example/db"
                        + "?unknownParam=1",
                "jdbc:mariadb://(host=169.254.169.254)"
                        + "(port=80)/db")) {
            JdbcProfile bad = new JdbcProfile("ext", badUrl,
                    "app", "secret://tenant/x", null, null,
                    null, null, 0);
            assertThrows(Exception.class,
                    () -> validate.invoke(null, "ext", bad),
                    badUrl);
        }
        // Legitimate allowlisted parameters still pass.
        for (String okUrl : List.of(
                "jdbc:postgresql://db.example.com:5432/app"
                        + "?sslmode=require"
                        + "&applicationName=spike"
                        + "&connectTimeout=5",
                "jdbc:mysql://db.example.com:3306/app"
                        + "?allowPublicKeyRetrieval=true"
                        + "&sslMode=trust",
                "jdbc:mariadb://db.example.com:3306/app"
                        + "?characterEncoding=utf8mb4")) {
            JdbcProfile ok = (JdbcProfile) validate.invoke(
                    null, "ext", new JdbcProfile("ext", okUrl,
                            "app", "secret://tenant/x", null,
                            null, null, null, 0));
            assertEquals(okUrl, ok.jdbcUrl());
        }
    }

    @Test
    void readOnlyWriteBlockedBeforeSecret() {
        context.set(new CurrentUserContext.Principal(
                "u1", "acme", Set.of("admin")));
        var ex = executor(profile(false,
                "jdbc:postgresql://127.0.0.1:1/db"), "pw");
        var e = assertThrows(ServiceRegistryException.class,
                () -> run(ex,
                        "insert into t values (:id)"));
        assertEquals(403, e.getStatus());
        assertEquals("JDBC_WRITE_FORBIDDEN", e.getErrorCode());
        assertEquals(0, secretCalls.get());
    }

    @Test
    void wrongSecretFailsClosed() {
        context.set(new CurrentUserContext.Principal(
                "u1", "acme", Set.of("admin")));
        var ex = executor(profile(false,
                "jdbc:postgresql://127.0.0.1:1/db"), null);
        var e = assertThrows(ServiceRegistryException.class,
                () -> run(ex, "select 1"));
        assertEquals("SECRET_NOT_FOUND", e.getErrorCode());
        assertEquals(1, secretCalls.get());
    }

    @Test
    void crossTenantProfileIs404() {
        context.set(new CurrentUserContext.Principal(
                "u1", "other", Set.of("admin")));
        var ex = executor(profile(false,
                "jdbc:postgresql://127.0.0.1:1/db"), "pw");
        var e = assertThrows(ServiceRegistryException.class,
                () -> run(ex, "select 1"));
        assertEquals(404, e.getStatus());
        assertEquals(0, secretCalls.get());
    }

    @Test
    void anonymousAndUngroupedWriteForbidden() {
        var ex = executor(profile(true,
                "jdbc:postgresql://127.0.0.1:1/db"), "pw");
        context.set(new CurrentUserContext.Principal(
                "anonymous", "acme", Set.of("admin")));
        assertEquals(403, assertThrows(
                ServiceRegistryException.class,
                () -> run(ex, "insert into t values (:id)"))
                .getStatus());
        context.set(new CurrentUserContext.Principal(
                "u1", "acme", Set.of("viewer")));
        assertEquals(403, assertThrows(
                ServiceRegistryException.class,
                () -> run(ex, "insert into t values (:id)"))
                .getStatus());
        assertEquals(0, secretCalls.get());
    }

    @Test
    void facadeExcludesWriteAndLeaksNothing() {
        ServiceDefinition read = definition("select 1 as id");
        var writeOp = new ServiceDefinition.OperationDefinition(
                "w", "execute", null, null, null, null,
                List.of(), List.of(), List.of(), null, null,
                "insert into t values (:id)");
        ServiceDefinition write = new ServiceDefinition(
                "svc2", "Svc2", "DATABASE", "acme", 1, null,
                null, List.of(), Map.of("w", writeOp), "ext");
        ServiceDefinitionService defs =
                mock(ServiceDefinitionService.class);
        org.mockito.Mockito.when(defs.list("acme"))
                .thenReturn(List.of(read, write));
        var provider = new ServiceDataSourceProvider(defs,
                mock(ServiceExecutionService.class), context);
        var actor = new DataSourceActor("acme", "u1", Set.of("admin"));
        var listed = provider.list(actor);
        assertEquals(1, listed.size());
        String text = listed.toString();
        assertFalse(text.contains("secret://"));
        assertFalse(text.contains("jdbc:"));
    }

    /** Real PG/MySQL probe; env-gated, run by Q3 harness. */
    @Test
    void externalDatabaseProbe() throws Exception {
        String url = System.getenv("Q3_EXT_URL");
        Assumptions.assumeTrue(url != null && !url.isBlank());
        assertTrue(Driver.class != null && PGProperty.class != null);
        String user = System.getenv("Q3_EXT_USER");
        String pass = System.getenv("Q3_EXT_PASS");
        context.set(new CurrentUserContext.Principal(
                "u1", "acme", Set.of("admin")));
        JdbcProfile ro = new JdbcProfile("ext", url, user,
                "secret://tenant/ext-db", 2, 5000, 2, false, 1);
        var exRo = executor(ro, pass);
        JsonNode rows = run(exRo,
                "select id, name from q3_probe order by id");
        assertEquals(2, rows.get("count").asInt());
        assertTrue(rows.get("truncated").asBoolean());
        assertThrows(ServiceRegistryException.class,
                () -> run(exRo,
                        "insert into q3_probe values (99, 'z')"));
        JdbcProfile rw = new JdbcProfile("ext", url, user,
                "secret://tenant/ext-db", 2, 5000, 2, true, 2);
        var exRw = executor(rw, pass);
        JsonNode inserted = run(exRw,
                "insert into q3_probe values (99, 'z')");
        assertTrue(inserted.get("affected").asInt() >= 0);
        assertTrue(audit.stream().anyMatch(
                a -> a.contains("JDBC_WRITE")
                        && a.contains("verb=insert")));
        var exBad = executor(rw, "wrong-password-value");
        var e = assertThrows(ServiceRegistryException.class,
                () -> run(exBad, "select id from q3_probe"));
        assertEquals(502, e.getStatus());
        assertFalse(e.getMessage().contains("wrong-password"));
    }
}
