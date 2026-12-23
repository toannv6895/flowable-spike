package com.example.spike.history.application;

import com.example.spike.history.api.DomainEventTrend;

import java.sql.Date;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.example.spike.history.api.HistoryConstants;
import com.example.spike.history.api.HistoryException;
import com.example.spike.audit.api.AuditDefaults;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/**
 * Domain-event trend over the unified audit trail (lifecycle / SLA /
 * event-registry / data-object rows dual-written into unified_audit):
 * exact counts from PostgreSQL/H2, grouped by day, category and
 * action. The existing {@code /api/audit/aggregations} covers
 * byDay/byAction/byOutcome over the Quickwit projection with
 * fallback; this endpoint adds the category dimension and the
 * day×category×action series a trend chart needs, always exact.
 */
@Service
public class DomainEventTrendService
        implements DomainEventTrend {

    private final JdbcTemplate jdbc;

    public DomainEventTrendService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Map<String, Object> trend(String tenant, int days,
                                     String category, String action) {
        // Fail closed like every other audit endpoint (wave1b
        // adv-3): an unknown category or out-of-range window is a
        // 400, never an empty/clamped series that reads as "no
        // events".
        if (days < 1 || days > 365) {
            throw HistoryException.invalid(
                    "days must be between 1 and 365");
        }
        String categoryFilter;
        try {
            categoryFilter = AuditDefaults.requireCategory(category);
        } catch (IllegalArgumentException e) {
            throw HistoryException.invalid(e.getMessage());
        }
        String effective = HistoryConstants.effectiveTenant(tenant);
        int window = days;
        Instant from = LocalDate.now(ZoneOffset.UTC)
                .minusDays(window - 1L).atStartOfDay(ZoneOffset.UTC)
                .toInstant();
        StringBuilder where = new StringBuilder(
                " where tenant_id = ? and created_at >= ?");
        List<Object> args = new java.util.ArrayList<>(
                List.of(effective, java.sql.Timestamp.from(from)));
        if (categoryFilter != null) {
            where.append(" and category = ?");
            args.add(categoryFilter);
        }
        if (action != null && !action.isBlank()) {
            where.append(" and action = ?");
            args.add(action);
        }
        List<Map<String, Object>> series = jdbc.query(
                "select cast(created_at as date) as bucket_day,"
                        + " category, action, count(*) as n"
                        + " from unified_audit" + where
                        + " group by cast(created_at as date), category,"
                        + " action"
                        + " order by bucket_day, category, action",
                (rs, rowNum) -> {
                    Map<String, Object> item = new LinkedHashMap<>();
                    Date day = rs.getDate("bucket_day");
                    item.put("date", day == null ? null
                            : day.toLocalDate().toString());
                    item.put("category", rs.getString("category"));
                    item.put("action", rs.getString("action"));
                    item.put("count", rs.getLong("n"));
                    return item;
                }, args.toArray());
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("source", "postgres");
        view.put("days", window);
        view.put("from", from.toString());
        view.put("series", series);
        view.put("byDay", rollup(series, "date"));
        view.put("byCategory", rollup(series, "category"));
        view.put("byAction", rollup(series, "action"));
        view.put("total", series.stream()
                .mapToLong(item -> (Long) item.get("count")).sum());
        return view;
    }

    private List<Map<String, Object>> rollup(
            List<Map<String, Object>> series, String key) {
        Map<String, Long> totals = new LinkedHashMap<>();
        for (Map<String, Object> item : series) {
            totals.merge(String.valueOf(item.get(key)),
                    (Long) item.get("count"), Long::sum);
        }
        return totals.entrySet().stream().map(entry -> {
            Map<String, Object> bucket = new LinkedHashMap<>();
            bucket.put("key", entry.getKey());
            bucket.put("count", entry.getValue());
            return bucket;
        }).toList();
    }
}
