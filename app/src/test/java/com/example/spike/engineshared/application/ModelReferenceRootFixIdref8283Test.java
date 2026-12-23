package com.example.spike.engineshared.application;

import com.example.spike.bpmn.application.BpmnValidator;
import com.example.spike.bpmn.application.StandardLoopCompiler;
import com.example.spike.cmmn.application.CaseFileCompiler;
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
 * Permanent regression MRR-358/359 (IDREF82 + IDREF83 major
 * assurance): validator khong chan definitions id trung /
 * standardLoop loopMaximum-testBefore lexical ma compiler
 * strip (bang allow MRR-355/356); definitions con ngoai
 * sequence + element sai parent khac strip; lexical QName
 * text relationship / multiplicity enum / creationDate
 * calendar strip ve default; loopCondition
 * documentation-only validator presence doc direct text
 * chan nhat quan. Guard hop le giu, stored giu nguyen.
 */
class ModelReferenceRootFixIdref8283Test {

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
                + "xmlns:bpmn=\"http://www.omg.org/spec/BPMN/20100524/MODEL\" "
                + "xmlns:vendor=\"http://example.org/vendor\" "
                + "xmlns:flowable=\"http://flowable.org/bpmn\" "
                + defsAttrs
                + " targetNamespace=\"http://example.org/army\">"
                + defsInner + "</definitions>";
    }

    private static String bpmnXml(String processInner) {
        return bpmnDefs("id=\"defs\"",
                "<process id=\"p8283\" isExecutable=\"true\">"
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
                "default", "p8283",
                new ObjectMapper().readTree(
                        "{\"nodes\":[],\"edges\":[]}"), xml);
    }

    private List<ValidationProblem> validateCmmn(String xml)
            throws Exception {
        ModelingDefinitionService definitions =
                mock(ModelingDefinitionService.class);
        return new CmmnValidator(new XmlInspector(),
                new CmmnReferenceChecker(definitions, null, null,
                        null, null, null, null), new ModelTypeTaskCompiler()).validateProblems("default", "c1",
                        new ObjectMapper().readTree(
                                "{\"nodes\":[],\"edges\":[]}"), xml);
    }

    private static boolean hasError(
            List<ValidationProblem> problems, String id) {
        return problems.stream().anyMatch(p -> p.isError()
                && id.equals(p.id()));
    }

    // ---------- IDREF82 definitions id trung ----------

    @Test
    void definitionsDuplicateIdAllowedConsistently()
            throws Exception {
        // BPMN definitions id trung process/itemDefinition:
        // validator khong chan, compiler strip id root.
        String bpmn = bpmnDefs("id=\"p8283\"",
                "<itemDefinition id=\"item1\"/>"
                + "<process id=\"p8283\" isExecutable=\"true\">"
                + FLOW + "</process>");
        assertThat(hasError(validateBpmn(bpmn),
                ProblemIds.BPMN_NODE_ID_DUPLICATE)).isFalse();
        assertThat(compile(bpmn).split("id=\"p8283\"").length - 1)
                .isEqualTo(1);
        String bpmnItem = bpmnDefs("id=\"item1\"",
                "<itemDefinition id=\"item1\"/>"
                + "<process id=\"p8283\" isExecutable=\"true\">"
                + FLOW + "</process>");
        assertThat(hasError(validateBpmn(bpmnItem),
                ProblemIds.BPMN_NODE_ID_DUPLICATE)).isFalse();
        // Duplicate giua element khac van chan.
        String dupOther = bpmnXml(FLOW
                + "<userTask id=\"t1\"/>");
        assertThat(hasError(validateBpmn(dupOther),
                ProblemIds.BPMN_NODE_ID_DUPLICATE)).isTrue();
        // CMMN definitions id trung case: khong chan.
        String cmmn = cmmnDefs("id=\"c1\"", CASE);
        assertThat(hasError(validateCmmn(cmmn),
                ProblemIds.CMMN_XML_ID_DUPLICATE)).isFalse();
        assertThat(compile(cmmn).split("id=\"c1\"").length - 1)
                .isEqualTo(1);
        // CMMN duplicate giua element khac van chan.
        String cmmnDup = cmmnDefs("id=\"Defs\"",
                "<cmmn:case id=\"c1\"><cmmn:casePlanModel "
                + "id=\"plan\"><cmmn:planItem id=\"pi_t1\" "
                + "definitionRef=\"t1\"/><cmmn:humanTask "
                + "id=\"t1\" name=\"T1\"/><cmmn:humanTask "
                + "id=\"t1\" name=\"T1b\"/>"
                + "</cmmn:casePlanModel></cmmn:case>");
        assertThat(hasError(validateCmmn(cmmnDup),
                ProblemIds.CMMN_XML_ID_DUPLICATE)).isTrue();
    }

    // ---------- IDREF82 loopMaximum lexical ----------

    @Test
    void standardLoopMaximumLexicalAllowedConsistently()
            throws Exception {
        String loop = "<startEvent id=\"start\"/>"
                + "<userTask id=\"t1\">"
                + "<standardLoopCharacteristics "
                + "testBefore=\"yes\" loopMaximum=\"1.5\">"
                + "<loopCondition>${x}</loopCondition>"
                + "</standardLoopCharacteristics></userTask>"
                + "<endEvent id=\"end\"/>"
                + "<sequenceFlow id=\"f1\" sourceRef=\"start\" "
                + "targetRef=\"t1\"/>"
                + "<sequenceFlow id=\"f2\" sourceRef=\"t1\" "
                + "targetRef=\"end\"/>";
        List<ValidationProblem> problems =
                validateBpmn(bpmnXml(loop));
        assertThat(hasError(problems,
                ProblemIds.BPMN_LOOP_MAXIMUM_INVALID)).isFalse();
        assertThat(hasError(problems,
                ProblemIds.BPMN_LOOP_TEST_BEFORE_INVALID))
                .isFalse();
        assertThat(hasError(problems,
                ProblemIds.BPMN_LOOP_CONDITION_MISSING))
                .isFalse();
        // StandardLoopCompiler (chay truoc plain strip) coi
        // maximum/testBefore sai lexical nhu vang mat:
        // condition-only loop-back.
        String compiled = new StandardLoopCompiler()
                .compile(bpmnXml(loop));
        assertThat(compiled).contains("${(x)}")
                .doesNotContain("1.5");
        // Overflow cung strip; khong condition + maximum
        // sai lexical thi thieu condition chan nhat quan.
        String noCondition = loop.replace(
                "loopMaximum=\"1.5\"",
                "loopMaximum=\"999999999999\"")
                .replace("<loopCondition>${x}</loopCondition>",
                        "");
        List<ValidationProblem> missing =
                validateBpmn(bpmnXml(noCondition));
        assertThat(hasError(missing,
                ProblemIds.BPMN_LOOP_MAXIMUM_INVALID)).isFalse();
        assertThat(hasError(missing,
                ProblemIds.BPMN_LOOP_CONDITION_MISSING)).isTrue();
        // loopMaximum nguyen khong duong van chan; guard 3
        // khong chan va chay that o compiler.
        String zero = loop.replace("loopMaximum=\"1.5\"",
                "loopMaximum=\"0\"");
        assertThat(hasError(validateBpmn(bpmnXml(zero)),
                ProblemIds.BPMN_LOOP_MAXIMUM_INVALID)).isTrue();
        String guard = loop.replace("loopMaximum=\"1.5\"",
                "loopMaximum=\"3\"")
                .replace("testBefore=\"yes\"",
                        "testBefore=\"false\"");
        assertThat(hasError(validateBpmn(bpmnXml(guard)),
                ProblemIds.BPMN_LOOP_MAXIMUM_INVALID)).isFalse();
        assertThat(new StandardLoopCompiler()
                .compile(bpmnXml(guard))).contains("&lt; 3");
    }

    // ---------- IDREF83 definitions con ngoai sequence ----------

    @Test
    void definitionsWrongChildStrippedBothModels()
            throws Exception {
        String bpmn = compile(bpmnDefs("id=\"defs\"",
                "<laneSet id=\"ls1\"/>"
                + "<ioSpecification id=\"io1\"/>"
                + "<itemDefinition id=\"item1\"/>"
                + "<process id=\"p8283\" isExecutable=\"true\">"
                + FLOW + "</process>"));
        assertThat(bpmn).doesNotContain("laneSet")
                .doesNotContain("ioSpecification")
                .contains("item1").contains("p8283");
        String cmmn = compile(cmmnDefs("id=\"Defs\"",
                "<cmmn:caseRoles id=\"cr1\">"
                + "<cmmn:role id=\"role1\" name=\"R\"/>"
                + "</cmmn:caseRoles>"
                + "<cmmn:sentry id=\"s1\"/>"
                + "<cmmn:textAnnotation id=\"ta1\">"
                + "<cmmn:text>note</cmmn:text>"
                + "</cmmn:textAnnotation>" + CASE));
        assertThat(cmmn).doesNotContain("caseRoles")
                .doesNotContain("sentry id=\"s1\"")
                .contains("ta1").contains("c1");
    }

    // ---------- IDREF83 element sai parent khac ----------

    @Test
    void wrongParentElementsStrippedGuardKept()
            throws Exception {
        String bpmn = compile(bpmnXml(FLOW
                + "<timeDuration>PT1H</timeDuration>"
                + "<userTask id=\"t2\">"
                + "<loopCardinality>3</loopCardinality>"
                + "<completionCondition>${done}"
                + "</completionCondition></userTask>"));
        assertThat(bpmn).doesNotContain("timeDuration")
                .doesNotContain("loopCardinality")
                .doesNotContain("completionCondition");
        // Guard dung parent: timer branch + MI children giu.
        String guard = compile(bpmnXml(
                "<startEvent id=\"start\"/>"
                + "<intermediateCatchEvent id=\"timer1\">"
                + "<timerEventDefinition id=\"ted1\">"
                + "<timeDuration>PT1H</timeDuration>"
                + "</timerEventDefinition>"
                + "</intermediateCatchEvent>"
                + "<userTask id=\"t2\">"
                + "<multiInstanceLoopCharacteristics>"
                + "<loopCardinality>3</loopCardinality>"
                + "<completionCondition>${done}"
                + "</completionCondition>"
                + "</multiInstanceLoopCharacteristics>"
                + "</userTask><endEvent id=\"end\"/>"
                + "<sequenceFlow id=\"f1\" sourceRef=\"start\" "
                + "targetRef=\"timer1\"/>"
                + "<sequenceFlow id=\"f2\" sourceRef=\"timer1\" "
                + "targetRef=\"t2\"/>"
                + "<sequenceFlow id=\"f3\" sourceRef=\"t2\" "
                + "targetRef=\"end\"/>"));
        assertThat(guard).contains("PT1H")
                .contains("loopCardinality")
                .contains("completionCondition");
        // CMMN standardEvent trong casePlanModel strip;
        // guard trong planItemOnPart giu.
        String cmmn = compile(cmmnDefs("id=\"Defs\"",
                "<cmmn:case id=\"c1\"><cmmn:casePlanModel "
                + "id=\"plan\">"
                + "<cmmn:standardEvent>complete"
                + "</cmmn:standardEvent>"
                + "<cmmn:planItem id=\"pi_t1\" "
                + "definitionRef=\"t1\"/>"
                + "<cmmn:humanTask id=\"t1\" name=\"T1\"/>"
                + "</cmmn:casePlanModel></cmmn:case>"));
        assertThat(cmmn).doesNotContain("standardEvent");
    }

    // ---------- IDREF83 lexical text/enum/calendar ----------

    @Test
    void lexicalQNameTextMultiplicityCalendarStripped()
            throws Exception {
        // Relationship source/target QName text sai: strip
        // ca relationship ca hai model; guard hop le giu.
        String bpmn = compile(bpmnDefs("id=\"defs\"",
                "<process id=\"p8283\" isExecutable=\"true\">"
                + FLOW + "</process>"
                + "<relationship id=\"rel1\" type=\"t\">"
                + "<source>123bad</source>"
                + "<target>p8283</target></relationship>"
                + "<relationship id=\"rel2\" type=\"t\">"
                + "<source>p8283</source>"
                + "<target>vendor:Thing</target>"
                + "</relationship>"));
        assertThat(bpmn).doesNotContain("123bad")
                .doesNotContain("rel1").contains("rel2")
                .contains("vendor:Thing");
        String cmmnRel = compile(cmmnDefs("id=\"Defs\"", CASE
                + "<cmmn:relationship id=\"rel1\" "
                + "direction=\"None\">"
                + "<cmmn:source>123bad</cmmn:source>"
                + "<cmmn:target>c1</cmmn:target>"
                + "</cmmn:relationship>"));
        assertThat(cmmnRel).doesNotContain("123bad")
                .doesNotContain("rel1");
        // Multiplicity ngoai enum exact ve Unspecified o
        // CaseFileCompiler; guard ExactlyOne giu.
        String caseFile = "<cmmn:case id=\"c1\">"
                + "<cmmn:caseFileModel id=\"cfm\">"
                + "<cmmn:caseFileItem id=\"doc\" name=\"Doc\" "
                + "multiplicity=\"%s\"/></cmmn:caseFileModel>"
                + "<cmmn:casePlanModel id=\"plan\">"
                + "<cmmn:planItem id=\"pi_t1\" "
                + "definitionRef=\"t1\"/>"
                + "<cmmn:humanTask id=\"t1\" name=\"T1\"/>"
                + "</cmmn:casePlanModel></cmmn:case>";
        String bogus = new CaseFileCompiler().compile(
                cmmnDefs("id=\"Defs\"",
                        caseFile.formatted("Bogus")));
        assertThat(bogus).contains("doc:Unspecified")
                .doesNotContain("Bogus");
        String spaced = new CaseFileCompiler().compile(
                cmmnDefs("id=\"Defs\"",
                        caseFile.formatted(" ExactlyOne ")));
        assertThat(spaced).contains("doc:Unspecified");
        String guardMult = new CaseFileCompiler().compile(
                cmmnDefs("id=\"Defs\"",
                        caseFile.formatted("ExactlyOne")));
        assertThat(guardMult).contains("doc:ExactlyOne");
        // creationDate calendar-invalid strip; guard
        // dateTime that (ke ca 29/2 nhuan, tz +14:00) giu.
        for (String bad : List.of("2026-02-30T10:00:00",
                "2026-12-22T10:00:00+24:00",
                "2026-12-22T24:00:00.5",
                "2025-02-29T10:00:00",
                "2026-12-22T10:00:00+14:01")) {
            assertThat(compile(cmmnDefs(
                    "id=\"Defs\" creationDate=\"" + bad + "\"",
                    CASE))).doesNotContain(bad);
        }
        for (String good : List.of(
                "2024-02-29T10:00:00+14:00",
                "2026-12-22T24:00:00",
                "2026-12-22T10:00:00+07:00")) {
            assertThat(compile(cmmnDefs(
                    "id=\"Defs\" creationDate=\"" + good + "\"",
                    CASE))).contains(good);
        }
    }

    // ---------- IDREF83 loopCondition documentation-only ----------

    @Test
    void loopConditionDocumentationOnlyBlockedConsistently()
            throws Exception {
        String docOnly = "<startEvent id=\"start\"/>"
                + "<userTask id=\"t1\">"
                + "<standardLoopCharacteristics>"
                + "<loopCondition>"
                + "<documentation>d83</documentation>"
                + "</loopCondition>"
                + "</standardLoopCharacteristics></userTask>"
                + "<endEvent id=\"end\"/>"
                + "<sequenceFlow id=\"f1\" sourceRef=\"start\" "
                + "targetRef=\"t1\"/>"
                + "<sequenceFlow id=\"f2\" sourceRef=\"t1\" "
                + "targetRef=\"end\"/>";
        assertThat(hasError(validateBpmn(bpmnXml(docOnly)),
                ProblemIds.BPMN_LOOP_CONDITION_MISSING)).isTrue();
        // Guard documentation+expression khong thieu.
        String guard = docOnly.replace(
                "</documentation></loopCondition>",
                "</documentation>${x}</loopCondition>");
        assertThat(hasError(validateBpmn(bpmnXml(guard)),
                ProblemIds.BPMN_LOOP_CONDITION_MISSING))
                .isFalse();
        // Documentation-only + loopMaximum hop le khong
        // thieu (maximum governing).
        String withMax = docOnly.replace(
                "<standardLoopCharacteristics>",
                "<standardLoopCharacteristics "
                        + "loopMaximum=\"3\">");
        assertThat(hasError(validateBpmn(bpmnXml(withMax)),
                ProblemIds.BPMN_LOOP_CONDITION_MISSING))
                .isFalse();
    }
}
