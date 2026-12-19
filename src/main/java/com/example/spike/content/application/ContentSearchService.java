package com.example.spike.content.application;

import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import com.example.spike.content.domain.ContentCaller;
import com.example.spike.content.domain.ContentConstants;
import com.example.spike.content.domain.ContentException;
import com.example.spike.content.infrastructure.persistence.ContentItemEntity;
import com.example.spike.content.infrastructure.persistence.ContentItemRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * DOC-10 search: {@code POST /api/content-api/query/content-items}
 * [docs query API; the Documents library itself has no search box,
 * observed]. Own-decision request/response shape on that path.
 *
 * <p>Filters (all optional, combined with AND): {@code nameLike}
 * (case-insensitive substring), {@code scopeType}, {@code scopeId}
 * (also matches task/process id, like the DOC-06 gallery),
 * {@code definitionId} or {@code definitionKey}, {@code mimeType},
 * {@code metadataKey} + {@code metadataValue} (key alone = key exists),
 * {@code createdBy}, {@code createdFrom}/{@code createdTo},
 * {@code modifiedFrom}/{@code modifiedTo} (ISO-8601 instants, inclusive),
 * {@code page} (0-based, default 0), {@code size} (default 50, clamped
 * 1..200), {@code sort} ({@code name}|{@code createdAt}|
 * {@code lastModifiedAt}, default {@code lastModifiedAt}) and
 * {@code order} ({@code asc}|{@code desc}, default {@code desc};
 * {@code "sort":"name,asc"} is also accepted).
 *
 * <p>Only files, only the latest version of each chain, only the
 * caller's tenant, and only items the caller may view under the existing
 * {@link ContentPermissionService} rules (own Personal tree, permitted
 * scope items, form-origin view rule) — permission filtering runs before
 * counting and paging, so {@code total} never leaks hidden items. No new
 * ACL is invented here.
 *
 * <p>Metadata filtering prefilters with an escaped LIKE on the
 * {@code metadata_json} text (same behaviour on H2 and Postgres, no
 * JSONB operators) and then verifies the parsed metadata exactly, so
 * LIKE wildcards in keys/values cannot widen the match.
 */
@Service
public class ContentSearchService {

    public static final int DEFAULT_PAGE_SIZE = 50;
    public static final int MAX_PAGE_SIZE = 200;

    private static final String SORT_NAME = "name";
    private static final String SORT_CREATED = "createdAt";
    private static final String SORT_MODIFIED = "lastModifiedAt";

    private final ContentItemRepository repository;
    private final ContentDefinitionService definitionService;
    private final ContentPermissionService permissionService;
    private final ContentViewMapper viewMapper;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public ContentSearchService(ContentItemRepository repository,
                                ContentDefinitionService definitionService,
                                ContentPermissionService permissionService,
                                ContentViewMapper viewMapper) {
        this.repository = repository;
        this.definitionService = definitionService;
        this.permissionService = permissionService;
        this.viewMapper = viewMapper;
    }

    @Transactional
    public Map<String, Object> query(ContentCaller caller, JsonNode body) {
        String tenant = caller.effectiveTenant();
        var ctx = permissionService.context(caller);

        String definitionId = text(body, "definitionId");
        String definitionKey = text(body, "definitionKey");
        boolean hasDefinitionIds = definitionId != null || definitionKey != null;
        List<String> definitionIds = new ArrayList<>();
        if (definitionId != null) {
            definitionIds.add(definitionId);
        }
        if (definitionKey != null) {
            // Unknown key -> no ids -> empty result, like the gallery.
            definitionIds.addAll(
                    definitionService.idsForKeys(tenant, List.of(definitionKey)));
        }
        if (definitionIds.isEmpty()) {
            // Dummy so the JPQL IN clause stays valid when filter is off
            // (or an unknown key must match nothing).
            definitionIds.add("");
        }

        String metadataKey = text(body, "metadataKey");
        String metadataValue = text(body, "metadataValue");
        if (metadataValue != null && metadataKey == null) {
            throw ContentException.invalid(ContentConstants.ERR_INVALID,
                    "metadataValue requires metadataKey");
        }
        String[] metadataPatterns = metadataPatterns(metadataKey, metadataValue);

        List<ContentItemEntity> candidates = repository.searchLatest(
                tenant,
                namePattern(text(body, "nameLike")),
                text(body, "scopeType"),
                text(body, "scopeId"),
                hasDefinitionIds,
                definitionIds,
                text(body, "mimeType"),
                metadataPatterns[0],
                metadataPatterns[1],
                text(body, "createdBy"),
                instantOr(body, "createdFrom", MIN_INSTANT),
                instantOr(body, "createdTo", MAX_INSTANT),
                instantOr(body, "modifiedFrom", MIN_INSTANT),
                instantOr(body, "modifiedTo", MAX_INSTANT));

        List<ContentItemEntity> visible = candidates.stream()
                .filter(item -> permissionService.can(ctx, item,
                        ContentConstants.PERM_VIEW))
                .filter(item -> metadataMatches(item, metadataKey, metadataValue))
                .sorted(comparator(body))
                .toList();

        int page = Math.max(0, intValue(body, "page", 0));
        int size = Math.max(1, Math.min(MAX_PAGE_SIZE,
                intValue(body, "size", DEFAULT_PAGE_SIZE)));
        int from = Math.min(visible.size(), page * size);
        int to = Math.min(visible.size(), from + size);

        Map<String, String> names = definitionService.namesById(tenant);
        Map<String, String> keys = definitionService.keysById(tenant);
        List<Map<String, Object>> items = visible.subList(from, to).stream()
                .map(item -> viewMapper.itemView(ctx, item, names, keys))
                .toList();

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("items", items);
        result.put("total", visible.size());
        result.put("page", page);
        result.put("size", size);
        return result;
    }

