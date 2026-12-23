package com.example.spike.hub.application;

import java.io.InputStream;
import java.time.Instant;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.example.spike.hub.domain.HubConstants;
import com.example.spike.hub.api.HubException;
import org.flowable.cmmn.api.CmmnRepositoryService;
import org.flowable.cmmn.api.CmmnRuntimeService;
import org.flowable.cmmn.api.repository.CaseDefinition;
import org.flowable.cmmn.api.repository.CmmnDeployment;
import org.flowable.engine.RepositoryService;
import org.flowable.engine.RuntimeService;
import org.flowable.engine.repository.Deployment;
import org.flowable.engine.repository.ProcessDefinition;
import org.springframework.stereotype.Service;
import com.example.spike.web.api.HeaderAccessService;

/**
 * Hub deployments/definitions: tenant-scoped deployment list with the
 * definitions (key + version) each deployment carries, model resource
 * (XML) viewing, and guarded delete. Delete without cascade is
 * blocked (409) while instances of its definitions are running;
 * cascade delete needs the explicit flag and is audited either way.
 * Process definitions can be suspended/activated; case definitions
 * have no such engine switch.
 */
@Service
public class HubDeploymentService {

    private final HubSupport support;
    private final RepositoryService repositoryService;
    private final RuntimeService runtimeService;
    private final CmmnRepositoryService cmmnRepositoryService;
    private final CmmnRuntimeService cmmnRuntimeService;

    public HubDeploymentService(HubSupport support,
                                RepositoryService repositoryService,
                                RuntimeService runtimeService,
                                CmmnRepositoryService cmmnRepositoryService,
                                CmmnRuntimeService cmmnRuntimeService) {
        this.support = support;
        this.repositoryService = repositoryService;
        this.runtimeService = runtimeService;
        this.cmmnRepositoryService = cmmnRepositoryService;
        this.cmmnRuntimeService = cmmnRuntimeService;
    }

    /**
     * Deployment list with tenant/engine/definitionKey pushed to
     * the engine and {@code count()} totals — no scan cap
     * (hub-inspect-2 §3.3). {@code q} is narrowed to name/key/id
     * substring [own-decision; it no longer matches definition
     * text — use {@code definitionKey} exact for that] and is
     * post-filtered, so its total is flagged
     * {@code totalIsLowerBound} unless every source fitted in
     * the merge window. Definition rows are only built for the
     * returned page, not the whole window.
     */
    public Map<String, Object> list(HeaderAccessService.Identity identity,
                                    String engine, String query,
                                    int page, int perPage) {
        return list(identity, engine, query, null, page, perPage);
    }

