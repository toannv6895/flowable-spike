package com.example.spike.search.http;

import com.example.spike.search.api.ApiPaths;

import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

import com.example.spike.engineshared.api.EngineAccess;
import com.example.spike.search.application.SearchIndexingService;
import com.example.spike.search.application.VariableExtractorService;
import com.example.spike.search.application.WorkSearchService;
import com.example.spike.search.api.SearchConstants;
import com.example.spike.search.api.SearchException;
import com.example.spike.kernel.http.ApiHeaders;
import tools.jackson.databind.JsonNode;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import com.example.spike.web.api.HeaderAccessService;

/**
 * Global Work search + index administration. Search reads need the
 * Work identity (access-forms, like Work); rebuild and extractor
 * writes need the Design write gate (access-modeling-write/admin).
 */
@RestController
public class SearchController {

    private final WorkSearchService search;
    private final SearchIndexingService indexing;
    private final VariableExtractorService extractors;
    private final HeaderAccessService workAccess;
    private final EngineAccess designAccess;

    public SearchController(WorkSearchService search,
                            SearchIndexingService indexing,
                            VariableExtractorService extractors,
                            HeaderAccessService workAccess,
                            EngineAccess designAccess) {
        this.search = search;
        this.indexing = indexing;
        this.extractors = extractors;
        this.workAccess = workAccess;
        this.designAccess = designAccess;
    }

    @GetMapping(ApiPaths.WORK_SEARCH)
    public Map<String, Object> searchGet(
            @RequestParam(required = false) String q,
            @RequestParam(required = false) String type,
            @RequestParam(required = false) String definitionKey,
            @RequestParam(required = false) String state,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String assignee,
            @RequestParam(required = false) String from,
            @RequestParam(required = false) String to,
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
        return search.search(identity.effectiveTenant(),
                identity.userId(), identity.groups(),
                new WorkSearchService.SearchRequest(q,
                        WorkSearchService.parseTypes(type), definitionKey,
                        state, status, assignee,
                        WorkSearchService.parseBound(from, false),
                        WorkSearchService.parseBound(to, true), page,
                        perPage));
    }

    @PostMapping(ApiPaths.WORK_SEARCH)
    public Map<String, Object> searchPost(
            @RequestBody(required = false) JsonNode body,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        var identity = workIdentity(user, tenant, groups);
        Set<String> types = null;
        JsonNode typeNode = body == null ? null
                : body.has("types") ? body.get("types")
                : body.get("type");
        if (typeNode != null && typeNode.isArray()) {
            types = new LinkedHashSet<>();
            for (JsonNode node : typeNode) {
                types.add(node.asText().toLowerCase());
            }
        } else if (typeNode != null && typeNode.isString()) {
            types = WorkSearchService.parseTypes(typeNode.asText());
        }
        return search.search(identity.effectiveTenant(),
                identity.userId(), identity.groups(),
                new WorkSearchService.SearchRequest(
                        text(body, "q", "text"), types,
                        text(body, "definitionKey"), text(body, "state"),
                        text(body, "status"), text(body, "assignee"),
                        WorkSearchService.parseBound(
                                text(body, "from"), false),
                        WorkSearchService.parseBound(text(body, "to"),
                                true),
                        intValue(body, "page", 0),
                        intValue(body, "perPage",
                                SearchConstants.DEFAULT_PAGE_SIZE)));
    }

    @GetMapping(ApiPaths.INDEX_STATUS)
    public Map<String, Object> status(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        var identity = workIdentity(user, tenant, groups);
        return indexing.status(identity.effectiveTenant());
    }

    @PostMapping(ApiPaths.INDEX_REBUILD)
    public Map<String, Object> rebuild(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        return requireNotConflict(
                indexing.rebuild(designWrite(user, tenant, groups)));
    }

    @PostMapping(ApiPaths.INDEX_PURGE)
    public Map<String, Object> purge(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        return requireNotConflict(
                indexing.purge(designWrite(user, tenant, groups)));
    }

    @GetMapping(ApiPaths.INDEX_REBUILD_JOB)
    public Map<String, Object> rebuildJob(
            @PathVariable String jobId,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        var identity = workIdentity(user, tenant, groups);
        return indexing.job(identity.effectiveTenant(), jobId);
    }

    @GetMapping(ApiPaths.EXTRACTORS)
    public Map<String, Object> listExtractors(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        var identity = designAccess.identity(user, tenant, groups);
        designAccess.requireRead(identity);
        return Map.of("items",
                extractors.list(identity.effectiveTenant()));
    }

    @PutMapping(ApiPaths.EXTRACTOR)
    public Map<String, Object> upsertExtractor(
            @PathVariable String type,
            @PathVariable String definitionKey,
            @RequestBody(required = false) JsonNode body,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        String tenantId = designWrite(user, tenant, groups);
        // Narrowing already scrubbed the serving index inside the
        // extractor transaction; the scoped reindex applies any
        // widening before the response (or defers behind a running
        // rebuild, reported as reindex.status=queued).
        Map<String, Object> view = extractors.upsert(tenantId, type,
                definitionKey, body);
        view.put("reindex", indexing.reindexExtractorScope(tenantId,
                type, definitionKey));
        return view;
    }

    @DeleteMapping(ApiPaths.EXTRACTOR)
    public ResponseEntity<Void> deleteExtractor(
            @PathVariable String type,
            @PathVariable String definitionKey,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        String tenantId = designWrite(user, tenant, groups);
        extractors.delete(tenantId, type, definitionKey);
        // Scrub already removed every extracted variable; reindex
        // restores parent-extractor variables for inheriting tasks
        // (task extractor deleted) and document-name search text.
        indexing.reindexExtractorScope(tenantId, type, definitionKey);
        return ResponseEntity.noContent().build();
    }

    private Map<String, Object> requireNotConflict(
            Map<String, Object> job) {
        if (SearchConstants.JOB_CONFLICT.equals(job.get("status"))) {
            throw SearchException.rebuildInProgress(
                    String.valueOf(job.get("error")));
        }
        return job;
    }

    private HeaderAccessService.Identity workIdentity(String user,
                                                    String tenant,
                                                    String groups) {
        var identity = workAccess.identity(user, tenant, groups);
        workAccess.requireAccessForms(identity);
        return identity;
    }

    private String designWrite(String user, String tenant,
                               String groups) {
        var identity = designAccess.identity(user, tenant, groups);
        designAccess.requireWrite(identity);
        return identity.effectiveTenant();
    }

    private String text(JsonNode body, String... fields) {
        if (body == null) {
            return null;
        }
        for (String field : fields) {
            JsonNode node = body.get(field);
            if (node != null && node.isString()
                    && !node.asText().isBlank()) {
                return node.asText();
            }
        }
        return null;
    }

    private int intValue(JsonNode body, String field, int fallback) {
        JsonNode node = body == null ? null : body.get(field);
        return node != null && node.isNumber() ? node.asInt() : fallback;
    }
}
