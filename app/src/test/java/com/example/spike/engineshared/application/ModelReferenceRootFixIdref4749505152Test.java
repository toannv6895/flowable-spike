package com.example.spike.engineshared.application;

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
import com.example.spike.dmn.application.DmnRuntimeService;
import com.example.spike.dmn.application.ReferencedDecisionDmnEnsurer;
import com.example.spike.engineshared.api.ErrorCodes;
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
import org.flowable.cmmn.api.repository.CmmnDeploymentBuilder;
import org.flowable.cmmn.api.CmmnHistoryService;
import org.flowable.cmmn.api.CmmnRepositoryService;
import org.flowable.cmmn.api.CmmnTaskService;
import org.flowable.engine.HistoryService;
import org.flowable.engine.RepositoryService;
import org.flowable.engine.RuntimeService;
import org.flowable.engine.TaskService;
import org.flowable.engine.repository.DeploymentBuilder;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

/**
 * Permanent regression MRR-315..323 (W2-BPMN-REV-IDREF47 reopen
 * minor assurance, IDREF49/50/52 major assurance, IDREF51 minor
 * assurance + residual decisionTask MRR-253): attr governing
 * ngoại namespace bị strip không first-wins, ensure DMN sau
 * engine deploy/rollback khi start fail, conflict chéo thuộc
 * tính governing, namespace vendor chặt (khớp chính xác +
 * ancestry extension), governing sai mô hình bị chặn rõ,
 * decisionTask ghost/missing là error graph+XML.
 */
class ModelReferenceRootFixIdref4749505152Test {

    private final ObjectMapper mapper = new ObjectMapper();

