package com.example.spike.page.api;

import java.util.List;
import java.util.Map;

import com.example.spike.workspaceapp.application.WorkspaceAppRuntimeService;
import com.example.spike.form.application.FormAccessControl;
import com.example.spike.page.application.PageDataService;
import com.example.spike.page.application.PageDefinitionService;
import com.example.spike.page.domain.ErrorCodes;
import com.example.spike.page.domain.PageDataQuery;
import com.example.spike.page.domain.PageDefaults;
import com.example.spike.page.domain.PageException;
import com.example.spike.page.domain.PageFields;
import com.example.spike.page.domain.ValidationProblem;
import com.example.spike.serviceregistry.api.ApiHeaders;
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
    private final FormAccessControl accessControl;
    private final WorkspaceAppRuntimeService workspaceApps;

    public PageController(PageDefinitionService definitionService, PageDataService dataService,
                          FormAccessControl accessControl, WorkspaceAppRuntimeService workspaceApps) {
        this.definitionService = definitionService;
        this.dataService = dataService;
        this.accessControl = accessControl;
        this.workspaceApps = workspaceApps;
    }

    @GetMapping
    public List<JsonNode> listPages(
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        var identity = requireAccess(user, tenant, groups);
        return definitionService.list(identity.effectiveTenant());
    }

    @PostMapping
    public JsonNode deployPage(
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups,
            @RequestBody(required = false) JsonNode content) {
        var identity = requireAccess(user, tenant, groups);
        return definitionService.deploy(identity.effectiveTenant(), content);
    }

    @GetMapping(ApiPaths.PAGE)
    public JsonNode getPage(@PathVariable String key,
                            @RequestParam(required = false) Integer version,
                            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
                            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
                            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        var identity = requireAccess(user, tenant, groups);
        return definitionService.getRequired(identity.effectiveTenant(), key, version);
    }

    @PutMapping(ApiPaths.PAGE)
    public JsonNode updatePage(@PathVariable String key,
                               @RequestHeader(value = ApiHeaders.USER, required = false) String user,
                               @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
                               @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups,
                               @RequestBody(required = false) JsonNode content) {
        var identity = requireAccess(user, tenant, groups);
        return definitionService.deployForKey(identity.effectiveTenant(), key, content);
    }

    @DeleteMapping(ApiPaths.PAGE)
    public ResponseEntity<Void> deletePage(
            @PathVariable String key,
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        var identity = requireAccess(user, tenant, groups);
        definitionService.delete(identity.effectiveTenant(), key);
        return ResponseEntity.noContent().build();
    }

    @GetMapping(ApiPaths.PAGE_VERSIONS)
    public List<JsonNode> pageVersions(
            @PathVariable String key,
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        var identity = requireAccess(user, tenant, groups);
        return definitionService.versions(identity.effectiveTenant(), key);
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
        PageDataQuery query = PageDataQuery.of(null, null, orderBy, orderDir, keyword,
                params, sorts);
        String csv = dataService.exportCsv(identity.userId(), identity.effectiveTenant(),
                identity.groups(), key, componentId, query);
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
    private FormAccessControl.Identity requireDataAccess(String key, String user,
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

    private FormAccessControl.Identity requireAccess(String user, String tenant, String groups) {
        var identity = accessControl.identity(user, tenant, groups);
        if (!accessControl.hasAccessForms(identity)) {
            throw new PageException(ErrorCodes.FORBIDDEN, 403,
                    "Permission " + PageDefaults.PERMISSION_ACCESS_FORMS + " is required");
        }
        return identity;
    }
}
