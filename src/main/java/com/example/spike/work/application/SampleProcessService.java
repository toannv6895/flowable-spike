package com.example.spike.work.application;

import java.util.LinkedHashMap;
import java.util.Map;

import com.example.spike.form.application.FormDefinitionService;
import com.example.spike.form.domain.FormException;
import com.example.spike.form.domain.FormFields;
import com.example.spike.form.engine.FormReference;
import com.example.spike.sla.application.SlaDefinitionService;
import com.example.spike.sla.domain.SlaException;
import com.example.spike.work.domain.WorkDefaults;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;
import org.flowable.bpmn.model.BpmnModel;
import org.flowable.bpmn.model.UserTask;
import org.flowable.engine.RepositoryService;
import org.flowable.engine.repository.Deployment;
import org.flowable.engine.repository.ProcessDefinition;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Service;

/**
 * Seeded sample process {@code loanApprovalSample}, deployable end to end:
 * a process-scope {@code form:reference} to {@code loanProcessOverview} on
 * the {@code <process>} element, a start event with a {@code form:reference}
 * to the seed form {@code loanApplication} (start form), a review user task
 * with the same
 * form plus {@code sla:reference} to the seed SLA {@code loanApplicationSLA}
 * (completion 4h, 24_7), and an Approve/Reject gateway on the
 * {@code outcome} variable (reject goes to an unassigned rework task with
 * candidate group {@code approvers}, claimable from the Work inbox; the
 * review task stays assigned to {@code olivia}), mirroring the runtime
 * tests.
 *
 * <p>Usage: deployed idempotently at startup for the default tenant (blank
 * Flowable tenant, matching the rest of the spike), or on demand via
 * {@code POST /api/work/sample-process/deploy} for the caller's tenant.
 * Deploying again when the key already exists in the tenant is a no-op
 * returning the existing definition ({@code deployed:false}); an existing
 * definition that predates the process-scope form is redeployed as a new
 * version. For a
 * non-default tenant the seed form/SLA definitions are copied into that
 * tenant first when missing, so the sample runs there too.
 *
 * <p>Try it: {@code GET /api/forms/start/loanApprovalSample}, then
 * {@code POST /api/forms/start/loanApprovalSample/submit}
 * {@code {outcome:"approve", variables:{applicant, amount, loanType,
 * confirmed:true}}}, then {@code GET /api/work/tasks} shows the review task
 * with formKey + SLA, completable via
 * {@code POST /api/forms/tasks/{taskId}/submit}.
 */
