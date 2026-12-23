package com.example.spike.engineshared.application;

import com.example.spike.dmn.application.DmnDeployValidationGuard;

import com.example.spike.cmmn.application.CmmnDeployCompiler;

import com.example.spike.cmmn.application.CmmnReferenceChecker;
import com.example.spike.cmmn.application.CmmnRuntimeService;
import com.example.spike.cmmn.application.CmmnValidator;
import com.example.spike.cmmn.application.CmmnXmlSchemaChecker;
import com.example.spike.dmn.application.DmnDecisionServiceCompiler;
import com.example.spike.dmn.application.DmnRuntimeService;
import com.example.spike.engineshared.api.XmlInspector;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.example.spike.dmn.api.DmnEvaluation;
import com.example.spike.engineshared.api.EngineDefinition;
import com.example.spike.decisionservice.application.DecisionServiceDefinitionService;
import com.example.spike.decisionservice.application.DecisionServiceExecutionService;
import com.example.spike.decisionservice.infrastructure.persistence.DecisionServiceDefinitionRepository;
import com.example.spike.history.application.DecisionAuditRecorder;
import com.example.spike.engineshared.api.EngineModelTypes;
import com.example.spike.engineshared.api.ProblemIds;
import java.util.List;
import java.util.Map;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import org.flowable.dmn.api.DmnDecision;
import org.flowable.dmn.api.DmnDecisionQuery;
import org.flowable.dmn.api.DmnDecisionService;
import org.flowable.dmn.api.DmnDeployment;
import org.flowable.dmn.api.DmnDeploymentBuilder;
import org.flowable.dmn.api.DmnRepositoryService;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import tools.jackson.databind.ObjectMapper;

/**
 * INT-REV-RUNTIME-1..4 (integration review 2026-12-22, assurance
 * lane): expression references extracted literally by the runtime
 * ensure, legacy ensureDeployed promoting a draft / leaving a
 * stale explicit-default copy, schema-gate whitelist by name on
 * the first XSD error only, and vendor discretionary items in the
 * runtime view. Oracle per finding in
 * review-merged-runtime-cmmn.md.
 */
class IntRevRuntimeFixTest {

    private final ObjectMapper mapper = new ObjectMapper();

    private EngineDefinition definition(String content, String xml)
            throws Exception {
        return new EngineDefinition("cmmn", "k", "K", 1, "t1",
                mapper.readTree(content), xml, Instant.now());
    }

    // ---- Finding 1: expression references are not literal keys ----

    @Test
    void expressionReferencesAreNotLiteralKeys() throws Exception {
        var def = definition("""
                {"nodes":[{"id":"d1","type":"decisionTask",
                 "props":{"decisionServiceKey":"${svcVar}"}},
                {"id":"d2","type":"decisionTask",
                 "props":{"decisionKey":"${decVar}"}},
                {"id":"d3","type":"decisionTask",
                 "props":{"decisionServiceKey":"plainSvc"}},
                {"id":"d4","type":"decisionTask",
                 "props":{"decisionKey":"plainDec"}}]}
                """, null);
        assertThat(CmmnRuntimeService.decisionServiceReferences(def))
                .containsExactly("plainSvc");
        assertThat(CmmnRuntimeService.decisionReferences(def))
                .containsExactly("plainDec");
    }

    @Test
    void vendorXmlDecisionTableKeyIsNotGoverning() throws Exception {
        var def = definition("{\"nodes\":[]}",
                "<vendor:decisionTask"
                        + " xmlns:vendor=\"http://vendor.example/x\""
                        + " decisionTableReferenceKey=\"ghostDec\"/>");
        assertThat(CmmnRuntimeService.decisionReferences(def))
                .isEmpty();
        var def2 = definition("{\"nodes\":[]}",
                "<vendor:task xmlns:vendor=\"http://vendor.example/x\">"
                        + "<vendor:extensionElements>"
                        + "<vendor:reference"
                        + " decisionServiceKey=\"ghostSvc\"/>"
                        + "</vendor:extensionElements></vendor:task>");
        assertThat(CmmnRuntimeService.decisionServiceReferences(def2))
                .isEmpty();
    }

    // ---- Finding 3: schema gate, every plain attribute ----

