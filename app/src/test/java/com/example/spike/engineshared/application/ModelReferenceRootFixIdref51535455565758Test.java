package com.example.spike.engineshared.application;

import com.example.spike.dmn.application.DmnDeployValidationGuard;

import com.example.spike.cmmn.application.CmmnDeployValidationGuard;

import com.example.spike.bpmn.application.BpmnDeployValidationGuard;

import com.example.spike.engineshared.api.EngineDefinitionReader;

import com.example.spike.bpmn.application.AdhocSubProcessCompiler;
import com.example.spike.bpmn.application.BpmnRuntimeService;
import com.example.spike.bpmn.application.BpmnValidator;
import com.example.spike.bpmn.application.ChoreographyCompiler;
import com.example.spike.bpmn.application.ComplexGatewayCompiler;
import com.example.spike.bpmn.application.ConversationCompiler;
import com.example.spike.bpmn.application.LinkEventCompiler;
import com.example.spike.bpmn.application.MultipleEventCompiler;
import com.example.spike.bpmn.application.StandardLoopCompiler;
import com.example.spike.cmmn.application.CaseDataContractEnforcer;
import com.example.spike.cmmn.application.CaseFileCompiler;
import com.example.spike.cmmn.application.CaseRoleEnforcer;
import com.example.spike.cmmn.application.CmmnConditionEvaluator;
import com.example.spike.cmmn.application.CmmnReferenceChecker;
import com.example.spike.cmmn.application.CmmnRuntimeService;
import com.example.spike.cmmn.application.CmmnValidator;
import com.example.spike.cmmn.application.DiscretionaryItemCompiler;
import com.example.spike.cmmn.application.GenericEventListenerRegistrar;
import com.example.spike.dmn.application.DmnDecisionServiceCompiler;
import com.example.spike.dmn.application.DmnRuntimeService;
import com.example.spike.dmn.application.ReferencedDecisionDmnEnsurer;
import com.example.spike.engineshared.api.HttpTaskCompiler;
import com.example.spike.engineshared.api.SrReferenceResolverPort;
import com.example.spike.engineshared.api.XmlInspector;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import com.example.spike.design.application.SecurityPolicyService;
import com.example.spike.engineshared.api.AbacPort;
import com.example.spike.engineshared.api.AuthorityPort;
import com.example.spike.engineshared.api.SequencePort;
import com.example.spike.history.application
        .HistoryLevelConfigService;
import com.example.spike.engineshared.api.EngineDefinition;
import com.example.spike.engineshared.api.EngineException;
import com.example.spike.engineshared.api.ProblemIds;
import com.example.spike.engineshared.api.ValidationProblem;
import com.example.spike.security.abac.AbacResourceService;
import org.flowable.cmmn.api.CmmnHistoryService;
import org.flowable.cmmn.api.CmmnRepositoryService;
import org.flowable.cmmn.api.CmmnTaskService;
import org.flowable.cmmn.api.repository.CaseDefinitionQuery;
import org.flowable.cmmn.api.repository.CmmnDeployment;
import org.flowable.cmmn.api.repository.CmmnDeploymentBuilder;
import org.flowable.dmn.api.DmnDecisionQuery;
import org.flowable.dmn.api.DmnDecisionService;
import org.flowable.dmn.api.DmnDeployment;
import org.flowable.dmn.api.DmnDeploymentBuilder;
import org.flowable.dmn.api.DmnRepositoryService;
import org.flowable.engine.HistoryService;
import org.flowable.engine.RepositoryService;
import org.flowable.engine.RuntimeService;
import org.flowable.engine.TaskService;
import org.flowable.engine.repository.Deployment;
import org.flowable.engine.repository.DeploymentBuilder;
import org.flowable.engine.repository.ProcessDefinition;
import org.flowable.engine.repository.ProcessDefinitionQuery;
import org.flowable.engine.runtime.ProcessInstance;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

/**
 * Permanent regression MRR-324..330 (IDREF51 reopen minor
 * assurance, IDREF53-58 major assurance): scanner metadata
 * vendor/lookalike, strip governing không cổng keyword, ensure
 * tracked mọi đường, namespace chéo document, conflict chéo mọi
 * attr governing, start auto-deploy rollback, rollback đồng thời
 * không xoá DMN của start thành công khác.
 */
class ModelReferenceRootFixIdref51535455565758Test {

    private final ObjectMapper mapper = new ObjectMapper();

    private static String bpmnXml(String inner) {
        return "<?xml version=\"1.0\"?>"
                + "<definitions xmlns=\"http://www.omg.org/spec/BPMN/20100524/MODEL\" "
                + "xmlns:flowable=\"http://flowable.org/bpmn\" "
                + "xmlns:sr=\"http://example.org/sr\" "
                + "xmlns:vendor=\"http://example.org/vendor\" "
                + "xmlns:look=\"http://vendor/BPMN/20100524/MODEL-x\" "
                + "xmlns:cmmn=\"http://www.omg.org/spec/CMMN/20151109/MODEL\" "
                + "targetNamespace=\"http://example.org/army\">"
                + "<process id=\"rootFix6Proc\" isExecutable=\"true\">"
                + inner + "</process></definitions>";
    }

    private static String flow(String taskXml) {
        return "<startEvent id=\"start\"/>" + taskXml
                + "<endEvent id=\"end\"/>"
                + "<sequenceFlow id=\"f1\" sourceRef=\"start\" targetRef=\"t1\"/>"
                + "<sequenceFlow id=\"f2\" sourceRef=\"t1\" targetRef=\"end\"/>";
    }

    private static String cmmnXml(String inner) {
        return "<cmmn:definitions "
                + "xmlns:cmmn=\"http://www.omg.org/spec/CMMN/20151109/MODEL\" "
                + "xmlns:flowable=\"http://flowable.org/cmmn\" "
                + "xmlns:sr=\"http://example.org/sr\" "
                + "xmlns:vendor=\"http://example.org/vendor\" "
                + "xmlns:lookc=\"http://vendor/CMMN/20151109/MODEL-x\" "
                + "xmlns:bpmn=\"http://www.omg.org/spec/BPMN/20100524/MODEL\" "
                + "id=\"Defs\" targetNamespace=\"http://example.org/army\">"
                + "<cmmn:case id=\"c1\"><cmmn:casePlanModel id=\"plan\">"
                + "<cmmn:planItem id=\"pi1\" definitionRef=\"t1\"/>"
                + inner + "</cmmn:casePlanModel></cmmn:case>"
                + "</cmmn:definitions>";
    }

