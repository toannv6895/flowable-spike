package com.example.spike.search.http;

import com.example.spike.search.api.ApiPaths;

import java.util.Map;

import com.example.spike.search.application.ReportService;
import com.example.spike.search.application.WorkSearchService;
import com.example.spike.search.api.SearchConstants;
import com.example.spike.kernel.http.ApiHeaders;
import tools.jackson.databind.JsonNode;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import com.example.spike.web.api.HeaderAccessService;

/**
 * Reports library + execution over the search index. Reads need the
 * Work identity (access-forms, like Work). GET takes query params,
 * POST takes the same fields as a JSON body.
 */
@RestController
public class ReportController {

    private final ReportService reports;
    private final HeaderAccessService workAccess;

    public ReportController(ReportService reports,
                            HeaderAccessService workAccess) {
        this.reports = reports;
        this.workAccess = workAccess;
    }

    @GetMapping(ApiPaths.REPORTS)
    public Map<String, Object> list(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        workIdentity(user, tenant, groups);
        return reports.list();
    }

    @GetMapping(ApiPaths.REPORT)
    public Map<String, Object> executeGet(
            @PathVariable String key,
            @RequestParam(required = false) String from,
            @RequestParam(required = false) String to,
            @RequestParam(required = false) String groupBy,
            @RequestParam(required = false) String bucket,
            @RequestParam(required = false) String type,
            @RequestParam(required = false) String definitionKey,
            @RequestParam(required = false) String state,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String assignee,
            @RequestParam(required = false, defaultValue = "0") int page,
            @RequestParam(required = false,
                    defaultValue = "50") int perPage,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        var identity = workIdentity(user, tenant, groups);
        return reports.execute(identity.effectiveTenant(),
                identity.userId(), identity.groups(), key,
                new ReportService.ReportRequest(
                        WorkSearchService.parseBound(from, false),
                        WorkSearchService.parseBound(to, true), groupBy,
                        bucket, type, definitionKey, state, status,
                        assignee, page, perPage));
    }

    @PostMapping(ApiPaths.REPORT)
    public Map<String, Object> executePost(
            @PathVariable String key,
            @RequestBody(required = false) JsonNode body,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        var identity = workIdentity(user, tenant, groups);
        return reports.execute(identity.effectiveTenant(),
                identity.userId(), identity.groups(), key,
                new ReportService.ReportRequest(
                        WorkSearchService.parseBound(
                                text(body, "from"), false),
                        WorkSearchService.parseBound(text(body, "to"),
                                true),
                        text(body, "groupBy"), text(body, "bucket"),
                        text(body, "type"),
                        text(body, "definitionKey"),
                        text(body, "state"), text(body, "status"),
                        text(body, "assignee"),
                        intValue(body, "page", 0),
                        intValue(body, "perPage",
                                SearchConstants.DEFAULT_PAGE_SIZE)));
    }

    private HeaderAccessService.Identity workIdentity(String user,
                                                    String tenant,
                                                    String groups) {
        var identity = workAccess.identity(user, tenant, groups);
        workAccess.requireAccessForms(identity);
        return identity;
    }

    private String text(JsonNode body, String field) {
        JsonNode node = body == null ? null : body.get(field);
        return node != null && node.isString()
                && !node.asText().isBlank() ? node.asText() : null;
    }

    private int intValue(JsonNode body, String field, int fallback) {
        JsonNode node = body == null ? null : body.get(field);
        return node != null && node.isNumber() ? node.asInt() : fallback;
    }
}
