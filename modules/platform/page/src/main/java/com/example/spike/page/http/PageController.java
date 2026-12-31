package com.example.spike.page.http;

import java.util.List;
import java.util.Map;

import com.example.spike.audit.api.AuditDefaults;
import com.example.spike.audit.api.AuditTrail;
import com.example.spike.page.api.PageAccessPort;
import com.example.spike.page.api.PageQueryParams;
import com.example.spike.page.api.ApiPaths;
import com.example.spike.web.api.HeaderAccessService;
import com.example.spike.page.application.PageDataService;
import com.example.spike.page.application.PageDefinitionService;
import com.example.spike.form.application.GroupAccess;
import com.example.spike.page.domain.ErrorCodes;
import com.example.spike.page.domain.PageDataQuery;
import com.example.spike.page.domain.PageDefaults;
import com.example.spike.page.api.PageException;
import com.example.spike.page.domain.PageFields;
import com.example.spike.page.api.ValidationProblem;
import com.example.spike.kernel.paging.DefinitionListPaging;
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
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Page definition + data API (contract with the frontend):
 * list/deploy/get/put/delete/versions/validate mirroring /api/forms, plus
 * GET /api/pages/{key}/data[?componentId=...&amp;page=&amp;perPage=&amp;
 * orderBy=&amp;orderDir=&amp;keyword=&amp;sorts=field:asc,field2:desc]
 * -&gt; {items:[rows], total} resolving
 * the datatable datasource (masterData / serviceRegistry / slaDefinitions /
 * static) and applying the amis CRUD keyword filter, sort (multi-sort
 * {@code sorts} wins over orderBy) and pagination
 * (total after filtering, before pagination), plus
 * GET /api/pages/{key}/data/export.csv[?componentId=&amp;keyword=&amp;sorts=]
 * returning every filtered row (cap 10000) as a text/csv attachment.
 * Identity headers stand in for
 * OIDC; permission is access-forms (pages reuse the forms permission for
 * now), empty identity is system, other tenants see 404.
 */
@RestController
@RequestMapping(ApiPaths.BASE)
public class PageController {

    private final PageDefinitionService definitionService;
    private final PageDataService dataService;
    private final HeaderAccessService accessControl;
    private final PageAccessPort workspaceApps;
    private final org.springframework.beans.factory.ObjectProvider<AuditTrail> audit;

    public PageController(PageDefinitionService definitionService, PageDataService dataService,
                          HeaderAccessService accessControl, PageAccessPort workspaceApps,
                          org.springframework.beans.factory.ObjectProvider<AuditTrail> audit) {
        this.definitionService = definitionService;
        this.dataService = dataService;
        this.accessControl = accessControl;
        this.workspaceApps = workspaceApps;
        this.audit = audit;
    }

    /**
     * Light summaries with paging/search (GF-3):
     * {@code GET /api/pages?page=&size=&search=} (start/q aliases)
     * -&gt; {items:[{key,name,version,tenantId,deployedAt}], total,
     * page, size, start}; total also rides in X-Total-Count like the
     * modeling definition list. Invalid/conflicting paging is 400.
     */
    @GetMapping
    public ResponseEntity<Map<String, Object>> listPages(
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size,
            @RequestParam(required = false) Integer start,
            @RequestParam(required = false) String search,
            @RequestParam(required = false) String q,
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        var identity = requireAccess(user, tenant, groups);
        DefinitionListPaging.Query query;
        try {
            query = DefinitionListPaging.resolve(page, size, start,
                    search, q);
        } catch (IllegalArgumentException e) {
            throw new PageException(ErrorCodes.LIST_QUERY_INVALID, 400,
                    e.getMessage());
        }
        Map<String, Object> body = DefinitionListPaging.page(
                definitionService.listSummaries(
                                identity.effectiveTenant()).stream()
                        .filter(summary -> GroupAccess.definitionAllows(
                                summary, identity.groups(), false))
                        .toList(),
                query);
        return ResponseEntity.ok()
                .header(DefinitionListPaging.HEADER_TOTAL,
                        String.valueOf(body.get(
                                DefinitionListPaging.FIELD_TOTAL)))
                .header(DefinitionListPaging.HEADER_PAGE,
                        String.valueOf(query.page()))
                .header(DefinitionListPaging.HEADER_SIZE,
                        String.valueOf(query.size()))
                .body(body);
    }

    @PostMapping
    public JsonNode deployPage(
            @RequestParam(required = false) Boolean draft,
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups,
            @RequestBody(required = false) JsonNode content) {
        var identity = requireAccess(user, tenant, groups);
        String contentKey = content == null ? null
                : content.path("key").asString(null);
        if (contentKey != null && !contentKey.isBlank()) {
            requireExistingAccess(identity, contentKey);
        }
        // Gate B: ?draft=true / status DRAFT saves a draft; else deploy.
        return definitionService.save(identity.effectiveTenant(), content,
                identity.userId(), Boolean.TRUE.equals(draft));
    }