    public Map<String, Object> list(HeaderAccessService.Identity identity,
                                    String engine, String query,
                                    String definitionKey,
                                    int page, int perPage) {
        String tenant = support.tenant(identity);
        String kind = blank(engine);
        if (kind != null && !HubConstants.ENGINES.contains(kind)) {
            throw HubException.invalid("Unknown engine: " + engine);
        }
        HubSupport.PageWindow window = support.window(page, perPage);
        String key = definitionKey == null
                || definitionKey.isBlank() ? null
                : definitionKey.trim();
        List<Source> sources = new ArrayList<>();
        if (kind == null || HubConstants.ENGINE_BPMN.equals(kind)) {
            sources.add(bpmnSource(tenant, key, window));
        }
        if (kind == null || HubConstants.ENGINE_CMMN.equals(kind)) {
            sources.add(cmmnSource(tenant, key, window));
        }
        List<Map<String, Object>> rows = new ArrayList<>();
        for (Source source : sources) {
            rows.addAll(source.rows());
        }
        int fetched = rows.size();
        String effectiveTenant = support.isDefaultTenant(tenant)
                ? HubConstants.DEFAULT_TENANT : tenant;
        rows.removeIf(row -> !effectiveTenant.equals(
                row.get("tenantId")));
        rows.removeIf(row -> !support.matchesQuery(query,
                str(row.get("name")), str(row.get("key")),
                str(row.get("id"))));
        rows.sort(Comparator.comparing(
                (Map<String, Object> row) -> parseIso(str(
                        row.get("deploymentTime"))),
                Comparator.nullsLast(Comparator.reverseOrder()))
                .thenComparing(row -> str(row.get("id")),
                        Comparator.nullsLast(
                                Comparator.reverseOrder())));
        boolean hasQuery = query != null && !query.isBlank();
        boolean exact = !hasQuery && rows.size() == fetched;
        boolean allFetched = sources.stream()
                .allMatch(source -> source.count() <= window.window());
        long total;
        boolean lowerBound;
        if (exact) {
            total = sources.stream().mapToLong(Source::count).sum();
            lowerBound = false;
        } else if (allFetched) {
            total = rows.size();
            lowerBound = false;
        } else {
            total = rows.size();
            lowerBound = true;
        }
        Map<String, Object> body = support.mergedPage(rows, total,
                window, lowerBound);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> items =
                (List<Map<String, Object>>) body.get("items");
        List<Map<String, Object>> enriched = new ArrayList<>();
        for (Map<String, Object> row : items) {
            Map<String, Object> copy = new LinkedHashMap<>(row);
            copy.put("definitions", HubConstants.ENGINE_BPMN.equals(
                    row.get("engine"))
                    ? bpmnDefinitions(str(row.get("id")))
                    : cmmnDefinitions(str(row.get("id"))));
            // Label falls back to the first definition name, as
            // before, when the deployment itself is unnamed.
            if (copy.get("name") == null) {
                @SuppressWarnings("unchecked")
                List<Map<String, Object>> definitions =
                        (List<Map<String, Object>>) copy
                                .get("definitions");
                if (!definitions.isEmpty()) {
                    copy.put("name", definitions.get(0).get("name"));
                }
            }
            enriched.add(copy);
        }
        body.put("items", enriched);
        return body;
    }

    private record Source(List<Map<String, Object>> rows,
                          long count) {
    }

    private Source bpmnSource(String tenant, String definitionKey,
                              HubSupport.PageWindow window) {
        var query = repositoryService.createDeploymentQuery();
        if (support.isDefaultTenant(tenant)) {
            query.deploymentWithoutTenantId();
        } else {
            query.deploymentTenantId(tenant);
        }
        if (definitionKey != null) {
            query.processDefinitionKey(definitionKey);
        }
        long count = query.count();
        List<Map<String, Object>> rows = query
                .orderByDeploymentTime().desc().orderByDeploymentId()
                .desc().listPage(0, window.window()).stream()
                .map(deployment -> deploymentRow(
                        HubConstants.ENGINE_BPMN, deployment.getId(),
                        deployment.getName(), deployment.getKey(),
                        deployment.getCategory(),
                        deployment.getTenantId(),
                        support.iso(deployment.getDeploymentTime()),
                        null))
                .toList();
        return new Source(rows, count);
    }

    private Source cmmnSource(String tenant, String definitionKey,
                              HubSupport.PageWindow window) {
        var query = cmmnRepositoryService.createDeploymentQuery();
        if (support.isDefaultTenant(tenant)) {
            query.deploymentWithoutTenantId();
        } else {
            query.deploymentTenantId(tenant);
        }
        if (definitionKey != null) {
            // No definitionKey predicate on the CMMN deployment
            // query: resolve the key's deployment ids in this
            // tenant first, then filter by id set.
            var definitionQuery = cmmnRepositoryService
                    .createCaseDefinitionQuery()
                    .caseDefinitionKey(definitionKey);
            if (support.isDefaultTenant(tenant)) {
                definitionQuery.caseDefinitionWithoutTenantId();
            } else {
                definitionQuery.caseDefinitionTenantId(tenant);
            }
            List<String> deploymentIds = definitionQuery.list()
                    .stream().map(CaseDefinition::getDeploymentId)
                    .distinct().toList();
            if (deploymentIds.isEmpty()) {
                return new Source(List.of(), 0);
            }
            query.deploymentIds(deploymentIds);
        }
        long count = query.count();
        List<Map<String, Object>> rows = query
                .orderByDeploymentTime().desc().orderByDeploymentId()
                .desc().listPage(0, window.window()).stream()
                .map(deployment -> deploymentRow(
                        HubConstants.ENGINE_CMMN, deployment.getId(),
                        deployment.getName(), deployment.getKey(),
                        deployment.getCategory(),
                        deployment.getTenantId(),
                        support.iso(deployment.getDeploymentTime()),
                        null))
                .toList();
        return new Source(rows, count);
    }

