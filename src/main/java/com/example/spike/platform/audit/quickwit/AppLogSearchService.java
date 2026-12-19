package com.example.spike.platform.audit.quickwit;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import tools.jackson.databind.JsonNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * App-log search for Hub admins over the {@code app-logs-v1}
 * projection. Unlike audit search there is no PostgreSQL fallback
 * (app logs have no source-of-truth table): Quickwit disabled
 * returns an empty {@code disabled} result, unreachable returns
 * empty with {@code degraded=true}. Tenant is an optional filter
 * here, not an isolation boundary — most app log lines carry no
 * tenant, and the endpoint is already Hub-admin gated; when a
 * tenant/correlation filter is given it is an escaped exact term.
 */
@Service
public class AppLogSearchService {

    private static final Logger LOG =
            LoggerFactory.getLogger(AppLogSearchService.class);
    static final int MAX_LIMIT = 500;
    static final int MAX_OFFSET = 9900;

    public record Filters(String level, String logger, String q,
                          String tenantId, String correlationId,
                          Instant from, Instant to,
                          int limit, int offset) {
        int cappedLimit() {
            return limit <= 0 ? 100 : Math.min(limit, MAX_LIMIT);
        }

        int cappedOffset() {
            return Math.max(0, Math.min(offset, MAX_OFFSET));
        }
    }

    public record Result(List<Map<String, Object>> items, String source,
                         boolean degraded, boolean hasMore,
                         Map<String, Object> capture) {
    }

    private final QuickwitProperties properties;
    private final QuickwitClient client;
    private final AppLogCaptureService capture;

    public AppLogSearchService(QuickwitProperties properties,
                               QuickwitClient client,
                               AppLogCaptureService capture) {
        this.properties = properties;
        this.client = client;
        this.capture = capture;
    }

    public Result search(Filters filters) {
        if (!properties.isEnabled()) {
            return new Result(List.of(), "disabled", false, false,
                    capture.status());
        }
        try {
            int limit = filters.cappedLimit();
            int offset = filters.cappedOffset();
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("query", buildQuery(filters));
            body.put("max_hits", limit + 1);
            body.put("start_offset", offset);
            if (filters.from() != null) {
                body.put("start_timestamp",
                        filters.from().getEpochSecond());
            }
            if (filters.to() != null) {
                body.put("end_timestamp",
                        filters.to().getEpochSecond() + 1);
            }
            JsonNode response = client.search(
                    properties.getAppLogIndex(), body);
            List<Map<String, Object>> items = new ArrayList<>();
            for (JsonNode hit : response.path("hits")) {
                items.add(itemFromHit(hit));
            }
            boolean hasMore = items.size() > limit;
            if (hasMore) {
                items = items.subList(0, limit);
            }
            return new Result(items, "index", false, hasMore,
                    capture.status());
        } catch (RuntimeException e) {
            LOG.warn("App-log search failed: {}", e.getMessage());
            return new Result(List.of(), "index", true, false,
                    capture.status());
        }
    }

    static String buildQuery(Filters filters) {
        List<String> parts = new ArrayList<>();
        addTerm(parts, QuickwitConstants.F_LEVEL,
                filters.level() == null ? null
                        : filters.level().trim().toUpperCase());
        addTerm(parts, QuickwitConstants.F_LOGGER, filters.logger());
        addTerm(parts, QuickwitConstants.F_TENANT_ID,
                filters.tenantId());
        addTerm(parts, QuickwitConstants.F_CORRELATION_ID,
                filters.correlationId());
        if (filters.q() != null && !filters.q().isBlank()) {
            List<String> terms =
                    AuditSearchService.detailTerms(filters.q());
            if (terms.isEmpty()) {
                parts.add(term(QuickwitConstants.F_MESSAGE,
                        "__qw_no_terms__"));
            } else {
                for (String token : terms) {
                    parts.add(term(QuickwitConstants.F_MESSAGE, token));
                }
            }
        }
        return parts.isEmpty() ? "*" : String.join(" AND ", parts);
    }

    private static Map<String, Object> itemFromHit(JsonNode hit) {
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("timestamp", text(hit, QuickwitConstants.F_TIMESTAMP));
        item.put("level", text(hit, QuickwitConstants.F_LEVEL));
        item.put("logger", text(hit, QuickwitConstants.F_LOGGER));
        item.put("message", text(hit, QuickwitConstants.F_MESSAGE));
        item.put("thread", text(hit, QuickwitConstants.F_THREAD));
        item.put("tenantId", text(hit, QuickwitConstants.F_TENANT_ID));
        item.put("correlationId",
                text(hit, QuickwitConstants.F_CORRELATION_ID));
        return item;
    }

    private static String text(JsonNode hit, String field) {
        JsonNode value = hit.path(field);
        return value.isMissingNode() || value.isNull() ? null
                : value.asText();
    }

    private static void addTerm(List<String> parts, String field,
                                String value) {
        if (value != null && !value.isBlank()) {
            parts.add(term(field, value.trim()));
        }
    }

    private static String term(String field, String value) {
        return field + ":" + AuditSearchService.escapeTerm(value);
    }
}
