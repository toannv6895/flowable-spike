package com.example.spike.cmmn.application;

import com.example.spike.engineshared.api.XmlInspector;

import com.example.spike.engineshared.application.ModelTypeTaskCompiler;

import com.example.spike.design.application.SimulationService;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;

import com.example.spike.design.http.SimulationRequest;
import com.example.spike.engineshared.api.EngineDefinition;
import com.example.spike.engineshared.api.EngineException;
import com.example.spike.engineshared.api.ProblemIds;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

/**
 * Wave1b dev round 1 (new vote): runtime-1 applicability rule declared
 * only in XML planning table, runtime-2 dangling process/decision
 * reference is a validate error, runtime-3 simulation bogus action.
 */
class CmmnWave1bDevVoteTest {

    private final ObjectMapper mapper = new ObjectMapper();

    private static final String MANUAL_XML = """
            <definitions xmlns="http://www.omg.org/spec/CMMN/20151109/MODEL"
                xmlns:flowable="http://flowable.org/cmmn"
                targetNamespace="http://example.com/spike">
              <case id="armyCmmnDevManual" name="Manual">
                <casePlanModel id="plan" name="Plan">
                  <planItem id="planItemStage1" definitionRef="stage1"/>
                  <stage id="stage1" name="Stage 1">
                    <planningTable id="pt">
                      <applicabilityRule id="appRule">
                        <condition>${amount &gt; 1000}</condition>
                      </applicabilityRule>
                      <discretionaryItem id="discDiscTask"
                          definitionRef="discTask"
                          applicabilityRuleRefs="appRule"/>
                    </planningTable>
                    <humanTask id="discTask" name="Disc task"
                        flowable:assignee="olivia"/>
                  </stage>
                </casePlanModel>
              </case>
            </definitions>
            """;

    @Test
    void xmlPlanningTableApplicabilityMergesIntoRuntimeNodes()
            throws Exception {
        // Editor props carry discretionary only — no applicabilityRule.
        var content = mapper.readTree("""
                {"nodes":[
                  {"id":"stage1","type":"stage","label":"Stage 1","props":{}},
                  {"id":"discTask","type":"humanTask","label":"Disc task",
                   "props":{"parentId":"stage1","discretionary":true}}],
                 "edges":[]}
                """);
        var definition = new EngineDefinition("cmmn", "armyCmmnDevManual",
                "Manual", 1, "army-cmmn-dev", content, MANUAL_XML,
                Instant.now());
        var nodes = CmmnRuntimeService.discretionaryNodesFrom(definition);
        assertThat(nodes.get("discTask").discretionary()).isTrue();
        assertThat(nodes.get("discTask").applicabilityRule())
                .isEqualTo("${amount > 1000}");
    }

    @Test
    void xmlOnlyDiscretionaryItemStillGovernsRuntime() throws Exception {
        var content = mapper.readTree("""
                {"nodes":[
                  {"id":"stage1","type":"stage","label":"Stage 1","props":{}}],
                 "edges":[]}
                """);
        var definition = new EngineDefinition("cmmn", "armyCmmnDevManual",
                "Manual", 1, "army-cmmn-dev", content, MANUAL_XML,
                Instant.now());
        var node = CmmnRuntimeService.discretionaryNodesFrom(definition)
                .get("discTask");
        assertThat(node).isNotNull();
        assertThat(node.discretionary()).isTrue();
        assertThat(node.applicabilityRule()).isEqualTo("${amount > 1000}");
        assertThat(node.parentId()).isEqualTo("stage1");
    }

    private CmmnValidator validator(boolean referencesExist) {
        var checker = new CmmnReferenceChecker(null, null, null, null) {
            @Override public boolean processExists(String t, String k) {
                return referencesExist;
            }
            @Override public boolean caseExists(String t, String k) {
                return referencesExist;
            }
            @Override public boolean decisionExists(String t, String k) {
                return referencesExist;
            }
            @Override public boolean formExists(String t, String k) {
                return true;
            }
            @Override public boolean slaExists(String t, String k) {
                return true;
            }
            @Override public boolean pageExists(String t, String k) {
                return true;
            }
        };
        return new CmmnValidator(new XmlInspector(), checker, new ModelTypeTaskCompiler());
    }

    private static String refXml(String key, String taskElement) {
        return """
                <definitions xmlns="http://www.omg.org/spec/CMMN/20151109/MODEL"
                    xmlns:flowable="http://flowable.org/cmmn"
                    targetNamespace="http://example.com/spike">
                  <case id="%s" name="%s"><casePlanModel id="plan">
                    <planItem id="pi_task1" definitionRef="task1"/>
                    %s
                  </casePlanModel></case>
                </definitions>
                """.formatted(key, key, taskElement);
    }

