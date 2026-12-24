package com.example.spike.hub.infrastructure;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * JDBC store for {@code hub_tenant_variable} (Flyway V51). Plain
 * JDBC like the tenant secret store: no JPA entity, so the dev
 * profile schema initializer and the migration stay one DDL.
 * Every query is tenant-bound; another tenant's key is
 * indistinguishable from a missing key.
 */
@Component
public class HubTenantVariableStore {

    public record Row(String key, String valueJson, boolean sensitive,
                      String updatedBy, Instant updatedAt) {
    }

    private final JdbcTemplate jdbc;

    public HubTenantVariableStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public List<Row> list(String tenant, String query, int limit,
                          int offset) {
        String like = query == null || query.isBlank() ? null
                : "%" + query.trim().toLowerCase()
                        .replace("\\", "\\\\").replace("%", "\\%")
                        .replace("_", "\\_") + "%";
        if (like == null) {
            return jdbc.query(
                    "select var_key, var_value, sensitive, updated_by,"
                            + " updated_at from hub_tenant_variable"
                            + " where tenant_id = ?"
                            + " order by var_key limit ? offset ?",
                    (rs, i) -> row(rs), tenant, limit, offset);
        }
        return jdbc.query(
                "select var_key, var_value, sensitive, updated_by,"
                        + " updated_at from hub_tenant_variable"
                        + " where tenant_id = ?"
                        + " and lower(var_key) like ? escape '\\'"
                        + " order by var_key limit ? offset ?",
                (rs, i) -> row(rs), tenant, like, limit, offset);
    }

    public long count(String tenant, String query) {
        if (query == null || query.isBlank()) {
            Long n = jdbc.queryForObject(
                    "select count(*) from hub_tenant_variable"
                            + " where tenant_id = ?",
                    Long.class, tenant);
            return n == null ? 0 : n;
        }
        String like = "%" + query.trim().toLowerCase()
                .replace("\\", "\\\\").replace("%", "\\%")
                .replace("_", "\\_") + "%";
        Long n = jdbc.queryForObject(
                "select count(*) from hub_tenant_variable"
                        + " where tenant_id = ?"
                        + " and lower(var_key) like ? escape '\\'",
                Long.class, tenant, like);
        return n == null ? 0 : n;
    }

    public Optional<Row> find(String tenant, String key) {
        return jdbc.query(
                "select var_key, var_value, sensitive, updated_by,"
                        + " updated_at from hub_tenant_variable"
                        + " where tenant_id = ? and var_key = ?",
                (rs, i) -> row(rs), tenant, key).stream().findFirst();
    }

    /** Insert-or-update; a concurrent insert race falls back to
     * update so two PUTs of one key never 500. */
    public void upsert(String tenant, String key, String valueJson,
                       boolean sensitive, String actor, Instant now) {
        Timestamp at = Timestamp.from(now);
        int updated = jdbc.update(
                "update hub_tenant_variable set var_value = ?,"
                        + " sensitive = ?, updated_by = ?,"
                        + " updated_at = ?"
                        + " where tenant_id = ? and var_key = ?",
                valueJson, sensitive, actor, at, tenant, key);
        if (updated > 0) {
            return;
        }
        try {
            jdbc.update(
                    "insert into hub_tenant_variable"
                            + " (tenant_id, var_key, var_value,"
                            + " sensitive, updated_by, updated_at)"
                            + " values (?, ?, ?, ?, ?, ?)",
                    tenant, key, valueJson, sensitive, actor, at);
        } catch (DuplicateKeyException race) {
            jdbc.update(
                    "update hub_tenant_variable set var_value = ?,"
                            + " sensitive = ?, updated_by = ?,"
                            + " updated_at = ?"
                            + " where tenant_id = ? and var_key = ?",
                    valueJson, sensitive, actor, at, tenant, key);
        }
    }

    public boolean delete(String tenant, String key) {
        return jdbc.update(
                "delete from hub_tenant_variable"
                        + " where tenant_id = ? and var_key = ?",
                tenant, key) > 0;
    }

    private Row row(java.sql.ResultSet rs) throws java.sql.SQLException {
        Timestamp at = rs.getTimestamp("updated_at");
        return new Row(rs.getString("var_key"),
                rs.getString("var_value"), rs.getBoolean("sensitive"),
                rs.getString("updated_by"),
                at == null ? null : at.toInstant());
    }
}