@Service
public class SampleProcessService implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(SampleProcessService.class);

    static final String BPMN_XML = """
            <?xml version="1.0" encoding="UTF-8"?>
            <definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL"
                         xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance"
                         xmlns:flowable="http://flowable.org/bpmn"
                         xmlns:form="http://example.com/form"
                         xmlns:sla="http://example.com/sla"
                         targetNamespace="http://example.com/spike">
              <process id="loanApprovalSample" name="Loan approval (sample)" isExecutable="true">
                <extensionElements>
                  <form:reference key="loanProcessOverview"/>
                </extensionElements>
                <startEvent id="start" name="Submit loan application">
                  <extensionElements>
                    <form:reference key="loanApplication"/>
                  </extensionElements>
                </startEvent>
                <sequenceFlow id="f1" sourceRef="start" targetRef="review"/>
                <userTask id="review" name="Review loan application" flowable:assignee="olivia">
                  <extensionElements>
                    <form:reference key="loanApplication"/>
                    <sla:reference key="loanApplicationSLA"/>
                  </extensionElements>
                </userTask>
                <sequenceFlow id="f2" sourceRef="review" targetRef="decision"/>
                <exclusiveGateway id="decision" name="Approved?"/>
                <sequenceFlow id="fApprove" sourceRef="decision" targetRef="approvedEnd">
                  <conditionExpression xsi:type="tFormalExpression">${outcome == 'approve'}</conditionExpression>
                </sequenceFlow>
                <sequenceFlow id="fReject" sourceRef="decision" targetRef="rework">
                  <conditionExpression xsi:type="tFormalExpression">${outcome == 'reject'}</conditionExpression>
                </sequenceFlow>
                <userTask id="rework" name="Rework loan application" flowable:candidateGroups="approvers"/>
                <sequenceFlow id="f3" sourceRef="rework" targetRef="rejectedEnd"/>
                <endEvent id="approvedEnd" name="Approved"/>
                <endEvent id="rejectedEnd" name="Rejected"/>
              </process>
            </definitions>
            """;

    private final RepositoryService repositoryService;
    private final FormDefinitionService formDefinitionService;
    private final SlaDefinitionService slaDefinitionService;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public SampleProcessService(RepositoryService repositoryService,
                                FormDefinitionService formDefinitionService,
                                SlaDefinitionService slaDefinitionService) {
        this.repositoryService = repositoryService;
        this.formDefinitionService = formDefinitionService;
        this.slaDefinitionService = slaDefinitionService;
    }

    /** Startup seed for the default tenant; never fails application startup. */
    @Override
    public void run(ApplicationArguments args) {
        try {
            deploySample(WorkDefaults.DEFAULT_TENANT, WorkDefaults.SYSTEM_ACTOR);
        } catch (RuntimeException e) {
            log.warn("Sample process seed failed: {}", e.getMessage(), e);
        }
    }

    /**
     * Idempotent deploy for a tenant. Returns the definition view with
     * {@code deployed} telling whether this call created it.
     */
    public Map<String, Object> deploySample(String tenantId, String actor) {
        String tenant = tenantId == null || tenantId.isBlank()
                ? WorkDefaults.DEFAULT_TENANT : tenantId;
        ProcessDefinition existing = existingDefinition(tenant);
        if (existing != null && hasProcessScopeForm(existing) && hasCandidateRework(existing)) {
            return view(existing, tenant, false);
        }
        ensureSeedDefinitions(tenant, actor);
        var deploymentBuilder = repositoryService.createDeployment()
                .name(WorkDefaults.SAMPLE_PROCESS_KEY)
                .addString(WorkDefaults.SAMPLE_PROCESS_KEY + ".bpmn20.xml", BPMN_XML);
        if (!WorkDefaults.DEFAULT_TENANT.equals(tenant)) {
            deploymentBuilder.tenantId(tenant);
        }
        Deployment deployment = deploymentBuilder.deploy();
        ProcessDefinition deployed = repositoryService.createProcessDefinitionQuery()
                .deploymentId(deployment.getId())
                .processDefinitionKey(WorkDefaults.SAMPLE_PROCESS_KEY)
                .singleResult();
        return view(deployed, tenant, true);
    }

    private ProcessDefinition existingDefinition(String tenant) {
        return repositoryService.createProcessDefinitionQuery()
                .processDefinitionKey(WorkDefaults.SAMPLE_PROCESS_KEY)
                .latestVersion()
                .list().stream()
                .filter(d -> tenant.equals(effectiveTenant(d.getTenantId())))
                .findFirst()
                .orElse(null);
    }

    private String effectiveTenant(String tenantId) {
        return tenantId == null || tenantId.isBlank() ? WorkDefaults.DEFAULT_TENANT : tenantId;
    }

    /** Copy the seed forms + SLA into the tenant when they are missing there. */
    private void ensureSeedDefinitions(String tenant, String actor) {
        ensureSeedForm(tenant, WorkDefaults.SAMPLE_FORM_KEY);
        ensureSeedForm(tenant, WorkDefaults.SAMPLE_PROCESS_FORM_KEY);
        try {
            slaDefinitionService.getRequired(tenant, WorkDefaults.SAMPLE_SLA_KEY, null);
        } catch (SlaException notFound) {
            var seed = slaDefinitionService.getRequired(
                    WorkDefaults.DEFAULT_TENANT, WorkDefaults.SAMPLE_SLA_KEY, null);
            ObjectNode copy = (ObjectNode) objectMapper.valueToTree(seed);
            copy.put("tenantId", tenant);
            copy.remove("version");
            slaDefinitionService.deploy(tenant, copy,
                    actor == null || actor.isBlank() ? WorkDefaults.SYSTEM_ACTOR : actor);
        }
    }

    /**
     * True when the rework task is already the claimable candidate-group
     * variant; older deployments (rework assigned to olivia) are redeployed
     * as a new version so the claim flow works on existing databases too.
     */
    private boolean hasCandidateRework(ProcessDefinition definition) {
        BpmnModel model = repositoryService.getBpmnModel(definition.getId());
        if (model == null || model.getMainProcess() == null) {
            return false;
        }
        var element = model.getMainProcess().getFlowElement("rework");
        return element instanceof UserTask rework
                && (rework.getAssignee() == null || rework.getAssignee().isBlank())
                && rework.getCandidateGroups() != null
                && rework.getCandidateGroups().contains(WorkDefaults.SAMPLE_CANDIDATE_GROUP);
    }

    /** True when the deployed definition already carries the process-scope form. */
    private boolean hasProcessScopeForm(ProcessDefinition definition) {
        BpmnModel model = repositoryService.getBpmnModel(definition.getId());
        if (model == null || model.getMainProcess() == null) {
            return false;
        }
        FormReference reference = FormReference.fromBpmn(
                model.getMainProcess().getExtensionElements());
        return reference != null && WorkDefaults.SAMPLE_PROCESS_FORM_KEY.equals(reference.key());
    }

    private void ensureSeedForm(String tenant, String formKey) {
        try {
            formDefinitionService.getRequired(tenant, formKey, null);
        } catch (FormException notFound) {
            JsonNode seed = formDefinitionService.getRequired(
                    WorkDefaults.DEFAULT_TENANT, formKey, null);
            ObjectNode copy = ((ObjectNode) seed).deepCopy();
            copy.remove(FormFields.VERSION);
            copy.remove(FormFields.TENANT_ID);
            copy.remove(FormFields.DEPLOYED_AT);
            formDefinitionService.deploy(tenant, copy);
        }
    }

    private Map<String, Object> view(ProcessDefinition definition, String tenant, boolean deployed) {
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("processDefinitionKey", WorkDefaults.SAMPLE_PROCESS_KEY);
        view.put("processDefinitionId", definition == null ? null : definition.getId());
        view.put("version", definition == null ? null : definition.getVersion());
        view.put("tenantId", tenant);
        view.put("deployed", deployed);
        return view;
    }
}
