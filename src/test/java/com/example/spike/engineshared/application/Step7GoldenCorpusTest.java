package com.example.spike.engineshared.application;

import com.example.spike.bpmn.application.BpmnValidator;
import com.example.spike.cmmn.application.CmmnReferenceChecker;
import com.example.spike.cmmn.application.CmmnValidator;
import com.example.spike.dmn.application.DmnValidator;
import com.example.spike.engineshared.api.XmlInspector;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.fail;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import com.example.spike.engineshared.api.ValidationProblem;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Step 7a freeze golden corpus (step7-design.md sections 5.1/5.2/9).
 *
 * <p>Structural mode only: validators are hand-built with null
 * repositories/ports, which is the pre-existing structural semantics
 * (reference existence checks pass, nothing materialises seed rows).
 * The DB-state fixture probes (seed materialise asymmetry, soft-deleted
 * rows, cross-tenant references) are the 7c hard gate and are specified
 * in {@code step7/contract-freeze.md}; this corpus locks the problem
 * list (id, severity, message, order) and the compiler output
 * byte-for-byte so the 7e compiler split and 7f validator registry
 * cannot drift silently.
 *
 * <p>Expected output lives in {@code step7/golden/expected.txt},
 * captured on the freeze tree. Re-capture (only with architect review)
 * by running with {@code -Dstep7.capture=<path>}: the actual output is
 * written there instead of asserted. The same source compiles on the
 * freeze tree (no import of the moved exception type) so capture and
 * verification run identical code on both trees.
 */
class Step7GoldenCorpusTest {

    private static final String BPMN_HEAD =
            "<definitions xmlns=\"http://www.omg.org/spec/BPMN/20100524/MODEL\""
                    + " xmlns:flowable=\"http://flowable.org/bpmn\""
                    + " xmlns:sr=\"http://example.org/sr\""
                    + " xmlns:bpmndi=\"http://www.omg.org/spec/BPMN/20100524/DI\""
                    + " xmlns:dc=\"http://www.omg.org/spec/DD/20100524/DC\""
                    + " xmlns:di=\"http://www.omg.org/spec/DD/20100524/DI\""
                    + " targetNamespace=\"http://example.org/step7\">";
    private static final String CMMN_HEAD =
            "<definitions xmlns=\"http://www.omg.org/spec/CMMN/20151109/MODEL\""
                    + " xmlns:flowable=\"http://flowable.org/cmmn\""
                    + " xmlns:sr=\"http://example.org/sr\""
                    + " targetNamespace=\"http://example.org/step7\">";
    private static final String DMN_HEAD =
            "<definitions xmlns=\"https://www.omg.org/spec/DMN/20191111/MODEL/\""
                    + " id=\"defs\" name=\"Defs\""
                    + " namespace=\"http://example.org/step7\">";

    private static final String BPMN_VALID = BPMN_HEAD
            + "<process id=\"p1\" isExecutable=\"true\">"
            + "<startEvent id=\"start\"/><userTask id=\"review\" name=\"Review\"/>"
            + "<endEvent id=\"end\"/>"
            + "<sequenceFlow id=\"f1\" sourceRef=\"start\" targetRef=\"review\"/>"
            + "<sequenceFlow id=\"f2\" sourceRef=\"review\" targetRef=\"end\"/>"
            + "</process>"
            + "<bpmndi:BPMNDiagram id=\"diagram\"><bpmndi:BPMNPlane id=\"plane\""
            + " bpmnElement=\"p1\">"
            + "<bpmndi:BPMNShape id=\"shapeStart\" bpmnElement=\"start\">"
            + "<dc:Bounds x=\"10\" y=\"10\" width=\"36\" height=\"36\"/>"
            + "</bpmndi:BPMNShape></bpmndi:BPMNPlane></bpmndi:BPMNDiagram>"
            + "</definitions>";

