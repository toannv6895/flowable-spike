package com.example.spike.cmmn.application;

import com.example.spike.engineshared.application.ModelTypeTaskCompiler;

import com.example.spike.engineshared.api.XmlInspector;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.spike.engineshared.api.ProblemIds;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

/**
 * Wave-1b CMMN dev round 1: cmmn-qa-runtime-1 (validate must catch
 * XSD-invalid XML that deploy rejects) and cmmn-qa-adversarial-1
 * (DOCTYPE parser wording must not leak the parser feature URI).
 */
class CmmnWave1bDevRound1Test {

    private final ObjectMapper mapper = new ObjectMapper();

    private CmmnValidator validator() {
        return new CmmnValidator(new XmlInspector(),
                new CmmnReferenceChecker(null, null, null, null), new ModelTypeTaskCompiler());
    }

    private static final String CONTENT = """
            {"nodes":[
              {"id":"stage1","type":"stage","label":"Stage One","props":{}},
              {"id":"task1","type":"humanTask","label":"Task One",
               "props":{"parentId":"stage1"}}],
             "edges":[]}
            """;

    private static String xml(String planItemAttrs) {
        return """
                <definitions xmlns="http://www.omg.org/spec/CMMN/20151109/MODEL"
                    targetNamespace="http://orchestrate.example/cmmn">
                  <case id="armyCmmnDevXsd"><casePlanModel id="plan">
                    <planItem id="pi_stage1" definitionRef="stage1"%s/>
                    <stage id="stage1" name="Stage One">
                      <planItem id="pi_task1" definitionRef="task1"/>
                      <humanTask id="task1" name="Task One"/>
                    </stage>
                  </casePlanModel></case>
                </definitions>
                """.formatted(planItemAttrs);
    }

    @Test
    void schemaValidXmlHasNoSchemaProblem() throws Exception {
        var problems = validator().validateProblems("default", "armyCmmnDevXsd",
                mapper.readTree(CONTENT), xml(""));
        assertThat(problems).noneMatch(problem -> ProblemIds
                .CMMN_XML_SCHEMA_INVALID.equals(problem.id()));
    }

    @Test
    void unknownPlanItemAttributeIsValidationErrorWithPosition()
            throws Exception {
        var problems = validator().validateProblems("default", "armyCmmnDevXsd",
                mapper.readTree(CONTENT), xml(" bogusAttr=\"1\""));
        assertThat(problems).anyMatch(problem -> ProblemIds
                .CMMN_XML_SCHEMA_INVALID.equals(problem.id())
                && problem.isError()
                && problem.message().contains("bogusAttr")
                && problem.message().contains("line")
                && !problem.message().contains("cvc-"));
    }

    @Test
    void repeatableAttributeOnPlanItemIsValidationError()
            throws Exception {
        var problems = validator().validateProblems("default", "armyCmmnDevXsd",
                mapper.readTree(CONTENT), xml(" isRepeatable=\"true\""));
        assertThat(problems).anyMatch(problem -> ProblemIds
                .CMMN_XML_SCHEMA_INVALID.equals(problem.id())
                && problem.isError());
    }

    @Test
    void doctypeProblemNamesTheDeclarationNotTheParserFeature() {
        var problem = new XmlInspector().wellFormednessProblem(
                "<!DOCTYPE definitions [<!ENTITY x \"y\">]>"
                        + xml(""));
        assertThat(problem).isPresent();
        assertThat(problem.get()).contains("DOCTYPE")
                .doesNotContain("apache.org");
    }
}