    public Map<String, Object> detail(HeaderAccessService.Identity identity,
                                      String engine, String id) {
        String tenant = support.tenant(identity);
        String kind = requireEngine(engine);
        Map<String, Object> row = HubConstants.ENGINE_BPMN.equals(kind)
                ? bpmnDeployment(tenant, id) : cmmnDeployment(tenant, id);
        if (row == null) {
            throw HubException.notFound("Deployment");
        }
        Map<String, Object> body = new LinkedHashMap<>(row);
        body.put("resources", resourceNames(kind, id));
        body.put("runningInstances", runningInstances(kind, id));
        return body;
    }

    /** Model resource text (XML) of one deployment resource. */
    public Map<String, Object> resource(HeaderAccessService.Identity identity,
                                        String engine, String id,
                                        String name) {
        String tenant = support.tenant(identity);
        String kind = requireEngine(engine);
        // Tenant check first: another tenant's deployment is 404 even
        // when the resource name is guessed correctly.
        detail(identity, kind, id);
        List<String> names = resourceNames(kind, id);
        String resourceName = name == null || name.isBlank()
                ? names.stream()
                        .filter(n -> n.endsWith(".xml") || n.endsWith(".cmmn")
                                || n.endsWith(".bpmn") || n.endsWith(".dmn"))
                        .findFirst().orElse(names.isEmpty() ? null : names.get(0))
                : name;
        if (resourceName == null || !names.contains(resourceName)) {
            throw HubException.notFound("Deployment resource");
        }
        try (InputStream in = HubConstants.ENGINE_BPMN.equals(kind)
                ? repositoryService.getResourceAsStream(id, resourceName)
                : cmmnRepositoryService.getResourceAsStream(id, resourceName)) {
            if (in == null) {
                throw HubException.notFound("Deployment resource");
            }
            String text = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            return support.map("deploymentId", id, "engine", kind,
                    "name", resourceName, "content", text);
        } catch (HubException e) {
            throw e;
        } catch (Exception e) {
            throw HubException.invalid(
                    "Resource cannot be read: " + e.getMessage());
        }
    }

    public Map<String, Object> delete(HeaderAccessService.Identity identity,
                                      String engine, String id,
                                      boolean cascade, String reason) {
        String tenant = support.tenant(identity);
        String kind = requireEngine(engine);
        String detail = "engine=" + kind + " cascade=" + cascade
                + (reason == null || reason.isBlank() ? ""
                        : " reason=" + reason.trim());
        return support.audited(identity, "deployment.delete",
                HubConstants.RES_DEPLOYMENT, id, detail, () -> {
            Map<String, Object> row = HubConstants.ENGINE_BPMN.equals(kind)
                    ? bpmnDeployment(tenant, id)
                    : cmmnDeployment(tenant, id);
            if (row == null) {
                throw HubException.notFound("Deployment");
            }
            long running = runningInstances(kind, id);
            if (running > 0 && !cascade) {
                throw HubException.conflict("Deployment has " + running
                        + " running instance(s); cascade is required");
            }
            if (HubConstants.ENGINE_BPMN.equals(kind)) {
                repositoryService.deleteDeployment(id, cascade);
            } else {
                cmmnRepositoryService.deleteDeployment(id, cascade);
            }
            return support.map("id", id, "engine", kind,
                    "deleted", true, "cascade", cascade,
                    "runningInstances", running);
        });
    }