    private BpmnValidator bpmnValidator() {
        EngineDefinitionReader definitions =
                mock(EngineDefinitionReader.class);
        when(definitions
                .latestReferenceRow(
                        anyString(), anyString(), anyString()))
                .thenAnswer(inv -> "loanDecision".equals(
                        inv.getArgument(2))
                        ? Optional.of(new EngineDefinitionReader.ReferenceRow("dmn", "loanDecision", 1, null, null))
                        : Optional.empty());
        return new BpmnValidator(new XmlInspector(), null, null,
                null, definitions);
    }

    private List<ValidationProblem> validateBpmn(String content,
            String xml) throws Exception {
        return bpmnValidator().validateProblems("default", "rootFix6Proc",
                mapper.readTree(content), xml);
    }

    private List<ValidationProblem> validateBpmnXmlOnly(String xml)
            throws Exception {
        return validateBpmn("{\"nodes\":[],\"edges\":[]}", xml);
    }

    private CmmnValidator cmmnValidator() {
        ModelingDefinitionService definitions =
                mock(ModelingDefinitionService.class);
        when(definitions.exists(anyString(), anyString(), anyString()))
                .thenAnswer(inv -> "childProc".equals(
                        inv.getArgument(2))
                        || "loanDecision".equals(inv.getArgument(2)));
        return new CmmnValidator(new XmlInspector(),
                new CmmnReferenceChecker(definitions, null, null,
                        null, null, null, null), new ModelTypeTaskCompiler());
    }

    private List<ValidationProblem> validateCmmn(String content,
            String xml) throws Exception {
        return cmmnValidator().validateProblems("default", "c1",
                mapper.readTree(content), xml);
    }

    private List<ValidationProblem> validateCmmnXmlOnly(String xml)
            throws Exception {
        return validateCmmn(
                "{\"nodes\":[],\"edges\":[],\"sentries\":[],"
                        + "\"caseProps\":{}}", xml);
    }

    private List<ValidationProblem> validateCmmnGraph(String type,
            String xml) throws Exception {
        return validateCmmn("{\"nodes\":[{\"id\":\"t1\",\"type\":\""
                + type + "\",\"props\":{}}],\"edges\":[],"
                + "\"sentries\":[],\"caseProps\":{}}", xml);
    }

    private ReferencedDecisionDmnEnsurer ensurer(
            DmnRuntimeService dmnRuntime) {
        var decisions = mock(com.example.spike.decisionservice
                .infrastructure.persistence
                .DecisionServiceDefinitionRepository.class);
        var definitions = mock(EngineDefinitionReader.class);
        when(definitions
                .latestReferenceRow(
                        anyString(), anyString(), anyString()))
                .thenReturn(Optional.of(new EngineDefinitionReader.ReferenceRow("dmn", "loanDecision", 1, null, null)));
        return new ReferencedDecisionDmnEnsurer(
                Step7cDevAFakes.decisionServiceCatalog(decisions),
                definitions, dmnRuntime,
                mock(com.example.spike.engineshared.api.SrReferenceResolverPort.class));
    }

    // ---------- IDREF51 / MRR-324: scanner metadata ----------

    @Test
    void cmmnVendorLookalikeExtensionMetadataNoMismatch()
            throws Exception {
        String xml = cmmnXml("<cmmn:humanTask id=\"t1\">"
                + "<cmmn:extensionElements>"
                + "<lookc:decisionTask id=\"v1\" "
                + "decisionRef=\"ghostDecision\"/>"
                + "<vendor:decisionTask id=\"v2\" "
                + "decisionRef=\"ghostDecision\"/>"
                + "<vendor:serviceTask id=\"v4\"/>"
                + "</cmmn:extensionElements>"
                + "<vendor:extensionElements>"
                + "<decisionTask id=\"v3\" "
                + "decisionRef=\"ghostDecision\"/>"
                + "</vendor:extensionElements>"
                + "</cmmn:humanTask>");
        var problems = validateCmmnGraph("humanTask", xml);
        assertThat(problems).noneMatch(ValidationProblem::isError);
    }

    @Test
    void cmmnRealStepMissingEditorStillMismatch()
            throws Exception {
        String xml = cmmnXml("<cmmn:humanTask id=\"t1\"/>"
                + "<cmmn:decisionTask id=\"t2\" "
                + "decisionRef=\"loanDecision\"/>");
        var problems = validateCmmnGraph("humanTask", xml);
        assertThat(problems).anyMatch(p -> p.isError()
                && ProblemIds.CMMN_CONTENT_XML_MISMATCH.equals(p.id())
                && p.message().contains("t2"));
    }

    @Test
    void bpmnVendorExtensionFlowMetadataNoMismatch()
            throws Exception {
        String xml = bpmnXml(flow("<userTask id=\"t1\">"
                + "<extensionElements>"
                + "<vendor:serviceTask id=\"v1\"/>"
                + "<look:serviceTask id=\"v2\"/>"
                + "<vendor:sequenceFlow id=\"vf1\" "
                + "sourceRef=\"start\" targetRef=\"end\"/>"
                + "</extensionElements></userTask>"));
        String content = "{\"nodes\":["
                + "{\"id\":\"start\",\"type\":\"startEvent\",\"props\":{}},"
                + "{\"id\":\"t1\",\"type\":\"userTask\",\"props\":{}},"
                + "{\"id\":\"end\",\"type\":\"endEvent\",\"props\":{}}],"
                + "\"edges\":[{\"id\":\"f1\",\"source\":\"start\","
                + "\"target\":\"t1\",\"kind\":\"sequence\"},"
                + "{\"id\":\"f2\",\"source\":\"t1\",\"target\":\"end\","
                + "\"kind\":\"sequence\"}]}";
        var problems = validateBpmn(content, xml);
        assertThat(problems).noneMatch(p -> p.isError()
                && ProblemIds.BPMN_CONTENT_XML_MISMATCH.equals(p.id())
                && (p.message().contains("v1")
                        || p.message().contains("v2")
                        || p.message().contains("vf1")));
    }

