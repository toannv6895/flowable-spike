package com.example.spike.work.application;

import java.util.LinkedHashMap;
import java.util.Map;

import com.example.spike.form.api.FormDefinitions;
import com.example.spike.form.api.FormException;
import com.example.spike.form.api.FormFields;
import com.example.spike.form.api.FormReference;
import com.example.spike.work.domain.WorkDefaults;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;
import org.flowable.cmmn.api.CmmnRepositoryService;
import org.flowable.common.engine.impl.identity.Authentication;
import org.flowable.cmmn.api.CmmnRuntimeService;
import org.flowable.cmmn.api.repository.CaseDefinition;
import org.flowable.cmmn.api.runtime.CaseInstance;
import org.flowable.cmmn.model.CmmnModel;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Service;

/**
 * Seeded sample case {@code loanCaseSample}, mirroring the sample process:
 * a case-scope {@code form:reference} to {@code loanCaseOverview} on the
 * CMMN {@code <case>} element (the place the Flowable CMMN model parses
 * extension elements into {@code Case.getExtensionElements()}, same as
 * case-scope SLA references) and a review human task carrying the seed
 * {@code loanApplication} task form.
 *
 * <p>Deployed idempotently at startup for the default tenant, or on demand
 * via {@code POST /api/work/sample-case/deploy} for the caller's tenant
 * (seed forms are copied into that tenant first when missing). An existing
 * definition that predates the case-scope form is redeployed as a new
 * version. {@code POST /api/work/sample-case/start} deploys if needed and
 * starts an instance with sample variables.
 */
