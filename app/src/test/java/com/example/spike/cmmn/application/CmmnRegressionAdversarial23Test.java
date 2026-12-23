package com.example.spike.cmmn.application;

import com.example.spike.engineshared.application.Step7cDevAFakes;

import com.example.spike.bpmn.application.BpmnDeployValidationGuard;

import com.example.spike.engineshared.application.ModelTypeTaskCompiler;

import com.example.spike.bpmn.application.AdhocSubProcessCompiler;
import com.example.spike.bpmn.application.BpmnRuntimeService;
import com.example.spike.bpmn.application.ChoreographyCompiler;
import com.example.spike.bpmn.application.ComplexGatewayCompiler;
import com.example.spike.bpmn.application.ConversationCompiler;
import com.example.spike.bpmn.application.LinkEventCompiler;
import com.example.spike.bpmn.application.MultipleEventCompiler;
import com.example.spike.bpmn.application.StandardLoopCompiler;
import com.example.spike.dmn.application.ReferencedDecisionDmnEnsurer;
import com.example.spike.engineshared.api.HttpTaskCompiler;
import com.example.spike.engineshared.api.XmlInspector;
import com.example.spike.engineshared.application.ModelingDefinitionService;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import com.example.spike.decisionservice.infrastructure.persistence.DecisionServiceDefinitionEntity;
import com.example.spike.decisionservice.infrastructure.persistence.DecisionServiceDefinitionRepository;
import com.example.spike.design.application.SecurityPolicyService;
import com.example.spike.history.application.HistoryLevelConfigService;
import com.example.spike.engineshared.api.EngineDefinition;
import com.example.spike.engineshared.api.ProblemIds;
import com.example.spike.engineshared.api.AbacPort;
import com.example.spike.engineshared.api.AuthorityPort;
import com.example.spike.bpmn.api.BpmnExecution;
import com.example.spike.cmmn.api.CmmnExecution;
import com.example.spike.engineshared.api.EngineDefinitionReader;
import com.example.spike.security.abac.AbacResourceService;
import com.example.spike.work.application.WorkCreationService;
import org.flowable.cmmn.api.CmmnHistoryService;
import org.flowable.cmmn.api.CmmnRepositoryService;
import org.flowable.cmmn.api.CmmnTaskService;
import org.flowable.cmmn.api.repository.CaseDefinitionQuery;
import org.flowable.engine.HistoryService;
import org.flowable.engine.RepositoryService;
import org.flowable.engine.RuntimeService;
import org.flowable.engine.TaskService;
import org.flowable.engine.repository.Deployment;
import org.flowable.engine.repository.DeploymentBuilder;
import org.flowable.engine.repository.ProcessDefinition;
import org.flowable.engine.repository.ProcessDefinitionQuery;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

/**
 * Wave-1b CMMN dev round 3: cmmn-regression-adversarial-2 (tenant
 * default processTask without fallback: validate valid, deploy 200,
 * start 422 because BPMN deployed blank-tenant while the case runs in
 * explicit "default") and -3 (decisionServiceKey that does not exist,
 * or whose packaged DMN is missing in the tenant, validated valid and
 * failed at start), plus -4 minor (case self-reference blocked its own
 * first deploy). §7.1: valid must mean deployable/startable.
 */
class CmmnRegressionAdversarial23Test {

    private final ObjectMapper mapper = new ObjectMapper();

    // --- adv-2: BPMN deploy pairing + checker exactness ---------------

