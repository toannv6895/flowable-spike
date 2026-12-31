package com.example.spike.form.http;

import java.util.List;
import java.util.Map;

import com.example.spike.web.api.HeaderAccessService;
import com.example.spike.form.api.ApiPaths;
import com.example.spike.form.application.FormDefinitionService;
import com.example.spike.form.application.GroupAccess;
import com.example.spike.form.domain.ErrorCodes;
import com.example.spike.form.api.FormDefaults;
import com.example.spike.form.api.FormException;
import com.example.spike.kernel.paging.DefinitionListPaging;
import com.example.spike.form.api.FormFields;
import com.example.spike.form.api.ValidationProblem;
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
 * Form definition management API. Identity headers stand in for OIDC;
 * management endpoints require the access-forms permission, and an empty
 * identity is treated as system (same semantics as the SLA module).
 */
@RestController
@RequestMapping(ApiPaths.BASE)
public class FormController {

    private final FormDefinitionService definitionService;
    private final HeaderAccessService accessControl;

    public FormController(FormDefinitionService definitionService, HeaderAccessService accessControl) {
        this.definitionService = definitionService;
        this.accessControl = accessControl;
    }

    /**
     * Light summaries with paging/search (GF-3):
     * {@code GET /api/forms?page=&size=&search=} (start/q aliases)
     * -&gt; {items:[{key,name,version,tenantId,deployedAt}], total,
     * page, size, start}; total also rides in X-Total-Count like the
     * modeling definition list. Invalid/conflicting paging is 400.
     */
    @GetMapping
    public ResponseEntity<Map<String, Object>> listForms(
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
            throw new FormException(ErrorCodes.LIST_QUERY_INVALID, 400,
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
    public JsonNode deployForm(
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups,
            @RequestBody(required = false) JsonNode content) {
        var identity = requireAccess(user, tenant, groups);
        String contentKey = content == null ? null
                : content.path(FormFields.KEY).asString(null);
        if (contentKey != null && !contentKey.isBlank()) {
            requireExistingAccess(identity, contentKey);
        }
        return definitionService.deploy(identity.effectiveTenant(), content,
                identity.userId());
    }

    @GetMapping(ApiPaths.FORM)
    public JsonNode getForm(@PathVariable String key,
                            @RequestParam(required = false) Integer version,
                            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
                            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
                            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        var identity = requireAccess(user, tenant, groups);
        JsonNode definition = definitionService.getRequired(
                identity.effectiveTenant(), key, version);
        GroupAccess.requireDefinition(definition, identity.groups(), false);
        return definition;
    }

    @PutMapping(ApiPaths.FORM)
    public JsonNode updateForm(@PathVariable String key,
                               @RequestHeader(value = ApiHeaders.USER, required = false) String user,
                               @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
                               @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups,
                               @RequestBody(required = false) JsonNode content) {
        var identity = requireAccess(user, tenant, groups);
        requireExistingAccess(identity, key);
        return definitionService.deployForKey(identity.effectiveTenant(), key, content,
                identity.userId());
    }

    @DeleteMapping(ApiPaths.FORM)
    public ResponseEntity<Void> deleteForm(@PathVariable String key,
                                           @RequestHeader(value = ApiHeaders.USER, required = false) String user,
                                           @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
                                           @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        var identity = requireAccess(user, tenant, groups);
        JsonNode definition = definitionService.getRequired(
                identity.effectiveTenant(), key, null);
        GroupAccess.requireDefinition(definition, identity.groups(), false);
        definitionService.delete(identity.effectiveTenant(), key, identity.userId());
        return ResponseEntity.noContent().build();
    }

    @GetMapping(ApiPaths.FORM_VERSIONS)
    public List<JsonNode> formVersions(@PathVariable String key,
                                       @RequestHeader(value = ApiHeaders.USER, required = false) String user,
                                       @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
                                       @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        var identity = requireAccess(user, tenant, groups);
        List<JsonNode> versions = definitionService.versions(
                identity.effectiveTenant(), key);
        if (!versions.isEmpty()) {
            GroupAccess.requireDefinition(versions.get(0),
                    identity.groups(), false);
        }
        return versions;
    }

    @PostMapping(ApiPaths.FORM_VALIDATE)
    public Map<String, Object> validateForm(@PathVariable String key,
                                            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
                                            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
                                            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups,
                                            @RequestBody(required = false) JsonNode content) {
        var identity = requireAccess(user, tenant, groups);
        List<ValidationProblem> problems = definitionService.validate(
                identity.effectiveTenant(), content);
        return Map.of(FormFields.VALIDATION_STATUS,
                problems.isEmpty() ? FormDefaults.VALIDATION_STATUS_VALID
                        : FormDefaults.VALIDATION_STATUS_ERROR,
                FormFields.VALIDATIONS, problems);
    }

    /**
     * Overwriting an existing restricted definition requires being in
     * its allowedGroups (or admin); creating a new key is open to any
     * access-forms caller, who may restrict it to another group.
     */
    private void requireExistingAccess(
            HeaderAccessService.Identity identity, String key) {
        JsonNode existing;
        try {
            existing = definitionService.getRequired(
                    identity.effectiveTenant(), key, null);
        } catch (FormException e) {
            if (e.getStatus() == 404) {
                return;
            }
            throw e;
        }
        GroupAccess.requireDefinition(existing, identity.groups(), false);
    }

    private HeaderAccessService.Identity requireAccess(String user, String tenant, String groups) {
        var identity = accessControl.identity(user, tenant, groups);
        accessControl.requireAccessForms(identity);
        return identity;
    }
}
