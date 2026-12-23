package com.example.spike.cmmn.application;

import com.example.spike.engineshared.application.ModelTypeTaskCompiler;

import com.example.spike.engineshared.api.XmlInspector;

import com.example.spike.design.application.SimulationService;

import com.example.spike.design.application.CmmnSimulation;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import java.util.Set;

import com.example.spike.engineshared.api.ProblemIds;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

/**
 * Wave-1 CMMN dev round 1 regression tests for the voted findings
 * cmmn-qa-runtime-1 (validate must catch a misplaced
 * applicabilityRule that deploy rejects) and cmmn-qa-runtime-2
 * (simulation step 0 must match runtime states).
 */
class CmmnDevRound1VoteTest {

    private final ObjectMapper mapper = new ObjectMapper();

    private CmmnValidator validator() {
        return new CmmnValidator(new XmlInspector(),
                new CmmnReferenceChecker(null, null, null, null), new ModelTypeTaskCompiler());
    }

    private static final String CONTENT = """
            {"nodes":[
              {"id":"stage1","type":"stage","label":"Stage One","props":{}},
              {"id":"extraTask","type":"humanTask","label":"Extra",
               "props":{"parentId":"stage1","discretionary":true,
                        "applicabilityRule":"${amount > 100}"}}],
             "edges":[]}
            """;

    @Test
    void misplacedApplicabilityRuleIsValidationError() throws Exception {
        String xml = """
                <definitions xmlns="http://www.omg.org/spec/CMMN/20151109/MODEL">
                  <case id="armyCmmnDevApplic"><casePlanModel id="plan">
                    <planItem id="pi_stage1" definitionRef="stage1"/>
                    <stage id="stage1" name="Stage One">
                      <planningTable id="pt1">
                        <discretionaryItem id="di_extra"
                            definitionRef="extraTask">
                          <applicabilityRule id="extra_applicability">
                            <condition><body>${amount > 100}</body></condition>
                          </applicabilityRule>
                        </discretionaryItem>
                      </planningTable>
                      <humanTask id="extraTask" name="Extra"/>
                    </stage>
                  </casePlanModel></case>
                </definitions>
                """;
        var problems = validator().validateProblems("default",
                "armyCmmnDevApplic", mapper.readTree(CONTENT), xml);
        assertThat(problems)
                .anyMatch(problem -> ProblemIds
                        .CMMN_APPLICABILITY_RULE_MISPLACED
                        .equals(problem.id()) && problem.isError());
    }

    @Test
    void planningTableApplicabilityRuleIsNotMisplaced() throws Exception {
        String xml = """
                <definitions xmlns="http://www.omg.org/spec/CMMN/20151109/MODEL">
                  <case id="armyCmmnDevApplic"><casePlanModel id="plan">
                    <planItem id="pi_stage1" definitionRef="stage1"/>
                    <stage id="stage1" name="Stage One">
                      <planningTable id="pt1">
                        <applicabilityRule id="extra_applicability">
                          <condition><body>${amount > 100}</body></condition>
                        </applicabilityRule>
                        <discretionaryItem id="di_extra"
                            definitionRef="extraTask"
                            applicabilityRuleRefs="extra_applicability"/>
                      </planningTable>
                      <humanTask id="extraTask" name="Extra"/>
                    </stage>
                  </casePlanModel></case>
                </definitions>
                """;
        var problems = validator().validateProblems("default",
                "armyCmmnDevApplic", mapper.readTree(CONTENT), xml);
        assertThat(problems).noneMatch(problem -> ProblemIds
                .CMMN_APPLICABILITY_RULE_MISPLACED.equals(problem.id()));
    }

    @Test
    void simulationStepZeroMatchesRuntimeStates() throws Exception {
        String content = """
                {"nodes":[
                  {"id":"stage1","type":"stage","label":"Stage","props":{}},
                  {"id":"collectTask","type":"humanTask","label":"Collect",
                   "props":{"parentId":"stage1"}},
                  {"id":"approveTask","type":"humanTask","label":"Approve",
                   "props":{"parentId":"stage1"}},
                  {"id":"ms1","type":"milestone","label":"Done",
                   "props":{"parentId":"stage1"}},
                  {"id":"fragment1","type":"planFragment","label":"Frag",
                   "props":{"parentId":"stage1","discretionary":true}},
                  {"id":"fragTask","type":"humanTask","label":"Frag task",
                   "props":{"parentId":"fragment1"}},
                  {"id":"extraTask","type":"humanTask","label":"Extra",
                   "props":{"parentId":"stage1","discretionary":true}}],
                 "edges":[
                  {"id":"e1","source":"collectTask","target":"approveTask",
                   "kind":"entry","standardEvent":"complete"},
                  {"id":"e2","source":"approveTask","target":"ms1",
                   "kind":"entry","standardEvent":"complete",
                   "condition":"${amount > 100}"}]}
                """;
        SimulationService service = org.mockito.Mockito
                .mock(SimulationService.class);
        org.mockito.Mockito.when(service.condition(
                org.mockito.ArgumentMatchers.anyString(),
                org.mockito.ArgumentMatchers.anyMap()))
                .thenReturn(Boolean.TRUE);
        var graph = SimulationService.Graph.parse(
                mapper.readTree(content));
        var state = new SimulationService.State();
        state.variables.put("amount", 500);
        var simulation = new CmmnSimulation(service, graph, state,
                new SimulationService.Caller("default", "olivia",
                        Set.of()));
        simulation.apply("step", null);
        // Runtime at step 0: milestone available behind its sentry
        // (not completed), approve available, discretionary fragment
        // available with its child not active, extra available.
        assertThat(state.status)
                .containsEntry("stage1", "active")
                .containsEntry("collectTask", "active")
                .containsEntry("approveTask", "available")
                .containsEntry("ms1", "available")
                .containsEntry("fragment1", "available")
                .containsEntry("extraTask", "available");
        assertThat(state.status.get("fragTask")).isNotEqualTo("active");
        assertThat(Map.copyOf(state.status)).doesNotContainValue(
                "completed");
    }
}
