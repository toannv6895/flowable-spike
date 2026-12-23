package com.example.spike.cmmn.application;

import com.example.spike.engineshared.application.ModelTypeTaskCompiler;

import com.example.spike.engineshared.api.XmlInspector;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.spike.engineshared.api.ProblemIds;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

/**
 * Wave-1b CMMN dev round 2: cmmn-regression-qa-adversarial-1 — the
 * round-1 schema gate validated the stored XML, but deploy compiles
 * discretionary items first, so a planningTable before a sentry
 * inside a stage (deployed/started fine before the gate) became
 * validate-invalid and deploy-422. The gate now checks the compiled
 * form deploy actually hands to the engine, while genuinely
 * XSD-invalid XML still fails with the real blocker named.
 */
class CmmnWave1bDevRound2Test {

    private final ObjectMapper mapper = new ObjectMapper();

    private CmmnValidator validator() {
        return new CmmnValidator(new XmlInspector(),
                new CmmnReferenceChecker(null, null, null, null), new ModelTypeTaskCompiler());
    }

    private static final String CONTENT = """
            {"nodes":[
              {"id":"stage1","type":"stage","label":"Stage 1","props":{}},
              {"id":"approveEv","type":"userEventListener","label":"Approve",
               "props":{"parentId":"stage1"}},
              {"id":"reviewTask","type":"humanTask","label":"Review",
               "props":{"parentId":"stage1","assignee":"olivia"}},
              {"id":"extraTask","type":"humanTask","label":"Extra",
               "props":{"parentId":"stage1","discretionary":true,
                        "assignee":"olivia"}}],
             "edges":[{"id":"e1","source":"approveEv","target":"reviewTask",
                       "kind":"entry","standardEvent":"occur"}]}
            """;

    /** QA control model shape: planningTable before sentry in stage. */
    private static String xml(String extraPlanItemAttrs, String tail) {
        return """
                <?xml version="1.0" encoding="UTF-8"?>
                <cmmn:definitions xmlns:cmmn="http://www.omg.org/spec/CMMN/20151109/MODEL"
                    xmlns:flowable="http://flowable.org/cmmn"
                    id="Definitions_armyCmmnDevRt2"
                    targetNamespace="http://orchestrate.example/cmmn">
                <cmmn:case id="armyCmmnDevRt2" name="Army Case">
                <cmmn:casePlanModel id="planModel" name="Army Case" autoComplete="true">
                <cmmn:planItem id="pi_stage1" name="Stage 1" definitionRef="stage1"/>
                <cmmn:stage id="stage1" name="Stage 1" autoComplete="false">
                <cmmn:planItem id="pi_approveEv" name="Approve" definitionRef="approveEv"/>
                <cmmn:planItem id="pi_reviewTask" name="Review" definitionRef="reviewTask"%s><cmmn:entryCriterion id="e1_c" sentryRef="e1"/></cmmn:planItem>
                <cmmn:planningTable id="pt_stage1"><cmmn:discretionaryItem id="di_extraTask" definitionRef="extraTask"/></cmmn:planningTable>
                <cmmn:sentry id="e1"><cmmn:planItemOnPart id="e1_on" sourceRef="pi_approveEv"><cmmn:standardEvent>occur</cmmn:standardEvent></cmmn:planItemOnPart></cmmn:sentry>
                <cmmn:userEventListener id="approveEv" name="Approve"/>
                <cmmn:humanTask id="reviewTask" name="Review" flowable:assignee="olivia"/>
                <cmmn:humanTask id="extraTask" name="Extra" flowable:assignee="olivia"/>
                %s
                </cmmn:stage></cmmn:casePlanModel></cmmn:case></cmmn:definitions>
                """.formatted(extraPlanItemAttrs, tail);
    }

    @Test
    void planningTableBeforeSentryIsNotSchemaInvalid() throws Exception {
        var problems = validator().validateProblems("default", "armyCmmnDevRt2",
                mapper.readTree(CONTENT), xml("", ""));
        assertThat(problems).noneMatch(problem -> ProblemIds
                .CMMN_XML_SCHEMA_INVALID.equals(problem.id()));
        assertThat(new CmmnXmlSchemaChecker(CmmnDeployCompiler.createDefault(new ModelTypeTaskCompiler())).schemaProblem(xml("", "")))
                .isEmpty();
        // Compiled form deploy hands to the engine has no planningTable.
        assertThat(CmmnDeployCompiler.createDefault(new ModelTypeTaskCompiler()).compile(xml("", "")))
                .doesNotContain("planningTable");
    }

    @Test
    void bogusAttributeWithPlanningTableStillSchemaInvalid()
            throws Exception {
        var problems = validator().validateProblems("default", "armyCmmnDevRt2",
                mapper.readTree(CONTENT), xml(" bogusAttr=\"1\"", ""));
        assertThat(problems).anyMatch(problem -> ProblemIds
                .CMMN_XML_SCHEMA_INVALID.equals(problem.id())
                && problem.isError()
                && problem.message().contains("bogusAttr")
                && !problem.message().contains("cvc-"));
    }

    @Test
    void unknownElementWithPlanningTableNamesRealBlocker()
            throws Exception {
        var problems = validator().validateProblems("default", "armyCmmnDevRt2",
                mapper.readTree(CONTENT),
                xml("", "<cmmn:bogusElement id=\"bogus1\"/>"));
        assertThat(problems).anyMatch(problem -> ProblemIds
                .CMMN_XML_SCHEMA_INVALID.equals(problem.id())
                && problem.isError()
                && problem.message().contains("bogusElement")
                && !problem.message().contains("namespace:"));
    }
}