    private BpmnRuntimeService bpmnRuntime(RepositoryService repository) {
        ModelingDefinitionService definitions =
                mock(ModelingDefinitionService.class);
        when(definitions.getRequired(anyString(), anyString(), anyString()))
                .thenAnswer(invocation -> new EngineDefinition("bpmn",
                        invocation.getArgument(2), "P", 1,
                        invocation.getArgument(0), null,
                        "<definitions/>", Instant.now()));
        LinkEventCompiler link = mock(LinkEventCompiler.class);
        MultipleEventCompiler multiple = mock(MultipleEventCompiler.class);
        ComplexGatewayCompiler complex = mock(ComplexGatewayCompiler.class);
        ChoreographyCompiler choreography =
                mock(ChoreographyCompiler.class);
        ConversationCompiler conversation =
                mock(ConversationCompiler.class);
        StandardLoopCompiler loop = mock(StandardLoopCompiler.class);
        AdhocSubProcessCompiler adhoc = mock(AdhocSubProcessCompiler.class);
        HttpTaskCompiler http = mock(HttpTaskCompiler.class);
        ModelTypeTaskCompiler modelType = mock(ModelTypeTaskCompiler.class);
        when(link.compile(anyString())).thenAnswer(i -> i.getArgument(0));
        when(multiple.compile(anyString()))
                .thenAnswer(i -> i.getArgument(0));
        when(complex.compile(anyString()))
                .thenAnswer(i -> i.getArgument(0));
        when(choreography.compile(anyString(), anyString(), any()))
                .thenAnswer(i -> i.getArgument(0));
        when(conversation.compile(anyString(), anyString(), any()))
                .thenAnswer(i -> i.getArgument(0));
        when(loop.compile(anyString())).thenAnswer(i -> i.getArgument(0));
        when(adhoc.compile(anyString())).thenAnswer(i -> i.getArgument(0));
        when(http.compile(anyString())).thenAnswer(i -> i.getArgument(0));
        when(modelType.compile(anyString()))
                .thenAnswer(i -> i.getArgument(0));
        HistoryLevelConfigService history =
                mock(HistoryLevelConfigService.class);
        when(history.applyToXml(anyString(), anyString(), anyString(),
                anyString())).thenAnswer(i -> i.getArgument(3));
        ReferencedDecisionDmnEnsurer ensurer =
                mock(ReferencedDecisionDmnEnsurer.class);
        when(ensurer.acquireTenantLock(anyString()))
                .thenReturn(() -> { });
        when(ensurer.ensureForXmlTracked(anyString(), anyString()))
                .thenReturn(List.of());
        return new BpmnRuntimeService(definitions, link, multiple, complex,
                choreography, conversation, loop, adhoc, http, modelType,
                ensurer,
                mock(AbacPort.class),
                mock(BpmnDeployValidationGuard.class),
                mock(AuthorityPort.class), repository,
                mock(RuntimeService.class), mock(TaskService.class),
                mock(CmmnTaskService.class),
                Step7cDevAFakes.historyLevels(history), mock(HistoryService.class),
                mock(CmmnHistoryService.class));
    }

    private DeploymentBuilder deploymentBuilder(
            RepositoryService repository) {
        DeploymentBuilder builder = mock(DeploymentBuilder.class);
        Deployment deployment = mock(Deployment.class);
        when(deployment.getId()).thenReturn("dep1");
        when(builder.name(anyString())).thenReturn(builder);
        when(builder.addString(anyString(), anyString()))
                .thenReturn(builder);
        when(builder.tenantId(anyString())).thenReturn(builder);
        when(builder.deploy()).thenReturn(deployment);
        when(repository.createDeployment()).thenReturn(builder);
        ProcessDefinitionQuery query = mock(ProcessDefinitionQuery.class);
        when(query.deploymentId(anyString())).thenReturn(query);
        when(query.processDefinitionKey(anyString())).thenReturn(query);
        when(query.singleResult()).thenReturn(null);
        when(repository.createProcessDefinitionQuery()).thenReturn(query);
        return builder;
    }

    @Test
    void bpmnDeployInDefaultTenantPublishesBlankAndExplicitCopies() {
        RepositoryService repository = mock(RepositoryService.class);
        DeploymentBuilder builder = deploymentBuilder(repository);
        bpmnRuntime(repository).deploy("default", "armyProc");
        // Blank copy for Work/Form/SLA + explicit "default" copy so a
        // CMMN process task without fallback resolves in its tenant.
        verify(builder, times(2)).deploy();
        verify(builder, times(1)).tenantId("default");
    }

    @Test
    void bpmnDeployInNamedTenantPublishesOneCopy() {
        RepositoryService repository = mock(RepositoryService.class);
        DeploymentBuilder builder = deploymentBuilder(repository);
        bpmnRuntime(repository).deploy("acme", "armyProc");
        verify(builder, times(1)).deploy();
        verify(builder, times(1)).tenantId("acme");
        verify(builder, never()).tenantId("default");
    }