    // --- filters -----------------------------------------------------------

    private boolean metadataMatches(ContentItemEntity item, String key,
                                    String value) {
        if (key == null) {
            return true;
        }
        Map<String, Object> metadata = viewMapper.metadataProperties(item);
        if (!metadata.containsKey(key)) {
            return false;
        }
        return value == null
                || value.equals(String.valueOf(metadata.get(key)));
    }

    /**
     * Escaped LIKE prefilters on metadata_json text: quoted JSON value
     * and raw (number/boolean) value. Exact verification happens in
     * {@link #metadataMatches}.
     */
    private String[] metadataPatterns(String key, String value) {
        if (key == null) {
            return new String[]{null, null};
        }
        String jsonKey = likeEscape(jsonString(key));
        if (value == null) {
            String pattern = "%" + jsonKey + "%:%";
            return new String[]{pattern, pattern};
        }
        return new String[]{
                "%" + jsonKey + "%:%" + likeEscape(jsonString(value)) + "%",
                "%" + jsonKey + "%:%" + likeEscape(value) + "%"};
    }

    private String namePattern(String nameLike) {
        if (nameLike == null || nameLike.isBlank()) {
            return null;
        }
        return "%" + likeEscape(nameLike.toLowerCase(Locale.ROOT)) + "%";
    }

    /** Escape LIKE wildcards for {@code escape '\'} in the query. */
    private String likeEscape(String value) {
        return value.replace("\\", "\\\\")
                .replace("%", "\\%")
                .replace("_", "\\_");
    }

    private String jsonString(String value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (RuntimeException e) {
            return "\"" + value + "\"";
        }
    }

    // --- sorting / body parsing ---------------------------------------------

    private Comparator<ContentItemEntity> comparator(JsonNode body) {
        String sort = text(body, "sort");
        String order = text(body, "order");
        if (order == null) {
            order = text(body, "sortDirection");
        }
        if (sort != null && sort.contains(",")) {
            String[] parts = sort.split(",", 2);
            sort = parts[0].trim();
            if (order == null && parts.length > 1) {
                order = parts[1].trim();
            }
        }
        Comparator<ContentItemEntity> byField = switch (
                sort == null ? SORT_MODIFIED : sort) {
            case SORT_NAME -> Comparator.comparing(ContentItemEntity::getName,
                    String.CASE_INSENSITIVE_ORDER);
            case SORT_CREATED, "created" -> Comparator.comparing(
                    ContentItemEntity::getCreatedAt,
                    Comparator.nullsLast(Comparator.naturalOrder()));
            case SORT_MODIFIED, "lastModified" -> Comparator.comparing(
                    ContentItemEntity::getLastModifiedAt,
                    Comparator.nullsLast(Comparator.naturalOrder()));
            default -> throw ContentException.invalid(
                    ContentConstants.ERR_INVALID,
                    "sort must be name, createdAt or lastModifiedAt");
        };
        boolean ascending = "asc".equalsIgnoreCase(order == null ? "" : order);
        if (order != null && !ascending && !"desc".equalsIgnoreCase(order)) {
            throw ContentException.invalid(ContentConstants.ERR_INVALID,
                    "order must be asc or desc");
        }
        if (!ascending) {
            byField = byField.reversed();
        }
        return byField.thenComparing(ContentItemEntity::getId);
    }

    private String text(JsonNode body, String field) {
        JsonNode value = body == null ? null : body.get(field);
        if (value == null || value.isNull()) {
            return null;
        }
        if (!value.isString()) {
            throw ContentException.invalid(ContentConstants.ERR_INVALID,
                    field + " must be a string");
        }
        String text = value.asString();
        return text == null || text.isBlank() ? null : text;
    }

    private int intValue(JsonNode body, String field, int fallback) {
        JsonNode value = body == null ? null : body.get(field);
        if (value == null || value.isNull()) {
            return fallback;
        }
        if (!value.isNumber()) {
            throw ContentException.invalid(ContentConstants.ERR_INVALID,
                    field + " must be a number");
        }
        return value.asInt();
    }

    // Postgres cannot infer the type of a null Instant parameter in
    // "(:from is null or createdAt >= :from)" (42P18; H2 tolerates it),
    // so absent bounds become sentinels inside timestamptz range
    // (never Instant.MIN/MAX, which overflow Postgres).
    private static final Instant MIN_INSTANT =
            Instant.parse("0001-01-01T00:00:00Z");
    private static final Instant MAX_INSTANT =
            Instant.parse("9999-12-31T23:59:59Z");

    private Instant instantOr(JsonNode body, String field, Instant fallback) {
        Instant value = instant(body, field);
        return value == null ? fallback : value;
    }

    private Instant instant(JsonNode body, String field) {
        String text = text(body, field);
        if (text == null) {
            return null;
        }
        try {
            return Instant.parse(text);
        } catch (DateTimeParseException e) {
            throw ContentException.invalid(ContentConstants.ERR_INVALID,
                    field + " must be an ISO-8601 instant");
        }
    }
}