    private static final String CMMN_VALID = CMMN_HEAD
            + "<case id=\"c1\" name=\"Case\"><casePlanModel id=\"plan\">"
            + "<planItem id=\"piReview\" definitionRef=\"review\"/>"
            + "<planItem id=\"piDone\" definitionRef=\"done\">"
            + "<entryCriterion id=\"entryDone\" sentryRef=\"sentryDone\"/>"
            + "</planItem>"
            + "<sentry id=\"sentryDone\"><planItemOnPart id=\"onPart\""
            + " sourceRef=\"piReview\"><standardEvent>complete</standardEvent>"
            + "</planItemOnPart></sentry>"
            + "<humanTask id=\"review\" name=\"Review\"/>"
            + "<milestone id=\"done\" name=\"Done\"/>"
            + "</casePlanModel></case></definitions>";

    private static final String DMN_VALID = DMN_HEAD
            + "<decision id=\"d1\" name=\"Decision\">"
            + "<decisionTable id=\"table\" hitPolicy=\"FIRST\">"
            + "<input id=\"in1\"><inputExpression id=\"expr1\" typeRef=\"number\">"
            + "<text>amount</text></inputExpression></input>"
            + "<output id=\"out1\" name=\"approved\" typeRef=\"boolean\"/>"
            + "<rule id=\"r1\"><inputEntry id=\"ie1\"><text>&gt;= 100</text>"
            + "</inputEntry><outputEntry id=\"oe1\"><text>true</text>"
            + "</outputEntry></rule>"
            + "<rule id=\"r2\"><inputEntry id=\"ie2\"><text>-</text></inputEntry>"
            + "<outputEntry id=\"oe2\"><text>false</text></outputEntry></rule>"
            + "</decisionTable></decision></definitions>";

    private final ObjectMapper mapper = new ObjectMapper();
    private final XmlInspector inspector = new XmlInspector();
    private final BpmnValidator bpmn = new BpmnValidator(inspector);
    private final CmmnValidator cmmn = new CmmnValidator(inspector,
            new CmmnReferenceChecker(null, null, null, null), new ModelTypeTaskCompiler());
    private final DmnValidator dmn = new DmnValidator(inspector);
    private final ModelTypeTaskCompiler compiler = new ModelTypeTaskCompiler();

    @Test
    void goldenCorpusMatchesFreezeCapture() throws IOException {
        String actual = capture();
        String capturePath = System.getProperty("step7.capture");
        if (capturePath != null && !capturePath.isBlank()) {
            Files.writeString(Path.of(capturePath), actual,
                    StandardCharsets.UTF_8);
            return;
        }
        try (InputStream in = getClass().getResourceAsStream(
                "/step7/golden/expected.txt")) {
            if (in == null) {
                fail("missing /step7/golden/expected.txt fixture");
            }
            String expected = new String(in.readAllBytes(),
                    StandardCharsets.UTF_8);
            assertEquals(expected, actual,
                    "step7 golden corpus drifted from freeze capture; "
                            + "diff is a behaviour change unless re-captured "
                            + "with architect review");
        }
    }

    private String capture() {
        List<String> out = new ArrayList<>();
        validatorCases(out);
        compilerCases(out);
        return String.join("\n", out) + "\n";
    }