    /** Suspend/activate one process definition version. */
    public Map<String, Object> definitionAction(
            HeaderAccessService.Identity identity, String definitionId,
            String action) {
        String tenant = support.tenant(identity);
        String verb = blank(action);
        if (!HubConstants.ACTION_SUSPEND.equals(verb)
                && !HubConstants.ACTION_ACTIVATE.equals(verb)) {
            throw HubException.invalid(
                    "Definition action must be suspend or activate");
        }
        return support.audited(identity, "definition." + verb,
                HubConstants.RES_DEFINITION, definitionId, null, () -> {
            ProcessDefinition definition = repositoryService
                    .createProcessDefinitionQuery()
                    .processDefinitionId(definitionId).singleResult();
            if (definition == null || !support.matchesTenant(tenant,
                    definition.getTenantId())) {
                throw HubException.notFound("Process definition");
            }
            // Repeat suspend/activate is a clear 409 like the
            // instance verbs, not a generic engine 400
            // (scout-hub P0-4d).
            if (HubConstants.ACTION_SUSPEND.equals(verb)) {
                if (definition.isSuspended()) {
                    throw HubException.conflict(
                            "Process definition is already suspended");
                }
                repositoryService.suspendProcessDefinitionById(definitionId);
            } else {
                if (!definition.isSuspended()) {
                    throw HubException.conflict(
                            "Process definition is not suspended");
                }
                repositoryService.activateProcessDefinitionById(definitionId);
            }
            return support.map("id", definitionId,
                    "key", definition.getKey(),
                    "version", definition.getVersion(),
                    "suspended", HubConstants.ACTION_SUSPEND.equals(verb));
        });
    }

    public long count(String tenant) {
        return countScanned(tenant).count();
    }

    /** Deployment count by engine {@code count()} per engine,
     * tenant predicate included; never truncated. The record
     * shape is kept for the overview caller. */
    public record DeploymentCount(long count, boolean truncated) {
    }

    public DeploymentCount countScanned(String tenant) {
        var bpmn = repositoryService.createDeploymentQuery();
        if (support.isDefaultTenant(tenant)) {
            bpmn.deploymentWithoutTenantId();
        } else {
            bpmn.deploymentTenantId(tenant);
        }
        var cmmn = cmmnRepositoryService.createDeploymentQuery();
        if (support.isDefaultTenant(tenant)) {
            cmmn.deploymentWithoutTenantId();
        } else {
            cmmn.deploymentTenantId(tenant);
        }
        return new DeploymentCount(bpmn.count() + cmmn.count(),
                false);
    }

    // --- rows ----------------------------------------------------------

    private Map<String, Object> bpmnDeployment(String tenant, String id) {
        Deployment deployment = repositoryService.createDeploymentQuery()
                .deploymentId(id).singleResult();
        return deployment != null && support.matchesTenant(tenant,
                deployment.getTenantId()) ? bpmnRow(deployment) : null;
    }

    private Map<String, Object> cmmnDeployment(String tenant, String id) {
        CmmnDeployment deployment = cmmnRepositoryService
                .createDeploymentQuery().deploymentId(id).singleResult();
        return deployment != null && support.matchesTenant(tenant,
                deployment.getTenantId()) ? cmmnRow(deployment) : null;
    }

    private List<Map<String, Object>> bpmnDefinitions(
            String deploymentId) {
        return repositoryService.createProcessDefinitionQuery()
                .deploymentId(deploymentId)
                .orderByProcessDefinitionKey().asc().list().stream()
                .map(definition -> support.map(
                        "id", definition.getId(),
                        "key", definition.getKey(),
                        "name", first(definition.getName(),
                                definition.getKey()),
                        "version", definition.getVersion(),
                        "resourceName", definition.getResourceName(),
                        "suspended", definition.isSuspended()))
                .toList();
    }