    @Test
    void vendorExtensionSubtreeStrippedFromDeployCopy() {
        // Live 51: vendor:extensionElements la con truc tiep
        // cua humanTask bi engine XSD tu choi (valid sach,
        // deploy 422) — metadata vendor phai bi strip khoi
        // deploy copy, stored XML giu nguyen.
        String cmmn = cmmnXml("<cmmn:humanTask id=\"t1\">"
                + "<cmmn:extensionElements>"
                + "<lookc:decisionTask id=\"v1\"/>"
                + "</cmmn:extensionElements>"
                + "<vendor:extensionElements>"
                + "<decisionTask id=\"v3\"/>"
                + "</vendor:extensionElements>"
                + "</cmmn:humanTask>");
        String compiledCmmn = new ModelTypeTaskCompiler()
                .compile(cmmn, "default");
        assertThat(compiledCmmn)
                .doesNotContain("vendor:extensionElements")
                .doesNotContain("v3")
                .contains("v1").contains("humanTask");
        String bpmn = bpmnXml(flow("<userTask id=\"t1\">"
                + "<vendor:extensionElements>"
                + "<serviceTask id=\"v2\"/>"
                + "</vendor:extensionElements></userTask>")
                + "<vendor:decisionTask id=\"v4\"/>");
        String compiledBpmn = new ModelTypeTaskCompiler()
                .compile(bpmn);
        assertThat(compiledBpmn)
                .doesNotContain("vendor:extensionElements")
                .doesNotContain("vendor:decisionTask")
                .doesNotContain("v2").doesNotContain("v4")
                .contains("userTask");
    }

    // ---------- IDREF53 / MRR-325: strip không cổng ----------

    @Test
    void vendorTypeDualPureNoKeywordStrippedBothOrders() {
        for (String task : List.of(
                "<serviceTask id=\"t1\" vendor:type=\"dmn\" "
                        + "flowable:type=\"java\"/>",
                "<serviceTask id=\"t1\" flowable:type=\"java\" "
                        + "vendor:type=\"dmn\"/>")) {
            String compiled = new ModelTypeTaskCompiler()
                    .compile(bpmnXml(flow(task)));
            assertThat(compiled).doesNotContain("vendor:type")
                    .contains("flowable:type=\"java\"");
        }
    }

    @Test
    void vendorImplementationDualPureStripped() {
        String compiled = new ModelTypeTaskCompiler().compile(
                bpmnXml(flow("<serviceTask id=\"t1\" "
                        + "vendor:implementation=\"ghostImpl\" "
                        + "implementation=\"realImpl\"/>")));
        assertThat(compiled).doesNotContain("ghostImpl")
                .doesNotContain("vendor:implementation")
                .contains("realImpl");
    }

    @Test
    void vendorGoverningAttrsDualStripped() {
        String compiled = new ModelTypeTaskCompiler().compile(
                bpmnXml(flow("<userTask id=\"t1\" "
                        + "vendor:assignee=\"ghostUser\" "
                        + "flowable:assignee=\"alice\" "
                        + "vendor:formKey=\"ghostForm\" "
                        + "flowable:formKey=\"realForm\"/>")
                        + "<callActivity id=\"t2\" "
                        + "vendor:calledElement=\"ghostChild\" "
                        + "calledElement=\"childProc\"/>"
                        + "<serviceTask id=\"t3\" "
                        + "vendor:class=\"ghost.Class\" "
                        + "flowable:class=\"real.Class\" "
                        + "vendor:candidateUsers=\"ghostCand\" "
                        + "flowable:candidateUsers=\"bob\"/>"));
        assertThat(compiled).doesNotContain("ghostUser")
                .doesNotContain("ghostForm")
                .doesNotContain("ghostChild")
                .doesNotContain("ghost.Class")
                .doesNotContain("ghostCand")
                .contains("alice").contains("realForm")
                .contains("childProc").contains("real.Class")
                .contains("bob");
    }

    @Test
    void vendorOnlyProcessRefStillMissingGuard() throws Exception {
        var problems = validateCmmnXmlOnly(cmmnXml(
                "<cmmn:processTask id=\"t1\" "
                        + "vendor:processRef=\"childProc\"/>"));
        assertThat(problems).anyMatch(p -> p.isError()
                && ProblemIds.CMMN_PROCESS_REFERENCE_MISSING
                        .equals(p.id()));
    }

    // ---------- IDREF54 / MRR-326: tracked mọi đường ----------

    private DmnRuntimeService dmnService(
            DmnRepositoryService repository) {
        ModelingDefinitionService definitions =
                mock(ModelingDefinitionService.class);
        String xml = "<definitions "
                + "xmlns=\"http://www.omg.org/spec/DMN/20151101/dmn\" "
                + "id=\"Defs\" name=\"Defs\" "
                + "targetNamespace=\"http://example.org/army\">"
                + "<decision id=\"loanDecision\" name=\"Loan\"/>"
                + "</definitions>";
        when(definitions.getRequired(anyString(), anyString(),
                anyString())).thenReturn(new EngineDefinition(
                        "dmn", "loanDecision", "Loan", 1, "default",
                        null, xml, Instant.now()));
        DmnDeployValidationGuard validation =
                mock(DmnDeployValidationGuard.class);
        when(validation.requireDeployable(anyString(), any()))
                .thenReturn(List.of());
        DmnDecisionQuery query = mock(DmnDecisionQuery.class);
        when(repository.createDecisionQuery()).thenReturn(query);
        when(query.decisionKey(anyString())).thenReturn(query);
        when(query.deploymentId(anyString())).thenReturn(query);
        when(query.latestVersion()).thenReturn(query);
        when(query.decisionWithoutTenantId()).thenReturn(query);
        when(query.decisionTenantId(anyString())).thenReturn(query);
        when(query.singleResult()).thenReturn(null);
        return new DmnRuntimeService(definitions, validation,
                repository, mock(DmnDecisionService.class),
                new DmnDecisionServiceCompiler());
    }