    private void validatorCases(List<String> out) {
        // ---- BPMN ----
        problems(out, "bpmn-valid-xmlonly",
                bpmn.validateProblems("tenantA", "p1", null, BPMN_VALID));
        problems(out, "bpmn-empty",
                bpmn.validateProblems("tenantA", "p1", null, null));
        problems(out, "bpmn-malformed",
                bpmn.validateProblems("tenantA", "p1", null, "<definitions><process"));
        problems(out, "bpmn-dangling-flow", bpmn.validateProblems("tenantA", "p1",
                null, BPMN_HEAD + "<process id=\"p1\" isExecutable=\"true\">"
                        + "<startEvent id=\"start\"/><endEvent id=\"end\"/>"
                        + "<sequenceFlow id=\"f1\" sourceRef=\"start\""
                        + " targetRef=\"ghost\"/></process></definitions>"));
        problems(out, "bpmn-duplicate-id", bpmn.validateProblems("tenantA", "p1",
                null, BPMN_HEAD + "<process id=\"p1\" isExecutable=\"true\">"
                        + "<startEvent id=\"same\"/><userTask id=\"same\"/>"
                        + "<endEvent id=\"end\"/></process></definitions>"));
        problems(out, "bpmn-no-start-no-end", bpmn.validateProblems("tenantA", "p1",
                null, BPMN_HEAD + "<process id=\"p1\" isExecutable=\"true\">"
                        + "<userTask id=\"only\"/></process></definitions>"));
        problems(out, "bpmn-sr-reference-plain-and-expression",
                bpmn.validateProblems("tenantA", "p1", null, BPMN_HEAD
                        + "<process id=\"p1\" isExecutable=\"true\">"
                        + "<startEvent id=\"start\"/>"
                        + "<serviceTask id=\"notify\"><extensionElements>"
                        + "<sr:reference notificationKey=\"loanTaskNotification\"/>"
                        + "</extensionElements></serviceTask>"
                        + "<serviceTask id=\"notifyExpr\"><extensionElements>"
                        + "<sr:reference notificationKey=\"${channelKey}\"/>"
                        + "</extensionElements></serviceTask>"
                        + "<endEvent id=\"end\"/>"
                        + "<sequenceFlow id=\"f1\" sourceRef=\"start\""
                        + " targetRef=\"notify\"/>"
                        + "<sequenceFlow id=\"f2\" sourceRef=\"notify\""
                        + " targetRef=\"notifyExpr\"/>"
                        + "<sequenceFlow id=\"f3\" sourceRef=\"notifyExpr\""
                        + " targetRef=\"end\"/></process></definitions>"));
        problems(out, "bpmn-governing-decision", bpmn.validateProblems("tenantA",
                "p1", null, BPMN_HEAD
                        + "<process id=\"p1\" isExecutable=\"true\">"
                        + "<startEvent id=\"start\"/>"
                        + "<businessRuleTask id=\"decide\""
                        + " flowable:decisionTableReferenceKey=\"loanDecision\"/>"
                        + "<endEvent id=\"end\"/>"
                        + "<sequenceFlow id=\"f1\" sourceRef=\"start\""
                        + " targetRef=\"decide\"/>"
                        + "<sequenceFlow id=\"f2\" sourceRef=\"decide\""
                        + " targetRef=\"end\"/></process></definitions>"));
        problems(out, "bpmn-foreign-cmmn-element", bpmn.validateProblems("tenantA",
                "p1", null, BPMN_HEAD
                        + "<process id=\"p1\" isExecutable=\"true\">"
                        + "<startEvent id=\"start\"/><humanTask id=\"alien\"/>"
                        + "<endEvent id=\"end\"/></process></definitions>"));
        problems(out, "bpmn-content-graph-invalid", bpmn.validateProblems("tenantA",
                "p1", json("{\"nodes\":[{\"id\":\"start\","
                        + "\"type\":\"startEvent\"},{\"id\":\"task\","
                        + "\"type\":\"userTask\"}],\"edges\":[{\"id\":\"e1\","
                        + "\"source\":\"start\",\"target\":\"ghost\"}]}"),
                null));
        problems(out, "bpmn-timer-invalid", bpmn.validateProblems("tenantA", "p1",
                null, BPMN_HEAD + "<process id=\"p1\" isExecutable=\"true\">"
                        + "<startEvent id=\"start\"><timerEventDefinition>"
                        + "<timeDuration>not-a-duration</timeDuration>"
                        + "</timerEventDefinition></startEvent>"
                        + "<endEvent id=\"end\"/></process></definitions>"));
        problems(out, "bpmn-blank-tenant", bpmn.validateProblems(" ", "p1", null,
                BPMN_VALID));
        // ---- CMMN ----
        problems(out, "cmmn-valid", cmmn.validateProblems("tenantA", "c1",
                json("{\"nodes\":[{\"id\":\"review\","
                        + "\"type\":\"humanTask\",\"label\":\"Review\","
                        + "\"props\":{}},{\"id\":\"done\","
                        + "\"type\":\"milestone\",\"label\":\"Done\","
                        + "\"props\":{}}],\"edges\":[]}"),
                CMMN_VALID));
        problems(out, "cmmn-xmlonly-content-missing",
                cmmn.validateProblems("tenantA", "c1", null, CMMN_VALID));
        problems(out, "cmmn-empty-content",
                cmmn.validateProblems("tenantA", "c1", null, null));
        problems(out, "cmmn-malformed",
                cmmn.validateProblems("tenantA", "c1", null, "<definitions><case"));
        problems(out, "cmmn-dangling-sentry", cmmn.validateProblems("tenantA", "c1",
                null, CMMN_HEAD + "<case id=\"c1\"><casePlanModel id=\"plan\">"
                        + "<planItem id=\"piReview\" definitionRef=\"review\">"
                        + "<entryCriterion id=\"entry\" sentryRef=\"ghost\"/>"
                        + "</planItem><humanTask id=\"review\"/>"
                        + "</casePlanModel></case></definitions>"));
        problems(out, "cmmn-foreign-bpmn-element", cmmn.validateProblems("tenantA",
                "c1", null, CMMN_HEAD
                        + "<case id=\"c1\"><casePlanModel id=\"plan\">"
                        + "<planItem id=\"piTask\" definitionRef=\"task\"/>"
                        + "<userTask id=\"task\"/>"
                        + "</casePlanModel></case></definitions>"));
        problems(out, "cmmn-content-graph-invalid", cmmn.validateProblems("tenantA",
                "c1", json("{\"nodes\":[{\"id\":\"n1\","
                        + "\"type\":\"noSuchType\"}],\"edges\":[]}"), null));
        problems(out, "cmmn-decision-service-reference-structural",
                cmmn.validateProblems("tenantA", "c1", null, CMMN_HEAD
                        + "<case id=\"c1\"><casePlanModel id=\"plan\">"
                        + "<planItem id=\"piDecide\" definitionRef=\"decide\"/>"
                        + "<task id=\"decide\"><extensionElements>"
                        + "<sr:reference"
                        + " decisionServiceKey=\"loanDecisionService\"/>"
                        + "</extensionElements></task>"
                        + "</casePlanModel></case></definitions>"));
        problems(out, "cmmn-blank-tenant",
                cmmn.validateProblems(null, "c1", null, CMMN_VALID));
        // ---- DMN ----
        problems(out, "dmn-valid", dmn.validateProblems("d1", null, DMN_VALID));
        problems(out, "dmn-empty", dmn.validateProblems("d1", null, null));
        problems(out, "dmn-malformed",
                dmn.validateProblems("d1", null, "<definitions><decision"));
        problems(out, "dmn-hitpolicy-and-duplicate-output",
                dmn.validateProblems("d1", null, DMN_HEAD
                        + "<decision id=\"d1\"><decisionTable id=\"table\""
                        + " hitPolicy=\"SOMETIMES\">"
                        + "<input id=\"in1\"><inputExpression id=\"expr1\""
                        + " typeRef=\"number\"><text>amount</text>"
                        + "</inputExpression></input>"
                        + "<output id=\"out1\" name=\"approved\""
                        + " typeRef=\"boolean\"/>"
                        + "<output id=\"out2\" name=\"approved\""
                        + " typeRef=\"boolean\"/>"
                        + "<rule id=\"r1\"><inputEntry id=\"ie1\"><text>-</text>"
                        + "</inputEntry><outputEntry id=\"oe1\"><text>true</text>"
                        + "</outputEntry><outputEntry id=\"oe2\"><text>false</text>"
                        + "</outputEntry></rule>"
                        + "</decisionTable></decision></definitions>"));
        problems(out, "dmn-key-mismatch",
                dmn.validateProblems("otherKey", null, DMN_VALID));
        problems(out, "dmn-content-entry-syntax", dmn.validateProblems("d1",
                json("{\"inputs\":[{\"id\":\"in1\",\"label\":\"Amount\","
                        + "\"expression\":\"amount\",\"typeRef\":\"number\"}],"
                        + "\"outputs\":[{\"id\":\"out1\",\"name\":\"approved\","
                        + "\"typeRef\":\"boolean\"}],\"rules\":[{\"id\":\"r1\","
                        + "\"inputEntries\":[\">>>\"],"
                        + "\"outputEntries\":[\"true\"]}]}"),
                DMN_VALID));
    }

