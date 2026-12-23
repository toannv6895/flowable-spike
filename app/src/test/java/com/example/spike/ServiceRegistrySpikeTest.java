package com.example.spike;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;

import org.flowable.cmmn.api.CmmnRepositoryService;
import org.flowable.cmmn.api.CmmnRuntimeService;
import org.flowable.cmmn.engine.CmmnEngineConfiguration;
import org.flowable.cmmn.api.CmmnTaskService;
import org.flowable.cmmn.api.runtime.CaseInstance;
import org.flowable.dmn.api.DmnDecisionService;
import org.flowable.dmn.api.DmnRepositoryService;
import org.flowable.engine.RuntimeService;
import org.flowable.engine.TaskService;
import org.flowable.engine.runtime.ProcessInstance;
import org.flowable.task.api.Task;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import com.example.spike.web.api.HttpTransport;

// P0 egress: stub transport only, no real socket. Loopback stub hosts are
// exact-allowlisted in this test context; an unresolvable stub host would
// be blocked even when allowlisted, so stubs use 127.0.0.1/localhost.
@SpringBootTest(properties = {
        "spike.customer-service.base-url=http://127.0.0.1",
        "spike.egress.user-defined.allowed-hosts=127.0.0.1,localhost"})
class ServiceRegistrySpikeTest {


    @Autowired
    private RuntimeService runtimeService;
    @Autowired
    private TaskService taskService;
    @Autowired
    private CmmnRuntimeService cmmnRuntimeService;
    @Autowired
    private CmmnTaskService cmmnTaskService;
    @Autowired
    private DmnDecisionService dmnDecisionService;
    @Autowired
    private CmmnRepositoryService cmmnRepositoryService;
    @Autowired
    private CmmnEngineConfiguration cmmnEngineConfiguration;
    @Autowired
    private DmnRepositoryService dmnRepositoryService;

    /**
     * In-process stub transport: this sandbox blocks direct TCP from Java,
     * so the HTTP call is faked at the transport seam. The executor,
     * mapping and task logic under test are the production code paths.
     */
    @TestConfiguration
    static class StubTransportConfig {
        @Bean
        @Primary
        HttpTransport stubTransport() {
            return (method, url, headers, body) -> {
                if (url.endsWith("/customers/C-100")) {
                    return new HttpTransport.Response(200,
                            "{\"name\":\"Acme Ltd\",\"risk\":{\"tier\":\"HIGH\",\"score\":87},\"nickname\":null}");
                }
                if (url.endsWith("/customers/C-200")) {
                    return new HttpTransport.Response(200,
                            "{\"name\":\"Beta GmbH\",\"risk\":{\"tier\":\"LOW\",\"score\":12}}");
                }
                return new HttpTransport.Response(404, "{\"error\":\"not found\"}");
            };
        }
    }

    @BeforeEach
    void deployCase() {
        // CMMN serviceTask is a Flowable extension beyond the CMMN 1.1 XSD,
        // so deploy with schema validation disabled.
        cmmnEngineConfiguration.setDisableCmmnXmlValidation(true);
        cmmnEngineConfiguration.setEnableSafeCmmnXml(false);
        if (dmnRepositoryService.createDecisionQuery().decisionKey("riskDecision").count() == 0) {
            dmnRepositoryService.createDeployment()
                    .addClasspathResource("decisions/risk-decision.dmn.xml")
                    .deploy();
        }
        if (cmmnRepositoryService.createCaseDefinitionQuery().caseDefinitionKey("customerCase").count() == 0) {
            cmmnRepositoryService.createDeployment()
                    .addClasspathResource("cmmn/customer-case.cmmn")
                    .deploy();
        }
    }



    @Test
    void bpmnHighRiskGoesToManualReviewWithMappedVariables() {
        ProcessInstance instance = runtimeService.startProcessInstanceByKey(
                "customerOnboarding", Map.of("customerId", "C-100"));

        Map<String, Object> variables = runtimeService.getVariables(instance.getId());
        assertThat(variables)
                .containsEntry("customerName", "Acme Ltd")
                .containsEntry("riskTier", "HIGH")
                .containsEntry("riskScore", 87L);
        // nickname was JSON null with nullValue=setToNull
        assertThat(variables).containsKey("nickname");
        assertThat(variables.get("nickname")).isNull();

        Task task = taskService.createTaskQuery().processInstanceId(instance.getId()).singleResult();
        assertThat(task).isNotNull();
        assertThat(task.getTaskDefinitionKey()).isEqualTo("manualReview");
    }

    @Test
    void bpmnLowRiskAutoApprovesAndEnds() {
        ProcessInstance instance = runtimeService.startProcessInstanceByKey(
                "customerOnboarding", Map.of("customerId", "C-200"));

        assertThat(runtimeService.createProcessInstanceQuery()
                .processInstanceId(instance.getId()).count()).isZero();
    }

    @Test
    void bpmnUnknownCustomerIsCaughtByErrorBoundary() {
        ProcessInstance instance = runtimeService.startProcessInstanceByKey(
                "customerOnboarding", Map.of("customerId", "C-404"));

        Task task = taskService.createTaskQuery().processInstanceId(instance.getId()).singleResult();
        assertThat(task).isNotNull();
        assertThat(task.getTaskDefinitionKey()).isEqualTo("fixCustomerData");
    }

    @Test
    void cmmnCaseUsesSameServiceRegistryTask() {
        CaseInstance caseInstance = cmmnRuntimeService.createCaseInstanceBuilder()
                .caseDefinitionKey("customerCase")
                .variable("customerId", "C-100")
                .start();

        Map<String, Object> variables = cmmnRuntimeService.getVariables(caseInstance.getId());
        assertThat(variables)
                .containsEntry("customerName", "Acme Ltd")
                .containsEntry("riskTier", "HIGH");

        long reviewTasks = cmmnTaskService.createTaskQuery()
                .caseInstanceId(caseInstance.getId())
                .taskDefinitionKey("reviewTask")
                .count();
        assertThat(reviewTasks).isEqualTo(1);
    }

    @Test
    void dmnDecisionEvaluates() {
        Map<String, Object> result = dmnDecisionService.createExecuteDecisionBuilder()
                .decisionKey("riskDecision")
                .variable("riskTier", "HIGH")
                .execute()
                .get(0);
        assertThat(result).containsEntry("decision", "MANUAL_REVIEW");
    }
}