    @GetMapping(ApiPaths.PAGE)
    public JsonNode getPage(@PathVariable String key,
                            @RequestParam(required = false) Integer version,
                            @RequestParam(required = false) Boolean draft,
                            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
                            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
                            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        var identity = requireAccess(user, tenant, groups);
        // Gate B: ?draft=true is the designer/preview read.
        JsonNode definition = definitionService.getForDesigner(
                identity.effectiveTenant(), key, version,
                Boolean.TRUE.equals(draft));
        requireDefinitionAccess(identity, definition);
        return definition;
    }

    @PutMapping(ApiPaths.PAGE)
    public JsonNode updatePage(@PathVariable String key,
                               @RequestParam(required = false) Boolean draft,
                               @RequestHeader(value = ApiHeaders.USER, required = false) String user,
                               @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
                               @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups,
                               @RequestBody(required = false) JsonNode content) {
        var identity = requireAccess(user, tenant, groups);
        requireExistingAccess(identity, key);
        // Gate B: ?draft=true / status DRAFT saves a draft; else deploy.
        return definitionService.saveForKey(identity.effectiveTenant(), key,
                content, identity.userId(), Boolean.TRUE.equals(draft));
    }

    /** Gate B publish: body publishes that content, empty promotes draft. */
    @PostMapping(ApiPaths.PAGE_PUBLISH)
    public JsonNode publishPage(@PathVariable String key,
                                @RequestHeader(value = ApiHeaders.USER, required = false) String user,
                                @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
                                @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups,
                                @RequestBody(required = false) JsonNode content) {
        var identity = requireAccess(user, tenant, groups);
        requireExistingAccess(identity, key);
        return definitionService.publish(identity.effectiveTenant(), key,
                content, identity.userId());
    }

    // Pre-gate-B signatures kept for direct (non-HTTP) callers/tests.
    public JsonNode deployPage(String user, String tenant, String groups,
                               JsonNode content) {
        return deployPage(null, user, tenant, groups, content);
    }

    public JsonNode getPage(String key, Integer version, String user,
                            String tenant, String groups) {
        return getPage(key, version, null, user, tenant, groups);
    }

    public JsonNode updatePage(String key, String user, String tenant,
                               String groups, JsonNode content) {
        return updatePage(key, null, user, tenant, groups, content);
    }

    @DeleteMapping(ApiPaths.PAGE)
    public ResponseEntity<Void> deletePage(
            @PathVariable String key,
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        var identity = requireAccess(user, tenant, groups);
        requireDefinitionAccess(identity, definitionService
                .getDraftOrPublished(identity.effectiveTenant(), key));
        definitionService.delete(identity.effectiveTenant(), key, identity.userId());
        return ResponseEntity.noContent().build();
    }

    @GetMapping(ApiPaths.PAGE_VERSIONS)
    public List<JsonNode> pageVersions(
            @PathVariable String key,
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        var identity = requireAccess(user, tenant, groups);
        List<JsonNode> versions = definitionService.versions(
                identity.effectiveTenant(), key);
        if (!versions.isEmpty()) {
            requireDefinitionAccess(identity, versions.get(0));
        }
        return versions;
    }

    @PostMapping(ApiPaths.PAGE_VALIDATE)
    public Map<String, Object> validatePage(
            @PathVariable String key,
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups,
            @RequestBody(required = false) JsonNode content) {
        requireAccess(user, tenant, groups);
        List<ValidationProblem> problems = definitionService.validate(content);
        return Map.of(PageFields.VALIDATION_STATUS,
                problems.isEmpty() ? PageDefaults.VALIDATION_STATUS_VALID
                        : PageDefaults.VALIDATION_STATUS_ERROR,
                PageFields.VALIDATIONS, problems);
    }

    @GetMapping(ApiPaths.PAGE_DATA)
    public Map<String, Object> pageData(
            @PathVariable String key,
            @RequestParam(value = PageQueryParams.COMPONENT_ID, required = false)
            String componentId,
            @RequestParam(value = PageQueryParams.PAGE, required = false) String page,
            @RequestParam(value = PageQueryParams.PER_PAGE, required = false) String perPage,
            @RequestParam(value = PageQueryParams.ORDER_BY, required = false) String orderBy,
            @RequestParam(value = PageQueryParams.ORDER_DIR, required = false) String orderDir,
            @RequestParam(value = PageQueryParams.KEYWORD, required = false) String keyword,
            @RequestParam(value = PageQueryParams.SORTS, required = false) String sorts,
            @RequestParam Map<String, String> params,
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        var identity = requireDataAccess(key, user, tenant, groups);
        requireDefinitionAccess(identity, definitionService.getRequired(
                identity.effectiveTenant(), key, null));
        // Raw strings: amis sends empty values for unset sort/filter
        // variables, which PageDataQuery normalizes to defaults instead of
        // failing type conversion. The full parameter map lets a page whose
        // filterField names a column be filtered by a parameter of that name.
        PageDataQuery query = PageDataQuery.of(page, perPage, orderBy, orderDir, keyword,
                params, sorts);
        return dataService.data(identity.userId(), identity.effectiveTenant(), identity.groups(),
                key, componentId, query);
    }