    private static String xml(String humanAttrs, String planItemAttrs,
            String extra) {
        return """
                <?xml version="1.0" encoding="UTF-8"?>
                <cmmn:definitions xmlns:cmmn="http://www.omg.org/spec/CMMN/20151109/MODEL"
                    xmlns:flowable="http://flowable.org/cmmn"
                    xmlns:vendor="http://vendor.example/meta"
                    id="Definitions_probe" targetNamespace="http://orchestrate.example/cmmn">
                <cmmn:case id="probeCase" name="Probe">
                <cmmn:casePlanModel id="planModel" name="Probe" autoComplete="true">
                <cmmn:planItem id="pi_stage1" definitionRef="stage1"/>
                <cmmn:stage id="stage1" name="Stage" autoComplete="false">
                <cmmn:planItem id="pi_review" definitionRef="reviewTask"%s/>
                <cmmn:planningTable id="pt1">
                  <cmmn:discretionaryItem id="di_extra" definitionRef="extraTask"/>
                </cmmn:planningTable>
                <cmmn:humanTask id="reviewTask" name="Review"%s/>
                <cmmn:humanTask id="extraTask" name="Extra" flowable:assignee="olivia"/>
                %s
                </cmmn:stage></cmmn:casePlanModel></cmmn:case></cmmn:definitions>
                """.formatted(planItemAttrs, humanAttrs, extra);
    }

    @Test
    void plainGoverningFormKeyIsCompilable() {
        assertThat(new CmmnXmlSchemaChecker(CmmnDeployCompiler.createDefault(new ModelTypeTaskCompiler()))
                .schemaProblem(xml(" formKey=\"f1\"", "", "")))
                .isEmpty();
        assertThat(new CmmnXmlSchemaChecker(CmmnDeployCompiler.createDefault(new ModelTypeTaskCompiler()))
                .schemaProblem(xml(" assignee=\"olivia\""
                        + " candidateUsers=\"a,b\" dueDate=\"2026-01-01\"",
                        "", "")))
                .isEmpty();
    }

    @Test
    void bogusPlainAttributeBlockedRegardlessOfOrder() {
        var checker = new CmmnXmlSchemaChecker(CmmnDeployCompiler.createDefault(new ModelTypeTaskCompiler()));
        assertThat(checker.schemaProblem(
                xml("", " processRef=\"p1\" bogusAttr=\"1\"", "")))
                .hasValueSatisfying(problem -> assertThat(problem)
                        .contains("bogusAttr"));
        assertThat(checker.schemaProblem(
                xml("", " bogusAttr=\"1\" processRef=\"p1\"", "")))
                .hasValueSatisfying(problem -> assertThat(problem)
                        .contains("bogusAttr"));
        // Whitelist name on the wrong element is not governing.
        assertThat(checker.schemaProblem(
                xml("", " type=\"x\"", "")))
                .hasValueSatisfying(problem -> assertThat(problem)
                        .contains("type"));
        assertThat(checker.schemaProblem(
                xml("", " formKey=\"f1\"", "")))
                .hasValueSatisfying(problem -> assertThat(problem)
                        .contains("formKey"));
    }

    // ---- Finding 4: vendor discretionary items ----

    @Test
    void vendorDiscretionaryItemIsNotPhantom() {
        String vendorDisc = xml(" flowable:assignee=\"olivia\"", "",
                "<vendor:discretionaryItem id=\"vdi\""
                        + " definitionRef=\"ghostTask\"/>"
                        + "<vendor:planningTable id=\"vpt\">"
                        + "<vendor:applicabilityRule id=\"r1\">"
                        + "<vendor:condition>${false}</vendor:condition>"
                        + "</vendor:applicabilityRule></vendor:planningTable>");
        var items = new XmlInspector()
                .cmmnDiscretionaryItems(vendorDisc);
        assertThat(items).containsOnlyKeys("extraTask");
        assertThat(items.get("extraTask").applicabilityRule())
                .isNull();
    }

    @Test
    void vendorFirstRuleDoesNotHideRealItem() {
        String vendorFirst = xml(" flowable:assignee=\"olivia\"", "",
                "").replace("<cmmn:planningTable",
                "<vendor:discretionaryItem id=\"vdi2\""
                        + " definitionRef=\"extraTask\""
                        + " applicabilityRuleRefs=\"vr\"/>"
                        + "<vendor:applicabilityRule id=\"vr\">"
                        + "<vendor:condition>${false}</vendor:condition>"
                        + "</vendor:applicabilityRule>"
                        + "<cmmn:planningTable");
        var items = new XmlInspector()
                .cmmnDiscretionaryItems(vendorFirst);
        assertThat(items).containsOnlyKeys("extraTask");
        assertThat(items.get("extraTask").applicabilityRule())
                .isNull();
        assertThat(items.get("extraTask").parentId())
                .isEqualTo("stage1");
    }