    private DmnDeploymentBuilder dmnBuilder(
            DmnRepositoryService repository, AtomicInteger calls,
            boolean failSecond) {
        DmnDeploymentBuilder builder =
                mock(DmnDeploymentBuilder.class);
        when(repository.createDeployment()).thenReturn(builder);
        when(builder.name(anyString())).thenReturn(builder);
        when(builder.addString(anyString(), anyString()))
                .thenReturn(builder);
        when(builder.tenantId(anyString())).thenReturn(builder);
        when(builder.deploy()).thenAnswer(inv -> {
            int call = calls.incrementAndGet();
            if (failSecond && call == 2) {
                throw new RuntimeException("explicit deploy boom");
            }
            DmnDeployment deployment = mock(DmnDeployment.class);
            when(deployment.getId()).thenReturn("dep-" + call);
            return deployment;
        });
        return builder;
    }

    @Test
    void dmnExplicitDefaultFailRollsBackBlank() {
        DmnRepositoryService repository =
                mock(DmnRepositoryService.class);
        dmnBuilder(repository, new AtomicInteger(), true);
        assertThatThrownBy(() -> dmnService(repository)
                .deployIfAbsentTracked("default", "loanDecision"))
                .isInstanceOf(EngineException.class);
        verify(repository).deleteDeployment("dep-1");
    }

    @Test
    void dmnDeployedNullRollsBackBothCopies() {
        DmnRepositoryService repository =
                mock(DmnRepositoryService.class);
        dmnBuilder(repository, new AtomicInteger(), false);
        assertThatThrownBy(() -> dmnService(repository)
                .deployIfAbsentTracked("default", "loanDecision"))
                .isInstanceOf(EngineException.class)
                .hasMessageContaining("deployed without");
        verify(repository).deleteDeployment("dep-1");
        verify(repository).deleteDeployment("dep-2");
    }

    private static <T> T identityCompiler(Class<T> type)
            throws Exception {
        T compiler = mock(type);
        for (var method : type.getMethods()) {
            if (method.getName().equals("compile")
                    && method.getReturnType() == String.class) {
                var stub = when(method.invoke(compiler,
                        java.util.Arrays.stream(
                                method.getParameterTypes())
                                .map(p -> p == String.class
                                        ? anyString() : any())
                                .toArray()));
                stub.thenAnswer(inv -> inv.getArgument(0));
            }
        }
        return compiler;
    }

    private ModelingDefinitionService bpmnDefinitions(String xml) {
        ModelingDefinitionService definitions =
                mock(ModelingDefinitionService.class);
        when(definitions.getRequired(anyString(), anyString(),
                anyString())).thenReturn(new EngineDefinition(
                        "bpmn", "rootFix6Proc", "Proc", 1, "default",
                        null, xml, Instant.now()));
        return definitions;
    }

    private BpmnRuntimeService bpmnService(
            ModelingDefinitionService definitions,
            ReferencedDecisionDmnEnsurer ensurer,
            RepositoryService repository, RuntimeService runtime,
            AbacPort security) throws Exception {
        HistoryLevelConfigService history =
                mock(HistoryLevelConfigService.class);
        when(history.applyToXml(anyString(), anyString(),
                anyString(), anyString()))
                .thenAnswer(inv -> inv.getArgument(3));
        return new BpmnRuntimeService(definitions,
                identityCompiler(LinkEventCompiler.class),
                identityCompiler(MultipleEventCompiler.class),
                identityCompiler(ComplexGatewayCompiler.class),
                identityCompiler(ChoreographyCompiler.class),
                identityCompiler(ConversationCompiler.class),
                identityCompiler(StandardLoopCompiler.class),
                identityCompiler(AdhocSubProcessCompiler.class),
                identityCompiler(HttpTaskCompiler.class),
                identityCompiler(ModelTypeTaskCompiler.class),
                ensurer, security,
                mock(BpmnDeployValidationGuard.class),
                mock(AuthorityPort.class), repository,
                runtime, mock(TaskService.class),
                mock(CmmnTaskService.class), Step7cDevAFakes.historyLevels(history),
                mock(HistoryService.class),
                mock(CmmnHistoryService.class));
    }

    private AbacPort securityOk() {
        AbacPort security =
                mock(AbacPort.class);
        when(security.enforce(anyString(), any(), any(), any(),
                anyString())).thenReturn(List.of());
        return security;
    }

    private RepositoryService bpmnRepository(
            ProcessDefinition deployed) {
        RepositoryService repository = mock(RepositoryService.class);
        ProcessDefinitionQuery query =
                mock(ProcessDefinitionQuery.class);
        when(repository.createProcessDefinitionQuery())
                .thenReturn(query);
        when(query.processDefinitionKey(anyString()))
                .thenReturn(query);
        when(query.deploymentId(anyString())).thenReturn(query);
        when(query.latestVersion()).thenReturn(query);
        when(query.processDefinitionWithoutTenantId())
                .thenReturn(query);
        when(query.processDefinitionTenantId(anyString()))
                .thenReturn(query);
        when(query.singleResult()).thenReturn(deployed);
        return repository;
    }

    private ProcessDefinition deployedProcess() {
        ProcessDefinition deployed = mock(ProcessDefinition.class);
        when(deployed.getDeploymentId()).thenReturn("dep-bpmn");
        when(deployed.getResourceName())
                .thenReturn("rootFix6Proc.bpmn20.xml");
        when(deployed.getVersion()).thenReturn(1);
        return deployed;
    }

    private void bpmnDeployBuilder(RepositoryService repository,
            String deploymentId) {
        DeploymentBuilder builder = mock(DeploymentBuilder.class);
        when(repository.createDeployment()).thenReturn(builder);
        when(builder.name(anyString())).thenReturn(builder);
        when(builder.addString(anyString(), anyString()))
                .thenReturn(builder);
        when(builder.tenantId(anyString())).thenReturn(builder);
        Deployment deployment = mock(Deployment.class);
        when(deployment.getId()).thenReturn(deploymentId);
        when(builder.deploy()).thenReturn(deployment);
    }