    /**
     * CSV export of the whole filtered datatable (no pagination, cap
     * 10000 rows): same keyword filter and sort/multi-sort as the data
     * endpoint, returned as a text/csv attachment.
     */
    @GetMapping(ApiPaths.PAGE_DATA_EXPORT_CSV)
    public ResponseEntity<String> exportCsv(
            @PathVariable String key,
            @RequestParam(value = PageQueryParams.COMPONENT_ID, required = false)
            String componentId,
            @RequestParam(value = PageQueryParams.ORDER_BY, required = false) String orderBy,
            @RequestParam(value = PageQueryParams.ORDER_DIR, required = false) String orderDir,
            @RequestParam(value = PageQueryParams.KEYWORD, required = false) String keyword,
            @RequestParam(value = PageQueryParams.SORTS, required = false) String sorts,
            @RequestParam Map<String, String> params,
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        var identity = requireDataAccess(key, user, tenant, groups);
        requireDefinitionAccess(identity, definitionService.getRequired(
                identity.effectiveTenant(), key, null));
        PageDataQuery query = PageDataQuery.of(null, null, orderBy, orderDir, keyword,
                params, sorts);
        String csv = dataService.exportCsv(identity.userId(), identity.effectiveTenant(),
                identity.groups(), key, componentId, query);
        AuditTrail trail = audit == null ? null : audit.getIfAvailable();
        if (trail != null) {
            trail.record(AuditTrail.AuditEvent.user(
                    identity.effectiveTenant(), AuditDefaults.EXPORT,
                    "page.data.export", identity.userId(), "page", key,
                    AuditDefaults.SUCCESS,
                    "componentId=" + componentId + " bytes="
                            + csv.length())
                    .withContext(AuditTrail.Context.of("page",
                            "page/data/export").withSensitive(true)));
        }
        String filename = key.replaceAll("[^A-Za-z0-9._-]", "_") + "-export.csv";
        return ResponseEntity.ok()
                .header(org.springframework.http.HttpHeaders.CONTENT_TYPE,
                        "text/csv;charset=UTF-8")
                .header(org.springframework.http.HttpHeaders.CONTENT_DISPOSITION,
                        "attachment; filename=\"" + filename + "\"")
                .body(csv);
    }

    /**
     * Page data (and CSV export) is reachable two ways: the Design-side
     * access-forms permission, or runtime access to the page through an
     * enabled Workspace App mounting it. Everyone else gets 403; the Design
     * definition endpoints above keep requiring access-forms.
     */
    private HeaderAccessService.Identity requireDataAccess(String key, String user,
                                                         String tenant, String groups) {
        var identity = accessControl.identity(user, tenant, groups);
        if (accessControl.hasAccessForms(identity)
                || workspaceApps.canViewPageKey(identity.effectiveTenant(), identity.userId(),
                        identity.groups(), key)) {
            return identity;
        }
        throw new PageException(ErrorCodes.FORBIDDEN, 403,
                "Permission " + PageDefaults.PERMISSION_ACCESS_FORMS
                        + " or Workspace App access to page '" + key + "' is required");
    }

    private void requireDefinitionAccess(
            HeaderAccessService.Identity identity, JsonNode definition) {
        if (!GroupAccess.definitionAllows(definition,
                identity.groups(), false)) {
            throw new PageException(ErrorCodes.FORBIDDEN, 403,
                    "You do not have permission to do this. "
                            + "Ask an administrator for access.");
        }
    }

    private void requireExistingAccess(
            HeaderAccessService.Identity identity, String key) {
        JsonNode existing;
        try {
            // Draft-only definitions keep their allowedGroups gate too.
            existing = definitionService.getDraftOrPublished(
                    identity.effectiveTenant(), key);
        } catch (PageException e) {
            if (e.getStatus() == 404) {
                return;
            }
            throw e;
        }
        requireDefinitionAccess(identity, existing);
    }

    private HeaderAccessService.Identity requireAccess(String user, String tenant, String groups) {
        var identity = accessControl.identity(user, tenant, groups);
        if (!accessControl.hasAccessForms(identity)) {
            throw new PageException(ErrorCodes.FORBIDDEN, 403,
                    "Permission " + PageDefaults.PERMISSION_ACCESS_FORMS + " is required");
        }
        return identity;
    }
}
