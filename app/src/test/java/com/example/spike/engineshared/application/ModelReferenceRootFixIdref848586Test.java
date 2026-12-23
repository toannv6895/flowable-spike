package com.example.spike.engineshared.application;

import com.example.spike.bpmn.application.BpmnValidator;
import com.example.spike.bpmn.application.StandardLoopCompiler;
import com.example.spike.cmmn.application.CmmnReferenceChecker;
import com.example.spike.cmmn.application.CmmnValidator;
import com.example.spike.engineshared.api.XmlInspector;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import java.util.List;

import com.example.spike.engineshared.api.ProblemIds;
import com.example.spike.engineshared.api.ValidationProblem;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

/**
 * Permanent regression MRR-360/361/362 (IDREF84/85/86 major
 * assurance): definitions@default khong nuot
 * validateXmlStructure; creationDate nam tran/0000 strip;
 * relationship sequence/con la + definitions abstract child
 * strip/reorder; hai loopCondition doc con co expression;
 * startTrigger trong sentry strip; multiplicity Unknown
 * XML-only validator chan nhat quan deploy. Guard giu.
 */
class ModelReferenceRootFixIdref848586Test {

    private static final String FLOW =
            "<startEvent id=\"start\"/><userTask id=\"t1\"/>"
            + "<endEvent id=\"end\"/>"
            + "<sequenceFlow id=\"f1\" sourceRef=\"start\" "
            + "targetRef=\"t1\"/>"
            + "<sequenceFlow id=\"f2\" sourceRef=\"t1\" "
            + "targetRef=\"end\"/>";

    private static String bpmnDefs(String defsAttrs,
            String defsInner) {
        return "<definitions "
                + "xmlns=\"http://www.omg.org/spec/BPMN/20100524/MODEL\" "
                + "xmlns:vendor=\"http://example.org/vendor\" "
                + "xmlns:flowable=\"http://flowable.org/bpmn\" "
                + defsAttrs
                + " targetNamespace=\"http://example.org/army\">"
                + defsInner + "</definitions>";
    }

    private static String bpmnXml(String processInner) {
        return bpmnDefs("id=\"defs\"",
                "<process id=\"p8486\" isExecutable=\"true\">"
                        + processInner + "</process>");
    }

    private static String cmmnDefs(String defsAttrs,
            String defsInner) {
        return "<cmmn:definitions "
                + "xmlns:cmmn=\"http://www.omg.org/spec/CMMN/20151109/MODEL\" "
                + "xmlns:vendor=\"http://example.org/vendor\" "
                + "xmlns:flowable=\"http://flowable.org/cmmn\" "
                + defsAttrs
                + " targetNamespace=\"http://example.org/army\">"
                + defsInner + "</cmmn:definitions>";
    }

    private static final String CASE =
            "<cmmn:case id=\"c1\"><cmmn:casePlanModel "
            + "id=\"plan\"><cmmn:planItem id=\"pi_t1\" "
            + "definitionRef=\"t1\"/><cmmn:humanTask "
            + "id=\"t1\" name=\"T1\"/></cmmn:casePlanModel>"
            + "</cmmn:case>";

    private static String compile(String xml) {
        return new ModelTypeTaskCompiler().compile(xml, "default");
    }

    private List<ValidationProblem> validateBpmn(String xml)
            throws Exception {
        return new BpmnValidator(new XmlInspector()).validateProblems(
                "default", "p8486",
                new ObjectMapper().readTree(
                        "{\"nodes\":[],\"edges\":[]}"), xml);
    }

    private List<ValidationProblem> validateCmmn(String xml)
            throws Exception {
        return validateCmmn(xml, "{\"nodes\":[],\"edges\":[]}");
    }

    private List<ValidationProblem> validateCmmn(String xml,
            String graph) throws Exception {
        ModelingDefinitionService definitions =
                mock(ModelingDefinitionService.class);
        return new CmmnValidator(new XmlInspector(),
                new CmmnReferenceChecker(definitions, null, null,
                        null, null, null, null), new ModelTypeTaskCompiler()).validateProblems("default", "c1",
                        new ObjectMapper().readTree(graph), xml);
    }

    private static boolean hasError(
            List<ValidationProblem> problems, String id) {
        return problems.stream().anyMatch(p -> p.isError()
                && id.equals(p.id()));
    }

    // ---------- IDREF84 definitions@default NPE ----------

