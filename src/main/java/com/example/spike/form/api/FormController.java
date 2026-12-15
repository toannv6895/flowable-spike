package com.example.spike.form.api;

import java.util.List;
import java.util.Map;

import com.example.spike.form.application.FormAccessControl;
import com.example.spike.form.application.FormDefinitionService;
import com.example.spike.form.domain.FormDefaults;
import com.example.spike.form.domain.FormFields;
import com.example.spike.form.domain.ValidationProblem;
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
 * Form definition management API. Identity headers stand in for OIDC;
 * management endpoints require the access-forms permission, and an empty
 * identity is treated as system (same semantics as the SLA module).
 */
@RestController
@RequestMapping(ApiPaths.BASE)
public class FormController {

    private final FormDefinitionService definitionService;
    private final FormAccessControl accessControl;

    public FormController(FormDefinitionService definitionService, FormAccessControl accessControl) {
        this.definitionService = definitionService;
        this.accessControl = accessControl;
    }

    @GetMapping
    public List<JsonNode> listForms(
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        var identity = requireAccess(user, tenant, groups);
        return definitionService.list(identity.effectiveTenant());
    }

    @PostMapping
    public JsonNode deployForm(
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups,
            @RequestBody(required = false) JsonNode content) {
        var identity = requireAccess(user, tenant, groups);
        return definitionService.deploy(identity.effectiveTenant(), content);
    }

    @GetMapping(ApiPaths.FORM)
    public JsonNode getForm(@PathVariable String key,
                            @RequestParam(required = false) Integer version,
                            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
                            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
                            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        var identity = requireAccess(user, tenant, groups);
        return definitionService.getRequired(identity.effectiveTenant(), key, version);
    }

    @PutMapping(ApiPaths.FORM)
    public JsonNode updateForm(@PathVariable String key,
                               @RequestHeader(value = ApiHeaders.USER, required = false) String user,
                               @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
                               @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups,
                               @RequestBody(required = false) JsonNode content) {
        var identity = requireAccess(user, tenant, groups);
        return definitionService.deployForKey(identity.effectiveTenant(), key, content);
    }

    @DeleteMapping(ApiPaths.FORM)
    public ResponseEntity<Void> deleteForm(@PathVariable String key,
                                           @RequestHeader(value = ApiHeaders.USER, required = false) String user,
                                           @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
                                           @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        var identity = requireAccess(user, tenant, groups);
        definitionService.delete(identity.effectiveTenant(), key);
        return ResponseEntity.noContent().build();
    }

    @GetMapping(ApiPaths.FORM_VERSIONS)
    public List<JsonNode> formVersions(@PathVariable String key,
                                       @RequestHeader(value = ApiHeaders.USER, required = false) String user,
                                       @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
                                       @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        var identity = requireAccess(user, tenant, groups);
        return definitionService.versions(identity.effectiveTenant(), key);
    }

    @PostMapping(ApiPaths.FORM_VALIDATE)
    public Map<String, Object> validateForm(@PathVariable String key,
                                            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
                                            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
                                            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups,
                                            @RequestBody(required = false) JsonNode content) {
        requireAccess(user, tenant, groups);
        List<ValidationProblem> problems = definitionService.validate(content);
        return Map.of(FormFields.VALIDATION_STATUS,
                problems.isEmpty() ? FormDefaults.VALIDATION_STATUS_VALID
                        : FormDefaults.VALIDATION_STATUS_ERROR,
                FormFields.VALIDATIONS, problems);
    }

    private FormAccessControl.Identity requireAccess(String user, String tenant, String groups) {
        var identity = accessControl.identity(user, tenant, groups);
        accessControl.requireAccessForms(identity);
        return identity;
    }
}
