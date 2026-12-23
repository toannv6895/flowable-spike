package com.example.spike.cmmn.application;

import com.example.spike.engineshared.application.ModelTypeTaskCompiler;

import com.example.spike.engineshared.api.XmlInspector;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.spike.engineshared.api.ProblemIds;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

/**
 * Wave-1b CMMN dev round 2: cmmn-regression-adversarial-1 — a
 * processTask pointing at a BPMN draft saved in the tenant but never
 * deployed validated {@code valid:true}, deployed 200, then failed at
 * case start ("process definition ... was not found"). Existence as a
 * modeling definition is not startability (§7.1): validate must error
 * until the referenced process/case/decision is deployed, which also
 * blocks deploy through requireDeployable.
 */
class CmmnRegressionAdversarial1Test {

    private final ObjectMapper mapper = new ObjectMapper();

    private CmmnValidator validator(boolean exists, boolean deployed) {
        var checker = new CmmnReferenceChecker(null, null, null, null) {
            @Override public boolean processExists(String t, String k) {
                return exists;
            }
            @Override public boolean caseExists(String t, String k) {
                return exists;
            }
            @Override public boolean decisionExists(String t, String k) {
                return exists;
            }
            @Override public boolean processDeployed(String t, String k) {
                return deployed;
            }
            @Override public boolean caseDeployed(String t, String k) {
                return deployed;
            }
            @Override public boolean decisionDeployed(String t, String k) {
                return deployed;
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
    void savedButUndeployedProcessReferenceIsValidateError()
            throws Exception {
        var content = mapper.readTree("""
                {"nodes":[{"id":"task1","type":"processTask","label":"T",
                  "props":{"processRef":"armyCmmnAdvDraftProc"}}],"edges":[]}
                """);
        var problems = validator(true, false).validateProblems(
                "army-cmmn-qa-adversarial-retest", "armyCmmnAdvDraftRef",
                content, refXml("armyCmmnAdvDraftRef",
                        "<processTask id=\"task1\" name=\"T\""
                                + " flowable:processRef="
                                + "\"armyCmmnAdvDraftProc\"/>"));
        assertThat(problems).anyMatch(problem -> ProblemIds
                .CMMN_PROCESS_REFERENCE_NOT_DEPLOYED.equals(problem.id())
                && problem.isError()
                && problem.message().contains("armyCmmnAdvDraftProc")
                && problem.message().contains("not deployed yet")
                && problem.message().contains("deploy is blocked"));
        // Graph + XML checks dedupe to one line.
        assertThat(problems.stream().filter(problem -> ProblemIds
                .CMMN_PROCESS_REFERENCE_NOT_DEPLOYED.equals(problem.id()))
                .count()).isEqualTo(1);
        assertThat(problems).noneMatch(problem -> problem.id()
                .endsWith("_REFERENCE_NOT_FOUND"));
    }

    @Test
    void savedButUndeployedCaseAndDecisionReferencesAreErrors()
            throws Exception {
        var caseContent = mapper.readTree("""
                {"nodes":[{"id":"task1","type":"caseTask","label":"C",
                  "props":{"caseRef":"draftChildCase"}}],"edges":[]}
                """);
        assertThat(validator(true, false).validateProblems("army-cmmn-dev",
                "armyCmmnDevCaseRef", caseContent,
                refXml("armyCmmnDevCaseRef",
                        "<caseTask id=\"task1\" name=\"C\""
                                + " flowable:caseRef=\"draftChildCase\"/>")))
                .anyMatch(problem -> ProblemIds
                        .CMMN_CASE_REFERENCE_NOT_DEPLOYED
                        .equals(problem.id()) && problem.isError());

        var decisionContent = mapper.readTree("""
                {"nodes":[{"id":"task1","type":"decisionTask","label":"D",
                  "props":{"decisionRef":"draftDecision"}}],"edges":[]}
                """);
        assertThat(validator(true, false).validateProblems("army-cmmn-dev",
                "armyCmmnDevDecRef", decisionContent,
                refXml("armyCmmnDevDecRef",
                        "<decisionTask id=\"task1\" name=\"D\""
                                + " flowable:decisionRef=\"draftDecision\"/>")))
                .anyMatch(problem -> ProblemIds
                        .CMMN_DECISION_REFERENCE_NOT_DEPLOYED
                        .equals(problem.id()) && problem.isError());
    }

    @Test
    void deployedReferenceHasNoReferenceProblem() throws Exception {
        var content = mapper.readTree("""
                {"nodes":[{"id":"task1","type":"processTask","label":"T",
                  "props":{"processRef":"deployedProc"}}],"edges":[]}
                """);
        var problems = validator(true, true).validateProblems("army-cmmn-dev",
                "armyCmmnDevProcRef", content,
                refXml("armyCmmnDevProcRef",
                        "<processTask id=\"task1\" name=\"T\""
                                + " flowable:processRef=\"deployedProc\"/>"));
        assertThat(problems).noneMatch(problem -> problem.id()
                .contains("_REFERENCE_"));
    }

    @Test
    void unknownReferenceStaysNotFoundNotNotDeployed() throws Exception {
        var content = mapper.readTree("""
                {"nodes":[{"id":"task1","type":"processTask","label":"T",
                  "props":{"processRef":"noSuchProcess"}}],"edges":[]}
                """);
        var problems = validator(false, false).validateProblems("army-cmmn-dev",
                "armyCmmnDevProcRef", content,
                refXml("armyCmmnDevProcRef",
                        "<processTask id=\"task1\" name=\"T\""
                                + " flowable:processRef=\"noSuchProcess\"/>"));
        assertThat(problems).anyMatch(problem -> ProblemIds
                .CMMN_PROCESS_REFERENCE_NOT_FOUND.equals(problem.id())
                && problem.isError());
        assertThat(problems).noneMatch(problem -> problem.id()
                .endsWith("_REFERENCE_NOT_DEPLOYED"));
    }

    @Test
    void xmlOnlyUndeployedReferenceIsValidateError() throws Exception {
        var content = mapper.readTree("""
                {"nodes":[{"id":"task1","type":"processTask","label":"T",
                  "props":{}}],"edges":[]}
                """);
        var problems = validator(true, false).validateProblems("army-cmmn-dev",
                "armyCmmnDevProcRef", content,
                refXml("armyCmmnDevProcRef",
                        "<processTask id=\"task1\" name=\"T\""
                                + " flowable:processRef=\"draftOnlyInXml\"/>"));
        assertThat(problems).anyMatch(problem -> ProblemIds
                .CMMN_PROCESS_REFERENCE_NOT_DEPLOYED.equals(problem.id())
                && problem.isError()
                && problem.message().contains("draftOnlyInXml"));
    }
}
