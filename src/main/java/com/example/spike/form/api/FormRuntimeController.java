package com.example.spike.form.api;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.example.spike.form.application.ComponentPermissionService;
import com.example.spike.form.application.FormAccessControl;
import com.example.spike.form.application.FormDatasourceService;
import com.example.spike.form.application.FormScopeService;
import com.example.spike.form.application.FormSubmissionService;
import com.example.spike.form.application.FormTaskService;
import com.example.spike.form.domain.FormFields;
import com.example.spike.serviceregistry.api.ApiHeaders;
import tools.jackson.databind.JsonNode;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Runtime form API (contract with the frontend):
 * <ul>
 *   <li>POST /api/forms/{key}/submit {outcome, variables}
 *       -&gt; {submissionId, outcome, variables, definitionVersion};
 *       validation failure 422 {problems:[{problemId, variable, description}]}</li>
 *   <li>GET /api/forms/{key}/submissions -&gt; audit list</li>
 *   <li>GET /api/forms/tasks/{taskId}
 *       -&gt; {taskId, taskName, formKey, definition, variables, outcomes}</li>
 *   <li>POST /api/forms/tasks/{taskId}/submit {outcome, variables}
 *       -&gt; {submissionId, outcome, taskCompleted:true}</li>
 *   <li>GET /api/forms/process-instances/{processInstanceId}
 *       -&gt; {scopeType:"process", scopeId, processInstanceId,
 *       processDefinitionKey, formKey, definition, variables, outcomes}</li>
 *   <li>POST /api/forms/process-instances/{processInstanceId}/submit
 *       {outcome, variables} -&gt; {submissionId, outcome, outcomeVariable,
 *       scopeType:"process", scopeId, variables, definitionVersion} (writes
 *       variables plus {@code outcome_<formKey>} to the process scope,
 *       completes no task, never overwrites the shared {@code outcome})</li>
 *   <li>GET/POST /api/forms/case-instances/{caseInstanceId}[/submit]: same
 *       shape with scopeType:"case" and caseDefinitionKey</li>
 *   <li>GET /api/forms/datasources/master-data/{collectionKey} -&gt; {items:[{label,value}]}</li>
 *   <li>GET /api/forms/datasources/data-object/{definitionKey}?labelField&amp;valueField
 *       -&gt; {items:[{label,value}]} from the tenant's data object instances</li>
 *   <li>POST /api/forms/datasources/service-registry
 *       {serviceKey, operationKey, parameters, labelField?, valueField?}
 *       -&gt; {items:[{label,value}]}</li>
 * </ul>
 * Same identity/permission/tenant semantics as the definition API:
 * access-forms required, other tenants see 404.
 */
@RestController
@RequestMapping(ApiPaths.BASE)
public class FormRuntimeController {

    private final FormSubmissionService submissionService;
    private final FormTaskService taskService;
    private final FormScopeService scopeService;
    private final FormDatasourceService datasourceService;
    private final FormAccessControl accessControl;
    private final ComponentPermissionService componentPermissions;

    public FormRuntimeController(FormSubmissionService submissionService, FormTaskService taskService,
                                 FormScopeService scopeService,
                                 FormDatasourceService datasourceService, FormAccessControl accessControl,
                                 ComponentPermissionService componentPermissions) {
        this.submissionService = submissionService;
        this.taskService = taskService;
        this.scopeService = scopeService;
        this.datasourceService = datasourceService;
        this.accessControl = accessControl;
        this.componentPermissions = componentPermissions;
    }

    @PostMapping(ApiPaths.FORM_SUBMIT)
    public Map<String, Object> submit(@PathVariable String key,
                                      @RequestHeader(value = ApiHeaders.USER, required = false) String user,
                                      @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
                                      @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups,
                                      @RequestBody(required = false) JsonNode body) {
        var identity = requireAccess(user, tenant, groups);
        var submission = submissionService.submit(identity.effectiveTenant(), key,
                outcome(body), variables(body), identity.userId());
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("submissionId", submission.submissionId());
        view.put("outcome", submission.outcome());
        view.put("variables", submission.variables());
        view.put("definitionVersion", submission.definitionVersion());
        return view;
    }

    @GetMapping(ApiPaths.FORM_SUBMISSIONS)
    public List<Map<String, Object>> submissions(
            @PathVariable String key,
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        var identity = requireAccess(user, tenant, groups);
        return submissionService.submissions(identity.effectiveTenant(), key);
    }

    @GetMapping(ApiPaths.TASK_FORM)
    public Map<String, Object> taskForm(@PathVariable String taskId,
                                        @RequestHeader(value = ApiHeaders.USER, required = false) String user,
                                        @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
                                        @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        var identity = requireAccess(user, tenant, groups);
        return taskService.taskForm(identity.effectiveTenant(), taskId, identity.userId(), identity.groups());
    }

