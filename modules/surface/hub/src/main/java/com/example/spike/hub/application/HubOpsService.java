package com.example.spike.hub.application;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.example.spike.hub.api.HubException;
import com.example.spike.hub.domain.HubConstants;
import com.example.spike.web.api.HeaderAccessService;
import org.flowable.engine.ManagementService;
import org.flowable.job.api.Job;
import org.springframework.core.env.Environment;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/**
 * Incidents / Batches / System Info / global search
 * [docs areas; own-decision shapes]. Incidents are an honest
 * projection over real dead-letter + failed executable jobs —
 * there is no separate incident producer, and deleting the
 * dead-letter job removes the incident. System info never
 * carries env, secrets, connection strings or host names.
 * Search only returns sections the caller may read; a section
 * without permission is omitted entirely, counts included.
 */
@Service
public class HubOpsService {

    private static final Instant STARTED_AT = Instant.now();
    private static final int SEARCH_SECTION_LIMIT = 20;

    private final HubSupport support;
    private final ManagementService management;
    private final HubInstanceService instances;
    private final HubJobService jobs;
    private final HubDeploymentService deployments;
    private final HubIndexService indexes;
    private final HubPanelService panels;
    private final HubTenantVariableService tenantVariables;
    private final JdbcTemplate jdbc;
    private final Environment environment;

    public HubOpsService(HubSupport support,
                         ManagementService management,
                         HubInstanceService instances,
                         HubJobService jobs,
                         HubDeploymentService deployments,
                         HubIndexService indexes,
                         HubPanelService panels,
                         HubTenantVariableService tenantVariables,
                         JdbcTemplate jdbc,
                         Environment environment) {
        this.support = support;
        this.management = management;
        this.instances = instances;
        this.jobs = jobs;
        this.deployments = deployments;
        this.indexes = indexes;
        this.panels = panels;
        this.tenantVariables = tenantVariables;
        this.jdbc = jdbc;
        this.environment = environment;
    }

    // --- incidents ------------------------------------------------

    public Map<String, Object> incidents(
            HeaderAccessService.Identity identity, String query,
            Integer page, Integer perPage) {
        String tenant = support.tenant(identity);
        HubPaging.Window window = HubPaging.window(page, perPage);
        List<Map<String, Object>> all = incidentRows(tenant, query,
                window.offset() + window.size());
        long total = incidentCount(tenant);
        boolean lowerBound = HubPanelJdbc.hasQuery(query);
        if (lowerBound) {
            total = all.size();
        }
        int from = Math.min(window.offset(), all.size());
        int to = Math.min(from + window.size(), all.size());
        Map<String, Object> body = HubPaging.body(
                new ArrayList<>(all.subList(from, to)), total, window,
                lowerBound);
        body.put("projection", true);
        body.put("sourceAvailable", true);
        return body;
    }

    private long incidentCount(String tenant) {
        var dead = management.createDeadLetterJobQuery();
        var failed = management.createJobQuery().withException();
        if (support.isDefaultTenant(tenant)) {
            dead.jobWithoutTenantId();
            failed.jobWithoutTenantId();
        } else {
            dead.jobTenantId(tenant);
            failed.jobTenantId(tenant);
        }
        return dead.count() + failed.count();
    }

    private List<Map<String, Object>> incidentRows(String tenant,
                                                   String query,
                                                   int fetch) {
        List<Map<String, Object>> rows = new ArrayList<>();
        var dead = management.createDeadLetterJobQuery();
        var failed = management.createJobQuery().withException();
        if (support.isDefaultTenant(tenant)) {
            dead.jobWithoutTenantId();
            failed.jobWithoutTenantId();
        } else {
            dead.jobTenantId(tenant);
            failed.jobTenantId(tenant);
        }
        dead.orderByJobCreateTime().desc().listPage(0, fetch)
                .forEach(job -> rows.add(incidentRow(job,
                        "dead-letter")));
        failed.orderByJobCreateTime().desc().listPage(0, fetch)
                .forEach(job -> rows.add(incidentRow(job,
                        "failed-job")));
        rows.sort(Comparator.comparing(
                (Map<String, Object> r) ->
                        String.valueOf(r.get("createdAt")),
                Comparator.reverseOrder()));
        if (HubPanelJdbc.hasQuery(query)) {
            String needle = query.trim().toLowerCase();
            rows.removeIf(r -> !String.valueOf(r).toLowerCase()
                    .contains(needle));
        }
        return rows;
    }

    private Map<String, Object> incidentRow(Job job, String source) {
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("source", source);
        detail.put("engine",
                HubConstants.ENGINE_CMMN.equalsIgnoreCase(
                        job.getScopeType() == null ? ""
                                : job.getScopeType())
                        ? HubConstants.ENGINE_CMMN
                        : HubConstants.ENGINE_BPMN);
        detail.put("jobId", job.getId());
        detail.put("elementId", job.getElementId());
        detail.put("processInstanceId", job.getProcessInstanceId());
        detail.put("scopeId", job.getScopeId());
        detail.put("scopeType", job.getScopeType());
        detail.put("retries", job.getRetries());
        detail.put("exceptionMessage", HubPanelJdbc.truncate(
                job.getExceptionMessage(), 500));
        String name = job.getElementName() != null
                ? job.getElementName()
                : job.getElementId() != null ? job.getElementId()
                        : job.getJobHandlerType();
        Map<String, Object> item = HubPanelJdbc.item(job.getId(),
                name, source,
                job.getCreateTime() == null ? null
                        : job.getCreateTime().toInstant(),
                detail);
        item.put("source", source);
        return item;
    }

    // --- batches --------------------------------------------------