    @Test
    void processDeployedQueriesExactCaseTenantNotBlank() {
        RepositoryService repository = mock(RepositoryService.class);
        ProcessDefinitionQuery query = mock(ProcessDefinitionQuery.class);
        when(query.processDefinitionKey(anyString())).thenReturn(query);
        when(query.processDefinitionTenantId(anyString()))
                .thenReturn(query);
        when(query.count()).thenReturn(0L);
        when(repository.createProcessDefinitionQuery()).thenReturn(query);
        var checker = new CmmnReferenceChecker(null, null, null, null,
                null, repository, null, null, null, null);
        // Blank-only legacy deployment no longer reads as deployed for
        // a default-tenant case: validate must say redeploy, not green.
        assertThat(checker.processDeployed("default", "armyProc"))
                .isFalse();
        verify(query).processDefinitionTenantId("default");
        verify(query, never()).processDefinitionWithoutTenantId();
        when(query.count()).thenReturn(1L);
        assertThat(checker.processDeployed("default", "armyProc"))
                .isTrue();
        assertThat(checker.processDeployed(null, "armyProc")).isTrue();
    }

    @Test
    void workCatalogDedupesBlankAndDefaultCopies() {
        RepositoryService repository = mock(RepositoryService.class);
        ProcessDefinition blank = processDefinition("armyProc", null, 2);
        ProcessDefinition explicit =
                processDefinition("armyProc", "default", 2);
        ProcessDefinition other = processDefinition("otherProc", null, 1);
        ProcessDefinition foreign =
                processDefinition("foreignProc", "acme", 1);
        ProcessDefinitionQuery query = mock(ProcessDefinitionQuery.class);
        when(query.latestVersion()).thenReturn(query);
        when(query.list()).thenReturn(
                List.of(explicit, blank, other, foreign));
        when(repository.createProcessDefinitionQuery()).thenReturn(query);
        CmmnRepositoryService cmmn = mock(CmmnRepositoryService.class);
        CaseDefinitionQuery caseQuery = mock(CaseDefinitionQuery.class);
        when(caseQuery.latestVersion()).thenReturn(caseQuery);
        when(caseQuery.list()).thenReturn(List.of());
        when(cmmn.createCaseDefinitionQuery()).thenReturn(caseQuery);
        var service = new WorkCreationService(repository,
                mock(RuntimeService.class), cmmn,
                mock(org.flowable.cmmn.api.CmmnRuntimeService.class),
                mock(EngineDefinitionReader.class),
                mock(BpmnExecution.class),
                mock(CmmnExecution.class));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> items = (List<Map<String, Object>>)
                service.definitions("default").get("items");
        assertThat(items).extracting(item -> item.get("key"))
                .containsExactlyInAnyOrder("armyProc", "otherProc");
    }

    private ProcessDefinition processDefinition(String key, String tenant,
                                                int version) {
        ProcessDefinition definition = mock(ProcessDefinition.class);
        when(definition.getKey()).thenReturn(key);
        when(definition.getName()).thenReturn(key);
        when(definition.getTenantId()).thenReturn(tenant);
        when(definition.getVersion()).thenReturn(version);
        when(definition.getId()).thenReturn(key + ":" + version + ":"
                + tenant);
        return definition;
    }

    // --- adv-3: decision service validation ---------------------------

    private CmmnValidator validator(
            CmmnReferenceChecker.DecisionServiceReference service,
            boolean decisionExists, boolean decisionIdExists) {
        var checker = new CmmnReferenceChecker(null, null, null, null) {
            @Override
            public DecisionServiceReference decisionService(String t,
                                                            String k) {
                return service;
            }

            @Override
            public boolean decisionExists(String t, String k) {
                return decisionExists;
            }

            @Override
            public boolean decisionTableHasDecision(String t, String d,
                                                    String id) {
                return decisionIdExists;
            }

            @Override
            public boolean formExists(String t, String k) {
                return true;
            }

            @Override
            public boolean slaExists(String t, String k) {
                return true;
            }

            @Override
            public boolean pageExists(String t, String k) {
                return true;
            }
        };
        return new CmmnValidator(new XmlInspector(), checker, new ModelTypeTaskCompiler());
    }

    private static String serviceXml(String caseKey, String serviceKey) {
        return """
                <definitions xmlns="http://www.omg.org/spec/CMMN/20151109/MODEL"
                    xmlns:flowable="http://flowable.org/cmmn"
                    xmlns:sr="http://example.com/sr"
                    targetNamespace="http://example.com/spike">
                  <case id="%s" name="%s"><casePlanModel id="plan">
                    <planItem id="pi_task1" definitionRef="task1"/>
                    <decisionTask id="task1" name="D">
                      <extensionElements>
                        <sr:reference decisionServiceKey="%s"/>
                      </extensionElements>
                    </decisionTask>
                  </casePlanModel></case>
                </definitions>
                """.formatted(caseKey, caseKey, serviceKey);
    }

