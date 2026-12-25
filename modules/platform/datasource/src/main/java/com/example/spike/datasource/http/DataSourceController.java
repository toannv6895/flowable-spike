package com.example.spike.datasource.http;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.example.spike.datasource.api.AggregateRequest;
import com.example.spike.datasource.api.AggregateResult;
import com.example.spike.datasource.api.ApiPaths;
import com.example.spike.datasource.api.DataSourceActor;
import com.example.spike.datasource.api.DataSourceDescriptor;
import com.example.spike.datasource.api.DataSourceException;
import com.example.spike.datasource.api.DataSourceRegistry;
import com.example.spike.datasource.api.PageRequest;
import com.example.spike.datasource.api.QueryRequest;
import com.example.spike.datasource.api.QueryResult;
import com.example.spike.datasource.api.SortKey;
import com.example.spike.kernel.http.ApiHeaders;
import com.example.spike.web.api.HeaderIdentity;

import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Catalog/describe/query/aggregate for Grid/Page/Report/Form.
 * Identity comes from the platform headers; empty user/tenant
 * fails closed in the actor constructor.
 */
@RestController
@RequestMapping(ApiPaths.BASE)
public class DataSourceController {

    private final DataSourceRegistry registry;
    private final FilterNodeParser filterParser;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public DataSourceController(DataSourceRegistry registry,
                                FilterNodeParser filterParser) {
        this.registry = registry;
        this.filterParser = filterParser;
    }

    @GetMapping
    public Map<String, Object> catalog(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        List<DataSourceDescriptor> items =
                registry.catalog(actor(user, tenant, groups));
        return Map.of("items", items, "total", items.size());
    }

    @GetMapping("/{id}")
    public DataSourceDescriptor describe(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @PathVariable String id) {
        return registry.describe(actor(user, tenant, groups), id);
    }

    @PostMapping(ApiPaths.QUERY)
    public QueryResult query(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @PathVariable String id,
            @RequestBody(required = false) JsonNode body) {
        return registry.query(actor(user, tenant, groups), id,
                queryRequest(body));
    }

    @PostMapping(ApiPaths.AGGREGATE)
    public AggregateResult aggregate(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @PathVariable String id,
            @RequestBody(required = false) JsonNode body) {
        return registry.aggregate(actor(user, tenant, groups), id,
                aggregateRequest(body));
    }

    @ExceptionHandler(DataSourceException.class)
    public ResponseEntity<Map<String, Object>> handle(
            DataSourceException ex) {
        return ResponseEntity.status(HttpStatus.valueOf(ex.getStatus()))
                .body(Map.of("errorCode", ex.getErrorCode(),
                        "message", ex.getMessage()));
    }

    private DataSourceActor actor(String user, String tenant, String groups) {
        HeaderIdentity identity = HeaderIdentity.parse(user, tenant, groups,
                HeaderIdentity.Policy.DEDUPE_TRIM);
        return new DataSourceActor(identity.tenantId(), identity.userId(),
                HeaderIdentity.augmentedGroups(identity.groups()));
    }

    private QueryRequest queryRequest(JsonNode body) {
        JsonNode node = body == null ? objectMapper.createObjectNode() : body;
        return new QueryRequest(
                stringList(node.get("fields")),
                filterParser.parse(node.get("filter")),
                sortList(node.get("sort")),
                page(node.get("page")),
                text(node, "search"),
                parameters(node.get("parameters")));
    }

    private AggregateRequest aggregateRequest(JsonNode body) {
        JsonNode node = body == null ? objectMapper.createObjectNode() : body;
        List<AggregateRequest.Measure> measures = new ArrayList<>();
        JsonNode measureNodes = node.get("measures");
        if (measureNodes != null && measureNodes.isArray()) {
            measureNodes.forEach(measure -> {
                AggregateRequest.Function function;
                try {
                    function = AggregateRequest.Function.valueOf(
                            text(measure, "function") == null
                                    ? "" : text(measure, "function"));
                } catch (IllegalArgumentException ex) {
                    throw DataSourceException.invalid(
                            "Unknown aggregate function");
                }
                measures.add(new AggregateRequest.Measure(function,
                        text(measure, "field"), text(measure, "alias")));
            });
        }
        return new AggregateRequest(
                stringList(node.get("groupBy")), measures,
                filterParser.parse(node.get("filter")),
                sortList(node.get("sort")), page(node.get("page")),
                parameters(node.get("parameters")));
    }

    private PageRequest page(JsonNode node) {
        if (node == null || node.isNull()) {
            return PageRequest.of(0, 50);
        }
        int offset = node.path("offset").asInt(0);
        int limit = node.path("limit").asInt(50);
        JsonNode cursor = node.get("cursor");
        return new PageRequest(offset, limit,
                cursor == null || cursor.isNull() ? null : cursor.asText());
    }

    private List<SortKey> sortList(JsonNode node) {
        List<SortKey> out = new ArrayList<>();
        if (node != null && node.isArray()) {
            node.forEach(item -> out.add(new SortKey(
                    text(item, "field"),
                    item.path("ascending").asBoolean(true))));
        }
        return out;
    }

    private List<String> stringList(JsonNode node) {
        List<String> out = new ArrayList<>();
        if (node != null && node.isArray()) {
            node.forEach(item -> out.add(item.asText()));
        }
        return out;
    }

    private Map<String, Object> parameters(JsonNode node) {
        if (node == null || node.isNull()) {
            return Map.of();
        }
        return objectMapper.convertValue(node,
                new TypeReference<Map<String, Object>>() {
                });
    }

    private String text(JsonNode node, String field) {
        JsonNode value = node == null ? null : node.get(field);
        return value == null || value.isNull() ? null : value.asText();
    }
}
