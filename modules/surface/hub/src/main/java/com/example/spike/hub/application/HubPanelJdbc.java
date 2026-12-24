package com.example.spike.hub.application;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Shared read-only JDBC projection for panel sources whose owning
 * module exposes no list contract in its {@code api} package
 * [observed at a650c2c: decisionservice.api has no instance/audit
 * read, sla.api audit is mirror-only, form.api has no submission
 * list]. The Hub panel is an operator projection over the real
 * tables, tenant-bound on every query; a missing table (profile
 * without that schema) is {@code sourceAvailable:false}, not a
 * 500 and not a fake row.
 */
final class HubPanelJdbc {

    private HubPanelJdbc() {
    }

    static String like(String query) {
        return "%" + query.trim().toLowerCase()
                .replace("\\", "\\\\").replace("%", "\\%")
                .replace("_", "\\_") + "%";
    }

    static boolean hasQuery(String query) {
        return query != null && !query.isBlank();
    }

    /** Runs count + page; {@code where} already carries tenant. */
    static HubPanelSource.Page page(JdbcTemplate jdbc, String table,
                                    String columns, String where,
                                    List<Object> args, String orderBy,
                                    HubPaging.Window window,
                                    RowView view) {
        try {
            Long total = jdbc.queryForObject(
                    "select count(*) from " + table + " where " + where,
                    Long.class, args.toArray());
            List<Object> pageArgs = new ArrayList<>(args);
            pageArgs.add(window.size());
            pageArgs.add(window.offset());
            List<Map<String, Object>> items = jdbc.query(
                    "select " + columns + " from " + table
                            + " where " + where + " order by " + orderBy
                            + " limit ? offset ?",
                    (rs, i) -> view.map(rs), pageArgs.toArray());
            return new HubPanelSource.Page(items,
                    total == null ? 0 : total, true, false);
        } catch (DataAccessException missing) {
            return HubPanelSource.Page.unavailable();
        }
    }

    interface RowView {
        Map<String, Object> map(java.sql.ResultSet rs)
                throws java.sql.SQLException;
    }

    static Map<String, Object> item(Object id, String name,
                                    String status, Instant createdAt,
                                    Map<String, Object> detail) {
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("id", id == null ? null : String.valueOf(id));
        item.put("name", name);
        item.put("status", status);
        item.put("createdAt",
                createdAt == null ? null : createdAt.toString());
        item.put("detail", detail);
        return item;
    }

    static Instant instant(java.sql.ResultSet rs, String column)
            throws java.sql.SQLException {
        Timestamp at = rs.getTimestamp(column);
        return at == null ? null : at.toInstant();
    }

    static String truncate(String value, int max) {
        if (value == null) {
            return null;
        }
        return value.length() > max
                ? value.substring(0, max) : value;
    }
}
