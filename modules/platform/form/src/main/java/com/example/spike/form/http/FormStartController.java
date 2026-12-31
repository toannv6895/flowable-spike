package com.example.spike.form.http;

import java.util.LinkedHashMap;
import java.util.Map;

import com.example.spike.web.api.HeaderAccessService;
import com.example.spike.form.api.ApiPaths;
import com.example.spike.form.application.FormStartService;
import com.example.spike.form.api.FormFields;
import com.example.spike.kernel.http.ApiHeaders;
import tools.jackson.databind.JsonNode;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Start-form API (contract with the frontend):
 * <ul>
 *   <li>GET /api/forms/start/{processDefinitionKey}
 *       -&gt; {processDefinitionKey, formKey, definition, outcomes};
 *       no such process / no start form -&gt; 404 with problemId</li>
 *   <li>POST /api/forms/start/{processDefinitionKey}/submit {outcome, variables}
 *       -&gt; {processInstanceId, submissionId, outcome};
 *       validation failure 422 {problems:[{problemId, variable, description}]}</li>
 * </ul>
 * Same identity/permission/tenant semantics as the rest of the Form API.
 */
@RestController
@RequestMapping(ApiPaths.BASE)
public class FormStartController {

    private final FormStartService startService;
    private final HeaderAccessService accessControl;

    public FormStartController(FormStartService startService, HeaderAccessService accessControl) {
        this.startService = startService;
        this.accessControl = accessControl;
    }

    @GetMapping(ApiPaths.START_FORM)
    public Map<String, Object> startForm(
            @PathVariable String processDefinitionKey,
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        var identity = requireAccess(user, tenant, groups);
        return startService.startForm(identity.effectiveTenant(), processDefinitionKey,
                identity.groups());
    }

    @PostMapping(ApiPaths.START_FORM_SUBMIT)
    public Map<String, Object> submitStartForm(
            @PathVariable String processDefinitionKey,
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups,
            @RequestBody(required = false) JsonNode body) {
        var identity = requireAccess(user, tenant, groups);
        var result = startService.submitStartForm(identity.effectiveTenant(), processDefinitionKey,
                text(body, FormFields.OUTCOME),
                body == null ? null : body.get(FormFields.VARIABLES),
                identity.userId(), identity.groups());
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("processInstanceId", result.processInstanceId());
        view.put("submissionId", result.submissionId());
        view.put("outcome", result.outcome());
        return view;
    }

    private String text(JsonNode node, String field) {
        JsonNode value = node == null ? null : node.get(field);
        return value != null && value.isString() ? value.asString() : null;
    }

    private HeaderAccessService.Identity requireAccess(String user, String tenant, String groups) {
        var identity = accessControl.identity(user, tenant, groups);
        accessControl.requireAccessForms(identity);
        return identity;
    }
}