@Service
public class SampleCaseService implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(SampleCaseService.class);

    static final String CMMN_XML = """
            <?xml version="1.0" encoding="UTF-8"?>
            <definitions xmlns="http://www.omg.org/spec/CMMN/20151109/MODEL"
                         xmlns:flowable="http://flowable.org/cmmn"
                         xmlns:form="http://example.com/form"
                         targetNamespace="http://example.com/spike">
              <case id="loanCaseSample" name="Loan case">
                <extensionElements>
                  <form:reference key="loanCaseOverview"/>
                </extensionElements>
                <casePlanModel id="loanCasePlan" name="Loan case plan">
                  <planItem id="planItemReview" definitionRef="reviewCaseTask"/>
                  <humanTask id="reviewCaseTask" name="Review loan case" flowable:assignee="olivia">
                    <extensionElements>
                      <form:reference key="loanApplication"/>
                    </extensionElements>
                  </humanTask>
                </casePlanModel>
              </case>
            </definitions>
            """;

    private final CmmnRepositoryService cmmnRepositoryService;
    private final CmmnRuntimeService cmmnRuntimeService;
    private final FormDefinitions formDefinitionService;
    private final SampleGate sampleGate;

    @org.springframework.beans.factory.annotation.Autowired
    public SampleCaseService(CmmnRepositoryService cmmnRepositoryService,
                             CmmnRuntimeService cmmnRuntimeService,
                             FormDefinitions formDefinitionService,
                             SampleGate sampleGate) {
        this.cmmnRepositoryService = cmmnRepositoryService;
        this.cmmnRuntimeService = cmmnRuntimeService;
        this.formDefinitionService = formDefinitionService;
        this.sampleGate = sampleGate;
    }

    /** Manual construction (tests): sample enabled. */
    public SampleCaseService(CmmnRepositoryService cmmnRepositoryService,
                             CmmnRuntimeService cmmnRuntimeService,
                             FormDefinitions formDefinitionService) {
        this(cmmnRepositoryService, cmmnRuntimeService, formDefinitionService,
                new SampleGate(true));
    }

    public boolean sampleEnabled() {
        return sampleGate.enabled();
    }

    /**
     * Startup seed for the default tenant; no-op when the sample gate
     * is off (outside dev, design §3.5); never fails startup.
     */
    @Override
    public void run(ApplicationArguments args) {
        if (!sampleGate.enabled()) {
            return;
        }
        try {
            deploySample(WorkDefaults.DEFAULT_TENANT);
        } catch (RuntimeException e) {
            log.warn("Sample case seed failed: {}", e.getMessage(), e);
        }
    }

    /**
     * Idempotent deploy for a tenant. Returns the definition view with
     * {@code deployed} telling whether this call created it.
     */
    public Map<String, Object> deploySample(String tenantId) {
        if (!sampleGate.enabled()) {
            throw new com.example.spike.work.api.WorkException(
                    "NOT_FOUND", 404, "Not found");
        }
        String tenant = effectiveTenant(tenantId);
        CaseDefinition existing = existingDefinition(tenant);
        if (existing != null && hasCaseScopeForm(existing)) {
            return view(existing, tenant, false);
        }
        ensureSeedForms(tenant);
        var deploymentBuilder = cmmnRepositoryService.createDeployment()
                .name(WorkDefaults.SAMPLE_CASE_KEY)
                .addString(WorkDefaults.SAMPLE_CASE_KEY + ".cmmn", CMMN_XML);
        if (!WorkDefaults.DEFAULT_TENANT.equals(tenant)) {
            deploymentBuilder.tenantId(tenant);
        }
        var deployment = deploymentBuilder.deploy();
        CaseDefinition deployed = cmmnRepositoryService.createCaseDefinitionQuery()
                .deploymentId(deployment.getId())
                .caseDefinitionKey(WorkDefaults.SAMPLE_CASE_KEY)
                .singleResult();
        return view(deployed, tenant, true);
    }

    /** Deploy if needed, then start a sample case instance for the tenant. */
    public Map<String, Object> startSample(String tenantId) {
        return startSample(tenantId, null);
    }

    /** Start as the caller so startedBy/For-me/audit attribute them. */
    public Map<String, Object> startSample(String tenantId, String userId) {
        String tenant = effectiveTenant(tenantId);
        deploySample(tenant);
        Map<String, Object> variables = new LinkedHashMap<>();
        variables.put("applicant", "Olivia");
        variables.put("amount", 50000);
        variables.put("loanType", "personal");
        if (userId != null && !userId.isBlank()) {
            variables.put("initiator", userId);
        }
        var builder = cmmnRuntimeService.createCaseInstanceBuilder()
                .caseDefinitionKey(WorkDefaults.SAMPLE_CASE_KEY)
                .variables(variables);
        if (!WorkDefaults.DEFAULT_TENANT.equals(tenant)) {
            builder.tenantId(tenant);
        }
        CaseInstance instance;
        Authentication.setAuthenticatedUserId(userId);
        try {
            instance = builder.start();
        } finally {
            Authentication.setAuthenticatedUserId(null);
        }
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("caseInstanceId", instance.getId());
        view.put("caseDefinitionKey", WorkDefaults.SAMPLE_CASE_KEY);
        view.put("name", instance.getName());
        view.put("tenantId", tenant);
        return view;
    }

    private CaseDefinition existingDefinition(String tenant) {
        return cmmnRepositoryService.createCaseDefinitionQuery()
                .caseDefinitionKey(WorkDefaults.SAMPLE_CASE_KEY)
                .latestVersion()
                .list().stream()
                .filter(d -> tenant.equals(effectiveTenant(d.getTenantId())))
                .findFirst()
                .orElse(null);
    }

    /** True when the deployed definition already carries the case-scope form. */
    private boolean hasCaseScopeForm(CaseDefinition definition) {
        CmmnModel model = cmmnRepositoryService.getCmmnModel(definition.getId());
        if (model == null || model.getPrimaryCase() == null) {
            return false;
        }
        FormReference reference = FormReference.fromCmmn(
                model.getPrimaryCase().getExtensionElements());
        return reference != null && WorkDefaults.SAMPLE_CASE_FORM_KEY.equals(reference.key());
    }

    /** Copy the seed forms into the tenant when they are missing there. */
    private void ensureSeedForms(String tenant) {
        ensureSeedForm(tenant, WorkDefaults.SAMPLE_FORM_KEY);
        ensureSeedForm(tenant, WorkDefaults.SAMPLE_CASE_FORM_KEY);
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

    private String effectiveTenant(String tenantId) {
        return tenantId == null || tenantId.isBlank() ? WorkDefaults.DEFAULT_TENANT : tenantId;
    }

    private Map<String, Object> view(CaseDefinition definition, String tenant, boolean deployed) {
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("caseDefinitionKey", WorkDefaults.SAMPLE_CASE_KEY);
        view.put("caseDefinitionId", definition == null ? null : definition.getId());
        view.put("version", definition == null ? null : definition.getVersion());
        view.put("tenantId", tenant);
        view.put("deployed", deployed);
        return view;
    }
}