    @Test
    void bpmnDeployErrorAfterEnsureRollsBackPromotion()
            throws Exception {
        String xml = bpmnXml(flow("<businessRuleTask id=\"t1\" "
                + "implementation=\"loanDecision\"/>"));
        ReferencedDecisionDmnEnsurer ensurer =
                mock(ReferencedDecisionDmnEnsurer.class);
        when(ensurer.ensureForXmlTracked(anyString(), anyString()))
                .thenReturn(List.of("dep-9"));
        RepositoryService repository = mock(RepositoryService.class);
        bpmnDeployBuilder(repository, "dep-bpmn");
        when(repository.createProcessDefinitionQuery())
                .thenThrow(new RuntimeException("query boom"));
        var service = bpmnService(bpmnDefinitions(xml), ensurer,
                repository, mock(RuntimeService.class),
                securityOk());
        assertThatThrownBy(() -> service.deploy("default",
                "rootFix6Proc"))
                .isInstanceOf(EngineException.class);
        verify(ensurer).rollbackPromotions(List.of("dep-9"));
        verify(repository).deleteDeployment("dep-bpmn", true);
    }

    @Test
    void cmmnDeployErrorAfterEnsureRollsBackPromotion()
            throws Exception {
        String xml = cmmnXml("<cmmn:decisionTask id=\"t1\" "
                + "decisionRef=\"loanDecision\"/>");
        ModelingDefinitionService definitions =
                mock(ModelingDefinitionService.class);
        when(definitions.getRequired(anyString(), anyString(),
                anyString())).thenReturn(new EngineDefinition(
                        "cmmn", "c1", "Case", 1, "default", null, xml,
                        Instant.now()));
        ReferencedDecisionDmnEnsurer ensurer =
                mock(ReferencedDecisionDmnEnsurer.class);
        when(ensurer.ensureForXmlTracked(anyString(), anyString()))
                .thenReturn(List.of("dep-7"));
        CmmnRepositoryService repository =
                mock(CmmnRepositoryService.class);
        CmmnDeploymentBuilder builder =
                mock(CmmnDeploymentBuilder.class);
        when(repository.createDeployment()).thenReturn(builder);
        when(builder.name(anyString())).thenReturn(builder);
        when(builder.addString(anyString(), anyString()))
                .thenReturn(builder);
        when(builder.tenantId(anyString())).thenReturn(builder);
        CmmnDeployment deployment = mock(CmmnDeployment.class);
        when(deployment.getId()).thenReturn("dep-cmmn");
        when(builder.deploy()).thenReturn(deployment);
        CaseDefinitionQuery query = mock(CaseDefinitionQuery.class);
        when(repository.createCaseDefinitionQuery())
                .thenReturn(query);
        when(query.deploymentId(anyString())).thenReturn(query);
        when(query.caseDefinitionKey(anyString())).thenReturn(query);
        when(query.singleResult()).thenReturn(null);
        GenericEventListenerRegistrar registrar =
                mock(GenericEventListenerRegistrar.class);
        when(registrar.ensureRegistered(anyString(), any()))
                .thenThrow(new RuntimeException("registrar boom"));
        HistoryLevelConfigService history =
                mock(HistoryLevelConfigService.class);
        when(history.applyToXml(anyString(), anyString(),
                anyString(), anyString()))
                .thenAnswer(inv -> inv.getArgument(3));
        CmmnDeployValidationGuard validation =
                mock(CmmnDeployValidationGuard.class);
        when(validation.requireDeployable(anyString(), any()))
                .thenReturn(List.of());
        CmmnRuntimeService service = new CmmnRuntimeService(
                definitions, repository,
                mock(org.flowable.cmmn.api.CmmnRuntimeService.class),
                mock(org.flowable.cmmn.api.DynamicCmmnService.class),
                identityCompiler(DiscretionaryItemCompiler.class),
                identityCompiler(CaseFileCompiler.class),
                mock(AbacPort.class),
                mock(CmmnConditionEvaluator.class),
                mock(CaseRoleEnforcer.class), registrar,
                identityCompiler(HttpTaskCompiler.class),
                identityCompiler(ModelTypeTaskCompiler.class),
                ensurer, validation, mock(SequencePort.class), Step7cDevAFakes.historyLevels(history),
                mock(CaseDataContractEnforcer.class),
                mock(CmmnHistoryService.class));
        assertThatThrownBy(() -> service.deploy("default", "c1"))
                .isInstanceOf(EngineException.class);
        verify(ensurer).rollbackPromotions(List.of("dep-7"));
        verify(repository).deleteDeployment("dep-cmmn", true);
    }

    // ---------- IDREF55 / MRR-327: namespace chéo ----------

    @Test
    void cmmnDecisionTaskInBpmnBlocked() throws Exception {
        String xml = bpmnXml(flow("<cmmn:decisionTask id=\"t1\" "
                + "decisionRef=\"loanDecision\"/>"));
        assertThat(validateBpmnXmlOnly(xml)).anyMatch(p -> p.isError()
                && ProblemIds.BPMN_TASK_REFERENCE_UNSUPPORTED_ELEMENT
                        .equals(p.id()));
        assertThatThrownBy(() -> new ModelTypeTaskCompiler()
                .compile(xml)).isInstanceOf(EngineException.class);
    }

    @Test
    void bpmnDecisionTaskInCmmnBlocked() throws Exception {
        String xml = cmmnXml("<bpmn:decisionTask id=\"t1\" "
                + "decisionRef=\"loanDecision\"/>");
        assertThat(validateCmmnXmlOnly(xml)).anyMatch(p -> p.isError()
                && ProblemIds.CMMN_TASK_REFERENCE_UNSUPPORTED_ELEMENT
                        .equals(p.id()));
        assertThatThrownBy(() -> new ModelTypeTaskCompiler()
                .compile(xml, "default"))
                .isInstanceOf(EngineException.class);
    }