    @Test
    void definitionsDefaultDoesNotSwallowValidation()
            throws Exception {
        // definitions@default (attr la, plain strip) +
        // duplicate id element-element: van chan duplicate.
        String dup = bpmnDefs("id=\"defs\" default=\"f1\"",
                "<process id=\"p8486\" isExecutable=\"true\">"
                        + FLOW + "<userTask id=\"t1\"/>"
                        + "</process>");
        assertThat(hasError(validateBpmn(dup),
                ProblemIds.BPMN_NODE_ID_DUPLICATE)).isTrue();
        // definitions@default + isExecutable=false: van chan.
        String notExec = bpmnDefs("id=\"defs\" default=\"f1\"",
                "<process id=\"p8486\" isExecutable=\"false\">"
                        + FLOW + "</process>");
        assertThat(hasError(validateBpmn(notExec),
                ProblemIds.BPMN_PROCESS_NOT_EXECUTABLE)).isTrue();
        // Guard definitions@default sach: khong chan oan
        // (compiler strip attr la), compile khong con default
        // tren root.
        String guard = bpmnDefs("id=\"defs\" default=\"f1\"",
                "<process id=\"p8486\" isExecutable=\"true\">"
                        + FLOW + "</process>");
        assertThat(hasError(validateBpmn(guard),
                ProblemIds.BPMN_CONTENT_XML_MISMATCH)).isFalse();
        assertThat(compile(guard))
                .doesNotContain("default=\"f1\"");
    }

    // ---------- IDREF84 creationDate tran/0000 ----------

    @Test
    void creationDateOverflowAndYearZeroStripped() {
        for (String bad : List.of(
                "99999999999999999999-01-01T00:00:00",
                "0000-01-01T00:00:00",
                "-0000-01-01T00:00:00")) {
            assertThat(compile(cmmnDefs(
                    "id=\"Defs\" creationDate=\"" + bad + "\"",
                    CASE))).doesNotContain(bad);
        }
        // Guard dateTime that giu.
        assertThat(compile(cmmnDefs(
                "id=\"Defs\" creationDate="
                        + "\"2024-02-29T10:00:00+14:00\"",
                CASE))).contains("2024-02-29T10:00:00+14:00");
    }

    // ---------- IDREF84 relationship + abstract ----------

    @Test
    void relationshipSequenceAndAbstractChildNormalized() {
        // target truoc source + con own la: reorder
        // source truoc target, strip con la, guard giu rel.
        String bpmn = compile(bpmnDefs("id=\"defs\"",
                "<process id=\"p8486\" isExecutable=\"true\">"
                        + FLOW + "</process>"
                        + "<relationship id=\"rel1\" type=\"t\">"
                        + "<target>p8486</target>"
                        + "<documentation>d84</documentation>"
                        + "<source>p8486</source>"
                        + "</relationship>"));
        assertThat(bpmn).contains("rel1")
                .doesNotContain("d84");
        assertThat(bpmn.indexOf("<source>"))
                .isLessThan(bpmn.indexOf("<target>"));
        // definitions>eventDefinition abstract literal strip;
        // guard subtype that giu.
        String abstractChild = compile(bpmnDefs("id=\"defs\"",
                "<eventDefinition id=\"ev1\"/>"
                        + "<timerEventDefinition id=\"ted1\">"
                        + "<timeDuration>PT1H</timeDuration>"
                        + "</timerEventDefinition>"
                        + "<process id=\"p8486\" "
                        + "isExecutable=\"true\">" + FLOW
                        + "</process>"));
        assertThat(abstractChild).doesNotContain("ev1")
                .contains("ted1");
        // CMMN definitions>artifact abstract literal strip;
        // guard textAnnotation giu.
        String cmmn = compile(cmmnDefs("id=\"Defs\"",
                "<cmmn:artifact id=\"art1\"/>"
                        + "<cmmn:textAnnotation id=\"ta1\">"
                        + "<cmmn:text>note</cmmn:text>"
                        + "</cmmn:textAnnotation>" + CASE));
        assertThat(cmmn).doesNotContain("art1")
                .contains("ta1").contains("c1");
    }

    // ---------- IDREF84 hai loopCondition ----------