    @PostMapping(ApiPaths.TASK_SUBMIT)
    public Map<String, Object> submitTask(@PathVariable String taskId,
                                          @RequestHeader(value = ApiHeaders.USER, required = false) String user,
                                          @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
                                          @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups,
                                          @RequestBody(required = false) JsonNode body) {
        var identity = requireAccess(user, tenant, groups);
        var submission = taskService.submitTask(identity.effectiveTenant(), taskId,
                outcome(body), variables(body), identity.userId(), identity.groups());
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("submissionId", submission.submissionId());
        view.put("outcome", submission.outcome());
        view.put("taskCompleted", !submission.resolved());
        view.put("completed", !submission.resolved());
        view.put("resolved", submission.resolved());
        return view;
    }

    @GetMapping(ApiPaths.PROCESS_INSTANCE_FORM)
    public Map<String, Object> processInstanceForm(
            @PathVariable String processInstanceId,
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        var identity = requireAccess(user, tenant, groups);
        return scopeService.processForm(identity.effectiveTenant(), processInstanceId);
    }

    @PostMapping(ApiPaths.PROCESS_INSTANCE_SUBMIT)
    public Map<String, Object> submitProcessInstanceForm(
            @PathVariable String processInstanceId,
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups,
            @RequestBody(required = false) JsonNode body) {
        var identity = requireAccess(user, tenant, groups);
        var submission = scopeService.submitProcessForm(identity.effectiveTenant(), processInstanceId,
                outcome(body), variables(body), identity.userId());
        return scopeSubmitView(submission);
    }

    @GetMapping(ApiPaths.CASE_INSTANCE_FORM)
    public Map<String, Object> caseInstanceForm(
            @PathVariable String caseInstanceId,
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        var identity = requireAccess(user, tenant, groups);
        return scopeService.caseForm(identity.effectiveTenant(), caseInstanceId);
    }

    @PostMapping(ApiPaths.CASE_INSTANCE_SUBMIT)
    public Map<String, Object> submitCaseInstanceForm(
            @PathVariable String caseInstanceId,
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups,
            @RequestBody(required = false) JsonNode body) {
        var identity = requireAccess(user, tenant, groups);
        var submission = scopeService.submitCaseForm(identity.effectiveTenant(), caseInstanceId,
                outcome(body), variables(body), identity.userId());
        return scopeSubmitView(submission);
    }

    private Map<String, Object> scopeSubmitView(FormSubmissionService.Submission submission) {
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("submissionId", submission.submissionId());
        view.put("outcome", submission.outcome());
        view.put("outcomeVariable", FormScopeService.outcomeVariable(submission.formKey()));
        view.put("scopeType", submission.scopeType());
        view.put("scopeId", submission.scopeId());
        view.put("variables", submission.variables());
        view.put("definitionVersion", submission.definitionVersion());
        return view;
    }

    @GetMapping(ApiPaths.DATASOURCE_MASTER_DATA)
    public Map<String, Object> masterDataDatasource(
            @PathVariable String collectionKey,
            @RequestParam(required = false) String labelField,
            @RequestParam(required = false) String valueField,
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        var identity = requireAccess(user, tenant, groups);
        return datasourceService.masterDataItems(identity.effectiveTenant(), collectionKey,
                labelField, valueField);
    }

    @GetMapping(ApiPaths.DATASOURCE_DATA_OBJECT)
    public Map<String, Object> dataObjectDatasource(
            @PathVariable String definitionKey,
            @RequestParam(required = false) String labelField,
            @RequestParam(required = false) String valueField,
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        var identity = requireAccess(user, tenant, groups);
        return datasourceService.dataObjectItems(identity.userId(), identity.effectiveTenant(),
                identity.groups(), definitionKey, labelField, valueField);
    }

    @PostMapping(ApiPaths.DATASOURCE_SERVICE_REGISTRY)
    public Map<String, Object> serviceRegistryDatasource(
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups,
            @RequestBody(required = false) JsonNode body) {
        var identity = requireAccess(user, tenant, groups);
        // A service button may name itself via componentRef; its
        // permissionGroups are then enforced before the operation runs.
        componentPermissions.require(identity.effectiveTenant(), identity.groups(),
                identity.isSystem(),
                body == null ? null : body.get(FormFields.COMPONENT_REF));
        return datasourceService.serviceRegistryItems(identity.userId(), identity.effectiveTenant(),
                identity.groups(),
                text(body, FormFields.SERVICE_KEY), text(body, FormFields.OPERATION_KEY),
                body == null ? null : body.get(FormFields.PARAMETERS),
                text(body, FormFields.LABEL_FIELD), text(body, FormFields.VALUE_FIELD));
    }

    private String outcome(JsonNode body) {
        return text(body, FormFields.OUTCOME);
    }

    private JsonNode variables(JsonNode body) {
        return body == null ? null : body.get(FormFields.VARIABLES);
    }

    private String text(JsonNode node, String field) {
        JsonNode value = node == null ? null : node.get(field);
        return value != null && value.isString() ? value.asString() : null;
    }

    private FormAccessControl.Identity requireAccess(String user, String tenant, String groups) {
        var identity = accessControl.identity(user, tenant, groups);
        accessControl.requireAccessForms(identity);
        return identity;
    }
}
