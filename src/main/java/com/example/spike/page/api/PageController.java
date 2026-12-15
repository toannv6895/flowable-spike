package com.example.spike.page.api;

import java.util.List;
import java.util.Map;

import com.example.spike.form.application.FormAccessControl;
import com.example.spike.page.application.PageDataService;
import com.example.spike.page.application.PageDefinitionService;
import com.example.spike.page.domain.ErrorCodes;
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
 * GET /api/pages/{key}/data[?componentId=...] -&gt; {items:[rows], total}
 * resolving the datatable datasource (masterData / serviceRegistry /
 * slaDefinitions / static). Identity headers stand in for OIDC; permission
 * is access-forms (pages reuse the forms permission for now), empty identity
 * is system, other tenants see 404.
 */
@RestController
@RequestMapping(ApiPaths.BASE)
public class PageController {

    private final PageDefinitionService definitionService;
    private final PageDataService dataService;
    private final FormAccessControl accessControl;

    public PageController(PageDefinitionService definitionService, PageDataService dataService,
                          FormAccessControl accessControl) {
        this.definitionService = definitionService;
        this.dataService = dataService;
        this.accessControl = accessControl;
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
            @RequestParam(required = false) String componentId,
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        var identity = requireAccess(user, tenant, groups);
        return dataService.data(identity.userId(), identity.effectiveTenant(), identity.groups(),
                key, componentId);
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
