package com.example.spike.engineshared.application;

import com.example.spike.engineshared.api.ModelElementCatalog;

import com.example.spike.bpmn.application.BpmnValidator;
import com.example.spike.bpmn.application.StandardLoopCompiler;
import com.example.spike.cmmn.application.DiscretionaryItemCompiler;
import com.example.spike.engineshared.api.XmlDom;
import com.example.spike.engineshared.api.XmlInspector;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import com.example.spike.engineshared.api.ProblemIds;
import com.example.spike.engineshared.api.ValidationProblem;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

/**
 * Permanent regression MRR-356/357 (IDREF80 + IDREF81 major
 * assurance): definitions child sequence ngoai doc/ext/DI
 * reorder ve tDefinitions tung model; plain declared lexical
 * QName/ID/dateTime + standardEvent text multi-type theo
 * parent strip, guard hop le giu; mixed guard text leak
 * loopCondition/processRefExpression/discretionary condition
 * doc direct text; element sai parent
 * loopCondition/complexBehaviorDefinition strip, guard dung
 * parent giu; timer branch mixed doc/ext validator allow
 * nhat quan compiler strip (MRR-355). Stored giu nguyen.
 */
class ModelReferenceRootFixIdref8081Test {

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
                "<process id=\"p8081\" isExecutable=\"true\">"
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

    // ---------- IDREF80 definitions sequence ----------

    @Test
    void definitionsSequenceReorderedBothModels()
            throws Exception {
        // BPMN import sau process + relationship truoc
        // process: reorder import -> process -> relationship.
        String bpmn = compile(bpmnDefs("id=\"defs\"",
                "<relationship id=\"rel1\" type=\"t\">"
                        + "<source>p8081</source>"
                        + "<target>p8081</target></relationship>"
                        + "<process id=\"p8081\" "
                        + "isExecutable=\"true\">" + FLOW
                        + "</process>"
                        + "<import namespace=\"http://example.org/x\" "
                        + "location=\"x.xsd\" "
                        + "importType=\"http://www.w3.org/2001/XMLSchema\"/>"));
        assertThat(bpmn.indexOf("<import"))
                .isLessThan(bpmn.indexOf("<process"));
        assertThat(bpmn.indexOf("<process"))
                .isLessThan(bpmn.indexOf("<relationship"));
        // Guard dung thu tu giu nguyen thu tu.
        String guard = compile(bpmnDefs("id=\"defs\"",
                "<import namespace=\"http://example.org/x\" "
                        + "location=\"x.xsd\" "
                        + "importType=\"http://www.w3.org/2001/XMLSchema\"/>"
                        + "<process id=\"p8081\" "
                        + "isExecutable=\"true\">" + FLOW
                        + "</process>"
                        + "<relationship id=\"rel1\" type=\"t\">"
                        + "<source>p8081</source>"
                        + "<target>p8081</target></relationship>"));
        assertThat(guard.indexOf("<import"))
                .isLessThan(guard.indexOf("<process"));
        assertThat(guard.indexOf("<process"))
                .isLessThan(guard.indexOf("<relationship"));
        // CMMN decision/artifact truoc case +
        // caseFileItemDefinition/import sau case: reorder
        // import -> caseFileItemDefinition -> case ->
        // decision -> artifact.
        String cmmn = compile(cmmnDefs("id=\"Defs\"",
                "<cmmn:decision id=\"d1\" name=\"D1\"/>"
                        + "<cmmn:textAnnotation id=\"ta1\">"
                        + "<cmmn:text>note</cmmn:text>"
                        + "</cmmn:textAnnotation>"
                        + CASE
                        + "<cmmn:caseFileItemDefinition "
                        + "id=\"cfid1\" name=\"CF\"/>"
                        + "<cmmn:import "
                        + "namespace=\"http://example.org/x\" "
                        + "location=\"x.xsd\" "
                        + "importType=\"http://www.w3.org/2001/XMLSchema\"/>"));
        assertThat(cmmn.indexOf("import"))
                .isLessThan(cmmn.indexOf("caseFileItemDefinition"));
        assertThat(cmmn.indexOf("caseFileItemDefinition"))
                .isLessThan(cmmn.indexOf("case id="));
        assertThat(cmmn.indexOf("case id="))
                .isLessThan(cmmn.indexOf("decision id="));
        assertThat(cmmn.indexOf("decision id="))
                .isLessThan(cmmn.indexOf("textAnnotation"));
    }