    // ---- Finding 2: ensureDeployed never promotes the draft ----

    @Test
    void ensureDeployedRepairsStaleExplicitFromDeployedXml()
            throws Exception {
        var definitions = mock(ModelingDefinitionService.class);
        var validation = mock(DmnDeployValidationGuard.class);
        var repo = mock(DmnRepositoryService.class);
        var runtime = new DmnRuntimeService(definitions, validation,
                repo, mock(DmnDecisionService.class),
                new DmnDecisionServiceCompiler());
        // Saved draft v2 exists; deployed governing copy is v1,
        // explicit-default copy is stale v0.
        when(definitions.getRequired("default", EngineModelTypes.DMN,
                "loanDecision")).thenReturn(new EngineDefinition(
                "dmn", "loanDecision", "Loan", 2, "default", null,
                "<dmn>v2-draft</dmn>", Instant.now()));
        DmnDecision governing = mock(DmnDecision.class);
        when(governing.getDeploymentId()).thenReturn("dep-v1");
        when(governing.getResourceName())
                .thenReturn("loanDecision.dmn.xml");
        when(governing.getVersion()).thenReturn(1);
        DmnDecision explicit = mock(DmnDecision.class);
        when(explicit.getDeploymentId()).thenReturn("dep-v0");
        when(explicit.getResourceName())
                .thenReturn("loanDecision.dmn.xml");
        DmnDecisionQuery blankQuery = mock(DmnDecisionQuery.class);
        when(blankQuery.decisionKey(anyString()))
                .thenReturn(blankQuery);
        when(blankQuery.latestVersion()).thenReturn(blankQuery);
        when(blankQuery.decisionWithoutTenantId())
                .thenReturn(blankQuery);
        when(blankQuery.singleResult()).thenReturn(governing);
        DmnDecisionQuery explicitQuery = mock(DmnDecisionQuery.class);
        when(explicitQuery.decisionKey(anyString()))
                .thenReturn(explicitQuery);
        when(explicitQuery.decisionTenantId(anyString()))
                .thenReturn(explicitQuery);
        when(explicitQuery.latestVersion())
                .thenReturn(explicitQuery);
        when(explicitQuery.singleResult()).thenReturn(explicit);
        when(explicitQuery.count()).thenReturn(1L);
        when(repo.createDecisionQuery()).thenReturn(blankQuery,
                explicitQuery, explicitQuery);
        when(repo.getResourceAsStream("dep-v1",
                "loanDecision.dmn.xml")).thenReturn(
                new ByteArrayInputStream(
                        "<dmn>v1</dmn>".getBytes(
                                StandardCharsets.UTF_8)));
        when(repo.getResourceAsStream("dep-v0",
                "loanDecision.dmn.xml")).thenReturn(
                new ByteArrayInputStream(
                        "<dmn>v0</dmn>".getBytes(
                                StandardCharsets.UTF_8)));
        DmnDeploymentBuilder builder =
                mock(DmnDeploymentBuilder.class);
        when(builder.name(anyString())).thenReturn(builder);
        when(builder.addString(anyString(), anyString()))
                .thenReturn(builder);
        when(builder.tenantId(anyString())).thenReturn(builder);
        DmnDeployment repair = mock(DmnDeployment.class);
        when(repair.getId()).thenReturn("dep-repair");
        when(builder.deploy()).thenReturn(repair);
        when(repo.createDeployment()).thenReturn(builder);

        runtime.ensureDeployed("default", "loanDecision");

        // Repair copies the deployed v1 XML, never the v2 draft,
        // and no explicit deploy (draft promotion) ran.
        ArgumentCaptor<String> xmlCaptor =
                ArgumentCaptor.forClass(String.class);
        verify(builder).addString(anyString(), xmlCaptor.capture());
        assertThat(xmlCaptor.getValue()).isEqualTo("<dmn>v1</dmn>");
        verify(validation, never()).requireDeployable(anyString(),
                any());
    }