    private tools.jackson.databind.JsonNode serviceContent(String key)
            throws Exception {
        return mapper.readTree("""
                {"nodes":[{"id":"task1","type":"decisionTask","label":"D",
                  "props":{"decisionServiceKey":"%s"}}],"edges":[]}
                """.formatted(key));
    }

    @Test
    void unknownDecisionServiceIsValidateErrorDeduped() throws Exception {
        var problems = validator(
                new CmmnReferenceChecker.DecisionServiceReference(false,
                        List.of()), true, true)
                .validateProblems("army-cmmn-dev", "armyCase",
                        serviceContent("armyNoSuchSvc"),
                        serviceXml("armyCase", "armyNoSuchSvc"));
        assertThat(problems.stream().filter(problem -> ProblemIds
                .CMMN_DECISION_SERVICE_NOT_FOUND.equals(problem.id()))
                .count()).isEqualTo(1);
        assertThat(problems).anyMatch(problem -> ProblemIds
                .CMMN_DECISION_SERVICE_NOT_FOUND.equals(problem.id())
                && problem.isError()
                && problem.message().contains("armyNoSuchSvc")
                && problem.message().contains("create the decision"
                        + " service"));
    }

    @Test
    void packagedDecisionMissingInTenantIsValidateError()
            throws Exception {
        var service = new CmmnReferenceChecker.DecisionServiceReference(
                true, List.of(new CmmnReferenceChecker.PackagedDecision(
                        "loanDecision", null)));
        var problems = validator(service, false, true).validateProblems(
                "army-cmmn-dev", "armyCase",
                serviceContent("loanDecisionService"),
                serviceXml("armyCase", "loanDecisionService"));
        assertThat(problems).anyMatch(problem -> ProblemIds
                .CMMN_DECISION_SERVICE_DECISION_NOT_FOUND
                .equals(problem.id()) && problem.isError()
                && problem.message().contains("loanDecisionService")
                && problem.message().contains("loanDecision"));
    }

    @Test
    void packagedSubDecisionMissingIsValidateError() throws Exception {
        var service = new CmmnReferenceChecker.DecisionServiceReference(
                true, List.of(new CmmnReferenceChecker.PackagedDecision(
                        "loanDecision", "riskTierDecision")));
        var problems = validator(service, true, false).validateProblems(
                "army-cmmn-dev", "armyCase",
                serviceContent("loanDecisionService"),
                serviceXml("armyCase", "loanDecisionService"));
        assertThat(problems).anyMatch(problem -> ProblemIds
                .CMMN_DECISION_SERVICE_DECISION_NOT_FOUND
                .equals(problem.id()) && problem.isError()
                && problem.message().contains("riskTierDecision"));
    }

    @Test
    void emptyDecisionServiceIsValidateError() throws Exception {
        var service = new CmmnReferenceChecker.DecisionServiceReference(
                true, List.of());
        var problems = validator(service, true, true).validateProblems(
                "army-cmmn-dev", "armyCase",
                serviceContent("armyEmptySvc"),
                serviceXml("armyCase", "armyEmptySvc"));
        assertThat(problems).anyMatch(problem -> ProblemIds
                .CMMN_DECISION_SERVICE_EMPTY.equals(problem.id())
                && problem.isError());
    }

    @Test
    void existingServiceWithPackagedDecisionHasNoProblem()
            throws Exception {
        var service = new CmmnReferenceChecker.DecisionServiceReference(
                true, List.of(new CmmnReferenceChecker.PackagedDecision(
                        "loanDecision", null)));
        var problems = validator(service, true, true).validateProblems(
                "army-cmmn-dev", "armyCase",
                serviceContent("loanDecisionService"),
                serviceXml("armyCase", "loanDecisionService"));
        assertThat(problems).noneMatch(problem -> problem.id()
                .contains("DECISION_SERVICE"));
    }

    @Test
    void xmlOnlyDecisionServiceReferenceIsChecked() throws Exception {
        var content = mapper.readTree("""
                {"nodes":[{"id":"task1","type":"decisionTask","label":"D",
                  "props":{}}],"edges":[]}
                """);
        var problems = validator(
                new CmmnReferenceChecker.DecisionServiceReference(false,
                        List.of()), true, true)
                .validateProblems("army-cmmn-dev", "armyCase", content,
                        serviceXml("armyCase", "armyXmlOnlySvc"));
        assertThat(problems).anyMatch(problem -> ProblemIds
                .CMMN_DECISION_SERVICE_NOT_FOUND.equals(problem.id())
                && problem.isError()
                && problem.message().contains("armyXmlOnlySvc"));
    }