    // ---------- IDREF80 lexical QName/ID/dateTime/standardEvent ----------

    @Test
    void lexicalQNameIdDateTimeStandardEventStripped()
            throws Exception {
        // QName structureRef/evaluatesToTypeRef sai lexical
        // strip; guard QName hop le (ke ca prefix bound) giu.
        String bpmn = compile(bpmnDefs("id=\"123defs\"",
                "<itemDefinition id=\"item1\" "
                        + "structureRef=\"123bad\"/>"
                        + "<itemDefinition id=\"item2\" "
                        + "structureRef=\"vendor:Thing\"/>"
                        + "<process id=\"p8081\" "
                        + "isExecutable=\"true\">" + FLOW
                        + "<userTask id=\"t2\">"
                        + "<multiInstanceLoopCharacteristics>"
                        + "<completionCondition "
                        + "evaluatesToTypeRef=\"123bad\">${done}"
                        + "</completionCondition>"
                        + "</multiInstanceLoopCharacteristics>"
                        + "</userTask></process>"));
        assertThat(bpmn).doesNotContain("123bad")
                .doesNotContain("123defs")
                .contains("vendor:Thing")
                .contains("item1");
        // definitions id trung id process strip; guard id
        // sach giu.
        String dup = compile(bpmnDefs("id=\"p8081\"",
                "<process id=\"p8081\" isExecutable=\"true\">"
                        + FLOW + "</process>"));
        assertThat(dup.split("id=\"p8081\"").length - 1)
                .isEqualTo(1);
        assertThat(compile(bpmnXml(FLOW)))
                .contains("id=\"defs\"");
        // CMMN creationDate sai strip, guard dateTime giu;
        // caseFileItemDefinition structureRef sai strip.
        String cmmn = compile(cmmnDefs(
                "id=\"Defs\" creationDate=\"not-a-date\"",
                "<cmmn:caseFileItemDefinition id=\"cfid1\" "
                        + "name=\"CF\" structureRef=\"123bad\"/>"
                        + CASE));
        assertThat(cmmn).doesNotContain("not-a-date")
                .doesNotContain("123bad");
        assertThat(compile(cmmnDefs(
                "id=\"Defs\" "
                        + "creationDate=\"2026-12-22T10:00:00+07:00\"",
                CASE))).contains("2026-12-22T10:00:00+07:00");
        // standardEvent text theo parent: planItemOnPart
        // addChild (CaseFileItemTransition) va
        // caseFileItemOnPart complete (PlanItemTransition)
        // strip element; guard complete/create giu.
        String sentry = compile(cmmnDefs("id=\"Defs\"",
                "<cmmn:case id=\"c1\"><cmmn:casePlanModel "
                        + "id=\"plan\">"
                        + "<cmmn:planItem id=\"pi_t1\" "
                        + "definitionRef=\"t1\">"
                        + "<cmmn:entryCriterion id=\"ec1\" "
                        + "sentryRef=\"s1\"/></cmmn:planItem>"
                        + "<cmmn:humanTask id=\"t1\" name=\"T1\"/>"
                        + "<cmmn:sentry id=\"s1\">"
                        + "<cmmn:planItemOnPart id=\"on1\" "
                        + "sourceRef=\"pi_t1\">"
                        + "<cmmn:standardEvent>addChild"
                        + "</cmmn:standardEvent>"
                        + "</cmmn:planItemOnPart>"
                        + "<cmmn:caseFileItemOnPart id=\"on2\" "
                        + "sourceRef=\"pi_t1\">"
                        + "<cmmn:standardEvent>complete"
                        + "</cmmn:standardEvent>"
                        + "</cmmn:caseFileItemOnPart>"
                        + "</cmmn:sentry></cmmn:casePlanModel>"
                        + "</cmmn:case>"));
        assertThat(sentry).doesNotContain("addChild")
                .doesNotContain("standardEvent");
        String sentryGuard = compile(cmmnDefs("id=\"Defs\"",
                "<cmmn:case id=\"c1\"><cmmn:casePlanModel "
                        + "id=\"plan\">"
                        + "<cmmn:planItem id=\"pi_t1\" "
                        + "definitionRef=\"t1\">"
                        + "<cmmn:entryCriterion id=\"ec1\" "
                        + "sentryRef=\"s1\"/></cmmn:planItem>"
                        + "<cmmn:humanTask id=\"t1\" name=\"T1\"/>"
                        + "<cmmn:sentry id=\"s1\">"
                        + "<cmmn:planItemOnPart id=\"on1\" "
                        + "sourceRef=\"pi_t1\">"
                        + "<cmmn:standardEvent>complete"
                        + "</cmmn:standardEvent>"
                        + "</cmmn:planItemOnPart>"
                        + "<cmmn:caseFileItemOnPart id=\"on2\" "
                        + "sourceRef=\"pi_t1\">"
                        + "<cmmn:standardEvent>create"
                        + "</cmmn:standardEvent>"
                        + "</cmmn:caseFileItemOnPart>"
                        + "</cmmn:sentry></cmmn:casePlanModel>"
                        + "</cmmn:case>"));
        assertThat(sentryGuard).contains("complete")
                .contains("create");
    }