    @Test
    void cmmnBusinessRuleTaskInBpmnBlocked() throws Exception {
        String xml = bpmnXml(flow("<cmmn:businessRuleTask id=\"t1\" "
                + "implementation=\"loanDecision\"/>"));
        assertThat(validateBpmnXmlOnly(xml)).anyMatch(p -> p.isError()
                && ProblemIds.BPMN_TASK_REFERENCE_UNSUPPORTED_ELEMENT
                        .equals(p.id()));
        assertThatThrownBy(() -> new ModelTypeTaskCompiler()
                .compile(xml)).isInstanceOf(EngineException.class);
    }

    @Test
    void bpmnServiceDmnTaskInCmmnBlocked() throws Exception {
        String xml = cmmnXml("<bpmn:serviceTask id=\"t1\" "
                + "flowable:type=\"dmn\" "
                + "flowable:decisionTableReferenceKey="
                + "\"loanDecision\"/>");
        assertThat(validateCmmnXmlOnly(xml)).anyMatch(p -> p.isError()
                && ProblemIds.CMMN_TASK_REFERENCE_UNSUPPORTED_ELEMENT
                        .equals(p.id()));
        assertThatThrownBy(() -> new ModelTypeTaskCompiler()
                .compile(xml, "default"))
                .isInstanceOf(EngineException.class);
    }

    @Test
    void foreignModelInExtensionMetadataGuard() throws Exception {
        String bpmn = bpmnXml(flow("<userTask id=\"t1\">"
                + "<extensionElements>"
                + "<cmmn:decisionTask id=\"v1\" "
                + "decisionRef=\"ghostDecision\"/>"
                + "</extensionElements></userTask>"));
        assertThat(validateBpmnXmlOnly(bpmn))
                .noneMatch(p -> p.isError()
                        && ProblemIds
                                .BPMN_TASK_REFERENCE_UNSUPPORTED_ELEMENT
                                .equals(p.id()));
        assertThat(new ModelTypeTaskCompiler().compile(bpmn))
                .contains("v1");
        String cmmn = cmmnXml("<cmmn:humanTask id=\"t1\">"
                + "<cmmn:extensionElements>"
                + "<bpmn:decisionTask id=\"v1\" "
                + "decisionRef=\"ghostDecision\"/>"
                + "</cmmn:extensionElements></cmmn:humanTask>");
        assertThat(validateCmmnGraph("humanTask", cmmn))
                .noneMatch(ValidationProblem::isError);
        assertThat(new ModelTypeTaskCompiler()
                .compile(cmmn, "default")).contains("v1");
    }

    @Test
    void ensurerDoesNotEnsureForeignModelElement() {
        DmnRuntimeService dmnRuntime = mock(DmnRuntimeService.class);
        String xml = cmmnXml("<bpmn:decisionTask id=\"t1\" "
                + "decisionRef=\"loanDecision\"/>");
        assertThat(ensurer(dmnRuntime).ensureForXmlTracked(
                "default", xml, java.util.Map.of())).isEmpty();
        verify(dmnRuntime, never())
                .deployIfAbsentTracked(anyString(), anyString());
    }

    // ---------- IDREF56 / MRR-328: cross-conflict mọi attr ----------

    private static String dmnField(String key) {
        return "<extensionElements><flowable:field "
                + "name=\"decisionTableReferenceKey\">"
                + "<flowable:string>" + key + "</flowable:string>"
                + "</flowable:field></extensionElements>";
    }

    @Test
    void serviceDmnFieldVsImplementationConflict()
            throws Exception {
        String xml = bpmnXml(flow("<serviceTask id=\"t1\" "
                + "flowable:type=\"dmn\" "
                + "implementation=\"otherDecision\">"
                + dmnField("loanDecision") + "</serviceTask>"));
        var problems = validateBpmnXmlOnly(xml);
        assertThat(problems).anyMatch(p -> p.isError()
                && ProblemIds.BPMN_TASK_REFERENCE_CONFLICT
                        .equals(p.id()));
        assertThat(problems).noneMatch(p -> p.isError()
                && ProblemIds.BPMN_DMN_DECISION_MISSING
                        .equals(p.id()));
        assertThatThrownBy(() -> new ModelTypeTaskCompiler()
                .compile(xml)).isInstanceOf(EngineException.class);
    }

    @Test
    void serviceDmnImplementationOnlyGoverning() throws Exception {
        String xml = bpmnXml(flow("<serviceTask id=\"t1\" "
                + "flowable:type=\"dmn\" "
                + "implementation=\"loanDecision\"/>"));
        assertThat(validateBpmnXmlOnly(xml))
                .noneMatch(ValidationProblem::isError);
        String compiled = new ModelTypeTaskCompiler().compile(xml);
        assertThat(compiled).contains("loanDecision")
                .doesNotContain("implementation=");
    }

    @Test
    void businessDecisionRefVsImplementationConflict()
            throws Exception {
        String xml = bpmnXml(flow("<businessRuleTask id=\"t1\" "
                + "decisionRef=\"otherDecision\" "
                + "implementation=\"loanDecision\"/>"));
        assertThat(validateBpmnXmlOnly(xml)).anyMatch(p -> p.isError()
                && ProblemIds.BPMN_TASK_REFERENCE_CONFLICT
                        .equals(p.id()));
        assertThatThrownBy(() -> new ModelTypeTaskCompiler()
                .compile(xml)).isInstanceOf(EngineException.class);
    }

    @Test
    void businessDecisionRefOnlyGoverning() throws Exception {
        String xml = bpmnXml(flow("<businessRuleTask id=\"t1\" "
                + "decisionRef=\"loanDecision\"/>"));
        assertThat(validateBpmnXmlOnly(xml))
                .noneMatch(ValidationProblem::isError);
        String compiled = new ModelTypeTaskCompiler().compile(xml);
        assertThat(compiled).contains("loanDecision")
                .doesNotContain("decisionRef=");
    }