    private void compilerCases(List<String> out) {
        compiled(out, "compile-unchanged-bpmn", BPMN_VALID, "tenantA");
        compiled(out, "compile-unchanged-cmmn", CMMN_VALID, "tenantA");
        compiled(out, "compile-null", null, "tenantA");
        compiled(out, "compile-malformed-fail-open",
                "<definitions><process id=\"p1\"", "tenantA");
        compiled(out, "compile-sr-notification", BPMN_HEAD
                + "<process id=\"p1\" isExecutable=\"true\">"
                + "<startEvent id=\"start\"/>"
                + "<serviceTask id=\"notify\"><extensionElements>"
                + "<sr:reference notificationKey=\"loanTaskNotification\"/>"
                + "</extensionElements></serviceTask>"
                + "<endEvent id=\"end\"/></process></definitions>", "tenantA");
        compiled(out, "compile-sr-decision-service-cmmn", CMMN_HEAD
                + "<case id=\"c1\"><casePlanModel id=\"plan\">"
                + "<planItem id=\"piDecide\" definitionRef=\"decide\"/>"
                + "<task id=\"decide\"><extensionElements>"
                + "<sr:reference decisionServiceKey=\"loanDecisionService\"/>"
                + "</extensionElements></task>"
                + "</casePlanModel></case></definitions>", "tenantA");
        compiled(out, "compile-sr-conflict-throws", BPMN_HEAD
                + "<process id=\"p1\" isExecutable=\"true\">"
                + "<serviceTask id=\"both\"><extensionElements>"
                + "<sr:reference notificationKey=\"n1\""
                + " decisionServiceKey=\"d1\"/>"
                + "</extensionElements></serviceTask>"
                + "</process></definitions>", "tenantA");
        compiled(out, "compile-governing-decision", BPMN_HEAD
                + "<process id=\"p1\" isExecutable=\"true\">"
                + "<businessRuleTask id=\"decide\""
                + " flowable:decisionTableReferenceKey=\"loanDecision\"/>"
                + "</process></definitions>", "tenantA");
        String processTask = CMMN_HEAD
                + "<case id=\"c1\"><casePlanModel id=\"plan\">"
                + "<planItem id=\"piChild\" definitionRef=\"child\"/>"
                + "<processTask id=\"child\" processRef=\"childProcess\""
                + " flowable:fallbackToDefaultTenant=\"true\"/>"
                + "</casePlanModel></case></definitions>";
        compiled(out, "compile-process-task-fallback-tenant",
                processTask, "tenantA");
        compiled(out, "compile-process-task-fallback-default-tenant",
                processTask, null);
        compiled(out, "compile-foreign-cmmn-in-bpmn", BPMN_HEAD
                + "<process id=\"p1\" isExecutable=\"true\">"
                + "<startEvent id=\"start\"/><humanTask id=\"alien\"/>"
                + "</process></definitions>", "tenantA");
        compiled(out, "compile-foreign-bpmn-in-cmmn", CMMN_HEAD
                + "<case id=\"c1\"><casePlanModel id=\"plan\">"
                + "<planItem id=\"piTask\" definitionRef=\"task\"/>"
                + "<userTask id=\"task\"/>"
                + "</casePlanModel></case></definitions>", "tenantA");
        compiled(out, "compile-choreography", BPMN_HEAD
                + "<choreography id=\"ch1\">"
                + "<participant id=\"partA\" name=\"A\"/>"
                + "<participant id=\"partB\" name=\"B\"/>"
                + "<choreographyTask id=\"ct1\" initiatingParticipantRef=\"partA\">"
                + "<participantRef>partA</participantRef>"
                + "<participantRef>partB</participantRef>"
                + "</choreographyTask></choreography></definitions>",
                "tenantA");
        compiled(out, "compile-case-file-cmmn", CMMN_HEAD
                + "<case id=\"c1\"><caseFileModel id=\"caseFile\">"
                + "<caseFileItem id=\"cfiDoc\" name=\"document\"/>"
                + "</caseFileModel><casePlanModel id=\"plan\">"
                + "<planItem id=\"piReview\" definitionRef=\"review\"/>"
                + "<humanTask id=\"review\"/>"
                + "</casePlanModel></case></definitions>", "tenantA");
        compiled(out, "compile-documentation-and-metadata", BPMN_HEAD
                + "<process id=\"p1\" isExecutable=\"true\">"
                + "<documentation id=\"doc1\">  Review the loan  </documentation>"
                + "<startEvent id=\"start\"/><userTask id=\"review\">"
                + "<extensionElements>"
                + "<sr:reference formKey=\"loanApplication\"/>"
                + "</extensionElements></userTask>"
                + "<endEvent id=\"end\"/></process></definitions>", "tenantA");
        compiled(out, "compile-http-task", BPMN_HEAD
                + "<process id=\"p1\" isExecutable=\"true\">"
                + "<serviceTask id=\"callApi\""
                + " flowable:delegateExpression=\"${modelingHttpTask}\">"
                + "<extensionElements><flowable:field name=\"httpMethod\">"
                + "<flowable:string>GET</flowable:string></flowable:field>"
                + "</extensionElements></serviceTask>"
                + "</process></definitions>", "tenantA");
    }

