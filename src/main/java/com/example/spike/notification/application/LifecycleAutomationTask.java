package com.example.spike.notification.application;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BiConsumer;
import java.util.function.Function;

import com.example.spike.notification.domain.AutomationKinds;
import com.example.spike.notification.domain.NotificationDefaults;
import com.example.spike.notification.domain.SrReferenceKeys;
import com.example.spike.notification.infrastructure.persistence.EmailQueueEntity;
import org.flowable.cmmn.api.delegate.DelegatePlanItemInstance;
import org.flowable.cmmn.api.delegate.PlanItemJavaDelegate;
import org.flowable.engine.RuntimeService;
import org.flowable.engine.delegate.DelegateExecution;
import org.flowable.engine.delegate.JavaDelegate;
import org.springframework.stereotype.Component;

/**
 * Lifecycle automation presets, modelled as a service task with
 * {@code delegateExpression="${lifecycleAutomationTask}"} and the preset
 * config in sr:reference (automationKind + kind-specific props):
 * <ul>
 *   <li>email: emailTo/emailSubject/emailBody templates rendered from the
 *       execution variables, queued via {@link NotificationService}; sets
 *       emailStatus + emailQueueId. A recipient that renders blank fails
 *       the task instead of queueing mail to nobody.</li>
 *   <li>generateDocument (DOC-09): documentTemplateKey renders a template
 *       model into a real content item in the scope folder; the output
 *       variable (documentOutputVariable, default generatedDocument)
 *       holds the content item reference. A legacy inline
 *       documentTemplate text is still rendered and stored as a .txt
 *       content item.</li>
 *   <li>searchDuplicate: other running instances of the same definition
 *       and tenant sharing every duplicateKeyFields value; sets
 *       duplicateCount / duplicateFound / duplicateIds.</li>
 *   <li>updateVariables: "a=${expr}; b=literal" assignments; a whole-value
 *       ${path} copies the variable, embedded placeholders render as a
 *       template, anything else is a literal (true/false and plain numbers
 *       are typed, the rest stays text).</li>
 * </ul>
 * When automationKind is absent the kind is inferred from whichever config
 * prop is present, so a hand-modelled task still runs.
 */
@Component("lifecycleAutomationTask")
public class LifecycleAutomationTask implements JavaDelegate, PlanItemJavaDelegate {

    /** Execution context the four presets need, engine-agnostic. */
    private record Context(String tenantId, String definitionKey,
                           String instanceId, String elementId,
                           String caseInstanceId, String processInstanceId,
                           boolean cmmn, Map<String, Object> variables,
                           BiConsumer<String, Object> setVariable) {

        Function<String, Object> getVariable() {
            return variables::get;
        }

        /** Writes through to the engine and the local snapshot. */
        void set(String name, Object value) {
            variables.put(name, value);
            setVariable.accept(name, value);
        }
    }

    private final NotificationService notificationService;
    private final NotificationTemplateRenderer templateRenderer;
    private final org.flowable.cmmn.api.CmmnRuntimeService cmmnRuntimeService;
    private final RuntimeService runtimeService;
    private final com.example.spike.content.application.GenerateDocumentService
            generateDocumentService;
    private final com.example.spike.content.application.TemplateService
            templateService;

    public LifecycleAutomationTask(NotificationService notificationService,
                                   NotificationTemplateRenderer templateRenderer,
                                   org.flowable.cmmn.api.CmmnRuntimeService cmmnRuntimeService,
                                   RuntimeService runtimeService,
                                   com.example.spike.content.application
                                           .GenerateDocumentService generateDocumentService,
                                   com.example.spike.content.application
                                           .TemplateService templateService) {
        this.notificationService = notificationService;
        this.templateRenderer = templateRenderer;
        this.cmmnRuntimeService = cmmnRuntimeService;
        this.runtimeService = runtimeService;
        this.generateDocumentService = generateDocumentService;
        this.templateService = templateService;
    }

    @Override
    public void execute(DelegatePlanItemInstance planItemInstance) {
        SrReference reference = SrReference.fromCmmn(
                planItemInstance.getPlanItemDefinition().getExtensionElements());
        String definitionKey = cmmnRuntimeService.createCaseInstanceQuery()
                .caseInstanceId(planItemInstance.getCaseInstanceId())
                .singleResult().getCaseDefinitionKey();
        run(reference, new Context(
                effectiveTenant(planItemInstance.getTenantId()), definitionKey,
                planItemInstance.getCaseInstanceId(),
                planItemInstance.getPlanItemDefinitionId(),
                planItemInstance.getCaseInstanceId(), null, true,
                new LinkedHashMap<>(planItemInstance.getVariables()),
                planItemInstance::setVariable));
    }

    @Override
    public void execute(DelegateExecution execution) {
        SrReference reference = SrReference.fromBpmn(
                execution.getCurrentFlowElement().getExtensionElements());
        String definitionKey = runtimeService.createProcessInstanceQuery()
                .processInstanceId(execution.getProcessInstanceId())
                .singleResult().getProcessDefinitionKey();
        run(reference, new Context(
                effectiveTenant(execution.getTenantId()), definitionKey,
                execution.getProcessInstanceId(),
                execution.getCurrentActivityId(),
                null, execution.getProcessInstanceId(), false,
                new LinkedHashMap<>(execution.getVariables()),
                execution::setVariable));
    }

