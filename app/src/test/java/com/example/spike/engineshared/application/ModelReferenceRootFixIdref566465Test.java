package com.example.spike.engineshared.application;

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
import com.example.spike.dmn.application.ReferencedDecisionDmnEnsurer;
import com.example.spike.engineshared.api.HttpTaskCompiler;
import com.example.spike.engineshared.api.XmlInspector;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

import com.example.spike.design.application.SecurityPolicyService;
import com.example.spike.history.application
        .HistoryLevelConfigService;
import com.example.spike.engineshared.api.EngineDefinition;
import com.example.spike.engineshared.api.AbacPort;
import com.example.spike.engineshared.api.AuthorityPort;
import com.example.spike.engineshared.api.EngineException;
import com.example.spike.engineshared.api.ValidationProblem;
import com.example.spike.security.abac.AbacResourceService;
import org.flowable.cmmn.api.CmmnHistoryService;
import org.flowable.cmmn.api.CmmnTaskService;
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
 * Permanent regression MRR-336..338 (IDREF56 reopen + IDREF64/65
 * major assurance): businessRuleTask decisionRef-only governing
 * deploy duoc, IDREF plain-only governing set theo tung attr,
 * DI/DC exact namespace + placement hop le.
 */
class ModelReferenceRootFixIdref566465Test {

    private final ObjectMapper mapper = new ObjectMapper();

    private static String bpmnXml(String inner, String extra) {
        return "<?xml version=\"1.0\"?>"
                + "<definitions xmlns=\"http://www.omg.org/spec/BPMN/20100524/MODEL\" "
                + "xmlns:flowable=\"http://flowable.org/bpmn\" "
                + "xmlns:sr=\"http://example.org/sr\" "
                + "xmlns:bpmndi=\"http://www.omg.org/spec/BPMN/20100524/DI\" "
                + "xmlns:cmmndi=\"http://www.omg.org/spec/CMMN/20151109/DI\" "
                + "xmlns:dc=\"http://www.omg.org/spec/DD/20100524/DC\" "
                + "xmlns:di=\"http://www.omg.org/spec/DD/20100524/DI\" "
                + "id=\"defs\" targetNamespace=\"http://example.org/army\">"
                + "<process id=\"rootFix8Proc\" isExecutable=\"true\">"
                + inner + "</process>" + extra + "</definitions>";
    }

    private static String flow(String taskXml) {
        return "<startEvent id=\"start\"/>" + taskXml
                + "<endEvent id=\"end\"/>"
                + "<sequenceFlow id=\"f1\" sourceRef=\"start\" targetRef=\"t1\"/>"
                + "<sequenceFlow id=\"f2\" sourceRef=\"t1\" targetRef=\"end\"/>";
    }

    private static String cmmnXml(String inner, String extra) {
        return "<cmmn:definitions "
                + "xmlns:cmmn=\"http://www.omg.org/spec/CMMN/20151109/MODEL\" "
                + "xmlns:flowable=\"http://flowable.org/cmmn\" "
                + "xmlns:aaa=\"http://flowable.org/cmmn\" "
                + "xmlns:sr=\"http://example.org/sr\" "
                + "xmlns:cmmndi=\"http://www.omg.org/spec/CMMN/20151109/CMMNDI\" "
                + "xmlns:dc=\"http://www.omg.org/spec/CMMN/20151109/DC\" "
                + "id=\"Defs\" targetNamespace=\"http://example.org/army\">"
                + "<cmmn:case id=\"c1\"><cmmn:casePlanModel id=\"plan\">"
                + inner + "</cmmn:casePlanModel></cmmn:case>"
                + extra + "</cmmn:definitions>";
    }

