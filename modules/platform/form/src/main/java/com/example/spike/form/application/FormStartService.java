package com.example.spike.form.application;

import com.example.spike.form.api.GroupAccess;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.example.spike.form.domain.ErrorCodes;
import com.example.spike.form.api.FormDefaults;
import com.example.spike.form.api.FormException;
import com.example.spike.form.api.FormFields;
import com.example.spike.form.domain.ProblemIds;
import com.example.spike.form.api.FormReference;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.flowable.bpmn.model.BpmnModel;
import org.flowable.bpmn.model.FlowElement;
import org.flowable.bpmn.model.Process;
import org.flowable.bpmn.model.StartEvent;
import org.flowable.engine.RepositoryService;
import org.flowable.engine.RuntimeService;
import org.flowable.common.engine.impl.identity.Authentication;
import org.flowable.engine.repository.ProcessDefinition;
import org.flowable.engine.runtime.ProcessInstance;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Start form: the form attached to a process start event via
 * {@code <form:reference key="..." version="..."/>} extension element, or the
 * standard {@code flowable:formKey} attribute as fallback (same resolution as
 * task forms). Submitting validates server-side, persists the submission and
 * starts the process with the cleaned variables plus the {@code outcome}
 * variable, in one transaction. Process definitions are tenant-scoped: a
 * blank Flowable tenant reads as the default tenant, other tenants see 404.
 */
@Service
public class FormStartService {

    /** Result of an accepted start-form submission. */
    public record StartResult(String processInstanceId, long submissionId, String outcome) {
    }

    private record ResolvedStart(ProcessDefinition definition, FormReference reference, String formKey) {
    }

    private final RepositoryService repositoryService;
    private final RuntimeService runtimeService;
    private final FormDefinitionService definitionService;
    private final FormSubmissionService submissionService;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public FormStartService(RepositoryService repositoryService, RuntimeService runtimeService,
                            FormDefinitionService definitionService,
                            FormSubmissionService submissionService) {
        this.repositoryService = repositoryService;
        this.runtimeService = runtimeService;
        this.definitionService = definitionService;
        this.submissionService = submissionService;
    }

    public Map<String, Object> startForm(String tenantId, String processDefinitionKey) {
        return startForm(tenantId, processDefinitionKey, null);
    }

    public Map<String, Object> startForm(String tenantId, String processDefinitionKey,
                                         java.util.Set<String> groups) {
        ResolvedStart resolved = resolve(tenantId, processDefinitionKey);
        JsonNode definition = definition(tenantId, resolved);
        GroupAccess.requireDefinition(definition, groups, groups == null);
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("processDefinitionKey", processDefinitionKey);
        view.put("formKey", resolved.formKey());
        view.put("definition", definition);
        JsonNode outcomes = definition.get(FormFields.OUTCOMES);
        view.put("outcomes", outcomes == null ? objectMapper.createArrayNode() : outcomes);
        return view;
    }

    @Transactional
    public StartResult submitStartForm(String tenantId, String processDefinitionKey, String outcome,
                                       JsonNode variables, String actor) {
        return submitStartForm(tenantId, processDefinitionKey, outcome,
                variables, actor, null);
    }

    @Transactional
    public StartResult submitStartForm(String tenantId, String processDefinitionKey, String outcome,
                                       JsonNode variables, String actor,
                                       java.util.Set<String> groups) {
        ResolvedStart resolved = resolve(tenantId, processDefinitionKey);
        JsonNode definition = definition(tenantId, resolved);
        var submission = submissionService.submitAgainst(tenantId, definition, outcome, variables,
                actor, null, null, null, groups);
        Map<String, Object> startVariables = new LinkedHashMap<>(
                objectMapper.convertValue(submission.variables(), new TypeReference<Map<String, Object>>() {
                }));
        startVariables.put(FormDefaults.OUTCOME_VARIABLE, outcome);
        ProcessInstance instance;
        Authentication.setAuthenticatedUserId(actor);
        try {
            var builder = runtimeService.createProcessInstanceBuilder()
                    .processDefinitionId(resolved.definition().getId())
                    .variables(startVariables);
            if (startVariables.get("businessKey") instanceof String text
                    && !text.isBlank()) {
                builder.businessKey(text.trim());
            }
            instance = builder.start();
        } finally {
            Authentication.setAuthenticatedUserId(null);
        }
        return new StartResult(instance.getId(), submission.submissionId(), outcome);
    }

    private JsonNode definition(String tenantId, ResolvedStart resolved) {
        Integer version = resolved.reference() == null ? null : resolved.reference().version();
        return definitionService.getRequired(tenantId, resolved.formKey(), version);
    }

    private ResolvedStart resolve(String tenantId, String processDefinitionKey) {
        ProcessDefinition definition = latestDefinition(tenantId, processDefinitionKey);
        if (definition == null) {
            throw new FormException(ErrorCodes.PROCESS_NOT_FOUND, 404,
                    ProblemIds.PROCESS_DEFINITION_NOT_FOUND,
                    "Process definition " + processDefinitionKey + " not found");
        }
        BpmnModel model = repositoryService.getBpmnModel(definition.getId());
        StartEvent startEvent = model == null ? null : startEvent(model);
        FormReference reference = startEvent == null ? null
                : FormReference.fromBpmn(startEvent.getExtensionElements());
        String formKey = reference != null && reference.key() != null && !reference.key().isBlank()
                ? reference.key()
                : startEvent == null ? null : startEvent.getFormKey();
        if (formKey == null || formKey.isBlank()) {
            throw new FormException(ErrorCodes.PROCESS_HAS_NO_START_FORM, 404,
                    ProblemIds.PROCESS_HAS_NO_START_FORM,
                    "Process " + processDefinitionKey + " has no start form attached "
                            + "(no form:reference or formKey on the start event)");
        }
        return new ResolvedStart(definition, reference, formKey);
    }

    /** Latest version of the key visible to the tenant (blank tenant = default). */
    private ProcessDefinition latestDefinition(String tenantId, String processDefinitionKey) {
        String tenant = tenantId == null || tenantId.isBlank() ? FormDefaults.DEFAULT_TENANT : tenantId;
        List<ProcessDefinition> candidates = repositoryService.createProcessDefinitionQuery()
                .processDefinitionKey(processDefinitionKey)
                .latestVersion()
                .list();
        return candidates.stream()
                .filter(d -> tenant.equals(effectiveTenant(d.getTenantId())))
                .findFirst()
                .orElse(null);
    }

    private String effectiveTenant(String tenantId) {
        return tenantId == null || tenantId.isBlank() ? FormDefaults.DEFAULT_TENANT : tenantId;
    }

    /** First start event carrying a form, else the first start event. */
    private StartEvent startEvent(BpmnModel model) {
        Process process = model.getMainProcess();
        if (process == null) {
            return null;
        }
        StartEvent first = null;
        for (FlowElement element : process.getFlowElements()) {
            if (element instanceof StartEvent startEvent) {
                if (first == null) {
                    first = startEvent;
                }
                FormReference reference = FormReference.fromBpmn(startEvent.getExtensionElements());
                if ((reference != null && reference.key() != null && !reference.key().isBlank())
                        || (startEvent.getFormKey() != null && !startEvent.getFormKey().isBlank())) {
                    return startEvent;
                }
            }
        }
        return first;
    }
}