    private Map<String, Object> bpmnRow(Deployment deployment) {
        List<Map<String, Object>> definitions =
                bpmnDefinitions(deployment.getId());
        return deploymentRow(HubConstants.ENGINE_BPMN, deployment.getId(),
                deployment.getName(), deployment.getKey(),
                deployment.getCategory(), deployment.getTenantId(),
                support.iso(deployment.getDeploymentTime()), definitions);
    }

    private List<Map<String, Object>> cmmnDefinitions(
            String deploymentId) {
        return cmmnRepositoryService.createCaseDefinitionQuery()
                .deploymentId(deploymentId)
                .orderByCaseDefinitionKey().asc().list().stream()
                .map(definition -> support.map(
                        "id", definition.getId(),
                        "key", definition.getKey(),
                        "name", first(definition.getName(),
                                definition.getKey()),
                        "version", definition.getVersion(),
                        "resourceName", definition.getResourceName(),
                        "suspended", false))
                .toList();
    }

    private Map<String, Object> cmmnRow(CmmnDeployment deployment) {
        List<Map<String, Object>> definitions =
                cmmnDefinitions(deployment.getId());
        return deploymentRow(HubConstants.ENGINE_CMMN, deployment.getId(),
                deployment.getName(), deployment.getKey(),
                deployment.getCategory(), deployment.getTenantId(),
                support.iso(deployment.getDeploymentTime()), definitions);
    }

    private Map<String, Object> deploymentRow(
            String engine, String id, String name, String key,
            String category, String tenantId, String deploymentTime,
            List<Map<String, Object>> definitions) {
        String label = first(name, key,
                definitions == null || definitions.isEmpty() ? null
                        : str(definitions.get(0).get("name")));
        return support.map("id", id, "engine", engine, "name", label,
                "key", key, "category", category,
                "tenantId", support.effectiveTenant(tenantId),
                "deploymentTime", deploymentTime,
                "definitions", definitions);
    }

    private List<String> resourceNames(String engine, String id) {
        try {
            List<String> names = HubConstants.ENGINE_BPMN.equals(engine)
                    ? repositoryService.getDeploymentResourceNames(id)
                    : cmmnRepositoryService.getDeploymentResourceNames(id);
            return names == null ? List.of() : names;
        } catch (RuntimeException e) {
            return List.of();
        }
    }

    private long runningInstances(String engine, String deploymentId) {
        if (HubConstants.ENGINE_BPMN.equals(engine)) {
            long total = 0;
            for (ProcessDefinition definition : repositoryService
                    .createProcessDefinitionQuery()
                    .deploymentId(deploymentId).list()) {
                total += runtimeService.createProcessInstanceQuery()
                        .processDefinitionId(definition.getId()).count();
            }
            return total;
        }
        long total = 0;
        for (CaseDefinition definition : cmmnRepositoryService
                .createCaseDefinitionQuery().deploymentId(deploymentId)
                .list()) {
            total += cmmnRuntimeService.createCaseInstanceQuery()
                    .caseDefinitionId(definition.getId()).count();
        }
        return total;
    }

    private Instant parseIso(String value) {
        if (value == null) {
            return null;
        }
        try {
            return Instant.parse(value);
        } catch (RuntimeException e) {
            return null;
        }
    }

    private String requireEngine(String engine) {
        String kind = blank(engine);
        if (kind == null || !HubConstants.ENGINES.contains(kind)) {
            throw HubException.invalid("Unknown engine: " + engine);
        }
        return kind;
    }

    private String blank(String value) {
        return value == null || value.isBlank() ? null
                : value.trim().toLowerCase();
    }

    private String str(Object value) {
        return value == null ? null : String.valueOf(value);
    }

    private String first(String... values) {
        for (String value : values) {
            if (value != null && !value.isBlank()) {
                return value;
            }
        }
        return null;
    }
}
