package com.example.spike.dashboard.application;

import java.time.Instant;
import java.util.*;
import com.example.spike.dashboard.infrastructure.persistence.*;
import com.example.spike.dashboardcomponent.application.DashboardComponentDataService;
import com.example.spike.dashboardcomponent.application.DashboardComponentDefinitionService;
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
    private static final Set<String> WIDGET_TYPES = Set.of("kpi", "chart", "datatable", "list", "component");
    private static final Set<String> SOURCES = Set.of("cases", "processes", "tasks", "slaDefinitions");
    private final DashboardRepository repository;
    private final PageDataService pageData;
    private final DashboardComponentDefinitionService componentDefinitions;
    private final DashboardComponentDataService componentData;
    private final ObjectMapper mapper = new ObjectMapper();

    public DashboardService(DashboardRepository repository, PageDataService pageData,
                            DashboardComponentDefinitionService componentDefinitions,
                            DashboardComponentDataService componentData) {
        this.repository = repository; this.pageData = pageData;
        this.componentDefinitions = componentDefinitions;
        this.componentData = componentData;
    }

    public List<JsonNode> list(String tenant, String user, Set<String> groups) {
        return repository.findByTenantIdOrderByFavoriteDescUpdatedAtDesc(tenant).stream()
                .filter(d -> canView(d, user, groups)).map(d -> view(d, user)).toList();
    }

    @Transactional
    public JsonNode create(String tenant, String user, JsonNode body) {
        String name = text(body, "name");
        if (name == null || name.isBlank()) throw bad("name is required");
        String explicitKey = text(body, "key");
        String key = slug(explicitKey, name);
        if (repository.existsByTenantIdAndOwnerIdAndDashboardKey(tenant, user, key)) {
            // W4-EXPLORE-DRS-DUPKEY: an explicit key is identity the
            // caller chose; never silently rename it (409). Auto-slug
            // from name (incl. duplicate copies) keeps the suffix.
            if (explicitKey != null && !explicitKey.isBlank()) {
                throw new ResponseStatusException(HttpStatus.CONFLICT,
                        "A dashboard with this key already exists");
            }
            key = key + "-" + Long.toString(System.currentTimeMillis(), 36);
        }
        var entity = new DashboardEntity(tenant, user, key, name.trim(),
                groupsJson(body), bool(body, "favorite"), widgetsJson(body), Instant.now());
        return view(repository.save(entity), user);
    }

    @Transactional
    public JsonNode update(String tenant, String user, Set<String> groups, String key, JsonNode body) {
        var entity = requiredOwned(tenant, user, groups, key);
        String name = text(body, "name");
        entity.update(name == null || name.isBlank() ? entity.getName() : name.trim(),
                body.has("sharedGroups") ? groupsJson(body) : entity.getSharedGroups(),
                body.has("favorite") ? bool(body, "favorite") : entity.isFavorite(),
                body.has("widgets") ? widgetsJson(body) : entity.getWidgetsJson(), Instant.now());
        return view(repository.save(entity), user);
    }

    @Transactional
    public JsonNode duplicate(String tenant, String user, Set<String> groups, String key) {
        var source = requiredViewable(tenant, user, groups, key);
        ObjectNode body = mapper.createObjectNode();
        body.put("name", source.getName() + " (bản sao)");
        body.put("favorite", false);
        body.set("widgets", parse(source.getWidgetsJson()));
        return create(tenant, user, body);
    }

    @Transactional
    public void delete(String tenant, String user, Set<String> groups, String key) {
        repository.delete(requiredOwned(tenant, user, groups, key));
    }

    public Map<String, Object> widgetData(String tenant, String user, Set<String> groups,
                                          String key, String widgetId, PageDataQuery query) {
        var entity = requiredViewable(tenant, user, groups, key);
        JsonNode widget = widget(entity, widgetId);
        if ("component".equals(text(widget, "type"))) {
            return componentQuery(tenant, user, groups, widget, null);
        }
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

    /** Observed instance data path: POST .../components/{id}/query. */
    public Map<String, Object> componentData(String tenant, String user,
                                             Set<String> groups, String key,
                                             String widgetId, JsonNode body) {
        var entity = requiredViewable(tenant, user, groups, key);
        return componentQuery(tenant, user, groups,
                widget(entity, widgetId), body);
    }

    private Map<String, Object> componentQuery(String tenant, String user,
                                               Set<String> groups,
                                               JsonNode widget, JsonNode body) {
        String componentKey = text(widget, "componentKey");
        if (componentKey == null) {
            componentKey = text(widget, "componentDefinitionKey");
        }
        if (componentKey == null) throw bad("component widget needs componentKey");
        ObjectNode effective = mapper.createObjectNode();
        if (body != null && body.isObject()) {
            body.properties().forEach(e -> effective.set(e.getKey(), e.getValue()));
        }
        if (!effective.hasNonNull("pinnedVersion")
                && widget.hasNonNull("pinnedVersion")) {
            effective.set("pinnedVersion", widget.get("pinnedVersion"));
        }
        if (!effective.hasNonNull("title")
                && text(widget, "title") != null) {
            effective.put("title", text(widget, "title"));
        }
        if (!effective.hasNonNull("configuration")
                && widget.hasNonNull("configuration")) {
            effective.set("configuration", widget.get("configuration"));
        }
        if (!effective.hasNonNull("parameters")
                && widget.hasNonNull("parameters")) {
            effective.set("parameters", widget.get("parameters"));
        }
        Integer pinned = effective.hasNonNull("pinnedVersion")
                ? effective.get("pinnedVersion").asInt() : null;
        return componentData.query(tenant, user, groups, componentKey,
                pinned, effective);
    }

    private JsonNode widget(DashboardEntity entity, String widgetId) {
        for (JsonNode w : parse(entity.getWidgetsJson())) {
            if (widgetId.equals(text(w, "id"))) return w;
        }
        throw notFound();
    }

    /**
     * Owner-first lookup (unique is tenant+owner+key): another owner's
     * same-key dashboard never shadows yours, and a dashboard you cannot
     * view reads as 404 instead of leaking existence via 403.
     */
    private DashboardEntity requiredViewable(String tenant, String user,
                                             Set<String> groups, String key) {
        var own = repository.findByTenantIdAndOwnerIdAndDashboardKey(
                tenant, user, key);
        if (own.isPresent()) return own.get();
        for (var candidate : repository
                .findByTenantIdAndDashboardKeyOrderByUpdatedAtDesc(tenant, key)) {
            if (canView(candidate, user, groups)) return candidate;
        }
        throw notFound();
    }

    private DashboardEntity requiredOwned(String tenant, String user,
                                          Set<String> groups, String key) {
        var own = repository.findByTenantIdAndOwnerIdAndDashboardKey(
                tenant, user, key);
        if (own.isPresent()) return own.get();
        // Viewable (shared) but not owned -> 403; invisible -> 404.
        requiredViewable(tenant, user, groups, key);
        throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                "Only the owner can change this dashboard");
    }
    private boolean canView(DashboardEntity d, String user, Set<String> groups) {
        if (d.getOwnerId().equals(user)) return true;
        for (JsonNode g : parse(d.getSharedGroups())) {
            if (groups.contains(g.asString())) return true;
        }
        return false;
    }
    private JsonNode view(DashboardEntity d, String user) {
        ObjectNode node = mapper.createObjectNode();
        node.put("key", d.getDashboardKey()); node.put("name", d.getName());
        node.put("owner", d.getOwnerId()); node.put("mine", d.getOwnerId().equals(user));
        node.put("favorite", d.isFavorite());
        node.set("sharedGroups", parse(d.getSharedGroups()));
        node.set("widgets", enrichedWidgets(d));
        node.put("updatedAt", d.getUpdatedAt().toString());
        return node;
    }
    /** Component widgets gain resolved type/version for rendering. */
    private JsonNode enrichedWidgets(DashboardEntity d) {
        JsonNode widgets = parse(d.getWidgetsJson());
        if (!widgets.isArray()) return widgets;
        var copy = (ArrayNode) widgets.deepCopy();
        for (JsonNode w : copy) {
            if (!"component".equals(text(w, "type"))
                    || !(w instanceof ObjectNode widget)) {
                continue;
            }
            String componentKey = text(widget, "componentKey");
            if (componentKey == null) {
                componentKey = text(widget, "componentDefinitionKey");
                if (componentKey != null) {
                    widget.put("componentKey", componentKey);
                }
            }
            if (componentKey == null) continue;
            try {
                Integer pinned = widget.hasNonNull("pinnedVersion")
                        ? widget.get("pinnedVersion").asInt() : null;
                var model = componentDefinitions.getModel(
                        d.getTenantId(), componentKey, pinned);
                int latest = componentDefinitions.latestVersion(
                        d.getTenantId(), componentKey);
                widget.put("componentType", model.type());
                widget.put("resolvedVersion", model.version());
                widget.put("latestVersion", latest);
                widget.put("updateAvailable",
                        pinned != null && pinned < latest);
                if (text(widget, "title") == null) {
                    widget.put("title", model.name());
                }
            } catch (RuntimeException e) {
                widget.put("componentMissing", true);
            }
        }
        return copy;
    }

    private String widgetsJson(JsonNode body) {
        JsonNode widgets = body == null ? null : body.get("widgets");
        if (widgets == null || !widgets.isArray()) return "[]";
        if (widgets.size() > 24) throw bad("too many widgets");
        for (JsonNode w : widgets) {
            if (!WIDGET_TYPES.contains(text(w, "type"))) throw bad("invalid widget type");
            if ("component".equals(text(w, "type"))) {
                String componentKey = text(w, "componentKey");
                if (componentKey == null) {
                    componentKey = text(w, "componentDefinitionKey");
                }
                if (componentKey == null || componentKey.isBlank()) {
                    throw bad("component widget needs componentKey");
                }
                if (w.hasNonNull("pinnedVersion")
                        && (!w.get("pinnedVersion").isIntegralNumber()
                        || w.get("pinnedVersion").asInt() < 1)) {
                    throw bad("pinnedVersion must be a positive integer");
                }
            } else if (!SOURCES.contains(text(w, "source"))) {
                throw bad("invalid widget source");
            }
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