    @Test
    void decisionTaskImplementationVsDecisionRefConflict()
            throws Exception {
        String xml = cmmnXml("<cmmn:decisionTask id=\"t1\" "
                + "decisionRef=\"loanDecision\" "
                + "implementation=\"otherDecision\"/>");
        assertThat(validateCmmnXmlOnly(xml)).anyMatch(p -> p.isError()
                && ProblemIds.CMMN_TASK_REFERENCE_CONFLICT
                        .equals(p.id()));
        assertThatThrownBy(() -> new ModelTypeTaskCompiler()
                .compile(xml, "default"))
                .isInstanceOf(EngineException.class);
    }

    @Test
    void crossSameValueGuardSingleGoverningOnDeployCopy()
            throws Exception {
        String xml = bpmnXml(flow("<serviceTask id=\"t1\" "
                + "flowable:type=\"dmn\" "
                + "implementation=\"loanDecision\" "
                + "decisionRef=\"loanDecision\">"
                + "<extensionElements>"
                + "<flowable:field "
                + "name=\"decisionTableReferenceKey\">"
                + "<flowable:string>loanDecision</flowable:string>"
                + "</flowable:field>"
                + "<sr:reference decisionKey=\"loanDecision\"/>"
                + "</extensionElements></serviceTask>"));
        assertThat(validateBpmnXmlOnly(xml))
                .noneMatch(ValidationProblem::isError);
        String compiled = new ModelTypeTaskCompiler().compile(xml);
        assertThat(compiled).contains("loanDecision")
                .doesNotContain("implementation=")
                .doesNotContain("decisionRef=");
    }

    @Test
    void plainServiceSrDecisionKeyMetadataGuard() throws Exception {
        String xml = bpmnXml(flow("<serviceTask id=\"t1\" "
                + "implementation=\"delegateClass\">"
                + "<extensionElements>"
                + "<sr:reference decisionKey=\"otherDecision\"/>"
                + "</extensionElements></serviceTask>"));
        assertThat(validateBpmnXmlOnly(xml)).noneMatch(p -> p.isError()
                && ProblemIds.BPMN_TASK_REFERENCE_CONFLICT
                        .equals(p.id()));
    }

    @Test
    void srOnlyServiceAndDecisionTaskStillMissingGuard()
            throws Exception {
        // MRR-295/323 giữ nguyên: sr decisionKey một mình
        // không governing serviceTask dmn / decisionTask.
        String bpmn = bpmnXml(flow("<serviceTask id=\"t1\" "
                + "flowable:type=\"dmn\"><extensionElements>"
                + "<sr:reference decisionKey=\"loanDecision\"/>"
                + "</extensionElements></serviceTask>"));
        assertThat(validateBpmnXmlOnly(bpmn)).anyMatch(p -> p.isError()
                && ProblemIds.BPMN_DMN_DECISION_MISSING
                        .equals(p.id()));
        String cmmn = cmmnXml("<cmmn:decisionTask id=\"t1\">"
                + "<cmmn:extensionElements>"
                + "<sr:reference decisionKey=\"loanDecision\"/>"
                + "</cmmn:extensionElements></cmmn:decisionTask>");
        assertThat(validateCmmnXmlOnly(cmmn)).anyMatch(p -> p.isError()
                && ProblemIds.CMMN_DECISION_REFERENCE_MISSING
                        .equals(p.id()));
    }

    // ---------- IDREF57 / MRR-329: auto-deploy rollback ----------

    private RuntimeService runtimeStart(boolean fail) {
        RuntimeService runtime = mock(RuntimeService.class);
        var builder = mock(
                org.flowable.engine.runtime.ProcessInstanceBuilder.class);
        when(runtime.createProcessInstanceBuilder()).thenReturn(builder);
        when(builder.processDefinitionKey(anyString()))
                .thenReturn(builder);
        when(builder.variables(
                org.mockito.ArgumentMatchers
                        .<java.util.Map<String, Object>>any()))
                .thenReturn(builder);
        when(builder.businessKey(anyString())).thenReturn(builder);
        when(builder.tenantId(anyString())).thenReturn(builder);
        if (fail) {
            when(builder.start())
                    .thenThrow(new RuntimeException("start boom"));
        } else {
            ProcessInstance instance = mock(ProcessInstance.class);
            when(instance.getId()).thenReturn("inst-1");
            when(instance.getProcessDefinitionKey())
                    .thenReturn("rootFix6Proc");
            when(builder.start()).thenReturn(instance);
        }
        return runtime;
    }

    @Test
    void bpmnStartAutoDeployFailRollsBackDeploymentAndPromotion()
            throws Exception {
        String xml = bpmnXml(flow("<businessRuleTask id=\"t1\" "
                + "implementation=\"loanDecision\"/>"));
        ReferencedDecisionDmnEnsurer ensurer =
                mock(ReferencedDecisionDmnEnsurer.class);
        when(ensurer.ensureForXmlTracked(anyString(), anyString(),
                any())).thenReturn(List.of("dep-9"));
        RepositoryService repository = bpmnRepository(null);
        bpmnDeployBuilder(repository, "dep-auto");
        var service = bpmnService(bpmnDefinitions(xml), ensurer,
                repository, runtimeStart(true), securityOk());
        assertThatThrownBy(() -> service.start("default",
                "rootFix6Proc", java.util.Map.of()))
                .isInstanceOf(EngineException.class);
        verify(repository).deleteDeployment("dep-auto", true);
        verify(ensurer).rollbackPromotions(List.of("dep-9"));
    }

    @Test
    void bpmnStartAutoDeploySuccessGuard() throws Exception {
        String xml = bpmnXml(flow("<businessRuleTask id=\"t1\" "
                + "implementation=\"loanDecision\"/>"));
        ReferencedDecisionDmnEnsurer ensurer =
                mock(ReferencedDecisionDmnEnsurer.class);
        when(ensurer.ensureForXmlTracked(anyString(), anyString(),
                any())).thenReturn(List.of("dep-9"));
        RepositoryService repository = bpmnRepository(null);
        bpmnDeployBuilder(repository, "dep-auto");
        var service = bpmnService(bpmnDefinitions(xml), ensurer,
                repository, runtimeStart(false), securityOk());
        assertThat(service.start("default", "rootFix6Proc",
                java.util.Map.of()).processInstanceId())
                .isEqualTo("inst-1");
        verify(repository, never())
                .deleteDeployment(anyString(),
                        org.mockito.ArgumentMatchers.anyBoolean());
        verify(ensurer, never()).rollbackPromotions(any());
    }