    private JsonNode json(String text) {
        try {
            return mapper.readTree(text);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private void problems(List<String> out, String name,
                          List<ValidationProblem> problems) {
        out.add("== validator " + name + " count=" + problems.size());
        for (ValidationProblem problem : problems) {
            out.add(problem.id() + "|" + problem.severity() + "|"
                    + escape(problem.message()));
        }
    }

    private void compiled(List<String> out, String name, String xml,
                          String tenantId) {
        out.add("== compiler " + name + " tenant="
                + (tenantId == null ? "<null>" : tenantId));
        try {
            String result = compiler.compile(xml, tenantId);
            out.add(result == null ? "<null>" : escape(result));
            out.add("byteIdentical=" + (xml == null ? result == null
                    : xml.equals(result)));
        } catch (RuntimeException e) {
            out.add("THROWS " + e.getClass().getSimpleName() + "|"
                    + escape(String.valueOf(e.getMessage())));
        }
    }

    private static String escape(String text) {
        return normaliseSetOrder(text).replace("\\", "\\\\")
                .replace("\r", "\\r").replace("\n", "\\n");
    }

    /**
     * Set.of iteration order varies per JVM run (observed freeze vs
     * refactor capture diff, 2026-12-23: DMN hit-policy message listed
     * the same set in two orders). Sort the bracketed list in
     * "must be one of [...]" messages so the corpus locks id, severity,
     * wording and problem order without locking JVM set order.
     */
    private static String normaliseSetOrder(String text) {
        java.util.regex.Matcher matcher = java.util.regex.Pattern
                .compile("(must be one of \\[)([^]]+)(])").matcher(text);
        if (!matcher.find()) {
            return text;
        }
        List<String> items = new ArrayList<>(
                List.of(matcher.group(2).split(", ")));
        java.util.Collections.sort(items);
        return matcher.replaceFirst(java.util.regex.Matcher.quoteReplacement(
                matcher.group(1) + String.join(", ", items)
                        + matcher.group(3)));
    }
}