    private void run(SrReference reference, Context context) {
        if (reference == null) {
            throw new IllegalStateException("lifecycleAutomationTask needs an "
                    + "sr:reference extension element with automationKind");
        }
        String kind = reference.get(SrReferenceKeys.AUTOMATION_KIND);
        if (kind == null) {
            kind = inferKind(reference);
        }
        switch (kind == null ? "" : kind) {
            case AutomationKinds.EMAIL -> sendEmail(reference, context);
            case AutomationKinds.GENERATE_DOCUMENT ->
                    generateDocument(reference, context);
            case AutomationKinds.SEARCH_DUPLICATE ->
                    searchDuplicate(reference, context);
            case AutomationKinds.UPDATE_VARIABLES ->
                    updateVariables(reference, context);
            default -> throw new IllegalStateException(
                    "Unknown automationKind '" + kind + "' on element '"
                            + context.elementId() + "'");
        }
    }

    private String inferKind(SrReference reference) {
        if (reference.get(SrReferenceKeys.EMAIL_TO) != null) {
            return AutomationKinds.EMAIL;
        }
        if (reference.get(SrReferenceKeys.DOCUMENT_TEMPLATE) != null
                || reference.get(SrReferenceKeys.DOCUMENT_TEMPLATE_KEY) != null) {
            return AutomationKinds.GENERATE_DOCUMENT;
        }
        if (reference.get(SrReferenceKeys.DUPLICATE_KEY_FIELDS) != null) {
            return AutomationKinds.SEARCH_DUPLICATE;
        }
        if (reference.get(SrReferenceKeys.UPDATE_VARIABLES) != null) {
            return AutomationKinds.UPDATE_VARIABLES;
        }
        return null;
    }

    private void sendEmail(SrReference reference, Context context) {
        String to = templateRenderer.render(
                reference.get(SrReferenceKeys.EMAIL_TO), context.getVariable());
        if (to == null || to.isBlank()) {
            throw new IllegalStateException("Send email step '"
                    + context.elementId() + "' rendered a blank recipient "
                    + "from emailTo='" + reference.get(SrReferenceKeys.EMAIL_TO)
                    + "'");
        }
        EmailQueueEntity queued = notificationService.enqueue(
                context.tenantId(), to.trim(),
                reference.get(SrReferenceKeys.EMAIL_SUBJECT),
                reference.get(SrReferenceKeys.EMAIL_BODY),
                context.variables(),
                NotificationService.SOURCE_LIFECYCLE_AUTOMATION,
                context.caseInstanceId(), context.processInstanceId());
        context.set(SrReferenceKeys.VAR_EMAIL_STATUS,
                queued.getStatus());
        context.set(SrReferenceKeys.VAR_EMAIL_QUEUE_ID,
                queued.getId());
    }

    private void generateDocument(SrReference reference, Context context) {
        String templateKey = reference.get(
                SrReferenceKeys.DOCUMENT_TEMPLATE_KEY);
        String legacyTemplate = reference.get(
                SrReferenceKeys.DOCUMENT_TEMPLATE);
        // Pre-DOC-09 models put the template key in documentTemplate;
        // honour it when it names a real template model.
        if (templateKey == null && legacyTemplate != null
                && templateService.findModel(context.tenantId(),
                        legacyTemplate.trim()) != null) {
            templateKey = legacyTemplate.trim();
            legacyTemplate = null;
        }
        String scopeType = context.cmmn() ? "cmmn" : "bpmn";
        String scopeId = context.cmmn()
                ? context.caseInstanceId() : context.processInstanceId();
        Map<String, Object> variables =
                new LinkedHashMap<>(context.variables());
        // Enterprise templates read a context object by default [docs].
        variables.put("context", new LinkedHashMap<>(context.variables()));
        String nameTemplate = reference.get(SrReferenceKeys.DOCUMENT_NAME);
        Map<String, Object> generated;
        if (templateKey != null) {
            generated = generateDocumentService.generate(
                    new com.example.spike.content.application
                            .GenerateDocumentService.GenerateCommand(
                            context.tenantId(), templateKey,
                            reference.get(
                                    SrReferenceKeys.DOCUMENT_OUTPUT_FORMAT),
                            nameTemplate,
                            expressionValue(reference.get(
                                    SrReferenceKeys.DOCUMENT_COUNTRY), context),
                            expressionValue(reference.get(
                                    SrReferenceKeys.DOCUMENT_LANGUAGE), context),
                            scopeType, scopeId, variables));
        } else if (legacyTemplate != null) {
            String name = nameTemplate == null
                    ? context.elementId() + ".txt"
                    : templateRenderer.render(nameTemplate,
                            context.getVariable());
            generated = generateDocumentService.generateInlineText(
                    context.tenantId(), legacyTemplate, name,
                    scopeType, scopeId, variables);
        } else {
            throw new IllegalStateException("Generate document step '"
                    + context.elementId()
                    + "' has no documentTemplateKey");
        }
        String outputVariable = reference.get(
                SrReferenceKeys.DOCUMENT_OUTPUT_VARIABLE);
        context.set(outputVariable == null || outputVariable.isBlank()
                        ? SrReferenceKeys.VAR_GENERATED_DOCUMENT
                        : outputVariable.trim(),
                generated);
        context.set(SrReferenceKeys.VAR_GENERATED_DOCUMENT_ID,
                generated.get("id"));
        context.set(SrReferenceKeys.VAR_DOCUMENT_NAME, generated.get("name"));
    }