    @Test
    void expressionReferencesResolveAgainstStartVariables()
            throws Exception {
        var def = definition("""
                {"nodes":[{"id":"d1","type":"decisionTask",
                 "props":{"decisionServiceKey":"${svcVar}"}},
                {"id":"d2","type":"decisionTask",
                 "props":{"decisionKey":"#{decVar}"}}]}
                """, null);
        assertThat(CmmnRuntimeService.decisionServiceReferences(
                def, Map.of("svcVar", "realSvc")))
                .containsExactly("realSvc");
        assertThat(CmmnRuntimeService.decisionReferences(
                def, Map.of("decVar", "realDec")))
                .containsExactly("realDec");
        // Unresolvable yet: dropped, never the literal.
        assertThat(CmmnRuntimeService.decisionServiceReferences(
                def, Map.of("other", "x"))).isEmpty();
    }

    @Test
    void packagedEnsureTrackedReturnsCreatedAndRollsBackOwn()
            throws Exception {
        var definitions = mock(
                DecisionServiceDefinitionService.class);
        var dmnRuntime = mock(com.example.spike.dmn.api.DmnDeployment.class);
        var service = new DecisionServiceExecutionService(
                definitions, dmnRuntime, mock(DmnEvaluation.class),
                mock(DecisionAuditRecorder.class));
        var content = mapper.readTree("""
                {"outputDecisions":[{"decisionKey":"dmnA"},
                              {"decisionKey":"dmnB"}]}
                """);
        when(definitions.getModel("t1", "svc")).thenReturn(
                new DecisionServiceDefinitionService
                        .DecisionServiceModel("id", "svc", "Svc", 1,
                                content, 0, Instant.now()));
        when(dmnRuntime.decisionIds("t1", "dmnA"))
                .thenReturn(List.of("dmnA"));
        when(dmnRuntime.decisionIds("t1", "dmnB"))
                .thenReturn(List.of("dmnB"));
        when(dmnRuntime.ensureDeployed("t1", "dmnA"))
                .thenReturn(List.of("dep-a"));
        when(dmnRuntime.ensureDeployed("t1", "dmnB"))
                .thenThrow(new IllegalStateException("boom"));
        org.assertj.core.api.Assertions
                .assertThatThrownBy(() -> service
                        .ensurePackagedDeployedTracked("t1", "svc"))
                .isInstanceOf(IllegalStateException.class);
        verify(dmnRuntime).deleteDeployments(List.of("dep-a"));
    }

    @Test
    void ghostDecisionServiceIsOneProblemRow() throws Exception {
        var repo = mock(DecisionServiceDefinitionRepository.class);
        when(repo.findByTenantIdAndDecisionServiceKeyOrderByVersionDesc(
                anyString(), anyString())).thenReturn(List.of());
        var checker = new CmmnReferenceChecker(null, null, null,
                null, Step7cDevAFakes.decisionCatalog(repo), null,
                Step7cDevAFakes.decisionServiceCatalog(repo));
        var validator = new CmmnValidator(new XmlInspector(),
                checker, new ModelTypeTaskCompiler());
        String content = """
                {"nodes":[
                  {"id":"stage1","type":"stage","props":{}},
                  {"id":"d1","type":"decisionTask",
                   "props":{"parentId":"stage1",
                            "decisionServiceKey":"ghostSvc"}}],
                 "edges":[]}
                """;
        String caseXml = xml(" flowable:assignee=\"olivia\"", "",
                "<cmmn:task id=\"d1\" name=\"Dec\">"
                        + "<cmmn:extensionElements>"
                        + "<sr:reference"
                        + " xmlns:sr=\"http://orchestrate.example/sr\""
                        + " decisionServiceKey=\"ghostSvc\"/>"
                        + "</cmmn:extensionElements></cmmn:task>");
        var problems = validator.validateProblems("default", "probeCase",
                mapper.readTree(content), caseXml);
        long rows = problems.stream().filter(problem ->
                ProblemIds.CMMN_DECISION_SERVICE_NOT_FOUND
                        .equals(problem.id())
                        || ProblemIds
                                .CMMN_DECISION_SERVICE_REFERENCE_NOT_FOUND
                                .equals(problem.id())).count();
        assertThat(rows).isEqualTo(1);
    }
}