    @Test
    void danglingProcessAndDecisionReferencesAreValidateErrors()
            throws Exception {
        var processContent = mapper.readTree("""
                {"nodes":[{"id":"task1","type":"processTask","label":"P",
                  "props":{"processRef":"noSuchProcess"}}],"edges":[]}
                """);
        var problems = validator(false).validateProblems("army-cmmn-dev",
                "armyCmmnDevProcRef", processContent,
                refXml("armyCmmnDevProcRef",
                        "<processTask id=\"task1\" name=\"P\""
                                + " flowable:processRef=\"noSuchProcess\"/>"));
        assertThat(problems).anyMatch(problem -> ProblemIds
                .CMMN_PROCESS_REFERENCE_NOT_FOUND.equals(problem.id())
                && problem.isError()
                && problem.message().contains("noSuchProcess")
                && problem.message().contains("deploy is blocked"));
        // Graph + XML checks dedupe to one line.
        assertThat(problems.stream().filter(problem -> ProblemIds
                .CMMN_PROCESS_REFERENCE_NOT_FOUND.equals(problem.id()))
                .count()).isEqualTo(1);

        var decisionContent = mapper.readTree("""
                {"nodes":[{"id":"task1","type":"decisionTask","label":"D",
                  "props":{"decisionRef":"noSuchDecision"}}],"edges":[]}
                """);
        var decisionProblems = validator(false).validateProblems("army-cmmn-dev",
                "armyCmmnDevDecRef", decisionContent,
                refXml("armyCmmnDevDecRef",
                        "<decisionTask id=\"task1\" name=\"D\""
                                + " flowable:decisionRef=\"noSuchDecision\"/>"));
        assertThat(decisionProblems).anyMatch(problem -> ProblemIds
                .CMMN_DECISION_REFERENCE_NOT_FOUND.equals(problem.id())
                && problem.isError());
    }

    @Test
    void xmlOnlyDanglingReferenceIsValidateError() throws Exception {
        // Props empty: the reference lives only in the XML.
        var content = mapper.readTree("""
                {"nodes":[{"id":"task1","type":"processTask","label":"P",
                  "props":{}}],"edges":[]}
                """);
        var problems = validator(false).validateProblems("army-cmmn-dev",
                "armyCmmnDevProcRef", content,
                refXml("armyCmmnDevProcRef",
                        "<processTask id=\"task1\" name=\"P\""
                                + " flowable:processRef=\"onlyInDefault\"/>"));
        assertThat(problems).anyMatch(problem -> ProblemIds
                .CMMN_PROCESS_REFERENCE_NOT_FOUND.equals(problem.id())
                && problem.isError()
                && problem.message().contains("onlyInDefault"));
    }

    @Test
    void existingReferenceHasNoNotFoundProblem() throws Exception {
        var content = mapper.readTree("""
                {"nodes":[{"id":"task1","type":"processTask","label":"P",
                  "props":{"processRef":"loanApproval"}}],"edges":[]}
                """);
        var problems = validator(true).validateProblems("default",
                "armyCmmnDevProcRef", content,
                refXml("armyCmmnDevProcRef",
                        "<processTask id=\"task1\" name=\"P\""
                                + " flowable:processRef=\"loanApproval\"/>"));
        assertThat(problems).noneMatch(problem -> problem.id()
                .endsWith("_REFERENCE_NOT_FOUND"));
    }

    @Test
    void simulationBogusNodeAndKindAreClearErrors() throws Exception {
        var graph = SimulationService.Graph.parse(mapper.readTree("""
                {"nodes":[{"id":"evt1","type":"userEventListener",
                  "label":"Approve","props":{}}],"edges":[]}
                """));
        assertThatThrownBy(() -> SimulationService.requireKnownAction(
                "cmmn", "armyCmmnDevSim", graph, "trigger",
                new SimulationRequest.Action("trigger", "bogusXYZ",
                        null, null)))
                .isInstanceOf(EngineException.class)
                .hasMessageContaining("bogusXYZ")
                .extracting(e -> ((EngineException) e).getStatus())
                .isEqualTo(404);
        assertThatThrownBy(() -> SimulationService.requireKnownAction(
                "cmmn", "armyCmmnDevSim", graph, "explode",
                new SimulationRequest.Action("explode", "evt1",
                        null, null)))
                .isInstanceOf(EngineException.class)
                .extracting(e -> ((EngineException) e).getStatus())
                .isEqualTo(400);
        // Known node + kind passes; wrong-state stays a result warning.
        SimulationService.requireKnownAction("cmmn", "armyCmmnDevSim",
                graph, "trigger",
                new SimulationRequest.Action("trigger", "evt1", null,
                        null));
    }
}
