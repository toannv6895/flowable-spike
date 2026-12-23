package com.example.spike.content.infrastructure.persistence;

import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Savepoint;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.hibernate.Session;
import org.springframework.stereotype.Component;

/**
 * Atomic first-use seed inserts for document/template definitions
 * (W4-DOC-1 reopen).
 *
 * <p>The previous seed held a JVM {@code synchronized} lock while the
 * caller's transaction already held a pooled connection, and the
 * document seed additionally opened a {@code REQUIRES_NEW} transaction
 * needing a second connection. With more concurrent first-use requests
 * than pool connections, every connection was held by a lock waiter and
 * the lock holder starved: Hikari timeout, then 500.
 *
 * <p>This inserter instead runs one guarded insert in the caller's own
 * transaction on the caller's own connection: no JVM lock, no second
 * connection. The {@code WHERE NOT EXISTS} guard preserves the
 * any-version semantics (a soft-deleted seed is not resurrected). When
 * concurrent transactions race the same seed row, the database unique
 * constraint picks one winner; losers block briefly on the index, get a
 * unique violation, roll back to a savepoint (the outer transaction
 * stays usable on both PostgreSQL and H2) and continue as
 * already-seeded. Lock-timeout/deadlock outcomes retry a bounded number
 * of times. This is also correct across application instances, where a
 * JVM lock would not help.
 *
 * <p>Precondition: an active read-write transaction (every public
 * caller of the seed paths is {@code @Transactional}).
 */
@Component
public class AtomicSeedInserter {

    private static final int MAX_ATTEMPTS = 5;
    private static final String SQL_STATE_UNIQUE_VIOLATION = "23505";

    private static final String INSERT_CONTENT_DEFINITION = """
            insert into content_definition
                (id, tenant_id, definition_key, name, version, deleted,
                 created_at, updated_at)
            select ?, ?, ?, ?, 1, false, ?, ?
            where not exists (select 1 from content_definition
                              where tenant_id = ? and definition_key = ?)
            """;

    private static final String INSERT_TEMPLATE_DEFINITION = """
            insert into template_definition
                (id, tenant_id, template_key, name, version, template_type,
                 variation_content_type, variations_json, deleted,
                 created_at, updated_at)
            select ?, ?, ?, ?, 1, ?, ?, ?, false, ?, ?
            where not exists (select 1 from template_definition
                              where tenant_id = ? and template_key = ?)
            """;

    @PersistenceContext
    private EntityManager entityManager;

    /** @return true when this call inserted the seed row. */
    public boolean insertContentDefinitionIfAbsent(
            String tenant, String key, String name, Instant now) {
        OffsetDateTime ts = OffsetDateTime.ofInstant(now, ZoneOffset.UTC);
        return insertIfAbsent(INSERT_CONTENT_DEFINITION, new Object[] {
                UUID.randomUUID().toString(), tenant, key, name, ts, ts,
                tenant, key});
    }

    /** @return true when this call inserted the seed row. */
    public boolean insertTemplateDefinitionIfAbsent(
            String tenant, String key, String name, String templateType,
            String variationContentType, String variationsJson,
            Instant now) {
        OffsetDateTime ts = OffsetDateTime.ofInstant(now, ZoneOffset.UTC);
        return insertIfAbsent(INSERT_TEMPLATE_DEFINITION, new Object[] {
                UUID.randomUUID().toString(), tenant, key, name,
                templateType, variationContentType, variationsJson, ts, ts,
                tenant, key});
    }

    private boolean insertIfAbsent(String sql, Object[] params) {
        for (int attempt = 1; ; attempt++) {
            try {
                return executeOnce(sql, params);
            } catch (SeedRaceRetry retry) {
                if (attempt >= MAX_ATTEMPTS) {
                    throw new IllegalStateException(
                            "Seed insert kept losing lock races", retry);
                }
                backoff(attempt);
            }
        }
    }

    private boolean executeOnce(String sql, Object[] params) {
        boolean[] inserted = {false};
        entityManager.unwrap(Session.class).doWork(connection -> {
            Savepoint savepoint = connection.setSavepoint();
            try (PreparedStatement statement =
                         connection.prepareStatement(sql)) {
                for (int i = 0; i < params.length; i++) {
                    statement.setObject(i + 1, params[i]);
                }
                inserted[0] = statement.executeUpdate() > 0;
                connection.releaseSavepoint(savepoint);
            } catch (SQLException e) {
                connection.rollback(savepoint);
                if (SQL_STATE_UNIQUE_VIOLATION.equals(e.getSQLState())) {
                    // A concurrent transaction seeded first; the row is
                    // visible to the caller's next statement.
                    inserted[0] = false;
                } else if (isLockRace(e)) {
                    throw new SeedRaceRetry(e);
                } else {
                    throw e;
                }
            }
        });
        return inserted[0];
    }

    private static boolean isLockRace(SQLException e) {
        String state = e.getSQLState();
        // H2 lock timeout 50200 / deadlock 40001; PostgreSQL deadlock
        // 40P01 / lock-not-available 55P03 / serialization 40001.
        return "50200".equals(state) || "40001".equals(state)
                || "40P01".equals(state) || "55P03".equals(state);
    }

    private static void backoff(int attempt) {
        try {
            Thread.sleep(50L * attempt);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Seed insert interrupted", e);
        }
    }

    private static final class SeedRaceRetry extends RuntimeException {
        SeedRaceRetry(SQLException cause) {
            super(cause);
        }
    }
}