    @Test
    void checkerReadsRegistrySeedAndSoftDelete() {
        DecisionServiceDefinitionRepository repository =
                mock(DecisionServiceDefinitionRepository.class);
        var checker = new CmmnReferenceChecker(null, null, null, null,
                null, null, null, null,
                Step7cDevAFakes.decisionCatalog(repository),
                Step7cDevAFakes.decisionServiceCatalog(repository));
        when(repository
                .findByTenantIdAndDecisionServiceKeyOrderByVersionDesc(
                        "acme", "loanDecisionService"))
                .thenReturn(List.of());
        // Seed counts as existing before first use, packaged DMN named.
        var seed = checker.decisionService("acme", "loanDecisionService");
        assertThat(seed.exists()).isTrue();
        assertThat(seed.packaged()).extracting(
                CmmnReferenceChecker.PackagedDecision::decisionKey)
                .containsExactly("loanDecision");
        when(repository
                .findByTenantIdAndDecisionServiceKeyOrderByVersionDesc(
                        "acme", "armySvc"))
                .thenReturn(List.of());
        assertThat(checker.decisionService("acme", "armySvc").exists())
                .isFalse();
        var entity = new DecisionServiceDefinitionEntity("id1", "acme",
                "armySvc", "Svc", 2,
                "{\"outputDecisions\":[{\"decisionKey\":\"armyDmn\","
                        + "\"decisionId\":\"sub\"}]}",
                Instant.now());
        when(repository
                .findByTenantIdAndDecisionServiceKeyOrderByVersionDesc(
                        "acme", "armySvc"))
                .thenReturn(List.of(entity));
        var found = checker.decisionService("acme", "armySvc");
        assertThat(found.exists()).isTrue();
        assertThat(found.packaged()).containsExactly(
                new CmmnReferenceChecker.PackagedDecision("armyDmn",
                        "sub"));
        entity.setDeleted(true);
        assertThat(checker.decisionService("acme", "armySvc").exists())
                .isFalse();
    }

    // --- adv-4: self-reference ----------------------------------------

    @Test
    void caseSelfReferenceWarnsInsteadOfBlockingFirstDeploy()
            throws Exception {
        var checker = new CmmnReferenceChecker(null, null, null, null) {
            @Override
            public boolean caseExists(String t, String k) {
                return false;
            }

            @Override
            public boolean caseDeployed(String t, String k) {
                return false;
            }

            @Override
            public boolean formExists(String t, String k) {
                return true;
            }

            @Override
            public boolean slaExists(String t, String k) {
                return true;
            }

            @Override
            public boolean pageExists(String t, String k) {
                return true;
            }
        };
        var content = mapper.readTree("""
                {"nodes":[{"id":"task1","type":"caseTask","label":"C",
                  "props":{"caseRef":"armySelfCase"}}],"edges":[]}
                """);
        String xml = """
                <definitions xmlns="http://www.omg.org/spec/CMMN/20151109/MODEL"
                    xmlns:flowable="http://flowable.org/cmmn"
                    targetNamespace="http://example.com/spike">
                  <case id="armySelfCase" name="S"><casePlanModel id="plan">
                    <planItem id="pi_task1" definitionRef="task1"/>
                    <caseTask id="task1" name="C"
                        flowable:caseRef="armySelfCase"/>
                  </casePlanModel></case>
                </definitions>
                """;
        var problems = new CmmnValidator(new XmlInspector(), checker, new ModelTypeTaskCompiler())
                .validateProblems("army-cmmn-dev", "armySelfCase", content, xml);
        assertThat(problems.stream().filter(problem -> ProblemIds
                .CMMN_CASE_SELF_REFERENCE.equals(problem.id())).count())
                .isEqualTo(1);
        assertThat(problems).noneMatch(problem -> problem.isError()
                && problem.id().contains("_REFERENCE_"));
        // Another undeployed case still blocks (no blanket pass).
        var other = mapper.readTree("""
                {"nodes":[{"id":"task1","type":"caseTask","label":"C",
                  "props":{"caseRef":"armyOtherCase"}}],"edges":[]}
                """);
        assertThat(new CmmnValidator(new XmlInspector(), checker, new ModelTypeTaskCompiler())
                .validateProblems("army-cmmn-dev", "armySelfCase", other, null))
                .anyMatch(problem -> problem.isError()
                        && problem.id().contains("_REFERENCE_"));
    }
}
