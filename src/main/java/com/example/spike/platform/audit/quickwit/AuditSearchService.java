package com.example.spike.platform.audit.quickwit;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.example.spike.platform.audit.AuditDefaults;
import com.example.spike.platform.audit.UnifiedAuditEntity;
import com.example.spike.platform.audit.UnifiedAuditRepository;
import tools.jackson.databind.JsonNode;
import jakarta.persistence.criteria.Predicate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Audit search over the Quickwit projection with PostgreSQL fallback.
 *
 * <p>Tenant isolation is enforced here, never by the caller: every
 * Quickwit query starts with a mandatory {@code tenant_id} term and
 * every SQL fallback binds {@code tenant_id = ?}. Quickwit is a
 * projection — duplicates from at-least-once delivery are deduped on
 * event_id, and exact KPI counts always come from PostgreSQL
 * ({@link #statsExact}). When Quickwit is enabled but unreachable or
 * errors, reads degrade to PostgreSQL with {@code degraded=true};
 * when it is disabled by configuration, PostgreSQL is the intended
 * source and {@code degraded=false}.
 */
@Service
public class AuditSearchService {

    private static final Logger LOG =
            LoggerFactory.getLogger(AuditSearchService.class);
    public static final String SOURCE_QUICKWIT = "quickwit";
    public static final String SOURCE_POSTGRES = "postgres";
    /** Extra hits fetched to absorb at-least-once duplicates. */
    static final int DEDUP_BUFFER = 100;
    static final int MAX_OFFSET = 9900;
    static final int AGG_SIZE = 50;

    public record Filters(String category, String action, String actor,
                          String resourceType, String resourceId,
                          String outcome, String q,
                          Instant from, Instant to,
                          int limit, int offset,
                          String scopeType, String scopeId,
                          String auditType, String subType) {
        /** Pre-scoped-audit constructor; existing callers unchanged. */
        public Filters(String category, String action, String actor,
                       String resourceType, String resourceId,
                       String outcome, String q, Instant from, Instant to,
                       int limit, int offset) {
            this(category, action, actor, resourceType, resourceId,
                    outcome, q, from, to, limit, offset,
                    null, null, null, null);
        }
        int cappedLimit() {
            return limit <= 0 ? 100
                    : Math.min(limit, AuditDefaults.MAX_LIMIT);
        }

        int cappedOffset() {
            return Math.max(0, Math.min(offset, MAX_OFFSET));
        }
    }

    public record SearchResult(List<Map<String, Object>> items,
                               String source, boolean degraded,
                               boolean hasMore) {
    }

    public record Bucket(String key, long count) {
    }

    public record AggregationsResult(String source, boolean degraded,
                                     List<Bucket> byDay,
                                     List<Bucket> byAction,
                                     List<Bucket> byOutcome) {
    }

    private final QuickwitProperties properties;
    private final QuickwitClient client;
    private final UnifiedAuditRepository auditRepository;
    private final JdbcTemplate jdbc;

    public AuditSearchService(QuickwitProperties properties,
                              QuickwitClient client,
                              UnifiedAuditRepository auditRepository,
                              JdbcTemplate jdbc) {
        this.properties = properties;
        this.client = client;
        this.auditRepository = auditRepository;
        this.jdbc = jdbc;
    }

    @Transactional(readOnly = true)
    public SearchResult search(String tenantId, Filters filters) {
        String tenant = AuditDefaults.normalizeTenant(tenantId);
        if (properties.isEnabled()) {
            try {
                return searchQuickwit(tenant, filters);
            } catch (RuntimeException e) {
                LOG.warn("Quickwit audit search failed, falling back to"
                        + " PostgreSQL: {}", e.getMessage());
                return searchPostgres(tenant, filters, true);
            }
        }
        return searchPostgres(tenant, filters, false);
    }

    private SearchResult searchQuickwit(String tenant, Filters filters) {
        int limit = filters.cappedLimit();
        int offset = filters.cappedOffset();
        int fetch = offset + limit + 1 + DEDUP_BUFFER;
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("query", buildQuery(tenant, filters));
        body.put("max_hits", fetch);
        body.put("start_offset", 0);
        putTimeRange(body, filters);
        JsonNode response = client.search(body);
        long numHits = response.path("num_hits").asLong(0);

        Map<String, Map<String, Object>> deduped = new LinkedHashMap<>();
        int fetched = 0;
        for (JsonNode hit : response.path("hits")) {
            fetched++;
            String eventId = hit.path(QuickwitConstants.F_EVENT_ID)
                    .asText(null);
            if (eventId != null) {
                deduped.putIfAbsent(eventId, itemFromHit(hit));
            }
        }
        List<Map<String, Object>> sorted =
                new ArrayList<>(deduped.values());
        sorted.sort(Comparator
                .comparing((Map<String, Object> item) ->
                        String.valueOf(item.get("occurredAt")),
                        Comparator.reverseOrder())
                .thenComparing(item -> ((Number) item.get("auditId"))
                        .longValue(), Comparator.reverseOrder()));
        boolean hasMore = sorted.size() > offset + limit
                || numHits > fetched;
        List<Map<String, Object>> page = sorted.stream()
                .skip(Math.min(offset, sorted.size()))
                .limit(limit).toList();
        return new SearchResult(page, SOURCE_QUICKWIT, false, hasMore);
    }

    private SearchResult searchPostgres(String tenant, Filters filters,
                                        boolean degraded) {
        int limit = filters.cappedLimit();
        int offset = filters.cappedOffset();
        int fetch = Math.min(offset + limit + 1, AuditDefaults.MAX_EXPORT);
        List<UnifiedAuditEntity> rows = auditRepository.findAll(
                specification(tenant, filters),
                PageRequest.of(0, Math.max(1, fetch),
                        Sort.by(Sort.Direction.DESC, "createdAt", "id")))
                .getContent();
        boolean hasMore = rows.size() > offset + limit;
        List<Map<String, Object>> page = rows.stream()
                .skip(Math.min(offset, rows.size()))
                .limit(limit).map(AuditSearchService::itemFromRow).toList();
        return new SearchResult(page, SOURCE_POSTGRES, degraded, hasMore);
    }

    @Transactional(readOnly = true)
    public AggregationsResult aggregations(String tenantId,
                                           Filters filters) {
        String tenant = AuditDefaults.normalizeTenant(tenantId);
        if (properties.isEnabled()) {
            try {
                return aggregationsQuickwit(tenant, filters);
            } catch (RuntimeException e) {
                LOG.warn("Quickwit audit aggregations failed, falling"
                        + " back to PostgreSQL: {}", e.getMessage());
                return aggregationsPostgres(tenant, filters, true);
            }
        }
        return aggregationsPostgres(tenant, filters, false);
    }

    private AggregationsResult aggregationsQuickwit(String tenant,
                                                    Filters filters) {
        Map<String, Object> aggs = new LinkedHashMap<>();
        aggs.put("by_day", Map.of("date_histogram", Map.of(
                "field", QuickwitConstants.F_OCCURRED_AT,
                "fixed_interval", "1d")));
        aggs.put("by_action", Map.of("terms", Map.of(
                "field", QuickwitConstants.F_ACTION, "size", AGG_SIZE)));
        aggs.put("by_outcome", Map.of("terms", Map.of(
                "field", QuickwitConstants.F_OUTCOME, "size", AGG_SIZE)));
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("query", buildQuery(tenant, filters));
        body.put("max_hits", 0);
        body.put("aggs", aggs);
        putTimeRange(body, filters);
        JsonNode aggregations = client.search(body).path("aggregations");
        return new AggregationsResult(SOURCE_QUICKWIT, false,
                buckets(aggregations.path("by_day")),
                buckets(aggregations.path("by_action")),
                buckets(aggregations.path("by_outcome")));
    }

    private AggregationsResult aggregationsPostgres(String tenant,
                                                    Filters filters,
                                                    boolean degraded) {
        Where where = where(tenant, filters);
        List<Bucket> byDay = jdbc.query(
                "select cast(created_at as date) as bucket,"
                        + " count(*) as n from unified_audit"
                        + where.sql() + " group by cast(created_at as date)"
                        + " order by bucket",
                (rs, i) -> new Bucket(
                        String.valueOf(rs.getObject("bucket")),
                        rs.getLong("n")),
                where.params());
        return new AggregationsResult(SOURCE_POSTGRES, degraded, byDay,
                groupBy(where, "action"), groupBy(where, "outcome"));
    }

    /**
     * Exact KPI counts from PostgreSQL (the source of truth) — these
     * never come from Quickwit, whose counts include duplicates.
     */
    @Transactional(readOnly = true)
    public Map<String, Object> statsExact(String tenantId,
                                          Filters filters) {
        String tenant = AuditDefaults.normalizeTenant(tenantId);
        Where where = where(tenant, filters);
        Long total = jdbc.queryForObject(
                "select count(*) from unified_audit" + where.sql(),
                Long.class, where.params());
        Map<String, Object> stats = new LinkedHashMap<>();
        stats.put("source", SOURCE_POSTGRES);
        stats.put("exact", true);
        stats.put("total", total == null ? 0 : total);
        stats.put("byCategory", groupBy(where, "category"));
        stats.put("byOutcome", groupBy(where, "outcome"));
        stats.put("byAction", groupBy(where, "action"));
        return stats;
    }

    private List<Bucket> groupBy(Where where, String column) {
        return jdbc.query(
                "select " + column + " as bucket, count(*) as n"
                        + " from unified_audit" + where.sql()
                        + " group by " + column
                        + " order by n desc limit " + AGG_SIZE,
                (rs, i) -> new Bucket(rs.getString("bucket"),
                        rs.getLong("n")),
                where.params());
    }

    // ---- Quickwit query building (pure, unit-tested) ----

    /**
     * Mandatory tenant term first, then exact filters on raw fields,
     * then plain-text q as ANDed detail terms. All values are escaped
     * so user input cannot break out into query syntax (which could
     * otherwise widen the search beyond the caller's tenant).
     */
    static String buildQuery(String tenant, Filters filters) {
        List<String> parts = new ArrayList<>();
        parts.add(term(QuickwitConstants.F_TENANT_ID, tenant));
        addTerm(parts, QuickwitConstants.F_CATEGORY,
                upper(filters.category()));
        addTerm(parts, QuickwitConstants.F_ACTION, filters.action());
        addTerm(parts, QuickwitConstants.F_ACTOR_ID, filters.actor());
        addTerm(parts, QuickwitConstants.F_RESOURCE_TYPE,
                filters.resourceType());
        addTerm(parts, QuickwitConstants.F_RESOURCE_ID,
                filters.resourceId());
        addTerm(parts, QuickwitConstants.F_OUTCOME,
                upper(filters.outcome()));
        addTerm(parts, QuickwitConstants.F_SCOPE_TYPE,
                lower(filters.scopeType()));
        addTerm(parts, QuickwitConstants.F_SCOPE_ID, filters.scopeId());
        addTerm(parts, QuickwitConstants.F_AUDIT_TYPE,
                filters.auditType());
        addTerm(parts, QuickwitConstants.F_SUB_TYPE, filters.subType());
        if (filters.q() != null && !filters.q().isBlank()) {
            List<String> terms = detailTerms(filters.q());
            if (terms.isEmpty()) {
                // q was punctuation only: match nothing rather than
                // silently dropping the user's filter.
                parts.add(term(QuickwitConstants.F_DETAIL,
                        "__qw_no_terms__"));
            }
            for (String detailTerm : terms) {
                parts.add(term(QuickwitConstants.F_DETAIL, detailTerm));
            }
        }
        return String.join(" AND ", parts);
    }

    static List<String> detailTerms(String q) {
        List<String> terms = new ArrayList<>();
        for (String token : q.toLowerCase().split("[^\\p{L}\\p{N}_]+")) {
            if (!token.isBlank()) {
                terms.add(token);
            }
        }
        return terms;
    }

    private static void addTerm(List<String> parts, String field,
                                String value) {
        if (value != null && !value.isBlank()) {
            parts.add(term(field, value.trim()));
        }
    }

    private static String term(String field, String value) {
        return field + ":" + escapeTerm(value);
    }

    /** Lucene/tantivy special characters, backslash-escaped. */
    static String escapeTerm(String value) {
        StringBuilder escaped = new StringBuilder();
        for (char c : value.toCharArray()) {
            if ("+-=&|><!(){}[]^\"~*?:\\/ ".indexOf(c) >= 0) {
                escaped.append('\\');
            }
            escaped.append(c);
        }
        return escaped.toString();
    }

    private static void putTimeRange(Map<String, Object> body,
                                     Filters filters) {
        if (filters.from() != null) {
            body.put("start_timestamp", filters.from().getEpochSecond());
        }
        if (filters.to() != null) {
            // Quickwit end_timestamp is exclusive; +1s keeps the
            // inclusive semantics of the PostgreSQL fallback.
            body.put("end_timestamp", filters.to().getEpochSecond() + 1);
        }
    }

    private static List<Bucket> buckets(JsonNode aggregation) {
        List<Bucket> buckets = new ArrayList<>();
        for (JsonNode bucket : aggregation.path("buckets")) {
            String key = bucket.hasNonNull("key_as_string")
                    ? bucket.path("key_as_string").asText()
                    : bucket.path("key").asText();
            buckets.add(new Bucket(key,
                    bucket.path("doc_count").asLong(0)));
        }
        return buckets;
    }

    // ---- PostgreSQL fallback ----

    private Specification<UnifiedAuditEntity> specification(
            String tenant, Filters filters) {
        return (root, cq, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            predicates.add(cb.equal(root.get("tenantId"), tenant));
            eq(cb, predicates, root.get("category"),
                    upper(filters.category()));
            eq(cb, predicates, root.get("action"), filters.action());
            eq(cb, predicates, root.get("actor"), filters.actor());
            eq(cb, predicates, root.get("resourceType"),
                    filters.resourceType());
            eq(cb, predicates, root.get("resourceId"),
                    filters.resourceId());
            eq(cb, predicates, root.get("outcome"),
                    upper(filters.outcome()));
            eq(cb, predicates, root.get("scopeType"),
                    lower(filters.scopeType()));
            eq(cb, predicates, root.get("scopeId"), filters.scopeId());
            eq(cb, predicates, root.get("auditType"), filters.auditType());
            eq(cb, predicates, root.get("subType"), filters.subType());
            if (filters.from() != null) {
                predicates.add(cb.greaterThanOrEqualTo(
                        root.get("createdAt"), filters.from()));
            }
            if (filters.to() != null) {
                predicates.add(cb.lessThanOrEqualTo(
                        root.get("createdAt"), filters.to()));
            }
            if (filters.q() != null && !filters.q().isBlank()) {
                String like = "%" + escapeLike(
                        filters.q().trim().toLowerCase()) + "%";
                predicates.add(cb.or(
                        cb.like(cb.lower(root.get("detail")), like, '\\'),
                        cb.like(cb.lower(root.get("action")), like, '\\'),
                        cb.like(cb.lower(root.get("actor")), like, '\\'),
                        cb.like(cb.lower(root.get("resourceId")), like,
                                '\\')));
            }
            return cb.and(predicates.toArray(new Predicate[0]));
        };
    }

    private record Where(String sql, Object[] params) {
    }

    /** Dynamic WHERE for aggregations/stats; tenant always bound. */
    private Where where(String tenant, Filters filters) {
        StringBuilder sql = new StringBuilder(" where tenant_id = ?");
        List<Object> params = new ArrayList<>();
        params.add(tenant);
        addEq(sql, params, "category", upper(filters.category()));
        addEq(sql, params, "action", filters.action());
        addEq(sql, params, "actor", filters.actor());
        addEq(sql, params, "resource_type", filters.resourceType());
        addEq(sql, params, "resource_id", filters.resourceId());
        addEq(sql, params, "outcome", upper(filters.outcome()));
        addEq(sql, params, "scope_type", lower(filters.scopeType()));
        addEq(sql, params, "scope_id", filters.scopeId());
        addEq(sql, params, "audit_type", filters.auditType());
        addEq(sql, params, "sub_type", filters.subType());
        if (filters.from() != null) {
            sql.append(" and created_at >= ?");
            params.add(Timestamp.from(filters.from()));
        }
        if (filters.to() != null) {
            sql.append(" and created_at <= ?");
            params.add(Timestamp.from(filters.to()));
        }
        if (filters.q() != null && !filters.q().isBlank()) {
            String like = "%" + escapeLike(
                    filters.q().trim().toLowerCase()) + "%";
            sql.append(" and (lower(detail) like ? escape '\\'"
                    + " or lower(action) like ? escape '\\'"
                    + " or lower(actor) like ? escape '\\'"
                    + " or lower(resource_id) like ? escape '\\')");
            params.add(like);
            params.add(like);
            params.add(like);
            params.add(like);
        }
        return new Where(sql.toString(), params.toArray());
    }

    private static void addEq(StringBuilder sql, List<Object> params,
                              String column, String value) {
        if (value != null && !value.isBlank()) {
            sql.append(" and ").append(column).append(" = ?");
            params.add(value.trim());
        }
    }

    private static void eq(jakarta.persistence.criteria.CriteriaBuilder cb,
                           List<Predicate> predicates,
                           jakarta.persistence.criteria.Path<String> path,
                           String value) {
        if (value != null && !value.isBlank()) {
            predicates.add(cb.equal(path, value.trim()));
        }
    }

    static String escapeLike(String value) {
        return value.replace("\\", "\\\\").replace("%", "\\%")
                .replace("_", "\\_");
    }

    private static String upper(String value) {
        return value == null || value.isBlank() ? null
                : value.trim().toUpperCase();
    }

    private static String lower(String value) {
        return value == null || value.isBlank() ? null
                : value.trim().toLowerCase();
    }

    // ---- Item shape (same for both sources) ----

    private static Map<String, Object> itemFromHit(JsonNode hit) {
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("eventId", text(hit, QuickwitConstants.F_EVENT_ID));
        item.put("auditId", hit.path(QuickwitConstants.F_AUDIT_ID)
                .asLong(0));
        item.put("occurredAt", text(hit, QuickwitConstants.F_OCCURRED_AT));
        item.put("tenantId", text(hit, QuickwitConstants.F_TENANT_ID));
        item.put("category", text(hit, QuickwitConstants.F_CATEGORY));
        item.put("action", text(hit, QuickwitConstants.F_ACTION));
        item.put("actorType", text(hit, QuickwitConstants.F_ACTOR_TYPE));
        item.put("actorId", text(hit, QuickwitConstants.F_ACTOR_ID));
        item.put("resourceType",
                text(hit, QuickwitConstants.F_RESOURCE_TYPE));
        item.put("resourceId", text(hit, QuickwitConstants.F_RESOURCE_ID));
        item.put("outcome", text(hit, QuickwitConstants.F_OUTCOME));
        item.put("detail", text(hit, QuickwitConstants.F_DETAIL));
        item.put("scopeType", text(hit, QuickwitConstants.F_SCOPE_TYPE));
        item.put("scopeId", text(hit, QuickwitConstants.F_SCOPE_ID));
        item.put("subScopeId", text(hit, QuickwitConstants.F_SUB_SCOPE_ID));
        item.put("auditType", text(hit, QuickwitConstants.F_AUDIT_TYPE));
        item.put("subType", text(hit, QuickwitConstants.F_SUB_TYPE));
        item.put("correlationId",
                text(hit, QuickwitConstants.F_CORRELATION_ID));
        return item;
    }

    private static Map<String, Object> itemFromRow(UnifiedAuditEntity row) {
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("eventId", QuickwitConstants.eventId(row.getId()));
        item.put("auditId", row.getId());
        item.put("occurredAt", row.getCreatedAt() == null ? null
                : row.getCreatedAt().toString());
        item.put("tenantId", row.getTenantId());
        item.put("category", row.getCategory());
        item.put("action", row.getAction());
        item.put("actorType", row.getActorType());
        item.put("actorId", row.getActor());
        item.put("resourceType", row.getResourceType());
        item.put("resourceId", row.getResourceId());
        item.put("outcome", row.getOutcome());
        item.put("detail", row.getDetail());
        item.put("scopeType", row.getScopeType());
        item.put("scopeId", row.getScopeId());
        item.put("subScopeId", row.getSubScopeId());
        item.put("auditType", row.getAuditType());
        item.put("subType", row.getSubType());
        item.put("correlationId", row.getCorrelationId());
        return item;
    }

    private static String text(JsonNode hit, String field) {
        JsonNode value = hit.path(field);
        return value.isMissingNode() || value.isNull() ? null
                : value.asText();
    }
}