    public Map<String, Object> batches(
            HeaderAccessService.Identity identity, String query,
            Integer page, Integer perPage) {
        String tenant = support.tenant(identity);
        HubPaging.Window window = HubPaging.window(page, perPage);
        // Real engine batches (ACT_RU_BATCH); the batch API type
        // has no import-artifact row, so this stays a tenant-bound
        // JDBC projection like the panel sources. No batch running
        // means an empty list, never a fabricated one.
        String where = support.isDefaultTenant(tenant)
                ? "(tenant_id_ is null or tenant_id_ = '')"
                : "tenant_id_ = ?";
        List<Object> args = new ArrayList<>();
        if (!support.isDefaultTenant(tenant)) {
            args.add(tenant);
        }
        if (HubPanelJdbc.hasQuery(query)) {
            where += " and (lower(coalesce(type_,''))"
                    + " like ? escape '\\'"
                    + " or lower(coalesce(status_,''))"
                    + " like ? escape '\\')";
            String like = HubPanelJdbc.like(query);
            args.addAll(List.of(like, like));
        }
        HubPanelSource.Page result = HubPanelJdbc.page(jdbc,
                "act_ru_batch",
                "id_, type_, create_time_, complete_time_, status_",
                where, args, "create_time_ desc, id_ desc", window,
                rs -> {
                    Map<String, Object> detail = new LinkedHashMap<>();
                    detail.put("batchType", rs.getString("type_"));
                    detail.put("completeTime", HubPanelJdbc
                            .instant(rs, "complete_time_") == null
                            ? null
                            : HubPanelJdbc.instant(rs, "complete_time_")
                                    .toString());
                    return HubPanelJdbc.item(rs.getString("id_"),
                            rs.getString("type_"),
                            rs.getString("status_"),
                            HubPanelJdbc.instant(rs, "create_time_"),
                            detail);
                });
        Map<String, Object> body = HubPaging.body(result.items(),
                result.total(), window, result.totalIsLowerBound());
        body.put("sourceAvailable", result.sourceAvailable());
        return body;
    }

    // --- system info / health ------------------------------------

    public Map<String, Object> systemInfo(
            HeaderAccessService.Identity identity) {
        String tenant = support.tenant(identity);
        Map<String, Object> counts = new LinkedHashMap<>();
        counts.put("instances", instances.counts(tenant));
        Map<String, Object> jobCounts = jobs.counts(tenant);
        counts.put("jobs", jobCounts);
        counts.put("deadLetter",
                jobCounts.get(HubConstants.JOB_DEADLETTER));
        var deploymentCount = deployments.countScanned(tenant);
        counts.put("deployments", deploymentCount.count());
        counts.put("deploymentsTruncated",
                deploymentCount.truncated());

        Map<String, Object> health = new LinkedHashMap<>();
        health.put("db", dbUp() ? "up" : "down");
        health.put("engine", engineUp() ? "up" : "down");
        Map<String, Object> index = indexes.status(identity);
        health.put("index", index.getOrDefault("status", "unknown"));
        String overall = "up".equals(health.get("db"))
                && "up".equals(health.get("engine"))
                ? "up" : "degraded";

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("version", environment.getProperty(
                "spike.version", "0.1.0-SNAPSHOT"));
        body.put("startedAt", STARTED_AT.toString());
        body.put("tenantId", tenant);
        body.put("counts", counts);
        body.put("health", health);
        body.put("status", overall);
        body.put("index", index);
        return body;
    }

    private boolean dbUp() {
        try {
            Integer one = jdbc.queryForObject("select 1",
                    Integer.class);
            return one != null && one == 1;
        } catch (DataAccessException e) {
            return false;
        }
    }

    private boolean engineUp() {
        try {
            management.createJobQuery().count();
            return true;
        } catch (RuntimeException e) {
            return false;
        }
    }

    // --- global search -------------------------------------------

    public Map<String, Object> search(
            HeaderAccessService.Identity identity, String query,
            Integer limit) {
        if (query == null || query.isBlank()) {
            throw HubException.invalid("q is required");
        }
        int size = limit == null ? SEARCH_SECTION_LIMIT
                : Math.max(1, Math.min(limit, SEARCH_SECTION_LIMIT));
        String tenant = support.tenant(identity);
        List<Map<String, Object>> sections = new ArrayList<>();
        if (HubAccessControl.canRead(identity.groups(),
                HubAccessControl.PERM_TENANT_VARIABLE_READ)) {
            Map<String, Object> section = new LinkedHashMap<>();
            section.put("section", "tenant-variables");
            section.put("total",
                    tenantVariables.searchCount(tenant, query));
            section.put("items", tenantVariables.searchKeys(tenant,
                    query, size));
            sections.add(section);
        }
        for (String panel : List.of(HubConstants.PANEL_DECISIONS,
                HubConstants.PANEL_MASTER_DATA,
                HubConstants.PANEL_FORM_INSTANCES,
                HubConstants.PANEL_SLA_AUDIT)) {
            if (HubAccessControl.canRead(identity.groups(),
                    HubAccessControl.panelRead(panel))) {
                Map<String, Object> section = panels.searchSection(
                        tenant, panel, query, size);
                if (section != null) {
                    sections.add(section);
                }
            }
        }
        if (HubAccessControl.canRead(identity.groups(),
                HubAccessControl.PERM_INCIDENT_READ)) {
            List<Map<String, Object>> rows =
                    incidentRows(tenant, query, size);
            Map<String, Object> section = new LinkedHashMap<>();
            section.put("section", "incidents");
            section.put("total", (long) rows.size());
            section.put("items", rows.stream().limit(size).toList());
            sections.add(section);
        }
        long total = sections.stream()
                .mapToLong(s -> ((Number) s.get("total")).longValue())
                .sum();
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("q", query);
        body.put("sections", sections);
        body.put("total", total);
        return body;
    }
}