    @Test
    void duplicateLoopConditionReadsExpressionChild()
            throws Exception {
        String loop = "<startEvent id=\"start\"/>"
                + "<userTask id=\"t1\">"
                + "<standardLoopCharacteristics>"
                + "<loopCondition>"
                + "<documentation>d84</documentation>"
                + "</loopCondition>"
                + "<loopCondition>${x}</loopCondition>"
                + "</standardLoopCharacteristics></userTask>"
                + "<endEvent id=\"end\"/>"
                + "<sequenceFlow id=\"f1\" sourceRef=\"start\" "
                + "targetRef=\"t1\"/>"
                + "<sequenceFlow id=\"f2\" sourceRef=\"t1\" "
                + "targetRef=\"end\"/>";
        assertThat(hasError(validateBpmn(bpmnXml(loop)),
                ProblemIds.BPMN_LOOP_CONDITION_MISSING))
                .isFalse();
        // Compiler doc con co expression, khong throw
        // notCompilable, condition vao gateway.
        assertThat(new StandardLoopCompiler()
                .compile(bpmnXml(loop))).contains("${(x)}");
    }

    // ---------- IDREF85 startTrigger trong sentry ----------

    @Test
    void startTriggersInSentryStrippedGuardKept() {
        String cmmn = compile(cmmnDefs("id=\"Defs\"",
                "<cmmn:case id=\"c1\">"
                        + "<cmmn:casePlanModel id=\"plan\">"
                        + "<cmmn:planItem id=\"pi_t1\" "
                        + "definitionRef=\"t1\"/>"
                        + "<cmmn:humanTask id=\"t1\" "
                        + "name=\"T1\"/>"
                        + "<cmmn:sentry id=\"s1\">"
                        + "<cmmn:planItemStartTrigger "
                        + "id=\"pst1\" sourceRef=\"pi_t1\">"
                        + "<cmmn:standardEvent>complete"
                        + "</cmmn:standardEvent>"
                        + "</cmmn:planItemStartTrigger>"
                        + "<cmmn:caseFileItemStartTrigger "
                        + "id=\"cst1\" sourceRef=\"doc\">"
                        + "<cmmn:standardEvent>create"
                        + "</cmmn:standardEvent>"
                        + "</cmmn:caseFileItemStartTrigger>"
                        + "<cmmn:planItemOnPart id=\"pop1\" "
                        + "sourceRef=\"pi_t1\">"
                        + "<cmmn:standardEvent>complete"
                        + "</cmmn:standardEvent>"
                        + "</cmmn:planItemOnPart>"
                        + "</cmmn:sentry>"
                        + "</cmmn:casePlanModel></cmmn:case>"));
        assertThat(cmmn)
                .doesNotContain("planItemStartTrigger")
                .doesNotContain("caseFileItemStartTrigger")
                .contains("planItemOnPart")
                .contains("complete");
    }

    // ---------- IDREF86 multiplicity Unknown XML-only ----------

    @Test
    void multiplicityUnknownXmlOnlyBlockedConsistently()
            throws Exception {
        String caseFile = "<cmmn:case id=\"c1\">"
                + "<cmmn:caseFileModel id=\"cfm\">"
                + "<cmmn:caseFileItem id=\"doc\" name=\"Doc\" "
                + "multiplicity=\"%s\"/></cmmn:caseFileModel>"
                + "<cmmn:casePlanModel id=\"plan\">"
                + "<cmmn:planItem id=\"pi_t1\" "
                + "definitionRef=\"t1\"/>"
                + "<cmmn:humanTask id=\"t1\" name=\"T1\"/>"
                + "</cmmn:casePlanModel></cmmn:case>";
        // XML-only Unknown (graph rong): validator chan nhu
        // deploy enforcer.
        assertThat(hasError(validateCmmn(cmmnDefs("id=\"Defs\"",
                caseFile.formatted("Unknown"))),
                ProblemIds.CMMN_CASE_FILE_MULTIPLICITY_INVALID))
                .isTrue();
        // Guard ExactlyOne XML-only khong chan; Bogus XML-only
        // strip Unspecified (MRR-359) khong chan oan.
        assertThat(hasError(validateCmmn(cmmnDefs("id=\"Defs\"",
                caseFile.formatted("ExactlyOne"))),
                ProblemIds.CMMN_CASE_FILE_MULTIPLICITY_INVALID))
                .isFalse();
        assertThat(hasError(validateCmmn(cmmnDefs("id=\"Defs\"",
                caseFile.formatted("Bogus"))),
                ProblemIds.CMMN_CASE_FILE_MULTIPLICITY_INVALID))
                .isFalse();
    }
}
