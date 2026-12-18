package com.example.spike.dashboard.application;

import java.time.Instant;
import java.util.*;
import com.example.spike.dashboard.infrastructure.persistence.*;
import com.example.spike.page.application.PageDataService;
import com.example.spike.page.domain.PageDataQuery;
import tools.jackson.databind.*;
import tools.jackson.databind.node.*;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/** Customizable dashboards: owner CRUD, group sharing, widget data. */
@Service
public class DashboardService {
    private static final Set<String> WIDGET_TYPES = Set.of("kpi", "chart", "datatable", "list");
    private static final Set<String> SOURCES = Set.of("cases", "processes", "tasks", "slaDefinitions");
    private final DashboardRepository repository;
    private final PageDataService pageData;
    private final ObjectMapper mapper = new ObjectMapper();

    public DashboardService(DashboardRepository repository, PageDataService pageData) {
        this.repository = repository; this.pageData = pageData;
    }

    public List<JsonNode> list(String tenant, String user, Set<String> groups) {
        return repository.findByTenantIdOrderByFavoriteDescUpdatedAtDesc(tenant).stream()
                .filter(d -> canView(d, user, groups)).map(d -> view(d, user)).toList();
    }

    @Transactional
    public JsonNode create(String tenant, String user, JsonNode body) {
        String name = text(body, "name");
        if (name == null || name.isBlank()) throw bad("name is required");
        String key = slug(text(body, "key"), name);
        if (repository.existsByTenantIdAndOwnerIdAndDashboardKey(tenant, user, key)) {
            key = key + "-" + Long.toString(System.currentTimeMillis(), 36);
        }
        var entity = new DashboardEntity(tenant, user, key, name.trim(),
                groupsJson(body), bool(body, "favorite"), widgetsJson(body), Instant.now());
        return view(repository.save(entity), user);
    }

    @Transactional
    public JsonNode update(String tenant, String user, Set<String> groups, String key, JsonNode body) {
        var entity = required(tenant, key);
        requireOwner(entity, user);
        String name = text(body, "name");
        entity.update(name == null || name.isBlank() ? entity.getName() : name.trim(),
                body.has("sharedGroups") ? groupsJson(body) : entity.getSharedGroups(),
                body.has("favorite") ? bool(body, "favorite") : entity.isFavorite(),
                body.has("widgets") ? widgetsJson(body) : entity.getWidgetsJson(), Instant.now());
        return view(repository.save(entity), user);
    }

    @Transactional
    public JsonNode duplicate(String tenant, String user, Set<String> groups, String key) {
        var source = required(tenant, key);
        if (!canView(source, user, groups)) throw notFound();
        ObjectNode body = mapper.createObjectNode();
        body.put("name", source.getName() + " (bản sao)");
        body.put("favorite", false);
        body.set("widgets", parse(source.getWidgetsJson()));
        return create(tenant, user, body);
    }

    @Transactional
    public void delete(String tenant, String user, String key) {
        var entity = required(tenant, key);
        requireOwner(entity, user);
        repository.delete(entity);
    }

    public Map<String, Object> widgetData(String tenant, String user, Set<String> groups,
                                          String key, String widgetId, PageDataQuery query) {
        var entity = required(tenant, key);
        if (!canView(entity, user, groups)) throw notFound();
        JsonNode widget = null;
        for (JsonNode w : parse(entity.getWidgetsJson())) {
            if (widgetId.equals(text(w, "id"))) { widget = w; break; }
        }
        if (widget == null) throw notFound();
        ObjectNode component = mapper.createObjectNode();
        ObjectNode datasource = component.putObject("datasource");
        datasource.put("type", text(widget, "source"));
        copy(widget, component, "labelField"); copy(widget, component, "valueField");
        copy(widget, component, "aggregate"); copy(widget, component, "groupBy");
        copy(widget, component, "filterField"); copy(widget, component, "columns");
        Map<String, String> params = new LinkedHashMap<>(query.params());
        String type = text(widget, "type");
        if ("kpi".equals(type) || "chart".equals(type)) params.put("aggregate", "true");
        // Widget-level equality filter, e.g. filterField=status&filterValue=active
        String ff = text(widget, "filterField"), fv = text(widget, "filterValue");
        if (ff != null && fv != null && !fv.isBlank()) params.put("p_" + ff, fv);
        var effective = new PageDataQuery(query.page(), query.perPage(), query.orderBy(),
                query.orderDir(), query.keyword(), params, query.sorts());
        return pageData.widgetData(user, tenant, groups, component, effective);
    }

    private DashboardEntity required(String tenant, String key) {
        return repository.findByTenantIdAndDashboardKey(tenant, key).orElseThrow(this::notFound);
    }
    private boolean canView(DashboardEntity d, String user, Set<String> groups) {
        if (d.getOwnerId().equals(user)) return true;
        for (JsonNode g : parse(d.getSharedGroups())) {
            if (groups.contains(g.asString())) return true;
        }
        return false;
    }
    private void requireOwner(DashboardEntity d, String user) {
        if (!d.getOwnerId().equals(user)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Only the owner can change this dashboard");
        }
    }
    private JsonNode view(DashboardEntity d, String user) {
        ObjectNode node = mapper.createObjectNode();
        node.put("key", d.getDashboardKey()); node.put("name", d.getName());
        node.put("owner", d.getOwnerId()); node.put("mine", d.getOwnerId().equals(user));
        node.put("favorite", d.isFavorite());
        node.set("sharedGroups", parse(d.getSharedGroups()));
        node.set("widgets", parse(d.getWidgetsJson()));
        node.put("updatedAt", d.getUpdatedAt().toString());
        return node;
    }
    private String widgetsJson(JsonNode body) {
        JsonNode widgets = body == null ? null : body.get("widgets");
        if (widgets == null || !widgets.isArray()) return "[]";
        if (widgets.size() > 24) throw bad("too many widgets");
        for (JsonNode w : widgets) {
            if (!WIDGET_TYPES.contains(text(w, "type"))) throw bad("invalid widget type");
            if (!SOURCES.contains(text(w, "source"))) throw bad("invalid widget source");
            int span = w.has("span") ? w.get("span").asInt(6) : 6;
            if (span < 3 || span > 12) throw bad("widget span must be 3..12");
        }
        return widgets.toString();
    }
    private String groupsJson(JsonNode body) {
        JsonNode groups = body == null ? null : body.get("sharedGroups");
        return groups != null && groups.isArray() ? groups.toString() : "[]";
    }
    private JsonNode parse(String json) {
        try { return json == null || json.isBlank() ? mapper.createArrayNode() : mapper.readTree(json); }
        catch (Exception e) { return mapper.createArrayNode(); }
    }
    private void copy(JsonNode from, ObjectNode to, String field) {
        if (from.hasNonNull(field)) to.set(field, from.get(field));
    }
    private String text(JsonNode node, String field) {
        JsonNode v = node == null ? null : node.get(field);
        return v != null && v.isString() ? v.asString() : null;
    }
    private boolean bool(JsonNode node, String field) {
        return node != null && node.has(field) && node.get(field).asBoolean(false);
    }
    private String slug(String key, String name) {
        String base = key == null || key.isBlank() ? name : key;
        String slug = base.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "-")
                .replaceAll("^-+|-+$", "");
        return slug.isBlank() ? "dashboard" : slug;
    }
    private ResponseStatusException bad(String msg) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, msg);
    }
    private ResponseStatusException notFound() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "Dashboard not found");
    }
}