    private static String bpmnXml(String inner) {
        return "<?xml version=\"1.0\"?>"
                + "<definitions xmlns=\"http://www.omg.org/spec/BPMN/20100524/MODEL\" "
                + "xmlns:flowable=\"http://flowable.org/bpmn\" "
                + "xmlns:sr=\"http://example.org/sr\" "
                + "xmlns:vendor=\"http://example.org/vendor\" "
                + "xmlns:look=\"http://vendor/BPMN/20100524/MODEL-x\" "
                + "targetNamespace=\"http://example.org/army\">"
                + "<process id=\"rootFix5Proc\" isExecutable=\"true\">"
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

    private List<ValidationProblem> validateBpmnXmlOnly(String xml)
            throws Exception {
        return bpmnValidator().validateProblems("default", "rootFix5Proc",
                mapper.readTree("{\"nodes\":[],\"edges\":[]}"), xml);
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

    private List<ValidationProblem> validateCmmnXmlOnly(String xml)
            throws Exception {
        return cmmnValidator().validateProblems("default", "c1",
                mapper.readTree("{\"nodes\":[],\"edges\":[],"
                        + "\"sentries\":[],\"caseProps\":{}}"), xml);
    }

    private List<ValidationProblem> validateCmmnGraph(String type,
            String props, String xml) throws Exception {
        String content = "{\"nodes\":[{\"id\":\"t1\",\"type\":\""
                + type + "\",\"props\":" + props
                + "}],\"edges\":[],\"sentries\":[],\"caseProps\":{}}";
        return cmmnValidator().validateProblems("default", "c1",
                mapper.readTree(content), xml);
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

    // ---------- IDREF47 reopen: dual vendor governing attr ----------

    @Test
    void vendorProcessRefDualBothOrdersStripped() {
        for (String task : List.of(
                "<cmmn:processTask id=\"t1\" "
                        + "vendor:processRef=\"ghostProc\" "
                        + "flowable:processRef=\"childProc\"/>",
                "<cmmn:processTask id=\"t1\" "
                        + "flowable:processRef=\"childProc\" "
                        + "vendor:processRef=\"ghostProc\"/>")) {
            String compiled = new ModelTypeTaskCompiler()
                    .compile(cmmnXml(task), "default");
            assertThat(compiled).contains("childProc")
                    .doesNotContain("ghostProc")
                    .doesNotContain("vendor:processRef");
        }
    }

    @Test
    void vendorDecisionAttrDualStripped() {
        String compiled = new ModelTypeTaskCompiler().compile(
                bpmnXml(flow("<businessRuleTask id=\"t1\" "
                        + "vendor:implementation=\"ghostDecision\" "
                        + "implementation=\"loanDecision\"/>")));
        assertThat(compiled).contains(">loanDecision<")
                .doesNotContain("ghostDecision");
        String service = new ModelTypeTaskCompiler().compile(
                bpmnXml(flow("<serviceTask id=\"t1\" "
                        + "vendor:type=\"java\" "
                        + "flowable:type=\"dmn\" "
                        + "flowable:decisionTableReferenceKey="
                        + "\"loanDecision\"/>")));
        assertThat(service).contains(">loanDecision<")
                .doesNotContain("vendor:type");
    }

    @Test
    void vendorFallbackAttrStripped() {
        String compiled = new ModelTypeTaskCompiler().compile(
                cmmnXml("<cmmn:processTask id=\"t1\" "
                        + "vendor:fallbackToDefaultTenant=\"true\" "
                        + "flowable:processRef=\"childProc\" "
                        + "flowable:fallbackToDefaultTenant="
                        + "\"false\"/>"),
                "tenant-x");
        assertThat(compiled)
                .doesNotContain("vendor:fallbackToDefaultTenant")
                .contains("fallbackToDefaultTenant=\"false\"");
    }

    // ---------- IDREF50: conflict chéo thuộc tính ----------

    @Test
    void cmmnDecisionRefVsTableKeyConflictBlocked()
            throws Exception {
        String xml = cmmnXml("<cmmn:decisionTask id=\"t1\" "
                + "decisionRef=\"loanDecision\" "
                + "flowable:decisionTableReferenceKey="
                + "\"otherDecision\"/>");
        var problems = validateCmmnXmlOnly(xml);
        assertThat(problems).anyMatch(p -> p.isError()
                && ProblemIds.CMMN_TASK_REFERENCE_CONFLICT
                        .equals(p.id()));
        assertThatThrownBy(() -> new ModelTypeTaskCompiler()
                .compile(xml))
                .isInstanceOf(EngineException.class);
    }

    @Test
    void cmmnDecisionRefVsSrConflictBlocked() throws Exception {
        String xml = cmmnXml("<cmmn:decisionTask id=\"t1\" "
                + "decisionRef=\"loanDecision\">"
                + "<cmmn:extensionElements>"
                + "<sr:reference decisionKey=\"otherDecision\"/>"
                + "</cmmn:extensionElements></cmmn:decisionTask>");
        var problems = validateCmmnXmlOnly(xml);
        assertThat(problems).anyMatch(p -> p.isError()
                && ProblemIds.CMMN_TASK_REFERENCE_CONFLICT
                        .equals(p.id()));
        assertThatThrownBy(() -> new ModelTypeTaskCompiler()
                .compile(xml))
                .isInstanceOf(EngineException.class);
    }

    @Test
    void cmmnDecisionSameValueEveryFormGuard() throws Exception {
        String xml = cmmnXml("<cmmn:decisionTask id=\"t1\" "
                + "decisionRef=\"loanDecision\" "
                + "flowable:decisionTableReferenceKey="
                + "\"loanDecision\">"
                + "<cmmn:extensionElements>"
                + "<sr:reference decisionKey=\"loanDecision\"/>"
                + "</cmmn:extensionElements></cmmn:decisionTask>");
        var problems = validateCmmnGraph("decisionTask",
                "{\"decisionKey\":\"loanDecision\"}", xml);
        assertThat(problems).noneMatch(ValidationProblem::isError);
        assertThat(new ModelTypeTaskCompiler().compile(xml))
                .contains("loanDecision");
    }

    @Test
    void cmmnGraphVsXmlGoverningMismatchBlocked()
            throws Exception {
        var problems = validateCmmnGraph("decisionTask",
                "{\"decisionKey\":\"loanDecision\"}",
                cmmnXml("<cmmn:decisionTask id=\"t1\" "
                        + "decisionRef=\"childProc\"/>"));
        assertThat(problems).anyMatch(p -> p.isError()
                && ProblemIds.CMMN_CONTENT_XML_MISMATCH
                        .equals(p.id()));
    }

    @Test
    void bpmnFieldVsImplementationConflictBlocked()
            throws Exception {
        String task = "<businessRuleTask id=\"t1\" "
                + "implementation=\"otherDecision\">"
                + "<extensionElements>"
                + "<flowable:field name=\"decisionTableReferenceKey\">"
                + "<flowable:string>loanDecision</flowable:string>"
                + "</flowable:field></extensionElements>"
                + "</businessRuleTask>";
        var problems = validateBpmnXmlOnly(bpmnXml(flow(task)));
        assertThat(problems).anyMatch(p -> p.isError()
                && ProblemIds.BPMN_TASK_REFERENCE_CONFLICT
                        .equals(p.id()));
        assertThatThrownBy(() -> new ModelTypeTaskCompiler()
                .compile(bpmnXml(flow(task))))
                .isInstanceOf(EngineException.class);
    }

    @Test
    void bpmnImplementationVsSrConflictCompilerBlocked() {
        String task = "<businessRuleTask id=\"t1\" "
                + "implementation=\"loanDecision\">"
                + "<extensionElements>"
                + "<sr:reference decisionKey=\"otherDecision\"/>"
                + "</extensionElements></businessRuleTask>";
        assertThatThrownBy(() -> new ModelTypeTaskCompiler()
                .compile(bpmnXml(flow(task))))
                .isInstanceOf(EngineException.class);
    }

    @Test
    void bpmnFieldGoverningAttrGhostGuard() throws Exception {
        // MRR-301/35c: field>attr cùng tên, attr ghost không
        // chặn oan khi field thật.
        String task = "<serviceTask id=\"t1\" flowable:type=\"dmn\" "
                + "flowable:decisionTableReferenceKey="
                + "\"ghostDecision\">"
                + "<extensionElements>"
                + "<flowable:field name=\"decisionTableReferenceKey\">"
                + "<flowable:string>loanDecision</flowable:string>"
                + "</flowable:field></extensionElements>"
                + "</serviceTask>";
        var problems = validateBpmnXmlOnly(bpmnXml(flow(task)));
        assertThat(problems).noneMatch(ValidationProblem::isError);
        assertThat(new ModelTypeTaskCompiler()
                .compile(bpmnXml(flow(task))))
                .contains(">loanDecision<");
    }

    // ---------- IDREF51: namespace vendor chặt ----------

    @Test
    void lookalikeNamespaceIsVendorMetadata() {
        String task = "<look:serviceTask id=\"v1\" "
                + "flowable:type=\"dmn\" "
                + "flowable:decisionTableReferenceKey="
                + "\"loanDecision\"/>";
        String xml = bpmnXml(flow("<userTask id=\"t1\"/>") + task);
        DmnRuntimeService dmnRuntime = mock(DmnRuntimeService.class);
        ensurer(dmnRuntime).ensureForXmlTracked("default", xml);
        verify(dmnRuntime, never())
                .deployIfAbsentTracked(anyString(), anyString());
        assertThat(new ModelTypeTaskCompiler().compile(xml))
                .doesNotContain("look:serviceTask")
                .contains("userTask")
                .doesNotContain("name=\"decisionTableReferenceKey\"");
    }

    @Test
    void vendorExtensionAncestryIsMetadata() throws Exception {
        String xml = bpmnXml(flow("<userTask id=\"t1\"/>")
                + "<vendor:extensionElements>"
                + "<serviceTask id=\"v1\" flowable:type=\"dmn\">"
                + "<extensionElements>"
                + "<sr:reference decisionKey=\"ghostDecision\"/>"
                + "</extensionElements></serviceTask>"
                + "</vendor:extensionElements>");
        var problems = validateBpmnXmlOnly(xml);
        assertThat(problems).noneMatch(p -> p.isError()
                && (ProblemIds.BPMN_DECISION_REFERENCE_NOT_FOUND
                        .equals(p.id())
                        || ProblemIds.BPMN_DMN_DECISION_MISSING
                                .equals(p.id())));
        DmnRuntimeService dmnRuntime = mock(DmnRuntimeService.class);
        ensurer(dmnRuntime).ensureForXmlTracked("default", xml);
        verify(dmnRuntime, never())
                .deployIfAbsentTracked(anyString(), anyString());
    }

    @Test
    void srInVendorExtensionNotGoverning() {
        String task = "<businessRuleTask id=\"t1\">"
                + "<vendor:extensionElements>"
                + "<sr:reference decisionKey=\"loanDecision\"/>"
                + "</vendor:extensionElements></businessRuleTask>";
        String xml = bpmnXml(flow(task));
        assertThat(new ModelTypeTaskCompiler().compile(xml))
                .contains("businessRuleTask");
        DmnRuntimeService dmnRuntime = mock(DmnRuntimeService.class);
        ensurer(dmnRuntime).ensureForXmlTracked("default", xml);
        verify(dmnRuntime, never())
                .deployIfAbsentTracked(anyString(), anyString());
    }

    @Test
    void vendorFieldExtensionPreserved() {
        String task = "<businessRuleTask id=\"t1\" "
                + "implementation=\"loanDecision\">"
                + "<vendor:extensionElements>"
                + "<flowable:field name=\"decisionTableReferenceKey\">"
                + "<flowable:string>vendorMeta</flowable:string>"
                + "</flowable:field></vendor:extensionElements>"
                + "</businessRuleTask>";
        String compiled = new ModelTypeTaskCompiler()
                .compile(bpmnXml(flow(task)));
        // MRR-324 supersede phần deploy-copy của MRR-320:
        // vendor extension bị engine XSD chối nên strip khỏi
        // deploy copy; stored XML vẫn giữ field vendor.
        assertThat(compiled).contains(">loanDecision<")
                .doesNotContain(">vendorMeta<");
        assertThat(task).contains(">vendorMeta<");
    }

    // ---------- IDREF52: governing sai mô hình ----------

    @Test
    void bpmnDecisionTaskDecisionRefBlocked() throws Exception {
        String xml = bpmnXml(flow("<decisionTask id=\"t1\" "
                + "decisionRef=\"loanDecision\"/>"));
        var problems = validateBpmnXmlOnly(xml);
        assertThat(problems).anyMatch(p -> p.isError()
                && ProblemIds.BPMN_TASK_REFERENCE_UNSUPPORTED_ELEMENT
                        .equals(p.id()));
        assertThatThrownBy(() -> new ModelTypeTaskCompiler()
                .compile(xml))
                .isInstanceOf(EngineException.class);
        DmnRuntimeService dmnRuntime = mock(DmnRuntimeService.class);
        ensurer(dmnRuntime).ensureForXmlTracked("default", xml);
        verify(dmnRuntime, never())
                .deployIfAbsentTracked(anyString(), anyString());
    }

    @Test
    void bpmnDecisionTaskSrDecisionKeyBlocked() throws Exception {
        String xml = bpmnXml(flow("<decisionTask id=\"t1\">"
                + "<extensionElements>"
                + "<sr:reference decisionKey=\"loanDecision\"/>"
                + "</extensionElements></decisionTask>"));
        var problems = validateBpmnXmlOnly(xml);
        assertThat(problems).anyMatch(p -> p.isError()
                && ProblemIds.BPMN_TASK_REFERENCE_UNSUPPORTED_ELEMENT
                        .equals(p.id()));
        assertThatThrownBy(() -> new ModelTypeTaskCompiler()
                .compile(xml))
                .isInstanceOf(EngineException.class);
    }

    @Test
    void bpmnDecisionTaskDelegateSrGuard() {
        String xml = bpmnXml(flow("<decisionTask id=\"t1\">"
                + "<extensionElements>"
                + "<sr:reference "
                + "decisionServiceKey=\"loanDecisionService\"/>"
                + "</extensionElements></decisionTask>"));
        assertThat(new ModelTypeTaskCompiler().compile(xml))
                .contains("delegateExpression");
    }

    @Test
    void cmmnBusinessRuleTaskBlocked() throws Exception {
        String xml = cmmnXml("<cmmn:businessRuleTask id=\"t1\" "
                + "implementation=\"loanDecision\"/>");
        var problems = validateCmmnXmlOnly(xml);
        assertThat(problems).anyMatch(p -> p.isError()
                && ProblemIds.CMMN_TASK_REFERENCE_UNSUPPORTED_ELEMENT
                        .equals(p.id()));
        assertThatThrownBy(() -> new ModelTypeTaskCompiler()
                .compile(xml))
                .isInstanceOf(EngineException.class);
        DmnRuntimeService dmnRuntime = mock(DmnRuntimeService.class);
        ensurer(dmnRuntime).ensureForXmlTracked("default", xml);
        verify(dmnRuntime, never())
                .deployIfAbsentTracked(anyString(), anyString());
    }

    @Test
    void cmmnServiceTaskDmnBlocked() throws Exception {
        String xml = cmmnXml("<cmmn:serviceTask id=\"t1\" "
                + "flowable:type=\"dmn\" "
                + "flowable:decisionTableReferenceKey="
                + "\"loanDecision\"/>");
        var problems = validateCmmnXmlOnly(xml);
        assertThat(problems).anyMatch(p -> p.isError()
                && ProblemIds.CMMN_TASK_REFERENCE_UNSUPPORTED_ELEMENT
                        .equals(p.id()));
        assertThatThrownBy(() -> new ModelTypeTaskCompiler()
                .compile(xml))
                .isInstanceOf(EngineException.class);
    }

    // ---------- Residual: decisionTask ghost/missing error ----------

    @Test
    void cmmnDecisionTaskGhostXmlOnlyError() throws Exception {
        var problems = validateCmmnXmlOnly(cmmnXml(
                "<cmmn:decisionTask id=\"t1\" "
                        + "decisionRef=\"ghostDecision\"/>"));
        assertThat(problems).anyMatch(p -> p.isError()
                && ProblemIds.CMMN_DECISION_REFERENCE_NOT_FOUND
                        .equals(p.id()));
    }

    @Test
    void cmmnDecisionTaskMissingXmlOnlyError() throws Exception {
        var problems = validateCmmnXmlOnly(cmmnXml(
                "<cmmn:decisionTask id=\"t1\"/>"));
        assertThat(problems).anyMatch(p -> p.isError()
                && ProblemIds.CMMN_DECISION_REFERENCE_MISSING
                        .equals(p.id()));
    }

    @Test
    void cmmnDecisionTaskGhostGraphError() throws Exception {
        var problems = validateCmmnGraph("decisionTask",
                "{\"decisionKey\":\"ghostDecision\"}",
                cmmnXml("<cmmn:decisionTask id=\"t1\" "
                        + "decisionRef=\"ghostDecision\"/>"));
        assertThat(problems).anyMatch(p -> p.isError()
                && ProblemIds.CMMN_DECISION_REFERENCE_NOT_FOUND
                        .equals(p.id()));
    }

    @Test
    void cmmnDecisionTaskMissingGraphError() throws Exception {
        var problems = validateCmmnGraph("decisionTask", "{}",
                cmmnXml("<cmmn:decisionTask id=\"t1\"/>"));
        assertThat(problems).anyMatch(p -> p.isError()
                && ProblemIds.CMMN_DECISION_REFERENCE_MISSING
                        .equals(p.id()));
    }

    @Test
    void cmmnDecisionTaskExistsGuard() throws Exception {
        var problems = validateCmmnGraph("decisionTask",
                "{\"decisionKey\":\"loanDecision\"}",
                cmmnXml("<cmmn:decisionTask id=\"t1\" "
                        + "decisionRef=\"loanDecision\" "
                        + "flowable:decisionTableReferenceKey="
                        + "\"loanDecision\"/>"));
        assertThat(problems).noneMatch(ValidationProblem::isError);
    }

    // ---------- IDREF49: ensure sau engine deploy ----------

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

    @Test
    void bpmnEngineDeployFailDoesNotEnsure() throws Exception {
        ModelingDefinitionService definitions =
                mock(ModelingDefinitionService.class);
        String xml = bpmnXml(flow("<businessRuleTask id=\"t1\" "
                + "implementation=\"loanDecision\"/>"));
        when(definitions.getRequired(anyString(), anyString(),
                anyString())).thenReturn(new EngineDefinition(
                        "bpmn", "rootFix5Proc", "Proc", 1, "default",
                        null, xml, Instant.now()));
        ReferencedDecisionDmnEnsurer ensurer =
                mock(ReferencedDecisionDmnEnsurer.class);
        RepositoryService repository = mock(RepositoryService.class);
        DeploymentBuilder builder = mock(DeploymentBuilder.class);
        when(repository.createDeployment()).thenReturn(builder);
        when(builder.name(anyString())).thenReturn(builder);
        when(builder.addString(anyString(), anyString()))
                .thenReturn(builder);
        when(builder.tenantId(anyString())).thenReturn(builder);
        when(builder.deploy()).thenThrow(
                new RuntimeException("engine XSD fail"));
        HistoryLevelConfigService history =
                mock(HistoryLevelConfigService.class);
        when(history.applyToXml(anyString(), anyString(),
                anyString(), anyString()))
                .thenAnswer(inv -> inv.getArgument(3));
        BpmnRuntimeService service = new BpmnRuntimeService(
                definitions,
                identityCompiler(LinkEventCompiler.class),
                identityCompiler(MultipleEventCompiler.class),
                identityCompiler(ComplexGatewayCompiler.class),
                identityCompiler(ChoreographyCompiler.class),
                identityCompiler(ConversationCompiler.class),
                identityCompiler(StandardLoopCompiler.class),
                identityCompiler(AdhocSubProcessCompiler.class),
                identityCompiler(HttpTaskCompiler.class),
                identityCompiler(ModelTypeTaskCompiler.class),
                ensurer, mock(AbacPort.class),
                mock(BpmnDeployValidationGuard.class),
                mock(AuthorityPort.class), repository,
                mock(RuntimeService.class), mock(TaskService.class),
                mock(CmmnTaskService.class), Step7cDevAFakes.historyLevels(history),
                mock(HistoryService.class),
                mock(CmmnHistoryService.class));
        assertThatThrownBy(() -> service.deploy("default",
                "rootFix5Proc"))
                .isInstanceOf(EngineException.class);
        verify(ensurer, never()).ensureForXmlTracked(anyString(),
                anyString());
    }

    @Test
    void cmmnEngineDeployFailDoesNotEnsure() throws Exception {
        ModelingDefinitionService definitions =
                mock(ModelingDefinitionService.class);
        String xml = cmmnXml("<cmmn:decisionTask id=\"t1\" "
                + "decisionRef=\"loanDecision\"/>");
        when(definitions.getRequired(anyString(), anyString(),
                anyString())).thenReturn(new EngineDefinition(
                        "cmmn", "c1", "Case", 1, "default", null, xml,
                        Instant.now()));
        ReferencedDecisionDmnEnsurer ensurer =
                mock(ReferencedDecisionDmnEnsurer.class);
        CmmnRepositoryService repository =
                mock(CmmnRepositoryService.class);
        CmmnDeploymentBuilder builder =
                mock(CmmnDeploymentBuilder.class);
        when(repository.createDeployment()).thenReturn(builder);
        when(builder.name(anyString())).thenReturn(builder);
        when(builder.addString(anyString(), anyString()))
                .thenReturn(builder);
        when(builder.tenantId(anyString())).thenReturn(builder);
        when(builder.deploy()).thenThrow(
                new RuntimeException("engine XSD fail"));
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
                mock(CaseRoleEnforcer.class),
                mock(GenericEventListenerRegistrar.class),
                identityCompiler(HttpTaskCompiler.class),
                identityCompiler(ModelTypeTaskCompiler.class),
                ensurer, validation, mock(SequencePort.class), Step7cDevAFakes.historyLevels(history),
                mock(CaseDataContractEnforcer.class),
                mock(CmmnHistoryService.class));
        assertThatThrownBy(() -> service.deploy("default", "c1"))
                .isInstanceOf(EngineException.class);
        verify(ensurer, never()).ensureForXmlTracked(anyString(),
                anyString());
    }

    @Test
    void ensurerPartialFailureRollsBackOwnPromotions() {
        DmnRuntimeService dmnRuntime = mock(DmnRuntimeService.class);
        when(dmnRuntime.deployIfAbsentTracked("default",
                "loanDecision")).thenReturn(
                        new DmnRuntimeService.TrackedDeploy(
                                new DmnRuntimeService.DeployResult(
                                        "dep-1", "loanDecision", 1),
                                List.of("dep-1", "dep-2")));
        when(dmnRuntime.deployIfAbsentTracked("default",
                "otherDecision")).thenThrow(new EngineException(
                        com.example.spike.engineshared.api.ErrorCodes
                                .DEPLOY_FAILED, 422, "invalid DMN"));
        String xml = bpmnXml(
                "<businessRuleTask id=\"t1\" "
                        + "implementation=\"loanDecision\"/>"
                        + "<businessRuleTask id=\"t2\" "
                        + "implementation=\"otherDecision\"/>");
        assertThatThrownBy(() -> ensurer(dmnRuntime)
                .ensureForXmlTracked("default", xml))
                .isInstanceOf(EngineException.class);
        verify(dmnRuntime).deleteDeployments(
                List.of("dep-1", "dep-2"));
    }

    @Test
    void bpmnStartFailRollsBackPromotions() throws Exception {
        ModelingDefinitionService definitions =
                mock(ModelingDefinitionService.class);
        String xml = bpmnXml(flow("<businessRuleTask id=\"t1\" "
                + "implementation=\"loanDecision\"/>"));
        when(definitions.getRequired(anyString(), anyString(),
                anyString())).thenReturn(new EngineDefinition(
                        "bpmn", "rootFix5Proc", "Proc", 1, "default",
                        null, xml, Instant.now()));
        ReferencedDecisionDmnEnsurer ensurer =
                mock(ReferencedDecisionDmnEnsurer.class);
        when(ensurer.ensureForXmlTracked(anyString(), anyString(),
                any())).thenReturn(List.of("dep-9"));
        RepositoryService repository = mock(RepositoryService.class);
        var query = mock(org.flowable.engine.repository
                .ProcessDefinitionQuery.class);
        when(repository.createProcessDefinitionQuery())
                .thenReturn(query);
        when(query.processDefinitionKey(anyString()))
                .thenReturn(query);
        when(query.latestVersion()).thenReturn(query);
        when(query.processDefinitionWithoutTenantId())
                .thenReturn(query);
        when(query.processDefinitionTenantId(anyString()))
                .thenReturn(query);
        var deployed = mock(org.flowable.engine.repository
                .ProcessDefinition.class);
        when(deployed.getDeploymentId()).thenReturn("dep-bpmn");
        when(deployed.getResourceName())
                .thenReturn("rootFix5Proc.bpmn20.xml");
        when(query.singleResult()).thenReturn(deployed);
        RuntimeService runtime = mock(RuntimeService.class);
        when(runtime.startProcessInstanceByKey(anyString(),
                        org.mockito.ArgumentMatchers.<java.util.Map<String, Object>>any()))
                .thenThrow(new RuntimeException("start boom"));
        when(runtime.startProcessInstanceByKeyAndTenantId(
                anyString(),
                org.mockito.ArgumentMatchers
                        .<java.util.Map<String, Object>>any(),
                anyString()))
                .thenThrow(new RuntimeException("start boom"));
        AbacPort security =
                mock(AbacPort.class);
        when(security.enforce(anyString(), any(), any(), any(),
                anyString())).thenReturn(List.of());
        BpmnRuntimeService service = new BpmnRuntimeService(
                definitions,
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
                mock(CmmnTaskService.class),
                Step7cDevAFakes.historyLevels(mock(HistoryLevelConfigService.class)),
                mock(HistoryService.class),
                mock(CmmnHistoryService.class));
        assertThatThrownBy(() -> service.start("default",
                "rootFix5Proc", java.util.Map.of()))
                .isInstanceOf(EngineException.class);
        verify(ensurer).rollbackPromotions(List.of("dep-9"));
    }

    @Test
    void cmmnStartFailRollsBackPromotions() throws Exception {
        ModelingDefinitionService definitions =
                mock(ModelingDefinitionService.class);
        String xml = cmmnXml("<cmmn:decisionTask id=\"t1\" "
                + "decisionRef=\"loanDecision\"/>");
        when(definitions.getRequired(anyString(), anyString(),
                anyString())).thenReturn(new EngineDefinition(
                        "cmmn", "c1", "Case", 1, "default", null, xml,
                        Instant.now()));
        // INT-REV-RUNTIME-1: start pre-check now reads the
        // governing XML decisionRef too; the referenced DMN
        // definition exists in the tenant (validator parity).
        when(definitions.exists(anyString(), anyString(),
                anyString())).thenReturn(true);
        ReferencedDecisionDmnEnsurer ensurer =
                mock(ReferencedDecisionDmnEnsurer.class);
        when(ensurer.ensureForXmlTracked(anyString(), anyString(),
                any())).thenReturn(List.of("dep-7"));
        CmmnRepositoryService repository =
                mock(CmmnRepositoryService.class);
        var caseQuery = mock(org.flowable.cmmn.api.repository
                .CaseDefinitionQuery.class);
        when(repository.createCaseDefinitionQuery())
                .thenReturn(caseQuery);
        when(caseQuery.caseDefinitionKey(anyString()))
                .thenReturn(caseQuery);
        when(caseQuery.caseDefinitionTenantId(anyString()))
                .thenReturn(caseQuery);
        when(caseQuery.latestVersion()).thenReturn(caseQuery);
        var deployed = mock(org.flowable.cmmn.api.repository
                .CaseDefinition.class);
        when(deployed.getDeploymentId()).thenReturn("dep-case");
        when(deployed.getResourceName()).thenReturn("c1.cmmn");
        when(deployed.getVersion()).thenReturn(1);
        when(caseQuery.singleResult()).thenReturn(deployed);
        var deploymentQuery = mock(org.flowable.cmmn.api.repository
                .CmmnDeploymentQuery.class);
        when(repository.createDeploymentQuery())
                .thenReturn(deploymentQuery);
        when(deploymentQuery.deploymentId(anyString()))
                .thenReturn(deploymentQuery);
        var cmmnRuntime = mock(
                org.flowable.cmmn.api.CmmnRuntimeService.class);
        var builder = mock(org.flowable.cmmn.api.runtime
                .CaseInstanceBuilder.class);
        when(cmmnRuntime.createCaseInstanceBuilder())
                .thenReturn(builder);
        when(builder.caseDefinitionKey(anyString()))
                .thenReturn(builder);
        when(builder.variables(any())).thenReturn(builder);
        when(builder.businessKey(anyString())).thenReturn(builder);
        when(builder.tenantId(anyString())).thenReturn(builder);
        when(builder.start()).thenThrow(
                new RuntimeException("start boom"));
        AbacPort security =
                mock(AbacPort.class);
        when(security.enforce(anyString(), any(), any(), any(),
                anyString())).thenReturn(List.of());
        GenericEventListenerRegistrar registrar =
                mock(GenericEventListenerRegistrar.class);
        when(registrar.ensureRegistered(anyString(), any()))
                .thenReturn(List.of());
        CmmnRuntimeService service = new CmmnRuntimeService(
                definitions, repository, cmmnRuntime,
                mock(org.flowable.cmmn.api.DynamicCmmnService.class),
                identityCompiler(DiscretionaryItemCompiler.class),
                identityCompiler(CaseFileCompiler.class), security,
                mock(CmmnConditionEvaluator.class),
                mock(CaseRoleEnforcer.class), registrar,
                identityCompiler(HttpTaskCompiler.class),
                identityCompiler(ModelTypeTaskCompiler.class),
                ensurer, mock(CmmnDeployValidationGuard.class),
                mock(SequencePort.class),
                Step7cDevAFakes.historyLevels(mock(HistoryLevelConfigService.class)),
                mock(CaseDataContractEnforcer.class),
                mock(CmmnHistoryService.class));
        assertThatThrownBy(() -> service.start("default", "c1",
                java.util.Map.of()))
                .isInstanceOf(EngineException.class);
        verify(ensurer).rollbackPromotions(List.of("dep-7"));
    }
}