    /** Country/language props may be literals or ${variable} expressions. */
    private String expressionValue(String configured, Context context) {
        if (configured == null || configured.isBlank()) {
            return null;
        }
        String rendered = templateRenderer.render(configured,
                context.getVariable());
        return rendered == null || rendered.isBlank()
                ? null : rendered.trim();
    }

    private void searchDuplicate(SrReference reference, Context context) {
        String fieldsText = reference.get(SrReferenceKeys.DUPLICATE_KEY_FIELDS);
        if (fieldsText == null) {
            throw new IllegalStateException("Search duplicate step '"
                    + context.elementId() + "' has no duplicateKeyFields");
        }
        Map<String, Object> keyValues = new LinkedHashMap<>();
        for (String field : fieldsText.split("[,;]")) {
            String name = field.trim();
            if (!name.isEmpty()) {
                keyValues.put(name, context.getVariable().apply(name));
            }
        }
        List<String> duplicateIds = context.cmmn()
                ? duplicateCaseIds(context, keyValues)
                : duplicateProcessIds(context, keyValues);
        context.set(SrReferenceKeys.VAR_DUPLICATE_COUNT,
                duplicateIds.size());
        context.set(SrReferenceKeys.VAR_DUPLICATE_FOUND,
                !duplicateIds.isEmpty());
        context.set(SrReferenceKeys.VAR_DUPLICATE_IDS,
                duplicateIds);
    }

    private List<String> duplicateCaseIds(Context context,
                                          Map<String, Object> keyValues) {
        var query = cmmnRuntimeService.createCaseInstanceQuery()
                .caseDefinitionKey(context.definitionKey())
                .caseInstanceTenantId(context.tenantId());
        keyValues.forEach((name, value) -> {
            if (value != null) {
                query.variableValueEquals(name, value);
            }
        });
        List<String> ids = new ArrayList<>();
        query.list().forEach(instance -> {
            if (!instance.getId().equals(context.instanceId())) {
                ids.add(instance.getId());
            }
        });
        return ids;
    }

    private List<String> duplicateProcessIds(Context context,
                                             Map<String, Object> keyValues) {
        var query = runtimeService.createProcessInstanceQuery()
                .processDefinitionKey(context.definitionKey());
        // BPMN definitions deploy under a blank engine tenant for the
        // default tenant, so only scope the query for named tenants.
        if (!NotificationDefaults.DEFAULT_TENANT.equals(context.tenantId())) {
            query.processInstanceTenantId(context.tenantId());
        }
        keyValues.forEach((name, value) -> {
            if (value != null) {
                query.variableValueEquals(name, value);
            }
        });
        List<String> ids = new ArrayList<>();
        query.list().forEach(instance -> {
            if (!instance.getId().equals(context.instanceId())) {
                ids.add(instance.getId());
            }
        });
        return ids;
    }

    private void updateVariables(SrReference reference, Context context) {
        String text = reference.get(SrReferenceKeys.UPDATE_VARIABLES);
        if (text == null) {
            throw new IllegalStateException("Update variables step '"
                    + context.elementId() + "' has no updateVariables");
        }
        for (String assignment : text.split("[;\n]")) {
            String trimmed = assignment.trim();
            if (trimmed.isEmpty()) {
                continue;
            }
            int equals = trimmed.indexOf('=');
            if (equals <= 0) {
                throw new IllegalStateException("Update variables assignment '"
                        + trimmed + "' is not name=value");
            }
            String name = trimmed.substring(0, equals).trim();
            String rawValue = trimmed.substring(equals + 1).trim();
            context.set(name, value(rawValue, context));
        }
    }

    private Object value(String rawValue, Context context) {
        String path = templateRenderer.placeholderPath(rawValue);
        if (path != null) {
            return templateRenderer.resolve(path, context.getVariable());
        }
        if (rawValue.contains("${")) {
            return templateRenderer.render(rawValue, context.getVariable());
        }
        if ("true".equals(rawValue) || "false".equals(rawValue)) {
            return Boolean.valueOf(rawValue);
        }
        try {
            return Long.valueOf(rawValue);
        } catch (NumberFormatException notLong) {
            try {
                return Double.valueOf(rawValue);
            } catch (NumberFormatException notDouble) {
                return rawValue;
            }
        }
    }

    private String effectiveTenant(String tenantId) {
        return tenantId == null || tenantId.isBlank()
                ? NotificationDefaults.DEFAULT_TENANT : tenantId;
    }
}