    private List<ValidationProblem> validateBpmnXmlOnly(String xml)
            throws Exception {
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
                null, definitions).validateProblems("default", "rootFix8Proc",
                mapper.readTree("{\"nodes\":[],\"edges\":[]}"), xml);
    }

    // ---------- IDREF56 / MRR-336: decisionRef-only ----------

    private BpmnRuntimeService bpmnService(String xml,
            AtomicReference<String> deployedXml,
            ReferencedDecisionDmnEnsurer ensurer) throws Exception {
        ModelingDefinitionService definitions =
                mock(ModelingDefinitionService.class);
        when(definitions.getRequired(anyString(), anyString(),
                anyString())).thenReturn(new EngineDefinition(
                        "bpmn", "rootFix8Proc", "Proc", 1, "default",
                        null, xml, Instant.now()));
        when(ensurer.acquireTenantLock(anyString()))
                .thenReturn(() -> { });
        when(ensurer.ensureForXmlTracked(anyString(), anyString()))
                .thenReturn(List.of("loanDecision"));
        RepositoryService repository = mock(RepositoryService.class);
        DeploymentBuilder builder = mock(DeploymentBuilder.class);
        Deployment deployment = mock(Deployment.class);
        when(deployment.getId()).thenReturn("dep-1");
        when(repository.createDeployment()).thenReturn(builder);
        when(builder.name(anyString())).thenReturn(builder);
        when(builder.addString(anyString(), anyString()))
                .thenAnswer(inv -> {
                    deployedXml.set(inv.getArgument(1));
                    return builder;
                });
        when(builder.tenantId(anyString())).thenReturn(builder);
        when(builder.deploy()).thenReturn(deployment);
        ProcessDefinitionQuery query =
                mock(ProcessDefinitionQuery.class);
        ProcessDefinition deployed = mock(ProcessDefinition.class);
        when(deployed.getVersion()).thenReturn(1);
        when(repository.createProcessDefinitionQuery())
                .thenReturn(query);
        when(query.deploymentId(anyString())).thenReturn(query);
        when(query.processDefinitionKey(anyString()))
                .thenReturn(query);
        when(query.singleResult()).thenReturn(deployed);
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
                new ModelTypeTaskCompiler(), ensurer,
                mock(AbacPort.class),
                mock(BpmnDeployValidationGuard.class),
                mock(AuthorityPort.class), repository,
                mock(RuntimeService.class), mock(TaskService.class),
                mock(CmmnTaskService.class), Step7cDevAFakes.historyLevels(history),
                mock(HistoryService.class),
                mock(CmmnHistoryService.class));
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

    @Test
    void businessRuleDecisionRefOnlyDeploysAndEnsures()
            throws Exception {
        for (String task : List.of(
                "<businessRuleTask id=\"t1\" "
                        + "decisionRef=\"loanDecision\"/>",
                "<businessRuleTask id=\"t1\" "
                        + "flowable:decisionRef=\"loanDecision\"/>")) {
            String xml = bpmnXml(flow(task), "");
            assertThat(validateBpmnXmlOnly(xml))
                    .noneMatch(ValidationProblem::isError);
            var deployedXml = new AtomicReference<String>();
            var ensurer = mock(ReferencedDecisionDmnEnsurer.class);
            var result = bpmnService(xml, deployedXml, ensurer)
                    .deploy("default", "rootFix8Proc");
            assertThat(result.deploymentId()).isEqualTo("dep-1");
            assertThat(deployedXml.get()).contains("serviceTask")
                    .contains("loanDecision")
                    .doesNotContain("businessRuleTask");
            verify(ensurer).ensureForXmlTracked(eq("default"),
                    eq(xml));
        }
    }

    @Test
    void businessRuleDecisionRefGhostAndConflictStillBlock()
            throws Exception {
        String ghost = bpmnXml(flow("<businessRuleTask id=\"t1\" "
                + "decisionRef=\"ghostDecision\"/>"), "");
        assertThat(validateBpmnXmlOnly(ghost))
                .anyMatch(ValidationProblem::isError);
        String conflict = bpmnXml(flow("<businessRuleTask id=\"t1\" "
                + "decisionRef=\"loanDecision\" "
                + "implementation=\"otherDecision\"/>"), "");
        assertThat(validateBpmnXmlOnly(conflict))
                .anyMatch(ValidationProblem::isError);
        assertThatThrownBy(() -> new ModelTypeTaskCompiler()
                .compile(conflict))
                .isInstanceOf(EngineException.class);
    }

    @Test
    void bareBusinessRuleStillBlockedAndDelegateGuard()
            throws Exception {
        String bare = bpmnXml(flow(
                "<businessRuleTask id=\"t1\"/>"), "");
        var ensurer = mock(ReferencedDecisionDmnEnsurer.class);
        assertThatThrownBy(() -> bpmnService(bare,
                new AtomicReference<>(), ensurer)
                .deploy("default", "rootFix8Proc"))
                .isInstanceOf(EngineException.class)
                .hasMessageContaining("modeling-only");
        // Guard: delegate sr notification khong governing van deploy.
        String delegate = bpmnXml(flow("<businessRuleTask id=\"t1\">"
                + "<extensionElements><sr:reference "
                + "notificationKey=\"welcome\"/>"
                + "</extensionElements></businessRuleTask>"), "");
        var deployedXml = new AtomicReference<String>();
        bpmnService(delegate, deployedXml,
                mock(ReferencedDecisionDmnEnsurer.class))
                .deploy("default", "rootFix8Proc");
        assertThat(deployedXml.get()).contains("serviceTask");
        // Guard cung gia tri decisionRef+implementation.
        String same = bpmnXml(flow("<businessRuleTask id=\"t1\" "
                + "decisionRef=\"loanDecision\" "
                + "implementation=\"loanDecision\"/>"), "");
        assertThat(new ModelTypeTaskCompiler().compile(same))
                .contains("serviceTask").contains("loanDecision")
                .doesNotContain("decisionRef");
    }

    // ---------- IDREF64 / MRR-337: IDREF plain-only ----------

    @Test
    void flowableDefinitionRefOnlyIsMissing() {
        var inspector = new XmlInspector();
        String xml = cmmnXml("<cmmn:planItem id=\"pi1\" "
                + "flowable:definitionRef=\"t1\"/>"
                + "<cmmn:humanTask id=\"t1\"/>", "");
        assertThat(inspector.cmmnPlanItemRefs(xml)).singleElement()
                .satisfies(ref -> assertThat(ref.definitionRef())
                        .isNull());
    }

    @Test
    void flowableIdrefDualPlainGovernsBothOrders() {
        var inspector = new XmlInspector();
        // aaa bound flowable-ns dung truoc plain ghost: plain thang.
        String ghostPlain = cmmnXml("<cmmn:planItem id=\"pi1\" "
                + "aaa:definitionRef=\"t1\" "
                + "definitionRef=\"ghostDef\"/>"
                + "<cmmn:humanTask id=\"t1\"/>", "");
        assertThat(inspector.cmmnPlanItemRefs(ghostPlain))
                .singleElement().satisfies(ref -> assertThat(
                        ref.definitionRef()).isEqualTo("ghostDef"));
        // flowable ghost truoc plain valid: khong chan oan.
        String validPlain = cmmnXml("<cmmn:planItem id=\"pi1\" "
                + "aaa:definitionRef=\"ghostDef\" "
                + "definitionRef=\"t1\"/>"
                + "<cmmn:humanTask id=\"t1\"/>", "");
        assertThat(inspector.cmmnPlanItemRefs(validPlain))
                .singleElement().satisfies(ref -> assertThat(
                        ref.definitionRef()).isEqualTo("t1"));
    }

    @Test
    void flowableSentrySourceAndIdDualPlainGoverns() {
        var inspector = new XmlInspector();
        String xml = cmmnXml(
                "<cmmn:planItem id=\"pi1\" definitionRef=\"t1\">"
                + "<cmmn:entryCriterion id=\"ec1\" "
                + "aaa:sentryRef=\"ghostSentry\" sentryRef=\"s1\"/>"
                + "</cmmn:planItem>"
                + "<cmmn:planItem id=\"pi2\" definitionRef=\"t2\"/>"
                + "<cmmn:sentry aaa:id=\"ghostSentry\" id=\"s1\">"
                + "<cmmn:planItemOnPart id=\"on1\" "
                + "aaa:sourceRef=\"pi2\" sourceRef=\"pi1\"/>"
                + "</cmmn:sentry>"
                + "<cmmn:humanTask aaa:id=\"ghostStep\" id=\"t1\"/>"
                + "<cmmn:humanTask id=\"t2\"/>", "");
        assertThat(inspector.cmmnSentries(xml)).singleElement()
                .satisfies(sentry -> {
                    assertThat(sentry.id()).isEqualTo("s1");
                    assertThat(sentry.sources())
                            .containsExactly("t1");
                    assertThat(sentry.entryTargets())
                            .containsExactly("t1");
                });
        assertThat(inspector.elementIds(xml))
                .contains("t1", "s1")
                .doesNotContain("ghostStep", "ghostSentry");
    }

    @Test
    void compilerStripsFlowableIdrefFormsKeepsPlain() {
        String xml = cmmnXml(
                "<cmmn:planItem aaa:id=\"ghostItem\" id=\"pi1\" "
                + "aaa:definitionRef=\"ghostDef\" "
                + "definitionRef=\"t1\">"
                + "<cmmn:entryCriterion id=\"ec1\" "
                + "aaa:sentryRef=\"ghostSentry\" sentryRef=\"s1\"/>"
                + "</cmmn:planItem>"
                + "<cmmn:sentry id=\"s1\">"
                + "<cmmn:planItemOnPart id=\"on1\" "
                + "aaa:sourceRef=\"ghostItem\" sourceRef=\"pi1\"/>"
                + "</cmmn:sentry>"
                + "<cmmn:humanTask id=\"t1\"/>", "");
        String compiled = new ModelTypeTaskCompiler()
                .compile(xml, "default");
        assertThat(compiled).doesNotContain("ghostItem")
                .doesNotContain("ghostDef")
                .doesNotContain("ghostSentry")
                .doesNotContain("aaa:")
                .contains("definitionRef=\"t1\"")
                .contains("sentryRef=\"s1\"")
                .contains("sourceRef=\"pi1\"");
    }

    @Test
    void flowableTypeAndDecisionRefGuardKept() {
        var inspector = new XmlInspector();
        String xml = cmmnXml("<cmmn:task id=\"t1\" "
                + "flowable:type=\"java\"/>"
                + "<cmmn:decisionTask id=\"t2\" "
                + "flowable:decisionRef=\"loanDecision\" "
                + "flowable:decisionTableReferenceKey="
                + "\"loanDecision\"/>", "");
        assertThat(inspector.cmmnPlanItemDefinitions(xml).get("t1")
                .type()).isEqualTo("servicetask");
        // INT-REV-RUNTIME-1 reopen: flowable:decisionRef la
        // governing input, compiler dich sang plain decisionRef
        // + khai bao externalRef (shape engine doc), khong strip
        // nhu vendor va khong giu dang flowable engine bo qua.
        assertThat(new ModelTypeTaskCompiler().compile(xml,
                "default")).contains("decisionRef=\"loanDecision\"")
                .contains("externalRef=\"loanDecision\"")
                .doesNotContain("flowable:decisionRef");
    }

    // ---------- IDREF65 / MRR-338: DI placement ----------

    @Test
    void wrongPlacementDiStrippedFromDeployCopy() {
        String diagramInProcess = bpmnXml(flow(
                "<userTask id=\"t1\"/>")
                + "<bpmndi:BPMNDiagram id=\"d1\">"
                + "<bpmndi:BPMNPlane id=\"p1\" "
                + "bpmnElement=\"rootFix8Proc\"/>"
                + "</bpmndi:BPMNDiagram>", "");
        assertThat(new ModelTypeTaskCompiler()
                .compile(diagramInProcess))
                .doesNotContain("BPMNDiagram").contains("userTask");
        String boundsInProcess = bpmnXml(flow(
                "<userTask id=\"t1\"/>")
                + "<dc:Bounds x=\"1\" y=\"2\" width=\"3\" "
                + "height=\"4\"/>", "");
        assertThat(new ModelTypeTaskCompiler()
                .compile(boundsInProcess))
                .doesNotContain("Bounds").contains("userTask");
        String cmmnDiInBpmn = bpmnXml(flow(
                "<userTask id=\"t1\"/>"),
                "<cmmndi:CMMNDiagram id=\"cd1\"/>");
        assertThat(new ModelTypeTaskCompiler().compile(cmmnDiInBpmn))
                .doesNotContain("CMMNDiagram").contains("userTask");
        String shapeUnderDefinitions = bpmnXml(flow(
                "<userTask id=\"t1\"/>"),
                "<bpmndi:BPMNShape id=\"sh1\" bpmnElement=\"t1\">"
                + "<dc:Bounds x=\"1\" y=\"2\" width=\"3\" "
                + "height=\"4\"/></bpmndi:BPMNShape>");
        assertThat(new ModelTypeTaskCompiler()
                .compile(shapeUnderDefinitions))
                .doesNotContain("BPMNShape").contains("userTask");
        String cmmnDiagramInPlan = cmmnXml(
                "<cmmn:humanTask id=\"t1\"/>"
                + "<cmmndi:CMMNDiagram id=\"cd1\"/>", "");
        assertThat(new ModelTypeTaskCompiler()
                .compile(cmmnDiagramInPlan, "default"))
                .doesNotContain("CMMNDiagram")
                .contains("humanTask");
        String flowableFieldInProcess = bpmnXml(flow(
                "<userTask id=\"t1\"/>")
                + "<flowable:field name=\"x\">"
                + "<flowable:string>y</flowable:string>"
                + "</flowable:field>", "");
        assertThat(new ModelTypeTaskCompiler()
                .compile(flowableFieldInProcess))
                .doesNotContain("flowable:field")
                .contains("userTask");
    }

    @Test
    void correctPlacementDiAndExtensionMetadataGuard() {
        String bpmn = bpmnXml(flow("<userTask id=\"t1\">"
                + "<extensionElements>"
                + "<bpmndi:BPMNDiagram id=\"metaDiagram\"/>"
                + "</extensionElements></userTask>"),
                "<bpmndi:BPMNDiagram id=\"d1\">"
                + "<bpmndi:BPMNPlane id=\"p1\" "
                + "bpmnElement=\"rootFix8Proc\">"
                + "<bpmndi:BPMNShape id=\"sh1\" bpmnElement=\"t1\">"
                + "<dc:Bounds x=\"1\" y=\"2\" width=\"3\" "
                + "height=\"4\"/></bpmndi:BPMNShape>"
                + "<bpmndi:BPMNEdge id=\"e1\" bpmnElement=\"f1\">"
                + "<di:waypoint x=\"1\" y=\"2\"/>"
                + "<di:waypoint x=\"3\" y=\"4\"/>"
                + "</bpmndi:BPMNEdge>"
                + "</bpmndi:BPMNPlane></bpmndi:BPMNDiagram>");
        assertThat(new ModelTypeTaskCompiler().compile(bpmn))
                .contains("BPMNDiagram").contains("BPMNShape")
                .contains("Bounds").contains("waypoint")
                // MRR-347 / IDREF71 supersede: BPMNDiagram
                // tran thieu BPMNPlane la declared-invalid
                // trong extension lax, strip deploy copy.
                .doesNotContain("metaDiagram");
        // MRR-339 / IDREF65 reopen: hinh editor/XSD that la
        // CMMNDI>CMMNDiagram>CMMNShape truc tiep (khong plane),
        // Bounds roi CMMNLabel bat buoc.
        String cmmn = cmmnXml("<cmmn:humanTask id=\"t1\"/>",
                "<cmmndi:CMMNDI><cmmndi:CMMNDiagram id=\"cd1\">"
                + "<cmmndi:CMMNShape id=\"csh1\" "
                + "cmmnElementRef=\"t1\">"
                + "<dc:Bounds x=\"1\" y=\"2\" width=\"3\" "
                + "height=\"4\"/><cmmndi:CMMNLabel/>"
                + "</cmmndi:CMMNShape>"
                + "</cmmndi:CMMNDiagram></cmmndi:CMMNDI>");
        assertThat(new ModelTypeTaskCompiler().compile(cmmn,
                "default")).contains("CMMNDiagram")
                .contains("CMMNShape").contains("Bounds");
    }
}