    // ---------- IDREF80 mixed guard text leak ----------

    @Test
    void mixedGuardTextDoesNotLeakIntoExpression()
            throws Exception {
        // StandardLoopCompiler loopCondition
        // documentation+${x}: gateway condition chi ${x}.
        String loop = new StandardLoopCompiler().compile(
                bpmnXml("<startEvent id=\"start\"/>"
                        + "<userTask id=\"t1\">"
                        + "<standardLoopCharacteristics>"
                        + "<loopCondition>"
                        + "<documentation>d80</documentation>"
                        + "${x}</loopCondition>"
                        + "</standardLoopCharacteristics>"
                        + "</userTask><endEvent id=\"end\"/>"
                        + "<sequenceFlow id=\"f1\" "
                        + "sourceRef=\"start\" targetRef=\"t1\"/>"
                        + "<sequenceFlow id=\"f2\" "
                        + "sourceRef=\"t1\" targetRef=\"end\"/>"));
        assertThat(loop).contains("${(x)}")
                .doesNotContain("d80");
        // processReference processRefExpression
        // documentation+key: governing chi key.
        var doc = XmlDom.parse(cmmnDefs("id=\"Defs\"",
                "<cmmn:case id=\"c1\"><cmmn:casePlanModel "
                        + "id=\"plan\">"
                        + "<cmmn:planItem id=\"pi_pt\" "
                        + "definitionRef=\"pt\"/>"
                        + "<cmmn:processTask id=\"pt\" "
                        + "name=\"PT\">"
                        + "<cmmn:processRefExpression>"
                        + "<cmmn:documentation>d80"
                        + "</cmmn:documentation>childKey"
                        + "</cmmn:processRefExpression>"
                        + "</cmmn:processTask>"
                        + "</cmmn:casePlanModel></cmmn:case>"));
        var reference = ModelElementCatalog.processReference(
                XmlDom.elements(doc, "processTask").get(0));
        assertThat(reference.governing())
                .isEqualTo("childKey");
        assertThat(reference.conflict()).isFalse();
        // Discretionary completionNeutralRule condition
        // documentation+${x}: requiredRule chi ${x}.
        String neutral = new DiscretionaryItemCompiler()
                .compile(cmmnDefs("id=\"Defs\"",
                        "<cmmn:case id=\"c1\">"
                        + "<cmmn:casePlanModel id=\"plan\">"
                        + "<cmmn:planItem id=\"pi_t1\" "
                        + "definitionRef=\"t1\">"
                        + "<cmmn:itemControl>"
                        + "<cmmn:completionNeutralRule>"
                        + "<cmmn:condition>"
                        + "<cmmn:documentation>d80"
                        + "</cmmn:documentation>${x}"
                        + "</cmmn:condition>"
                        + "</cmmn:completionNeutralRule>"
                        + "</cmmn:itemControl></cmmn:planItem>"
                        + "<cmmn:humanTask id=\"t1\" "
                        + "name=\"T1\"/>"
                        + "</cmmn:casePlanModel></cmmn:case>"));
        assertThat(neutral).contains("x")
                .doesNotContain("d80");
    }