    @Test
    void bpmnStartAlreadyDeployedFailKeepsDeployment()
            throws Exception {
        String xml = bpmnXml(flow("<businessRuleTask id=\"t1\" "
                + "implementation=\"loanDecision\"/>"));
        ReferencedDecisionDmnEnsurer ensurer =
                mock(ReferencedDecisionDmnEnsurer.class);
        when(ensurer.ensureForXmlTracked(anyString(), anyString(),
                any())).thenReturn(List.of("dep-9"));
        RepositoryService repository =
                bpmnRepository(deployedProcess());
        var service = bpmnService(bpmnDefinitions(xml), ensurer,
                repository, runtimeStart(true), securityOk());
        assertThatThrownBy(() -> service.start("default",
                "rootFix6Proc", java.util.Map.of()))
                .isInstanceOf(EngineException.class);
        verify(ensurer).rollbackPromotions(List.of("dep-9"));
        verify(repository, never())
                .deleteDeployment(anyString(),
                        org.mockito.ArgumentMatchers.anyBoolean());
    }

    // ---------- IDREF58 / MRR-330: đồng thời thật ----------

    @Test
    void concurrentStartsRollbackKeepsOtherSuccessDmn()
            throws Exception {
        String xml = bpmnXml(flow("<businessRuleTask id=\"t1\" "
                + "implementation=\"loanDecision\"/>"));
        AtomicBoolean dmnDeployed = new AtomicBoolean(false);
        AtomicInteger sequence = new AtomicInteger();
        List<String> deleted =
                java.util.Collections.synchronizedList(
                        new java.util.ArrayList<>());
        DmnRuntimeService dmnRuntime = mock(DmnRuntimeService.class);
        when(dmnRuntime.deployIfAbsentTracked(anyString(),
                anyString())).thenAnswer(inv -> {
                    synchronized (dmnDeployed) {
                        if (dmnDeployed.get()) {
                            return new DmnRuntimeService.TrackedDeploy(
                                    new DmnRuntimeService.DeployResult(
                                            "dep-" + sequence.get(),
                                            "loanDecision", 1),
                                    List.of());
                        }
                        dmnDeployed.set(true);
                        String id = "dep-"
                                + sequence.incrementAndGet();
                        return new DmnRuntimeService.TrackedDeploy(
                                new DmnRuntimeService.DeployResult(id,
                                        "loanDecision", 1),
                                List.of(id));
                    }
                });
        org.mockito.Mockito.doAnswer(inv -> {
            List<String> ids = inv.getArgument(0);
            deleted.addAll(ids);
            synchronized (dmnDeployed) {
                dmnDeployed.set(false);
            }
            return null;
        }).when(dmnRuntime).deleteDeployments(any());

        CountDownLatch firstInEngine = new CountDownLatch(1);
        CountDownLatch releaseFirst = new CountDownLatch(1);
        AtomicInteger engineStarts = new AtomicInteger();
        RuntimeService runtime = mock(RuntimeService.class);
        var builder = mock(
                org.flowable.engine.runtime.ProcessInstanceBuilder.class);
        when(runtime.createProcessInstanceBuilder()).thenReturn(builder);
        when(builder.processDefinitionKey(anyString()))
                .thenReturn(builder);
        when(builder.variables(
                org.mockito.ArgumentMatchers
                        .<java.util.Map<String, Object>>any()))
                .thenReturn(builder);
        when(builder.businessKey(anyString())).thenReturn(builder);
        when(builder.tenantId(anyString())).thenReturn(builder);
        when(builder.start())
                .thenAnswer(inv -> {
                    if (engineStarts.incrementAndGet() == 1) {
                        firstInEngine.countDown();
                        if (!releaseFirst.await(10,
                                TimeUnit.SECONDS)) {
                            throw new RuntimeException("latch timeout");
                        }
                        throw new RuntimeException("start A boom");
                    }
                    ProcessInstance instance =
                            mock(ProcessInstance.class);
                    when(instance.getId()).thenReturn("inst-b");
                    when(instance.getProcessDefinitionKey())
                            .thenReturn("rootFix6Proc");
                    return instance;
                });
        var service = bpmnService(bpmnDefinitions(xml),
                ensurer(dmnRuntime),
                bpmnRepository(deployedProcess()), runtime,
                securityOk());
        AtomicReference<Throwable> errorA = new AtomicReference<>();
        AtomicReference<Object> resultB = new AtomicReference<>();
        AtomicReference<Throwable> errorB = new AtomicReference<>();
        Thread a = new Thread(() -> {
            try {
                service.start("default", "rootFix6Proc",
                        java.util.Map.of());
            } catch (Throwable e) {
                errorA.set(e);
            }
        });
        Thread b = new Thread(() -> {
            try {
                resultB.set(service.start("default", "rootFix6Proc",
                        java.util.Map.of()));
            } catch (Throwable e) {
                errorB.set(e);
            }
        });
        a.start();
        assertThat(firstInEngine.await(10, TimeUnit.SECONDS))
                .isTrue();
        b.start();
        Thread.sleep(300);
        releaseFirst.countDown();
        a.join(10000);
        b.join(10000);
        assertThat(a.isAlive()).isFalse();
        assertThat(b.isAlive()).isFalse();
        assertThat(errorA.get())
                .isInstanceOf(EngineException.class);
        assertThat(errorB.get()).isNull();
        assertThat(resultB.get()).isNotNull();
        // B thành công phải còn DMN để chạy decision task:
        // A rollback dep-1, B ensure lại dep-2 sau khi A xong.
        assertThat(dmnDeployed.get()).isTrue();
        assertThat(deleted).containsExactly("dep-1");
        assertThat(sequence.get()).isEqualTo(2);
    }
}