    // ---------- IDREF81 sai parent ----------

    @Test
    void wrongParentLoopAndComplexBehaviorStripped()
            throws Exception {
        String bpmn = compile(bpmnXml(FLOW
                + "<userTask id=\"t2\">"
                + "<multiInstanceLoopCharacteristics>"
                + "<loopCondition>${x}</loopCondition>"
                + "<complexBehaviorDefinition id=\"cbd1\">"
                + "<condition>${y}</condition>"
                + "</complexBehaviorDefinition>"
                + "</multiInstanceLoopCharacteristics>"
                + "</userTask>"
                + "<complexGateway id=\"cg1\">"
                + "<complexBehaviorDefinition id=\"cbd2\">"
                + "<condition>${z}</condition>"
                + "</complexBehaviorDefinition>"
                + "</complexGateway>"));
        // loopCondition trong MI + complexBehavior trong
        // complexGateway strip; guard complexBehavior
        // trong MI giu.
        assertThat(bpmn).doesNotContain("loopCondition")
                .doesNotContain("cbd2")
                .contains("cbd1");
        // Guard loopCondition dung parent standardLoop giu
        // (compiler nay khong compile standard loop).
        String guard = compile(bpmnXml(FLOW
                + "<userTask id=\"t2\">"
                + "<standardLoopCharacteristics>"
                + "<loopCondition>${x}</loopCondition>"
                + "</standardLoopCharacteristics>"
                + "</userTask>"));
        assertThat(guard).contains("loopCondition");
    }

    // ---------- IDREF81 timer branch mixed ----------

    @Test
    void timerBranchMixedDocExtAllowedConsistently()
            throws Exception {
        BpmnValidator validator =
                new BpmnValidator(new XmlInspector());
        ObjectMapper mapper = new ObjectMapper();
        String branch = "<extensionElements><vendor:a/>"
                + "</extensionElements>"
                + "<documentation>d81</documentation>"
                + "<extensionElements><vendor:b/>"
                + "</extensionElements>PT1H";
        String inner = "<startEvent id=\"start\"/>"
                + "<intermediateCatchEvent id=\"timer1\">"
                + "<timerEventDefinition id=\"ted1\">"
                + "<timeDuration>" + branch
                + "</timeDuration></timerEventDefinition>"
                + "</intermediateCatchEvent>"
                + "<endEvent id=\"end\"/>"
                + "<sequenceFlow id=\"f1\" sourceRef=\"start\" "
                + "targetRef=\"timer1\"/>"
                + "<sequenceFlow id=\"f2\" sourceRef=\"timer1\" "
                + "targetRef=\"end\"/>";
        List<ValidationProblem> problems = validator.validateProblems(
                "default", "p8081",
                mapper.readTree("{\"nodes\":[],\"edges\":[]}"),
                bpmnXml(inner));
        assertThat(problems.stream().anyMatch(p ->
                ProblemIds.BPMN_TIMER_INVALID.equals(p.id())
                        && "error".equals(p.severity())))
                .isFalse();
        // Compiler strip doc/ext khoi branch, text giu.
        String compiled = compile(bpmnXml(inner));
        assertThat(compiled).contains("PT1H")
                .doesNotContain("d81")
                .doesNotContain("vendor:a")
                .doesNotContain("vendor:b");
        // Con model la trong branch van chan.
        String badInner = inner.replace(branch,
                "<userTask id=\"tx\"/>PT1H");
        List<ValidationProblem> bad = validator.validateProblems(
                "default", "p8081",
                mapper.readTree("{\"nodes\":[],\"edges\":[]}"),
                bpmnXml(badInner));
        assertThat(bad.stream().anyMatch(p ->
                ProblemIds.BPMN_TIMER_INVALID.equals(p.id())
                        && "error".equals(p.severity())))
                .isTrue();
    }
}
